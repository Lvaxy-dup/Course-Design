package com.dshaness.coursetable.jw

import com.dshaness.coursetable.net.JwHttpTrace
import com.dshaness.coursetable.net.parseUrl
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * 教务请求诊断文本的唯一生成处（安卓 + iOS 共用）。
 *
 * 背景（docs/TASK-grades-error.md）：真实教务站上「课表能导入、成绩 / 考试却回一张
 * 2204 字节的『错误提示』HTML」，前两次都是靠猜改的，白改。现在失败时界面必须能直接看到
 * **最终 URL、HTTP 状态、重定向链、本次完整参数、是否带 CSRF、响应体前 2000 字**，
 * 并且能导出一份可以直接发出来的 txt。
 *
 * 红线：导出的内容**不含密码、Cookie 值**；账号、密码、CSRF 令牌的值一律只留
 * 「是否携带 / 几位」，响应体里的 csrftoken 值也会被抹掉。
 */
object JwDiagnostics {

    /** 响应体正文最多保留多少字（任务要求 500～2000）。 */
    const val BODY_PREVIEW_LIMIT = 2000

    /** 一次会话最多记多少条请求（导出诊断包用）。 */
    const val RECORD_LIMIT = 20

    /** 表单里这些字段的值一律不写进诊断（只留字段名）。 */
    private val SECRET_FORM_KEYS = setOf(
        "yhm", "username", "account", "mm", "password", "passwd", "pwd",
        "token", "access_token", "jsessionid",
    )

    private val CSRF_TAG = Regex("""<(?:input|meta)[^>]*csrf[^>]*>""", RegexOption.IGNORE_CASE)
    private val VALUE_ATTR = Regex("""(value\s*=\s*["'])[^"']*(["'])""", RegexOption.IGNORE_CASE)
    private val CONTENT_ATTR = Regex("""(content\s*=\s*["'])[^"']*(["'])""", RegexOption.IGNORE_CASE)

    /** 脱敏占位符；二次脱敏时保持不变（诊断记录里存的就是脱敏后的参数）。 */
    private const val SECRET_MASK = "（已隐藏）"
    private const val CSRF_MASK_PREFIX = "（已带，"

    /** 表单参数脱敏：账号 / 密码 / 令牌只保留字段名，csrftoken 只保留「已带、N 位」。幂等。 */
    fun sanitizeParams(params: List<Pair<String, String>>): List<Pair<String, String>> =
        params.map { (name, value) ->
            when (name.lowercase()) {
                "csrftoken" -> name to if (value.startsWith(CSRF_MASK_PREFIX)) {
                    value
                } else {
                    CSRF_MASK_PREFIX + value.length + " 位，值已隐藏）"
                }
                in SECRET_FORM_KEYS -> name to if (value == SECRET_MASK) value else SECRET_MASK
                else -> name to value
            }
        }

    /**
     * 响应体脱敏：把 HTML 里 csrftoken 的值替换成「已隐藏」，
     * 并把登录账号等已知敏感值（长度 >= 3）一并抹掉。
     */
    fun sanitizeBody(body: String, secrets: List<String> = emptyList()): String {
        var text = body
        for (secret in secrets) {
            if (secret.length >= 3) text = text.replace(secret, "（已隐藏）")
        }
        text = CSRF_TAG.replace(text) { tag ->
            var value = tag.value
            value = VALUE_ATTR.replace(value) { m -> m.groupValues[1] + "（已隐藏）" + m.groupValues[2] }
            value = CONTENT_ATTR.replace(value) { m -> m.groupValues[1] + "（已隐藏）" + m.groupValues[2] }
            value
        }
        return text
    }

    /** 单条请求的可读诊断（界面上的「诊断信息」就是这一段）。 */
    fun describe(trace: JwHttpTrace): String = buildString {
        appendLine("时间：" + timeLabel(trace.atEpochMs).ifBlank { "未知" })
        appendLine("请求：" + trace.method + " " + trace.requestUrl)
        // 任务要求「最终 URL」必须可直接看到，即使没有跳转也单独列一行。
        appendLine("最终 URL：" + trace.url.ifBlank { trace.requestUrl })
        if (trace.status == 0) {
            appendLine("HTTP 状态：没有拿到响应（网络错误 / 连接超时 / 跨站跳转被拦）")
        } else {
            appendLine("HTTP 状态：" + trace.status)
        }

        if (trace.redirectCount > 0 || trace.redirectChain.size > 1) {
            appendLine("重定向：" + trace.redirectCount + " 次")
            trace.redirectChain.forEachIndexed { index, hop -> appendLine("  " + (index + 1) + ". " + hop) }
        } else {
            appendLine("重定向：0 次")
        }

        if (trace.referer.isNotBlank()) appendLine("Referer：" + trace.referer)

        val query = sanitizeParams(queryParams(trace.requestUrl))
        if (query.isNotEmpty()) {
            appendLine("查询参数（URL）：")
            query.forEach { (name, value) -> appendLine("  " + name + " = " + value.ifBlank { "（空）" }) }
        }

        if (trace.method.equals("POST", ignoreCase = true) || trace.params.isNotEmpty()) {
            val form = sanitizeParams(trace.params)
            if (form.isEmpty()) {
                appendLine("表单参数：无")
            } else {
                appendLine("表单参数（" + form.size + " 项）：")
                form.forEach { (name, value) -> appendLine("  " + name + " = " + value.ifBlank { "（空）" }) }
            }
        }

        appendLine("CSRF：" + csrfLabel(trace))

        if (trace.status != 0) {
            val contentType = trace.contentType.ifBlank { "（未给 Content-Type）" }
            appendLine("响应：" + contentType + "，" + trace.bodyBytes + " 字节，用时 " + trace.durationMs + " ms")
        }
        if (trace.bodyPreview.isNotBlank()) {
            val preview = trace.bodyPreview.take(BODY_PREVIEW_LIMIT)
            appendLine("响应体前 " + preview.length + " 字：")
            append(preview)
            if (!preview.endsWith("\n")) appendLine()
        }
        if (trace.note.isNotBlank()) appendLine("说明：" + trace.note)
        if (trace.error.isNotBlank()) appendLine("失败原因：" + trace.error)
    }

    /**
     * 导出诊断包（最近 [RECORD_LIMIT] 条，最新在前）。
     * [extraLines] 由平台传入（应用版本、系统版本、教务地址等），不含任何凭据。
     */
    fun bundle(
        records: List<JwHttpTrace>,
        extraLines: List<String> = emptyList(),
        nowEpochMs: Long = kotlinx.datetime.Clock.System.now().toEpochMilliseconds(),
    ): String = buildString {
        appendLine("徐小助 · 教务诊断包")
        appendLine("生成时间：" + timeLabel(nowEpochMs))
        extraLines.filter { it.isNotBlank() }.forEach { appendLine(it) }
        appendLine("请求记录：" + records.size + " 条（最多 " + RECORD_LIMIT + " 条，最新在前）")
        appendLine("失败请求：" + records.count { it.failed } + " 条")
        appendLine()
        if (records.isEmpty()) {
            appendLine("（还没有教务请求记录）")
        } else {
            records.asReversed().forEachIndexed { index, trace ->
                appendLine("=== 第 " + (index + 1) + " 条 ===")
                append(describe(trace))
                appendLine()
            }
        }
        appendLine("说明：")
        appendLine("- 本文件用于定位教务接口问题，可以直接发给开发者。")
        appendLine("- 不含密码和 Cookie 值；账号、密码、CSRF 令牌的值都已隐藏，只保留「是否携带」。")
        appendLine("- 响应正文可能包含教务页面内容（例如错误提示原文），发送前可以先自己看一眼。")
    }

    /** 导出的文件名，例如 jw_diagnostics_20261018_203011.txt（平台自己决定放哪个目录）。 */
    fun fileName(nowEpochMs: Long): String {
        val dt = Instant.fromEpochMilliseconds(nowEpochMs).toLocalDateTime(TimeZone.currentSystemDefault())
        fun two(value: Int): String = value.toString().padStart(2, '0')
        return "jw_diagnostics_" + dt.year + two(dt.monthNumber) + two(dt.dayOfMonth) +
            "_" + two(dt.hour) + two(dt.minute) + two(dt.second) + ".txt"
    }

    /** URL 里的查询参数（只用于展示；值会再走一遍 [sanitizeParams]）。 */
    private fun queryParams(url: String): List<Pair<String, String>> {
        val query = parseUrl(url)?.query ?: url.substringAfter('?', "").substringBefore('#')
        if (query.isBlank()) return emptyList()
        return query.split('&').filter { it.isNotBlank() }.map { part ->
            val name = part.substringBefore('=')
            val value = part.substringAfter('=', "")
            name to value
        }
    }

    private fun csrfLabel(trace: JwHttpTrace): String {
        val parts = mutableListOf<String>()
        val suffix = if (trace.csrfTokenLength > 0) "（" + trace.csrfTokenLength + " 位）" else ""
        parts += if (trace.csrfHeader) "请求头 X-CSRF-TOKEN 已带" + suffix else "请求头 X-CSRF-TOKEN 未带"
        parts += if (trace.csrfParam) "表单参数 csrftoken 已带" + suffix else "表单参数 csrftoken 未带"
        if (!trace.csrfHeader && !trace.csrfParam && trace.csrfTokenLength > 0) {
            parts += "会话里取到过令牌，但这次请求没有带上"
        }
        return parts.joinToString("；")
    }

    private fun timeLabel(epochMs: Long): String {
        if (epochMs <= 0L) return ""
        val dt = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.currentSystemDefault())
        fun two(value: Int): String = value.toString().padStart(2, '0')
        return dt.year.toString() + "-" + two(dt.monthNumber) + "-" + two(dt.dayOfMonth) +
            " " + two(dt.hour) + ":" + two(dt.minute) + ":" + two(dt.second)
    }
}
