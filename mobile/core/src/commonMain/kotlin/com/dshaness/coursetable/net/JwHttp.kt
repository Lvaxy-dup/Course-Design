package com.dshaness.coursetable.net

import kotlinx.datetime.Clock

class JwHttpException(message: String) : Exception(message)

/**
 * 一次教务请求的完整诊断记录（不含账号、密码、Cookie 值）。
 *
 * 从 2026-10-18 起「成绩 / 考试查询失败」不再靠猜：最终 URL、HTTP 状态、重定向链、
 * 请求参数、是否带 CSRF、响应体正文都会记录到会话里的环形缓冲（最近 20 条），
 * 界面上的「诊断信息」和「导出诊断包」都读它。
 *
 * 敏感值的清洗在 JwProtocolClient 写记录时完成（账号、密码、令牌只留「是否带」）。
 */
data class JwHttpTrace(
    /** 最终 URL（跟随完重定向之后）。 */
    val url: String,
    val status: Int,
    val redirectCount: Int,
    /** 响应体正文的前 2000 字（图片只给字节数说明）。 */
    val bodyPreview: String,
    /** 实际发出的方法（GET / POST）。 */
    val method: String = "GET",
    /** 最开始请求的 URL（含查询参数）。 */
    val requestUrl: String = url,
    /** 重定向链：起始 URL + 每一跳，最后一跳就是 [url]。 */
    val redirectChain: List<String> = emptyList(),
    /** 实际提交的表单参数；账号、密码、CSRF 令牌的值已隐藏。 */
    val params: List<Pair<String, String>> = emptyList(),
    /** 这次请求带的 Referer。 */
    val referer: String = "",
    /** 是否带了 X-CSRF-TOKEN 请求头。 */
    val csrfHeader: Boolean = false,
    /** 是否带了 csrftoken 表单参数。 */
    val csrfParam: Boolean = false,
    /** 这次查询用的 CSRF 令牌长度（只给长度，不给值）。 */
    val csrfTokenLength: Int = 0,
    val contentType: String = "",
    val bodyBytes: Int = 0,
    /** 请求开始的时刻（epoch 毫秒）。 */
    val atEpochMs: Long = 0L,
    val durationMs: Long = 0L,
    /** 额外说明，例如 CSRF 令牌是从本次 GET 的查询页拿的、还是会话里缓存的。 */
    val note: String = "",
    /** 失败原因；空串表示这次请求本身没有失败。 */
    val error: String = "",
) {
    /** 网络失败（status=0）、非 2xx、或上层判定是错误页，都算失败。 */
    val failed: Boolean get() = status == 0 || status !in 200..299 || error.isNotBlank()
}

data class JwHttpResponse(
    val url: String,
    val status: Int,
    val headers: List<Pair<String, String>>,
    val body: ByteArray,
    /** 这次请求一共跟了多少次重定向（诊断用）。 */
    val redirectCount: Int = 0,
    /** 重定向链：起始 URL + 每一跳，最后一跳就是 [url]。不跟随重定向时只有起始地址。 */
    val redirectChain: List<String> = emptyList(),
) {
    val text: String get() = body.decodeToString()

    val contentType: String get() = header("Content-Type").orEmpty()

    fun header(name: String): String? =
        headers.firstOrNull { it.first.equals(name, ignoreCase = true) }?.second
}

/**
 * 平台 HTTP 传输层：只负责发一次请求、原样返回状态/响应头/响应体。
 * 重定向、Cookie、同源检查都在 common 的 [JwHttp] / JwProtocolClient 里做，
 * 两端行为才能一致、也才能被单测覆盖。
 */
interface JwHttpTransport {
    suspend fun execute(
        method: String,
        url: String,
        headers: List<Pair<String, String>>,
        body: ByteArray?,
        maxBytes: Int,
    ): JwHttpResponse
}

expect fun createJwHttpTransport(): JwHttpTransport

/**
 * 教务 HTTP 会话的公共壳：
 * - 自动带 Cookie、解析 Set-Cookie；
 * - 跟随 301/302/303/307/308（303/301/302 把 POST 改成 GET，307/308 保留方法和包体）；
 * - 每次跳转前调 [redirectGuard]，让协议层可以在跨站时立刻停止（绝不把密码/Cookie 发给别的域）；
 * - 响应体上限，防止学校异常返回把内存吃光。
 */
class JwHttp(
    private val transport: JwHttpTransport = createJwHttpTransport(),
    val cookies: JwCookieJar = JwCookieJar(),
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    suspend fun get(
        url: String,
        headers: List<Pair<String, String>> = emptyList(),
        redirectGuard: ((String, String) -> Unit)? = null,
    ): JwHttpResponse = request("GET", url, headers, null, redirectGuard = redirectGuard)

    suspend fun post(
        url: String,
        body: ByteArray,
        headers: List<Pair<String, String>> = emptyList(),
        redirectGuard: ((String, String) -> Unit)? = null,
    ): JwHttpResponse = request("POST", url, headers, body, redirectGuard = redirectGuard)

    suspend fun request(
        method: String,
        url: String,
        headers: List<Pair<String, String>> = emptyList(),
        body: ByteArray? = null,
        followRedirects: Boolean = true,
        maxRedirects: Int = 8,
        redirectGuard: ((String, String) -> Unit)? = null,
    ): JwHttpResponse {
        var currentUrl = url
        var currentMethod = method
        var currentBody = body
        var redirects = 0
        // 诊断用：把每一跳都记下来。学校经常 302 到登录页 / 别的入口，
        // 只看最终 URL 无法判断是哪一跳把会话弹走的。
        val chain = mutableListOf(url)
        while (true) {
            val requestHeaders = buildList {
                addAll(headers)
                if (headers.none { it.first.equals("Cookie", ignoreCase = true) }) {
                    cookies.cookieHeader(currentUrl, now())?.let { add("Cookie" to it) }
                }
            }
            val response = transport.execute(currentMethod, currentUrl, requestHeaders, currentBody, MAX_BYTES)
            cookies.storeFromResponse(currentUrl, response.headers, now())
            if (response.body.size > MAX_BYTES) throw JwHttpException("教务返回的数据过大，已停止读取")
            if (!followRedirects || response.status !in REDIRECT_CODES) {
                return response.copy(redirectCount = redirects, redirectChain = chain.toList())
            }
            val location = response.header("Location")
                ?: throw JwHttpException("学校跳转缺少目标地址")
            val next = resolveLocation(currentUrl, location)
            redirectGuard?.invoke(currentUrl, next)
            redirects++
            if (redirects > maxRedirects) throw JwHttpException("学校重定向次数过多")
            if (response.status in listOf(301, 302, 303)) {
                currentMethod = "GET"
                currentBody = null
            }
            currentUrl = next
            chain += next
        }
    }

    companion object {
        const val MAX_BYTES = 5 * 1024 * 1024
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
    }
}
