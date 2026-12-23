package com.dshaness.coursetable.management

/** Immutable runs are shared by both native renderers, the clipboard and the share sheet. */
data class NoticeRun(val text: String, val url: String = "", val bold: Boolean = false)

object NoticeLinks {
    private val token = Regex("""\*\*|\[([^\[\]\n]{1,160})\]\(([^()\s]+)\)|(?:https?://|www\.)[^\s<>“”"‘’「」【】（）。，、；：！？*]+""", RegexOption.IGNORE_CASE)
    private val authority = Regex("""(?i)https?://([^/?#]+)(?:[/?#].*)?""")
    private val domain = Regex("""(?i)(?:[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}""")
    private val unsafe = Regex("""[\s\\<>"\u0000-\u001F\u007F\u200B-\u200F\u202A-\u202E\u2066-\u2069]|%(?![a-fA-F0-9]{2})""")
    private val repeated = Regex("""(?i)https?://""")

    fun safeUrl(value: String): String {
        val address = if (value.startsWith("www.", true)) "https://$value" else value
        if (address.length !in 8..2048 || unsafe.containsMatchIn(address)) return ""
        val hostPort = authority.matchEntire(address)?.groupValues?.get(1) ?: return ""
        val host = hostPort.substringBefore(':')
        if (host.length > 253 || !domain.matches(host)) return ""
        if (':' in hostPort) {
            val port = hostPort.substringAfter(':')
            if (!port.all { it in '0'..'9' } || (port.toIntOrNull() ?: 0) !in 1..65535) return ""
        }
        return address
    }

    // Some old announcements have the exact same App Store address pasted twice without a space.
    private fun repair(raw: String): String {
        val second = repeated.find(raw, 1)?.range?.first ?: return raw
        val first = raw.take(second)
        return if (raw == first + first) first else raw
    }

    fun runs(line: String): List<NoticeRun> = buildList {
        val input = line.removePrefix("## ").removePrefix("> ").let { if (it.startsWith("- ")) "• " + it.drop(2) else it }
        var cursor = 0
        var bold = false
        fun plain(s: String) { if (s.isNotEmpty()) add(NoticeRun(s, bold = bold)) }
        for (match in token.findAll(input)) {
            plain(input.substring(cursor, match.range.first))
            val raw = match.value
            when {
                raw == "**" -> if (bold || input.indexOf("**", match.range.last + 1) >= 0) bold = !bold else plain(raw)
                raw.startsWith('[') -> {
                    val url = safeUrl(match.groupValues[2])
                    if (url.isBlank()) plain(raw) else add(NoticeRun(match.groupValues[1], url, bold))
                }
                else -> {
                    var candidate = raw.trimEnd('.', ',', ';', ':', '!', '?', '\'', ']', '}')
                    var extra = candidate.count { it == ')' } - candidate.count { it == '(' }
                    while (extra-- > 0 && candidate.endsWith(')')) candidate = candidate.dropLast(1)
                    val value = repair(candidate)
                    val url = safeUrl(value)
                    if (url.isEmpty()) plain(raw) else {
                        add(NoticeRun(value, url, bold))
                        plain(raw.drop(candidate.length))
                    }
                }
            }
            cursor = match.range.last + 1
        }
        plain(input.drop(cursor))
    }

    fun plainBody(body: String, includeUrls: Boolean): String =
        body.lineSequence().filterNot { it.trim() == "![配图](image)" }.joinToString("\n") { line ->
            runs(line).joinToString("") { run ->
                if (includeUrls && run.url.isNotEmpty() && run.text != run.url) run.text + "（" + run.url + "）" else run.text
            }
        }.trim()

    fun shareText(item: AppAnnouncement): String = buildString {
        append(item.title)
        val text = plainBody(item.body, true)
        if (text.isNotEmpty()) append("\n\n").append(text)
        val target = item.externalUrl
        if (target.isNotEmpty() && item.body.lineSequence().none { line -> runs(line).any { it.url == target } }) append("\n\n").append(item.actionLabel).append(" ").append(target)
    }

    fun urls(item: AppAnnouncement): List<String> = buildList {
        item.body.lines().forEach { line -> runs(line).forEach { if (it.url.isNotEmpty()) add(it.url) } }
        if (item.externalUrl.isNotEmpty()) add(item.externalUrl)
    }.distinct()
}
