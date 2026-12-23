package com.dshaness.coursetable.parse

import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.data.JwField
import com.dshaness.coursetable.data.JwGroup
import com.dshaness.coursetable.data.JwProfile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class JwParseResult(
    val courses: List<Course>,
    /** 教务系统里的学期名，如「2026-2027 第1学期」 */
    val semesterName: String? = null,
    /**
     * 课表接口顺带返回的学生基本信息（正方 xsxx：姓名/学号/班级/专业）。
     * 个人信息页坏掉或解析不出来时，用它兜底，别让「我的」页显示「未获取」。
     */
    val student: JwProfile? = null,
    val schoolStartDate: String? = null,
)

/**
 * 解析正方教务系统（`jwglxt`）的课表接口返回。
 *
 * 接口是 `POST /jwglxt/kbcx/xskbcx_cxXsgrkb.html`，body 传 `xnm`（学年）、`xqm`（学期）、
 * `kzlx=ck`，返回 JSON，课程全在 `kbList` 里。
 *
 * 走接口比解析 PDF 靠谱得多：字段是结构化的，不用猜版面。
 */
object JwTimetableParser {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(raw: String): JwParseResult {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
            ?: return JwParseResult(emptyList())
        return parse(root)
    }

    internal fun parse(root: JsonObject): JwParseResult {
        val list = root["kbList"] as? JsonArray ?: return JwParseResult(emptyList())
        val courses = list.mapNotNull { (it as? JsonObject)?.let(::parseEntry) }
        return JwParseResult(
            courses = courses.distinctBy { it.weekday to it.startPeriod to it.name to it.weeks.toSet() },
            semesterName = semesterNameOf(root),
            student = studentOf(root),
        )
    }

    /**
     * 从 xsxx 取基本名片字段。
     *
     * 字段名来自正方课表接口实际返回（样本 core/src/jvmTest/resources/jw_kblist.json）：
     * XM 姓名、XH/XH_ID 学号、BJMC 班级、ZYMC 专业。没有的字段就留空，
     * **不猜**学院等页面才有的字段。
     */
    private fun studentOf(root: JsonObject): JwProfile? {
        val xsxx = root["xsxx"] as? JsonObject ?: return null
        val name = xsxx.str("XM").trim()
        val studentId = xsxx.str("XH").trim().ifBlank { xsxx.str("XH_ID").trim() }
        if (name.isBlank() && studentId.isBlank()) return null
        val className = xsxx.str("BJMC").trim()
        val major = xsxx.str("ZYMC").trim()
        val fields = buildList {
            if (name.isNotBlank()) add(JwField("姓名", name))
            if (studentId.isNotBlank()) add(JwField("学号", studentId))
            if (major.isNotBlank()) add(JwField("专业名称", major))
            if (className.isNotBlank()) add(JwField("班级名称", className))
        }
        return JwProfile(
            name = name,
            studentId = studentId,
            major = major,
            className = className,
            groups = if (fields.isEmpty()) emptyList() else listOf(JwGroup("基本信息", fields)),
        )
    }

    private fun parseEntry(o: JsonObject): Course? {
        val name = o.str("kcmc").trim()
        if (name.isEmpty()) return null

        val weekday = o.str("xqj").toIntOrNull()?.takeIf { it in 1..7 } ?: return null
        val periods = parsePeriods(o.str("jcs").ifBlank { o.str("jcor") }.ifBlank { o.str("jc") })
            ?: return null

        val weeksText = o.str("zcd")
        val campus = o.str("xqmc")
        val room = o.str("cdmc")
        val category = CATEGORY[o.str("xslxbj").trim()] ?: ""

        val extras = buildList {
            o.str("jxbmc").takeIf { it.isNotBlank() }?.let { add("教学班:$it") }
            o.str("khfsmc").takeIf { it.isNotBlank() && it != "未安排" }?.let { add("考核方式:$it") }
            o.str("xf").takeIf { it.isNotBlank() && it != "0" }?.let { add("学分:$it") }
        }

        return Course(
            name = name,
            teacher = o.str("xm").trim(),
            location = listOf(campus, room).filter { it.isNotBlank() }.joinToString(" "),
            weekday = weekday,
            startPeriod = periods.first,
            endPeriod = periods.second,
            weeks = CourseParser.parseWeeks(weeksText),
            weeksText = weeksText,
            note = (listOf(category) + extras).filter { it.isNotBlank() }.joinToString(" · "),
        )
    }

    /** "3-5" / "3-5节" / "5" 都认 */
    private fun parsePeriods(raw: String): Pair<Int, Int>? {
        val numbers = Regex("""\d{1,2}""").findAll(raw).map { it.value.toInt() }.toList()
        return when (numbers.size) {
            0 -> null
            1 -> numbers[0] to numbers[0]
            else -> numbers[0] to numbers[1]
        }
    }

    private fun semesterNameOf(root: JsonObject): String? {
        val xsxx = root["xsxx"] as? JsonObject ?: return null
        val year = xsxx.str("XNMC")
        val term = xsxx.str("XQMMC")
        return when {
            year.isBlank() -> null
            term.isBlank() -> year
            else -> "$year 第${term}学期"
        }
    }

    private fun JsonObject.str(key: String): String {
        val element: JsonElement = this[key] ?: return ""
        return runCatching { element.jsonPrimitive.content }.getOrElse { "" }
    }

    private val CATEGORY = mapOf(
        "★" to "讲课",
        "☆" to "讲课",
        "○" to "实验",
        "●" to "实践",
        "◇" to "上机",
        "◆" to "讨论",
    )
}
