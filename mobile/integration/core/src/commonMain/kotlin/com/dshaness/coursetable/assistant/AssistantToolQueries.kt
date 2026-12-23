package com.dshaness.coursetable.assistant

import com.dshaness.coursetable.charging.ChargingSnapshot
import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.data.JwAcademicTerm
import com.dshaness.coursetable.data.JwCache
import com.dshaness.coursetable.data.JwExamCountdown
import com.dshaness.coursetable.data.JwTable
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.data.coursesOnIso
import com.dshaness.coursetable.data.forWeek
import com.dshaness.coursetable.data.isOngoing
import com.dshaness.coursetable.data.minutesUntil
import com.dshaness.coursetable.data.plusDays
import com.dshaness.coursetable.data.timeRangeOf
import com.dshaness.coursetable.data.toHHmm
import com.dshaness.coursetable.data.toLocalDateOrNull
import com.dshaness.coursetable.data.toLocalTimeOrNull
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

val assistantTimeZone: TimeZone = TimeZone.of("Asia/Shanghai")

fun TimetableData.hasAssistantTimetable(): Boolean = courses.isNotEmpty() || timeUnconfirmed.isNotEmpty()

fun ChatEvent.toolError(code: String, message: String) = ClientToolResultItem(callId, error = code, message = message)

fun ChatEvent.toolResult(title: String, result: JsonObject) = ClientToolResultItem(callId, result, title = title.take(80))

fun JsonObject.toolString(key: String): String? = primitive(key)?.let {
    require(it.isString)
    it.content.trim()
}

fun JsonObject.toolInt(key: String): Int? = primitive(key)?.let {
    require(!it.isString)
    requireNotNull(it.intOrNull)
}

fun JsonObject.toolBoolean(key: String): Boolean? = primitive(key)?.let {
    require(!it.isString)
    requireNotNull(it.booleanOrNull)
}

private fun JsonObject.primitive(key: String): JsonPrimitive? {
    val value = get(key)?.takeUnless { it == JsonNull } ?: return null
    return value as? JsonPrimitive ?: throw IllegalArgumentException("工具参数不是简单值")
}

/** Keep enough space under the batch request limit even when all eight calls return lists. */
fun assistantRows(rows: Sequence<JsonObject>, limit: Int, maxBytes: Int = 5_500): JsonArray {
    val kept = mutableListOf<JsonObject>()
    var bytes = 2
    for (row in rows.take(limit)) {
        bytes += row.toString().encodeToByteArray().size + 1
        if (bytes > maxBytes) break
        kept += row
    }
    return JsonArray(kept)
}

private fun courseFields(data: TimetableData, course: Course) = buildJsonObject {
    put("course_name", course.name.take(100))
    put("teacher", course.teacher.take(80))
    put("location", course.location.take(100))
    put("weekday", course.weekday)
    put("period", course.periodText)
    data.timeRangeOf(course)?.let { (start, end) ->
        if (start.isNotBlank()) put("start_time", start)
        if (end.isNotBlank()) put("end_time", end)
    }
}

fun queryAssistantCourses(request: ChatEvent, data: TimetableData, nowMs: Long): ClientToolResultItem {
    if (!data.hasAssistantTimetable()) return request.toolError("timetable_empty", "本机还没有课表，请先导入课表。")
    val today = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(assistantTimeZone).date
    val currentWeek = data.semester.weekOf(today)
    val query = request.arguments.toolString("course_query").orEmpty()
    val week = request.arguments.toolInt("week")?.also { require(it in 1..30) }
    val weekday = request.arguments.toolInt("weekday")?.also { require(it in 1..7) }
    val inputDate = request.arguments.toolString("date")?.let { requireNotNull(it.toLocalDateOrNull()) }
    val date = inputDate ?: today.takeIf { week == null && weekday == null && query.isBlank() }
    val selectedWeek = if (date != null) data.semester.weekOf(date) else week ?: currentWeek.takeIf { weekday != null }
    val searchTerm = date == null && week == null && weekday == null
    fun matches(course: Course) = course.name.contains(query, ignoreCase = true)
    val courses = when {
        date != null -> data.coursesOnIso(date.toString()).filter(::matches).map { courseFields(data, it) }
        selectedWeek != null -> data.courses.forWeek(selectedWeek, data.adjustments)
            .filter { (weekday == null || it.weekday == weekday) && matches(it) }
            .sortedWith(compareBy(Course::weekday, Course::startPeriod)).map { courseFields(data, it) }
        searchTerm -> (1..data.semester.totalWeeks.coerceIn(0, 30)).flatMap { termWeek ->
            data.courses.forWeek(termWeek, data.adjustments).filter(::matches).map { course -> termWeek to course }
        }.groupBy({ it.second.copy(weeks = emptyList(), weeksText = "") }, { it.first }).map { (course, weeks) ->
            JsonObject(courseFields(data, course) + ("weeks" to JsonArray(weeks.distinct().map(::JsonPrimitive))))
        }
        else -> emptyList()
    }
    val unconfirmed = data.timeUnconfirmed.asSequence()
        .filter { it.name.contains(query, ignoreCase = true) && (searchTerm || selectedWeek != null && selectedWeek in it.weeks) }
        .map { course -> buildJsonObject {
            put("course_name", course.name.take(100))
            put("teacher", course.teacher.take(80))
            put("location", course.location.take(100))
            put("weeks_label", course.weeksLabel.take(100))
        } }
    val items = assistantRows(courses.asSequence(), 30, 4_400)
    val title = when {
        date == today -> "今日课表（${courses.size} 节）"
        date != null -> "$date 课表"
        selectedWeek != null -> "第 $selectedWeek 周课表"
        searchTerm -> "课程课表查询"
        else -> "课表查询"
    }
    return request.toolResult(title, buildJsonObject {
        put("current_week", currentWeek?.let(::JsonPrimitive) ?: JsonNull)
        put("semester_start", data.semester.startDate)
        put("total_weeks", data.semester.totalWeeks)
        date?.let { put("date", it.toString()) }
        selectedWeek?.let { put("week", it) }
        put("courses", items)
        put("total_count", courses.size)
        put("time_unconfirmed", assistantRows(unconfirmed, 10, 1_000))
    })
}

fun queryAssistantNextCourse(request: ChatEvent, data: TimetableData, nowMs: Long): ClientToolResultItem {
    if (!data.hasAssistantTimetable()) return request.toolError("timetable_empty", "本机还没有课表，请先导入课表。")
    val now = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(assistantTimeZone)
    val time = request.arguments.toolString("as_of_time")?.let {
        val parsed = requireNotNull(it.toLocalTimeOrNull())
        require(parsed.toHHmm() == it)
        parsed
    } ?: now.time
    val courses = data.coursesOnIso(now.date.toString())
    val current = courses.firstOrNull { data.isOngoing(it, time) }
    fun start(course: Course): LocalTime? = data.timeRangeOf(course)?.first?.toLocalTimeOrNull()
    val next = courses.mapNotNull { course -> start(course)?.takeIf { it > time }?.let { course to it } }
        .minByOrNull { it.second }
    return request.toolResult("当前与下节课", buildJsonObject {
        put("date", now.date.toString())
        put("as_of_time", time.toHHmm())
        put("in_class", current != null)
        put("time_unknown_count", courses.count { start(it) == null })
        if (current != null) {
            put("current_course", courseFields(data, current))
            data.timeRangeOf(current)?.second?.toLocalTimeOrNull()?.let {
                put("minutes_until_class_ends", time.minutesUntil(it).coerceAtLeast(0))
            }
        }
        if (next != null) {
            put("next_course", courseFields(data, next.first))
            put("minutes_until_next_course", time.minutesUntil(next.second).coerceAtLeast(0))
        } else {
            // 今天没课了就往后找：周五晚上或周末问「下节课」，应该答下周一那节，而不是什么都没有。
            (1..7).firstNotNullOfOrNull { offset ->
                val day = now.date.plusDays(offset).toString()
                data.coursesOnIso(day).firstOrNull()?.let { Triple(offset, day, it) }
            }?.let { (offset, day, course) ->
                put(if (offset == 1) "tomorrow_first_course" else "next_school_day_first_course",
                    JsonObject(courseFields(data, course) + ("date" to JsonPrimitive(day))))
            }
        }
    })
}

fun assistantAcademicTerm(arguments: JsonObject, cache: JwCache, nowMs: Long): JwAcademicTerm {
    val defaultTerm = cache.currentAcademicTerm ?: JwAcademicTerm.at(nowMs)
    return JwAcademicTerm(arguments.toolInt("year") ?: defaultTerm.year, arguments.toolInt("semester") ?: defaultTerm.semester)
}

fun JwCache.assistantTables(term: JwAcademicTerm, exams: Boolean, nowMs: Long): List<JwTable>? {
    academicResults.firstOrNull { it.term == term }?.let { cached ->
        val tables = if (exams) cached.exams else cached.grades
        return tables.takeIf { it.isNotEmpty() || if (exams) cached.examsLoaded else cached.gradesLoaded }
    }
    val defaultTerm = currentAcademicTerm ?: JwAcademicTerm.at(nowMs)
    return if (academicResults.isEmpty() && term == defaultTerm && (selectedAcademicTerm ?: defaultTerm) == term) {
        (if (exams) this.exams else grades).takeIf { it.isNotEmpty() }
    } else null
}

/** [assistantTables] 读到的缓存是什么时候从教务取的；0 表示不知道。 */
fun JwCache.assistantTablesUpdatedAt(term: JwAcademicTerm): Long =
    academicResults.firstOrNull { it.term == term }?.updatedAtEpochMs ?: updatedAtEpochMs

/** 缓存超过这个时长、或者是空表时，教务已连接就先重新读一次（读不到再退回缓存）。 */
const val AssistantAcademicFreshMs = 6 * 60 * 60 * 1000L

private val privateColumnParts = listOf("账号", "帐号", "账户", "帐户", "密码", "口令", "学号", "身份证", "手机号", "联系方式", "学生姓名", "考生姓名")

private fun tableRows(tables: List<JwTable>, query: String): Sequence<Map<String, String>> = tables.asSequence().flatMap { table ->
    val columns = table.headers.mapIndexedNotNull { index, header ->
        val key = header.trim()
        if (key.isEmpty() || isPrivateAssistantKey(key) || privateColumnParts.any { it in key }) null else index to key.take(40)
    }.take(24)
    table.rows.asSequence().mapNotNull { row ->
        val values = columns.mapNotNull { (index, key) ->
            row.getOrNull(index)?.trim()?.takeIf(String::isNotEmpty)?.let { key to it.take(120) }
        }.toMap()
        val course = values.courseName()
        values.takeIf { it.isNotEmpty() && (query.isBlank() || course.contains(query, ignoreCase = true)) }
    }
}

private fun Map<String, String>.courseName(): String =
    (get("课程名称") ?: get("课程名") ?: get("课程") ?: get("course_name")).orEmpty()

fun assistantAcademicResult(
    request: ChatEvent, term: JwAcademicTerm, tables: List<JwTable>, exams: Boolean, nowMs: Long,
    updatedAtMs: Long = nowMs,
): ClientToolResultItem {
    val rows = tableRows(tables, request.arguments.toolString("course_query").orEmpty())
    val items = if (!exams) rows.map { fields -> buildJsonObject {
        put("course_name", fields.courseName())
        put("details", JsonObject(fields.mapValues { JsonPrimitive(it.value) }))
    } }.toList() else {
        val includeFinished = request.arguments.toolBoolean("include_finished") == true
        rows.map { fields ->
            val rawTime = (fields["考试时间"] ?: fields["考试日期"] ?: fields["exam_time"]).orEmpty()
            Triple(fields, rawTime, JwExamCountdown.status(rawTime, nowMs))
        }.filter { includeFinished || !it.third.ended }
            .sortedWith(compareBy({ it.third.ended }, { it.third.startsAt ?: Long.MAX_VALUE }))
            .map { (fields, time, status) -> buildJsonObject {
                put("course_name", fields.courseName())
                put("exam_time", time)
                (fields["考场"] ?: fields["考试地点"])?.let { put("location", it) }
                (fields["座位号"] ?: fields["座位"])?.let { put("seat", it) }
                put("countdown_label", status.label)
                put("urgent", status.urgent)
                put("ended", status.ended)
                put("details", JsonObject(fields.mapValues { JsonPrimitive(it.value) }))
            } }.toList()
    }
    val label = if (exams) "考试安排" else "课程成绩"
    val returned = assistantRows(items.asSequence(), if (exams) 25 else 40)
    return request.toolResult("${term.label} $label（${items.size} 条）", buildJsonObject {
        put("year", term.year)
        put("semester", term.semester)
        put("term", term.label)
        // 让模型知道数据有多旧：用的是本机缓存时，回答里应说明「截至某时」。
        if (updatedAtMs > 0) put("updated_at_ms", updatedAtMs)
        put("from_cache", updatedAtMs < nowMs)
        put("total_count", items.size)
        put(if (exams) "exams" else "grades", returned)
    })
}

fun assistantChargingResult(request: ChatEvent, snapshot: ChargingSnapshot): ClientToolResultItem {
    val query = request.arguments.toolString("location_query").orEmpty()
    val onlyAvailable = request.arguments.toolBoolean("only_available") == true
    val matched = snapshot.locations.filter { it.location.name.contains(query, true) || it.location.area.contains(query, true) }
    val known = matched.filter { it.totalCount > 0 }
    val shown = known.filter { !onlyAvailable || it.idleCount > 0 }
    return request.toolResult("校园充电桩空闲", buildJsonObject {
        put("refreshed_at_ms", snapshot.refreshedAtEpochMs)
        put("only_available", onlyAvailable)
        put("matched_locations", matched.size)
        put("locations", assistantRows(shown.asSequence().map { status -> buildJsonObject {
            put("area", status.location.area.take(40))
            put("location", status.location.name.take(60))
            put("available_ports", status.idleCount)
            put("total_ports_checked", status.totalCount)
            put("charging_ports", status.chargingCount)
            put("unknown_ports", status.unknownCount)
            put("failed_devices", status.failedDeviceCount)
            put("complete", status.complete)
        } }, 25, 4_300))
        put("locations_without_data", assistantRows(matched.asSequence().filter { it.totalCount == 0 }.map { status ->
            buildJsonObject {
                put("area", status.location.area.take(40))
                put("location", status.location.name.take(60))
                put("failed_devices", status.failedDeviceCount)
            }
        }, 25, 1_100))
    })
}
