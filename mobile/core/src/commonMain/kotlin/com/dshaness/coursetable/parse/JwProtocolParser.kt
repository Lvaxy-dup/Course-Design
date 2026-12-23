package com.dshaness.coursetable.parse

import com.dshaness.coursetable.data.JwTable
import com.dshaness.coursetable.jw.JwProtocolException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 协议字段来自 jw.example.invalid 的 auth/grade/exam_service，不执行网页脚本。 */
object JwProtocolParser {
    fun field(html: String, name: String): String {
        val node = HtmlParser.parse(html).descendants().firstOrNull { it.id == name || it.attrs["name"] == name } ?: return ""
        if (node.tag != "select") return node.attrs["value"].orEmpty()
        val options = node.descendantsWithTag("option").toList()
        return (options.firstOrNull { "selected" in it.attrs } ?: options.firstOrNull { it.attrs["value"].orEmpty().isNotBlank() })
            ?.attrs?.get("value").orEmpty()
    }

    fun optionValues(html: String, name: String): List<String> {
        val node = HtmlParser.parse(html).descendants().firstOrNull { it.id == name || it.attrs["name"] == name } ?: return emptyList()
        return node.descendantsWithTag("option").mapNotNull { it.attrs["value"]?.takeIf(String::isNotBlank) }.distinct().toList()
    }

    /**
     * 从页面里取正方 v9 的 CSRF 令牌（登录页、成绩页、考试页、课表页都可能输出）。
     *
     * 正规位置是隐藏 input（id/name = csrftoken）；少数页面/改版只放
     * meta name="csrf-token"。取不到就返回空串，由调用方决定怎么处理：
     * 登录页缺令牌仍会在提交密码前中止，数据页缺令牌则沿用会话里已有的令牌。
     */
    fun csrfToken(html: String): String {
        val nodes = HtmlParser.parse(html).descendants()
        val input = nodes.firstOrNull { node ->
            node.tag == "input" && (
                node.attrs["id"].equals("csrftoken", ignoreCase = true) ||
                    node.attrs["name"].equals("csrftoken", ignoreCase = true)
                )
        }?.attrs?.get("value")?.takeIf { it.isNotBlank() }
        if (input != null) return input
        return nodes.firstOrNull { node ->
            node.tag == "meta" && node.attrs["name"].orEmpty().lowercase() in CSRF_META_NAMES
        }?.attrs?.get("content").orEmpty()
    }

    private val CSRF_META_NAMES = setOf("csrf-token", "csrf_token", "csrftoken")

    fun needsCaptcha(html: String): Boolean = HtmlParser.parse(html).descendants().any { node ->
        (node.id == "yzm" || node.attrs["name"] == "yzm") && node.attrs["type"] != "hidden" &&
            node.attrs["style"].orEmpty().replace(" ", "").contains("display:none", true).not() &&
            node.ancestor { it.attrs["style"].orEmpty().replace(" ", "").contains("display:none", true) } == null
    }

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * 解析教务的数据页。
     *
     * 教务在「会话失效 / 无权限 / 参数不对」时会回一张 **HTML 错误页**（标题就叫「错误提示」），
     * 以前直接把 kotlinx 的原始异常抛到界面上（用户看到的是
     * "Unexpected JSON token at offset 22 ... <!doctype html>" 一大段英文），既看不懂也没法自救。
     * 这里先判形态：不是 JSON 就按「需要重新登录」处理，让上层走重登/提示，而不是崩在解析器里。
     */
    fun page(raw: String): JsonObject {
        val body = raw.trimStart()
        if (!body.startsWith("{")) {
            val looksLikeLoginPage = body.startsWith("<") && (
                body.contains("login_slogin") || body.contains("错误提示") || body.contains("<html")
                )
            if (looksLikeLoginPage) throw JwProtocolException("教务系统返回的是登录/错误提示页，需要重新登录后再试")
            throw JwProtocolException("教务系统返回的不是数据页，请重新登录后再试")
        }
        return json.parseToJsonElement(body) as? JsonObject
            ?: throw JwProtocolException("教务接口返回的数据格式不认识，请重新登录后再试")
    }

    fun rows(page: JsonObject): List<JsonObject> = (page["items"] as? JsonArray)?.mapNotNull { it as? JsonObject }
        ?: error("教务接口缺少 items 数据，未覆盖已有缓存")

    fun grades(items: List<JsonObject>) = JwTable(
        title = "课程成绩", headers = listOf("课程名称", "成绩", "学分", "绩点", "课程性质", "学年", "学期"),
        rows = items.map { row -> listOf("kcmc", "cj", "xf", "jd", "kcxzmc", "xnmmc", "xqmmc").map { row.value(it) } },
    )

    fun exams(items: List<JsonObject>) = JwTable(
        title = "考试安排", headers = listOf("课程名称", "考试时间", "考场", "考试方式", "教师"),
        rows = items.map { row -> listOf("kcmc", "kssj", "cdmc", "ksfs", "jsxx").map { row.value(it) } },
    )

    private fun JsonObject.value(key: String) = runCatching { get(key)?.jsonPrimitive?.content }.getOrNull().orEmpty().takeUnless { it == "null" }.orEmpty()
}
