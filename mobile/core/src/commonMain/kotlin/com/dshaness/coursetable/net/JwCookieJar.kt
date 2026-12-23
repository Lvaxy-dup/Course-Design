package com.dshaness.coursetable.net

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

/**
 * 纯 Kotlin 的 Cookie 罐（RFC 6265 的实用子集），JVM / Android / iOS 共用。
 *
 * 为什么不用 java.net.CookieManager：它只在 JVM 有，iOS 用不了；而且它会把
 * 「服务器把登录页渲染在业务 URL 上」这类细节藏起来，测试也不好写。
 *
 * 时间全部由调用方传入（[nowEpochMs]），CookieJar 自己不读时钟，单测可以钉死时间。
 */
data class JwCookie(
    val name: String,
    val value: String,
    val domain: String,
    val path: String,
    val expiresAtEpochMs: Long?,
    val secure: Boolean,
    val httpOnly: Boolean,
    /** true = 没有 Domain 属性，只回发给设置它的主机（RFC 6265 host-only）。 */
    val hostOnly: Boolean,
    val createdAt: Long = 0L,
) {
    fun isExpired(nowEpochMs: Long): Boolean =
        expiresAtEpochMs != null && expiresAtEpochMs <= nowEpochMs

    fun domainMatches(host: String): Boolean {
        val request = host.lowercase()
        return if (hostOnly) request == domain
        else request == domain || request.endsWith("." + domain)
    }

    fun pathMatches(requestPath: String): Boolean =
        requestPath == path ||
            (requestPath.startsWith(path) && (path.endsWith("/") || requestPath.getOrNull(path.length) == '/'))

    fun headerPair(): String = name + "=" + value

    fun asSetCookieFor(origin: String): String = buildString {
        append(headerPair())
        append("; Path=").append(path)
        if (secure) append("; Secure")
        if (httpOnly) append("; HttpOnly")
    }
}

class JwCookieJar {

    private val cookies = mutableListOf<JwCookie>()
    private var sequence = 0L

    fun clear() {
        cookies.clear()
        sequence = 0
    }

    fun all(nowEpochMs: Long): List<JwCookie> {
        removeExpired(nowEpochMs)
        return cookies.toList()
    }

    fun cookiesFor(url: String, nowEpochMs: Long): List<JwCookie> {
        val parts = parseUrl(url) ?: return emptyList()
        removeExpired(nowEpochMs)
        return cookies
            .filter { it.domainMatches(parts.host) && it.pathMatches(parts.path) && (!it.secure || parts.scheme == "https") }
            .sortedWith(compareByDescending<JwCookie> { it.path.length }.thenBy { it.createdAt })
    }

    /** 发给服务器的 Cookie 头；没有匹配时返回 null。 */
    fun cookieHeader(url: String, nowEpochMs: Long): String? {
        val matched = cookiesFor(url, nowEpochMs)
        return if (matched.isEmpty()) null else matched.joinToString("; ") { it.headerPair() }
    }

    /** 处理一批响应头里的 Set-Cookie。 */
    fun storeFromResponse(url: String, headers: List<Pair<String, String>>, nowEpochMs: Long) {
        headers.forEach { (name, value) ->
            if (name.equals("Set-Cookie", ignoreCase = true)) {
                splitCombinedSetCookie(value).forEach { storeSetCookie(url, it, nowEpochMs) }
            }
        }
    }

    /** 处理单条 Set-Cookie；解析失败就忽略（不能因为一个坏 Cookie 弄挂整次登录）。 */
    fun storeSetCookie(requestUrl: String, header: String, nowEpochMs: Long) {
        val parts = parseUrl(requestUrl) ?: return
        val segments = header.split(';')
        val first = segments.firstOrNull()?.trim().orEmpty()
        val eq = first.indexOf('=')
        if (eq <= 0) return
        val name = first.substring(0, eq).trim()
        val value = first.substring(eq + 1).trim()
        if (name.isEmpty()) return

        var domainAttr: String? = null
        var pathAttr: String? = null
        var expires: Long? = null
        var maxAge: Long? = null
        var secure = false
        var httpOnly = false
        for (raw in segments.drop(1)) {
            val item = raw.trim()
            if (item.isEmpty()) continue
            val idx = item.indexOf('=')
            val key = (if (idx >= 0) item.substring(0, idx) else item).trim().lowercase()
            val attr = if (idx >= 0) item.substring(idx + 1).trim() else ""
            when (key) {
                "domain" -> domainAttr = attr.trim().removePrefix(".").lowercase().takeIf { it.isNotBlank() }
                "path" -> pathAttr = attr.takeIf { it.startsWith("/") }
                "expires" -> expires = parseCookieDate(attr)
                "max-age" -> maxAge = attr.toLongOrNull()
                "secure" -> secure = true
                "httponly" -> httpOnly = true
            }
        }

        val host = parts.host
        val domain = domainAttr ?: host
        // 带 Domain 的 Cookie 必须覆盖当前主机；不合法就丢掉（防止把别的域名的 Cookie 塞进来）。
        if (domainAttr != null && !(host == domain || host.endsWith("." + domain))) return
        val hostOnly = domainAttr == null
        val path = pathAttr ?: defaultCookiePath(parts.path)
        val expiresAt = when {
            maxAge != null -> if (maxAge <= 0) nowEpochMs - 1 else nowEpochMs + maxAge * 1000
            expires != null -> expires
            else -> null
        }
        if (expiresAt != null && expiresAt <= nowEpochMs) {
            remove(name, domain, path, hostOnly)
            return
        }
        remove(name, domain, path, hostOnly)
        cookies += JwCookie(
            name = name,
            value = value,
            domain = domain,
            path = path,
            expiresAtEpochMs = expiresAt,
            secure = secure,
            httpOnly = httpOnly,
            hostOnly = hostOnly,
            createdAt = sequence++,
        )
    }

    /**
     * 把 WebView 交回来的 Cookie 头（形如 a=1; b=2）塞进罐里。
     * 这些交互页的 Cookie 都是会话 Cookie，没有 Domain/Expires；路径按调用方给的默认值。
     */
    fun storeRawHeader(header: String, pageUrl: String, defaultPath: String = "/jwglxt", nowEpochMs: Long = 0L) {
        val parts = parseUrl(pageUrl) ?: return
        header.split(';').forEach { part ->
            val item = part.trim()
            val eq = item.indexOf('=')
            if (eq <= 0) return@forEach
            val name = item.substring(0, eq).trim()
            val value = item.substring(eq + 1).trim()
            if (name.isEmpty()) return@forEach
            remove(name, parts.host, defaultPath, hostOnly = true)
            cookies += JwCookie(
                name = name,
                value = value,
                domain = parts.host,
                path = defaultPath,
                expiresAtEpochMs = null,
                secure = false,
                httpOnly = true,
                hostOnly = true,
                createdAt = sequence++,
            )
            // nowEpochMs 目前只用于接口一致性；会话 Cookie 不会立即过期。
        }
    }

    /** Cookie 串是否包含某个值（测试/调试用，避免把完整值打进日志）。 */
    fun contains(name: String, value: String, nowEpochMs: Long): Boolean =
        cookiesFor("http://localhost/", nowEpochMs).any { it.name == name && it.value == value } ||
            cookies.any { it.name == name && it.value == value }

    private fun remove(name: String, domain: String, path: String, hostOnly: Boolean) {
        cookies.removeAll { it.name == name && it.domain == domain && it.path == path && it.hostOnly == hostOnly }
    }

    private fun removeExpired(nowEpochMs: Long) {
        cookies.removeAll { it.isExpired(nowEpochMs) }
    }

    companion object {
        /**
         * 某些平台（含 iOS 的 NSHTTPURLResponse）会把多条 Set-Cookie 合并成一行。
         * 按「逗号后紧跟 name=」切开；Expires 里的 Wed, 09 Jun ... 逗号后不是 name=，不会误切。
         */
        fun splitCombinedSetCookie(value: String): List<String> {
            val result = mutableListOf<String>()
            val current = StringBuilder()
            var i = 0
            while (i < value.length) {
                val c = value[i]
                if (c == ',') {
                    var j = i + 1
                    while (j < value.length && value[j].isWhitespace()) j++
                    var k = j
                    while (k < value.length && value[k] != '=' && value[k] != ';' && value[k] != ',') k++
                    val looksLikePair = k < value.length && value[k] == '=' && k > j &&
                        value.substring(j, k).all { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' }
                    if (looksLikePair) {
                        result += current.toString().trim()
                        current.clear()
                        i++
                        continue
                    }
                }
                current.append(c)
                i++
            }
            if (current.isNotBlank()) result += current.toString().trim()
            return result
        }

        private val MONTHS = mapOf(
            "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6,
            "jul" to 7, "aug" to 8, "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12,
        )

        /** 解析 Cookie 的 Expires；支持 RFC 1123 与常见的 09-Jun-2021 变体。 */
        fun parseCookieDate(value: String): Long? {
            val cleaned = value.trim().replace(',', ' ').replace('-', ' ')
            val tokens = cleaned.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (tokens.size < 4) return null
            var day: Int? = null
            var month: Int? = null
            var year: Int? = null
            var time: String? = null
            for (token in tokens) {
                when {
                    token.contains(':') && time == null -> time = token
                    token.all { it.isDigit() } -> {
                        val n = token.toIntOrNull() ?: continue
                        if (token.length >= 3 && year == null) year = n
                        else if (day == null && n in 1..31) day = n
                        else if (year == null) year = n
                    }
                    MONTHS[token.lowercase().take(3)] != null && month == null ->
                        month = MONTHS[token.lowercase().take(3)]
                }
            }
            val hms = time?.split(':') ?: return null
            if (hms.size != 3) return null
            val hour = hms[0].toIntOrNull() ?: return null
            val minute = hms[1].toIntOrNull() ?: return null
            val second = hms[2].toIntOrNull() ?: return null
            if (day == null || month == null || year == null) return null
            if (year < 100) year += if (year >= 70) 1900 else 2000
            return runCatching {
                LocalDateTime(year, month!!, day!!, hour, minute, second)
                    .toInstant(TimeZone.UTC).toEpochMilliseconds()
            }.getOrNull()
        }
    }
}
