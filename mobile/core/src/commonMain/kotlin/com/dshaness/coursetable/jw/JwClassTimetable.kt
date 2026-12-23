package com.dshaness.coursetable.jw

import com.dshaness.coursetable.data.*
import com.dshaness.coursetable.parse.*
import kotlinx.serialization.json.*

data class JwClassOption(val id: String, val label: String)
data class JwClassOptions(
    val term: JwAcademicTerm,
    val years: List<JwClassOption>,
    val departments: List<JwClassOption>,
    val grades: List<JwClassOption>,
    val campuses: List<JwClassOption>,
)

/** 只使用学校实际返回的标识；不从班级名称猜 bh_id。 */
data class JwClassQuery(
    val year: Int, val semester: Int, val grade: String,
    val department: String, val major: String, val campus: String,
) {
    val term: JwAcademicTerm get() = JwAcademicTerm(year, semester)
    fun fields() = listOf(
        "xnm" to year.toString(), "xqm" to term.schoolTerm, "njdm_id" to grade,
        "jg_id" to department, "zyh_id" to major, "xqh_id" to campus,
    )

    /** 存进设置用的紧凑编码；分隔符用 0x01，学校的 id 都是数字/编码，不会撞。 */
    fun encoded(): String = listOf(year, semester, department, grade, major, campus).joinToString("\u0001")

    companion object {
        /** 还原 [encoded]；格式不符（老数据/字段少了）就返回 null，调用方回落默认筛选。 */
        fun decode(text: String): JwClassQuery? {
            val parts = text.split('\u0001')
            if (parts.size != 6) return null
            val year = parts[0].toIntOrNull() ?: return null
            val semester = parts[1].toIntOrNull()?.takeIf { it in 1..2 } ?: return null
            return JwClassQuery(year, semester, grade = parts[3], department = parts[2], major = parts[4], campus = parts[5])
        }
    }
}

data class JwClassSchedule(
    val classId: String, val className: String, val term: JwAcademicTerm,
    val courses: List<Course>, val startDate: String, val totalWeeks: Int,
    val timeUnconfirmed: List<WeekOnlyCourse> = emptyList(),
) {
    /** 姓名仅是本机备注，不能据此推断个人选课。作息沿用本机，校历来自接口。 */
    fun member(name: String, semester: Semester): OrgMember = shareMemberOf(
        name.trim().ifBlank { className }, className,
        semester.copy(name = term.label, startDate = startDate, totalWeeks = totalWeeks), courses,
    ).copy(
        timetableSource = "class",
        sourceTerm = term.label,
        timeUnconfirmed = timeUnconfirmed,
    )
}

/** 数据格式由用户提供的 bjkb 抓包确认；不保存原始响应中的联系电话等无关信息。 */
object JwClassTimetableParser {
    fun options(html: String): JwClassOptions {
        fun choices(name: String): List<JwClassOption> {
            val node = HtmlParser.parse(html).descendants().firstOrNull { it.id == name || it.attrs["name"] == name }
            return node?.descendantsWithTag("option")?.mapNotNull {
                val id = it.attrs["value"].orEmpty().trim()
                if (id.isBlank()) null else JwClassOption(id, it.text.ifBlank { id })
            }?.distinctBy { it.id }?.toList().orEmpty()
        }
        val term = JwAcademicTerm.fromSchool(JwProtocolParser.field(html, "xnm"), JwProtocolParser.field(html, "xqm"))
            ?: throw JwProtocolException("班级查询页缺少学年学期，请重新登录或检查教务查询权限")
        val departments = choices("jg_id")
        val grades = choices("njdm_id")
        if (departments.isEmpty() || grades.isEmpty())
            throw JwProtocolException("班级查询页未返回院系或年级选项，请检查查询权限，或将该页抓包提供给开发者")
        val years = choices("xnm").filter { it.id.toIntOrNull() in 1900..2200 }
            .ifEmpty { listOf(JwClassOption(term.year.toString(), term.yearLabel)) }
        return JwClassOptions(term, years, departments, grades, choices("xqh_id"))
    }

    fun choices(raw: String, idKey: String, labelKey: String): List<JwClassOption> {
        val array = runCatching { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull()
            ?: throw JwProtocolException("学校未返回可用的专业/班级列表，请检查登录状态和查询权限")
        return array.mapNotNull { it as? JsonObject }.mapNotNull {
            val id = it.value(idKey)
            val label = it.value(labelKey)
            if (id.isBlank() || label.isBlank()) null else JwClassOption(id, label)
        }.distinctBy { it.id }
    }

    fun schedule(raw: String, classId: String, className: String, term: JwAcademicTerm): JwClassSchedule {
        val root = JwProtocolParser.page(raw)
        val list = root["kbList"] as? JsonArray ?: throw JwProtocolException("班级课表没有 kbList，未保存任何数据")
        // 班级接口提供显式周次 zcds；缺失或坏周次绝不能退化为“每周”。
        val normalized = list.map { element ->
            val row = element as? JsonObject ?: throw JwProtocolException("班级课程数据格式异常，未保存")
            row to strictWeeks(row)
        }
        // 单条解析可用于发现坏节次/星期；不能静默丢课或合并同名异教室课程。
        val courses = normalized.map { (row, weeks) ->
            val course = JwTimetableParser.parse(JsonObject(mapOf("kbList" to JsonArray(listOf(row)))).toString()).courses.singleOrNull()
                ?: throw JwProtocolException("存在无法识别的课程或节次，未保存不完整的班级课表")
            // 显式周次直接落结构化集合，不能先压缩再交给个人课表的文本解析器。
            course.copy(weeks = weeks, weeksText = Course.formatWeeks(weeks))
        }.distinctBy { listOf(it.name, it.weekday, it.startPeriod, it.endPeriod, it.weeks, it.teacher, it.location) }
        if (courses.any { it.startPeriod !in 1..MAX_GRID_PERIOD || it.endPeriod !in it.startPeriod..MAX_GRID_PERIOD })
            throw JwProtocolException("班级课程节次超出支持范围，未保存")

        /*
         * 学校把集中实践/军训等放在 sjkList、jxhjkcList：只有课程名和周次，没有星期/节次。
         * 以前遇到非空就直接拒绝整张课表；现在保留为「时间待确认」，不编成每周固定课，
         * 也不参与网格和空闲判定；即使数组里带了时段，也保留为待确认，不猜成每周固定课。
         */
        val timeUnconfirmed = mutableListOf<WeekOnlyCourse>()
        for (key in listOf("sjkList", "jxhjkcList")) {
            val extras = root[key] as? JsonArray ?: continue
            for (element in extras) {
                val row = element as? JsonObject ?: continue
                val structuredName = row.value("kcmc").ifBlank { row.value("kcbmc") }.trim()
                // 25/26 级真实接口只返回格式化文本，没有 kcmc / zcd。
                // 无分隔符的课程名与教师不能可靠拆开，保留整段标题，不猜教师姓名。
                val formatted = HtmlParser.parse(row.value("sjkcgs").ifBlank { row.value("qtkcgs") }).text.trim()
                val pattern = Regex("^(.+?)[（(]共\\d+周[）)]\\s*/\\s*(.+)$").matchEntire(formatted)
                val title = pattern?.groupValues?.get(1)?.trim() ?: formatted
                val separator = title.indexOfFirst { it == '●' || it == '★' }
                val name = structuredName.ifBlank { if (separator > 0) title.substring(0, separator).trim() else title }
                if (name.isBlank()) throw JwProtocolException("学校返回无法识别的实践安排，未保存不完整课表")
                val formattedWeeks = pattern?.groupValues?.get(2).orEmpty()
                val weekRow = if (formattedWeeks.isNotBlank() && listOf("zcds", "zcd", "qsjsz", "zcmc").all { row.value(it).isBlank() })
                    JsonObject(row + ("zcd" to JsonPrimitive(formattedWeeks))) else row
                val weeks = looseWeeks(weekRow)
                timeUnconfirmed += WeekOnlyCourse(
                    name = name,
                    teacher = row.value("xm").ifBlank { row.value("jsxm") }
                        .ifBlank { if (separator > 0) title.substring(separator + 1).trim() else "" },
                    location = row.value("cdmc"),
                    weeks = weeks,
                    weeksText = if (weeks.isNotEmpty()) Course.formatWeeks(weeks) else weekRow.value("zcd").ifBlank { weekRow.value("qsjsz") },
                    note = row.value("kcxzmc").ifBlank { row.value("kclbmc") },
                )
            }
        }
        val distinctUnconfirmed = timeUnconfirmed
            .filterNot { u -> courses.any { c -> c.name == u.name && c.weeks == u.weeks && c.teacher == u.teacher } }
            .distinctBy { listOf(it.name, it.teacher, it.location, it.weeks) }

        val (start, total) = JwSchoolCalendar.read(root)
        if (courses.any { c -> c.weeks.any { it > total } }) throw JwProtocolException("课程周次超出校历，未保存")
        if (distinctUnconfirmed.any { c -> c.weeks.any { it > total } }) throw JwProtocolException("实践安排周次超出校历，未保存")
        return JwClassSchedule(classId, className, term, courses, start, total, distinctUnconfirmed)
    }

    /** 普通课必须严格：缺周次/坏周次拒绝，绝不退化成每周。 */
    private fun strictWeeks(row: JsonObject): List<Int> {
        val explicit = row.value("zcds")
        val weeks = if (explicit.isNotBlank()) explicit.split(',').map {
            it.trim().toIntOrNull()?.takeIf { w -> w in 1..60 }
                ?: throw JwProtocolException("课程周次格式异常，未保存；请提供课表诊断")
        }.distinct().sorted() else {
            val text = row.value("zcd").replace("，", ",").replace(Regex("\\s+"), "")
            if (!Regex("第?\\d{1,2}(?:-\\d{1,2})?周(?:[（(][单双][）)])?(?:,第?\\d{1,2}(?:-\\d{1,2})?周(?:[（(][单双][）)])?)*").matches(text))
                throw JwProtocolException("课程缺少明确周次，未保存")
            CourseParser.parseWeeks(text)
        }
        if (weeks.isEmpty()) throw JwProtocolException("课程缺少有效周次，未将它当成每周课程导入")
        return weeks
    }

    /** 实践/军训等允许缺周次；能解析多少保留多少，解析不了就显示周次待确认。 */
    private fun looseWeeks(row: JsonObject): List<Int> {
        val explicit = row.value("zcds")
        if (explicit.isNotBlank()) {
            return explicit.split(',').mapNotNull {
                it.trim().toIntOrNull()?.takeIf { w -> w in 1..60 }
            }.distinct().sorted()
        }
        val raw = row.value("zcd").ifBlank { row.value("qsjsz") }.ifBlank { row.value("zcmc") }
            .replace("，", ",").replace(Regex("\\s+"), "")
        if (raw.isBlank()) return emptyList()
        val text = if (raw.contains("周")) raw else raw + "周"
        return runCatching { CourseParser.parseWeeks(text) }.getOrElse { emptyList() }
    }

    internal fun JsonObject.value(key: String): String = (get(key) as? JsonPrimitive)?.contentOrNull.orEmpty()
}
