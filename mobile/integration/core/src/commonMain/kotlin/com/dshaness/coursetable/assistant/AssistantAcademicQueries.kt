package com.dshaness.coursetable.assistant

import com.dshaness.coursetable.data.JwAcademicTerm
import com.dshaness.coursetable.data.OrgAvailability
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.data.toLocalDateOrNull
import com.dshaness.coursetable.data.weekLayout
import com.dshaness.coursetable.data.weekdayIndex
import com.dshaness.coursetable.jw.JwEvaluationCourse
import com.dshaness.coursetable.jw.JwFreeRoom
import com.dshaness.coursetable.jw.JwRoomOption
import com.dshaness.coursetable.jw.JwRoomOptions
import com.dshaness.coursetable.jw.JwRoomPage
import com.dshaness.coursetable.jw.JwRoomPlanner
import com.dshaness.coursetable.jw.JwRoomQuery
import com.dshaness.coursetable.jw.JwRoomScope
import com.dshaness.coursetable.jw.JwRoomSlot
import com.dshaness.coursetable.jw.JwSelectionChosen
import com.dshaness.coursetable.jw.JwSelectionContext
import com.dshaness.coursetable.jw.JwSelectionCourse
import com.dshaness.coursetable.jw.JwSelectionOffer
import com.dshaness.coursetable.jw.JwSelectionPlanner
import com.dshaness.coursetable.jw.JwSelectionSchedule
import com.dshaness.coursetable.jw.JwSelectionSlot
import kotlinx.datetime.Instant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class AssistantQueryError(val code: String, message: String) : Exception(message)

private fun matchingOptions(options: List<JwRoomOption>, key: String): List<JwRoomOption> =
    options.filter { it.id == key || it.name.equals(key, ignoreCase = true) }
        .ifEmpty { options.filter { it.name.contains(key, ignoreCase = true) } }

fun assistantRoomCampus(request: ChatEvent, options: JwRoomOptions): String {
    val campus = request.arguments.toolString("campus").orEmpty()
    if (campus.isBlank()) return options.selectedCampus
    val matched = matchingOptions(options.campuses, campus)
    if (matched.size != 1) throw AssistantQueryError("unknown_campus",
        "未能唯一匹配校区。可选：${options.campuses.take(8).joinToString("、") { it.name.take(28) }}。")
    return matched.single().id
}

data class AssistantRoomSearch(val query: JwRoomQuery, val limit: Int, val buildingFilter: String, val summary: String)

fun assistantRoomSearch(request: ChatEvent, scope: JwRoomScope, data: TimetableData, nowMs: Long): AssistantRoomSearch {
    val args = request.arguments
    val now = Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(assistantTimeZone)
    val date = args.toolString("date")?.let { requireNotNull(it.toLocalDateOrNull()) } ?: now.date
    val week = args.toolInt("week")?.also { require(it in 1..30) } ?: data.semester.weekOf(date)
    if (week == null || week !in scope.weeks) throw AssistantQueryError("invalid_week", "日期换算出的周次与学校可查周次不一致，请明确指定学校周次。")
    val weekday = args.toolInt("weekday")?.also { require(it in 1..7) } ?: date.weekdayIndex()
    val today = week == data.semester.weekOf(now.date) && weekday == now.date.weekdayIndex()
    val from = args.toolInt("start_period")?.also { require(it in 1..15) }
    val to = args.toolInt("end_period")?.also { require(it in 1..15) }
    val seat = args.toolInt("min_seats")?.also { require(it in 0..500) }
    val periods = scope.periods.mapNotNull { it.id.toIntOrNull() }.distinct()
    val slot = when (args.toolString("slot")) {
        null -> if (today) JwRoomSlot.Now else JwRoomSlot.Morning
        "now" -> JwRoomSlot.Now
        "morning" -> JwRoomSlot.Morning
        "afternoon" -> JwRoomSlot.Afternoon
        "evening" -> JwRoomSlot.Evening
        "full_day" -> JwRoomSlot.AllDay
        else -> throw IllegalArgumentException("slot")
    }
    val chosen = if (from != null || to != null) {
        val start = from ?: requireNotNull(to)
        val end = to ?: start
        if (start > end || (start..end).any { it !in periods }) {
            throw AssistantQueryError("invalid_periods", "指定节次超出学校可用范围，请检查起止节次。")
        }
        (start..end).toList()
    } else {
        if (slot == JwRoomSlot.Now && !today) throw AssistantQueryError("invalid_slot", "「从现在起」仅适用于今天，可以指定其他日期的上下午或节次。")
        JwRoomPlanner.periods(slot, periods, data.semester, now.time)
    }
    if (chosen.isEmpty()) throw AssistantQueryError("no_periods",
        if (slot == JwRoomSlot.Now) "本机作息里，今天已没有可用于查询的剩余节次。" else "这个时段没有学校可用节次。")

    val building = args.toolString("building").orEmpty()
    val resolved = if (building.isBlank()) null else matchingOptions(scope.buildings, building).singleOrNull()
    val query = JwRoomQuery(scope.term.id, scope.campus.id, listOf(week), listOf(weekday), chosen,
        building = resolved?.id.orEmpty(), minSeats = seat?.takeIf { it > 0 }?.toString().orEmpty())
    val summary = listOf(scope.campus.name, "第${week}周", OrgAvailability.WEEKDAY_LABELS[weekday - 1],
        JwRoomPlanner.periodLabel(chosen), resolved?.name ?: building).filter(String::isNotBlank).joinToString(" · ")
    val limit = (args.toolInt("limit") ?: 15).also { require(it in 1..30) }
    return AssistantRoomSearch(query, limit, if (resolved == null) building else "", summary)
}

fun assistantRoomResult(
    request: ChatEvent, search: AssistantRoomSearch, first: JwRoomPage, second: JwRoomPage? = null,
): ClientToolResultItem {
    if (second != null && (first.total != second.total || first.rooms.any { room -> second.rooms.any { it.id == room.id } })) {
        throw AssistantQueryError("rooms_changed", "学校空闲教室结果刚刚变化，请重新查询。")
    }
    val loaded = first.rooms + second?.rooms.orEmpty()
    val matches = loaded.filter { room ->
        search.buildingFilter.isBlank() || room.building.contains(search.buildingFilter, true) || room.name.contains(search.buildingFilter, true)
    }
    val countIsExact = search.buildingFilter.isEmpty() || loaded.size >= first.total
    val rooms = assistantRows(matches.asSequence().map(::roomJson), search.limit)
    return request.toolResult("空闲教室查询", buildJsonObject {
        put("query_summary", search.summary.take(160))
        put("total_count", if (search.buildingFilter.isEmpty()) first.total else matches.size)
        put("total_is_exact", countIsExact)
        put("returned_count", rooms.size)
        put("rooms", rooms)
        if (!countIsExact) put("message", "教学楼名称在已读取的页中筛选，更多结果请到空闲教室页查看。")
    })
}

private fun roomJson(room: JwFreeRoom) = buildJsonObject {
    put("room_name", room.name.take(80))
    put("building", room.building.take(50))
    put("floor", room.floor.take(20))
    room.seats.toIntOrNull()?.let { put("seats", it) }
    put("category", room.category.take(40))
}

fun assistantEvaluationResult(request: ChatEvent, courses: List<JwEvaluationCourse>): ClientToolResultItem {
    val submitted = courses.count { it.submitted }
    val unsubmitted = courses.size - submitted
    val onlyUnsubmitted = request.arguments.toolBoolean("only_unsubmitted") != false
    val rows = assistantRows(courses.asSequence().filter { !onlyUnsubmitted || !it.submitted }.map { course ->
        buildJsonObject {
            put("course_name", course.name.take(90))
            put("teacher", course.teacher.take(60))
            put("status_label", when {
                course.submitted -> "已提交"
                course.saved -> "已保存未提交"
                else -> course.status.ifBlank { "待评价" }.take(40)
            })
            put("submitted", course.submitted)
            put("saved_draft", course.saved)
        }
    }, 40)
    return request.toolResult("教学评价（${unsubmitted} 项待提交）", buildJsonObject {
        put("total_count", courses.size)
        put("submitted_count", submitted)
        put("unsubmitted_count", unsubmitted)
        put("returned_count", rows.size)
        put("courses", rows)
    })
}

data class AssistantSelectionOffers(val course: JwSelectionCourse, val offers: List<JwSelectionOffer>)

fun assistantSelectionResult(
    request: ChatEvent, context: JwSelectionContext, chosen: List<JwSelectionChosen>, offers: List<AssistantSelectionOffers>,
    timetable: TimetableData, searchedCategories: Int, truncatedSearch: Boolean,
): ClientToolResultItem {
    if (!context.open) return request.toolResult("选课暂未开放", buildJsonObject {
        put("open", false)
        put("term", context.termLabel.take(100))
        put("message", context.message.take(200))
    })
    val creditValues = chosen.mapNotNull { it.credits.toDoubleOrNull()?.takeIf(Double::isFinite) }
    val chosenRows = assistantRows(chosen.asSequence().map { course -> buildJsonObject {
        put("course_name", course.name.take(90))
        put("credits", course.credits.take(20))
        put("time_label", course.timeLabel.take(150))
        put("location", course.location.take(80))
    } }, 30, 2_000)
    val check = request.arguments.toolBoolean("check_conflict") != false
    // 自主选课常在期末选下学期的课：本机课表是另一个学期时不能拿来比，否则几乎每门都「冲突」。
    val selectionTerm = JwAcademicTerm.fromSchool(context.fields["xkxnm"].orEmpty(), context.fields["xkxqm"].orEmpty())
    val sameTerm = selectionTerm != null && selectionTerm == timetable.assistantTerm()
    val local = if (check && sameTerm && offers.isNotEmpty()) localSelectionSlots(timetable) else emptyList()
    val sections = assistantRows(offers.asSequence().flatMap { entry -> entry.offers.asSequence().map { entry.course to it } }
        .map { (course, offer) -> selectionOfferJson(course, offer, chosen, local, check, sameTerm && timetable.timeUnconfirmed.isNotEmpty()) }, 30, 3_300)
    return request.toolResult("选课与余量（已选 ${chosen.size} 门）", buildJsonObject {
        put("open", true)
        put("term", context.termLabel.take(100))
        put("local_timetable_compared", check && sameTerm)
        put("chosen_count", chosen.size)
        put("chosen_credits", creditValues.sum())
        put("chosen_credits_complete", creditValues.size == chosen.size)
        put("chosen", chosenRows)
        put("sections", sections)
        put("matched_courses", offers.size)
        put("found_sections", offers.sumOf { it.offers.size })
        put("searched_categories", searchedCategories)
        put("search_truncated", truncatedSearch)
    })
}

private fun selectionOfferJson(
    course: JwSelectionCourse, offer: JwSelectionOffer, chosen: List<JwSelectionChosen>,
    local: List<Pair<String, List<JwSelectionSlot>>>, check: Boolean, hasUnconfirmed: Boolean,
) = buildJsonObject {
    put("course_name", course.name.take(90))
    if (course.code != course.id || course.code.all(Char::isDigit) && course.code.length < 16) put("course_code", course.code.take(24))
    put("teacher", offer.teacher.take(60))
    put("time_label", offer.timeLabel.take(150))
    put("location", offer.location.take(80))
    put("credits", offer.credits.ifBlank { course.credits }.take(20))
    offer.enrolled?.let { put("enrolled", it) }
    offer.limit?.let { put("limit", it) }
    offer.remaining?.let { put("remaining", it) }
    if (check) {
        val slots = offer.slots
        // 补退选时本机课表里可能已经有这门课：同名的不算和自己冲突。
        val others = local.filterNot { it.first == course.name }
        val clashes = JwSelectionPlanner.clashes(offer, chosen, emptyList()) + JwSelectionSchedule.clashes(slots, others)
        put("conflict_check", when {
            slots == null -> "unavailable"
            hasUnconfirmed || chosen.any { it.slots == null } -> "partial"
            else -> "checked"
        })
        put("conflict_courses", JsonArray(clashes.map { it.name }.distinct().take(6).map { JsonPrimitive(it.take(42)) }))
    }
}

private val AssistantTermPattern = Regex("""(\d{4})\s*[-–]\s*\d{4}\s*第\s*([12])\s*学期""")

/** 本机课表的学年学期（教务导入时名字形如「2026-2027 第1学期」）；手动起的名字认不出，返回 null。 */
internal fun TimetableData.assistantTerm(): JwAcademicTerm? =
    AssistantTermPattern.find(semester.name)?.let { match ->
        match.groupValues[1].toInt().takeIf { it in 1900..2200 }?.let { JwAcademicTerm(it, match.groupValues[2].toInt()) }
    }

private fun localSelectionSlots(data: TimetableData): List<Pair<String, List<JwSelectionSlot>>> =
    (1..data.semester.totalWeeks.coerceIn(0, 53)).flatMap { week ->
        data.weekLayout(week).courses.map { slot ->
            slot.course.name to JwSelectionSlot(slot.course.weekday, slot.course.startPeriod, slot.course.endPeriod, listOf(week), "")
        }
    }.groupBy({ it.first }, { it.second }).toList()
