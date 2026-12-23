package com.dshaness.coursetable.net

/**
 * 极简 URL 处理：:core 是纯 Kotlin（CorePurityTest 不允许 java.net.URI），
 * 但协议客户端需要解析主机/路径、跟随重定向、拼表单。
 *
 * 只覆盖教务系统实际会出现的 http(s) URL；不实现 IDN、IPv6 zone 等边缘语法。
 */
data class JwUrlParts(
    val scheme: String,
    val host: String,
    val port: Int,
    val path: String,
    val query: String,
) {
    /** 不含路径的源：scheme://host[:port] */
    val origin: String
        get() = buildString {
            append(scheme).append("://").append(host)
            if (port != defaultPort(scheme)) append(':').append(port)
        }

    val hostHeader: String
        get() = if (port != defaultPort(scheme)) host + ":" + port else host

    fun sameOrigin(other: JwUrlParts): Boolean =
        scheme == other.scheme && host.equals(other.host, ignoreCase = true) && port == other.port
}

fun defaultPort(scheme: String): Int = when (scheme.lowercase()) {
    "https" -> 443
    else -> 80
}

private val URL_RE = Regex("""^(https?)://([^/?#]+)([^?#]*)(?:\?([^#]*))?(?:#.*)?$""", RegexOption.IGNORE_CASE)

/** 解析完整 URL；不合法（缺 scheme/host、带 userinfo）时返回 null。 */
fun parseUrl(value: String): JwUrlParts? {
    val text = value.trim()
    val match = URL_RE.matchEntire(text) ?: return null
    val scheme = match.groupValues[1].lowercase()
    val authority = match.groupValues[2]
    if (authority.isEmpty() || authority.contains('@')) return null
    val host: String
    val port: Int
    if (authority.startsWith("[")) {
        // 不做 IPv6 细节；保留方括号内的地址
        val end = authority.indexOf(']')
        if (end <= 1) return null
        host = authority.substring(0, end + 1)
        val rest = authority.substring(end + 1)
        port = if (rest.startsWith(":")) rest.drop(1).toIntOrNull() ?: return null else defaultPort(scheme)
        if (port !in 1..65535) return null
    } else {
        val colon = authority.lastIndexOf(':')
        if (colon >= 0) {
            host = authority.substring(0, colon)
            port = authority.substring(colon + 1).toIntOrNull() ?: return null
            if (port !in 1..65535) return null
        } else {
            host = authority
            port = defaultPort(scheme)
        }
    }
    if (host.isEmpty()) return null
    val path = match.groupValues[3].ifEmpty { "/" }
    return JwUrlParts(scheme, host.lowercase(), port, ensureAbsolutePath(path), match.groupValues[4])
}

private fun ensureAbsolutePath(path: String): String = if (path.startsWith("/")) path else "/" + path

/** 两个完整 URL 是否同源（跨站跳转检查用）。 */
fun sameOrigin(a: String, b: String): Boolean {
    val left = parseUrl(a) ?: return false
    val right = parseUrl(b) ?: return false
    return left.sameOrigin(right)
}

/**
 * 按 RFC 3986 把 Location 解析成绝对地址。
 *
 * 支持绝对地址、//host/path、/path、?query、相对路径和 ../；不处理 fragment 语义
 * （学校页面不会用 fragment 做跳转）。
 */
fun resolveLocation(base: String, location: String): String {
    val target = location.trim()
    val baseParts = parseUrl(base) ?: base
    if (target.startsWith("http://", ignoreCase = true) || target.startsWith("https://", ignoreCase = true)) {
        return target
    }
    if (target.startsWith("//")) {
        val scheme = parseUrl(base)?.scheme ?: "http"
        return scheme + ":" + target
    }
    val parts = parseUrl(base) ?: return target
    if (target.startsWith("/")) return parts.origin + removeDotSegments(target)
    if (target.startsWith("#")) return base.substringBefore('#') + target
    if (target.startsWith("?")) return parts.origin + parts.path + target
    if (target.isEmpty()) return base
    val directory = parts.path.substringBeforeLast('/', missingDelimiterValue = "/")
    return parts.origin + removeDotSegments(directory + "/" + target)
}

private fun removeDotSegments(pathWithQuery: String): String {
    val hash = pathWithQuery.indexOf('#')
    val beforeHash = if (hash >= 0) pathWithQuery.substring(0, hash) else pathWithQuery
    val fragment = if (hash >= 0) pathWithQuery.substring(hash) else ""
    val queryIndex = beforeHash.indexOf('?')
    val rawPath = if (queryIndex >= 0) beforeHash.substring(0, queryIndex) else beforeHash
    val query = if (queryIndex >= 0) beforeHash.substring(queryIndex) else ""
    val trailingSlash = rawPath.endsWith("/")
    val out = mutableListOf<String>()
    for (segment in rawPath.split('/')) {
        when (segment) {
            "", "." -> Unit
            ".." -> if (out.isNotEmpty()) out.removeAt(out.lastIndex)
            else -> out += segment
        }
    }
    val normalized = "/" + out.joinToString("/") + if (trailingSlash && out.isNotEmpty()) "/" else ""
    return (if (normalized.isEmpty()) "/" else normalized) + query + fragment
}

/** application/x-www-form-urlencoded 编码（与 java.net.URLEncoder 的常用行为一致）。 */
fun formEncode(value: String): String {
    val bytes = value.encodeToByteArray()
    return buildString(bytes.size) {
        for (byte in bytes) {
            val code = byte.toInt() and 0xff
            when {
                code == ' '.code -> append('+')
                code in 'a'.code..'z'.code || code in 'A'.code..'Z'.code ||
                    code in '0'.code..'9'.code || code == '-'.code || code == '_'.code ||
                    code == '.'.code || code == '*'.code -> append(code.toChar())
                else -> {
                    append('%')
                    append(HEX[code ushr 4])
                    append(HEX[code and 0x0f])
                }
            }
        }
    }
}

private const val HEX = "0123456789ABCDEF"

/** 供 CookieJar / 测试使用：请求路径的默认目录（RFC 6265 5.1.4）。 */
fun defaultCookiePath(requestPath: String): String {
    if (!requestPath.startsWith("/")) return "/"
    val last = requestPath.lastIndexOf('/')
    return if (last <= 0) "/" else requestPath.substring(0, last)
}
