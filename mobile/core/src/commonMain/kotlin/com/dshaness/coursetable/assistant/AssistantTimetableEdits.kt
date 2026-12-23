package com.dshaness.coursetable.assistant

import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.data.CourseAdjustment
import com.dshaness.coursetable.data.CourseAdjustmentText
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.data.TimetableStore
import com.dshaness.coursetable.data.moveBlocker
import com.dshaness.coursetable.data.weekLayout
import com.dshaness.coursetable.data.withWeekAdjustment
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class AssistantConfirmationUi(
    val callId: String,
    val title: String,
    val courseName: String,
    val summary: String,
    val footnote: String,
)

val assistantWriteTools = setOf("adjust_course_schedule", "set_course_reminder")

sealed interface AssistantEditPreview {
    data class Immediate(val result: ClientToolResultItem) : AssistantEditPreview
    data class Approval(val ui: AssistantConfirmationUi, internal val edit: AssistantTimetableEdit) : AssistantEditPreview
}

sealed interface AssistantTimetableEdit {
    data class Adjustment(val source: Course, val week: Int, val value: CourseAdjustment?) : AssistantTimetableEdit
    data class Reminders(val updates: List<Pair<Course, Course>>) : AssistantTimetableEdit
}

fun prepareAssistantEdit(request: ChatEvent, data: TimetableData): AssistantEditPreview = try {
    when (request.name) {
        "adjust_course_schedule" -> prepareAdjustment(request, data)
        "set_course_reminder" -> prepareReminder(request, data)
        else -> immediate(request, "unknown_tool", "该操作没有对应的手机确认流程。")
    }
} catch (_: IllegalArgumentException) {
    immediate(request, "invalid_arguments", "操作参数格式或范围有误，请补充后重试。")
}

/** Recheck after the user clicks, then save exactly that validated snapshot in one store write. */
fun commitAssistantEdit(store: TimetableStore, request: ChatEvent, approved: AssistantEditPreview.Approval): Boolean {
    val current = store.current
    if (prepareAssistantEdit(request, current) != approved) return false
    return store.updateConfirmed(current) { data ->
        when (val edit = approved.edit) {
            is AssistantTimetableEdit.Adjustment -> data.withWeekAdjustment(edit.source, edit.week, edit.value)
            is AssistantTimetableEdit.Reminders -> {
                val updated = edit.updates.associate { (old, new) -> old.id to new }
                data.copy(courses = data.courses.map { updated[it.id] ?: it })
            }
        }
    }
}

private fun immediate(request: ChatEvent, code: String, message: String) =
    AssistantEditPreview.Immediate(request.toolError(code, message))

private fun noChange(request: ChatEvent, message: String) = AssistantEditPreview.Immediate(
    request.toolResult("无需修改", buildJsonObject { put("changed", false); put("message", message) }),
)

private fun <T> matchesCourse(items: List<T>, query: String, name: (T) -> String): List<T> {
    val exact = items.filter { name(it).trim().equals(query, ignoreCase = true) }
    return exact.ifEmpty { items.filter { name(it).contains(query, ignoreCase = true) } }
}

private fun ambiguous(request: ChatEvent, candidates: List<String>): AssistantEditPreview.Immediate {
    val choices = candidates.distinct().take(6).map { it.take(64) }
    return AssistantEditPreview.Immediate(ClientToolResultItem(
        callId = request.callId,
        error = "ambiguous_course",
        message = "符合的课程有多节，请让用户指定课程、星期和起始节次。候选：${choices.joinToString("；")}".take(500),
        result = buildJsonObject { put("candidates", JsonArray(choices.map(::JsonPrimitive))) },
    ))
}

private fun prepareAdjustment(request: ChatEvent, data: TimetableData): AssistantEditPreview {
    val args = request.arguments
    val query = requireNotNull(args.toolString("course_name")).also { require(it.isNotBlank() && it.length <= 80) }
    val action = args.toolString("action").also { require(it in setOf("move", "cancel", "restore")) }
    val week = requireNotNull(args.toolInt("week")).also { require(it in 1..30) }
    if (week > data.semester.totalWeeks) return immediate(request, "invalid_week", "这周超出本机课表的学期范围。")
    val fromDay = args.toolInt("from_weekday")?.also { require(it in 1..7) }
    val fromPeriod = args.toolInt("from_start_period")?.also { require(it in 1..15) }
    fun positionMatches(day: Int, period: Int) =
        (fromDay == null || day == fromDay) && (fromPeriod == null || period == fromPeriod)

    if (action == "restore") {
        val changes = data.adjustments.filter { change ->
            (change.week == week && positionMatches(change.weekday, change.startPeriod)) ||
                (!change.cancelled && change.toWeek == week && positionMatches(change.toWeekday, change.toStartPeriod))
        }.mapNotNull { change -> data.courses.firstOrNull { change.isFor(it) && it.inWeek(change.week) }?.let { it to change } }
        val matches = matchesCourse(changes, query) { it.first.name }
        if (matches.isEmpty()) return noChange(request, "未找到该周对应的调课或停课记录，无需恢复。")
        if (matches.size > 1) return ambiguous(request, matches.map { (source, change) ->
            "${source.name} · 第${change.week}周 · ${CourseAdjustmentText.summary(source, change)}"
        })
        val (source, change) = matches.single()
        val origin = "第${change.week}周 · ${CourseAdjustmentText.origin(source)}"
        val summary = if (change.cancelled) "恢复 $origin" else
            "第${change.toWeek}周 · ${CourseAdjustmentText.target(source, change)} → $origin"
        return adjustmentPreview(request, "确认恢复原课表", source, change.week, null, summary)
    }

    val matches = matchesCourse(data.weekLayout(week).courses.filter {
        positionMatches(it.course.weekday, it.course.startPeriod)
    }, query) { it.course.name }
    if (matches.isEmpty()) return immediate(request, "course_not_found", "没有找到这一周符合条件的课程，请核对课程名称和时段。")
    if (matches.size > 1) return ambiguous(request, matches.map { "${it.course.name} · ${CourseAdjustmentText.origin(it.course)}" })

    val selected = matches.single()
    val source = selected.source
    if (data.courses.count { it.inWeek(selected.adjustment?.week ?: week) && it.sameAdjustmentSlot(source) } > 1) {
        return immediate(request, "ambiguous_course", "原课表有重复的同名同时段课程，请先在课表页核对后再操作。")
    }
    val originalWeek = selected.adjustment?.week ?: week
    val from = "第${week}周 · ${CourseAdjustmentText.origin(selected.course)}"
    if (action == "cancel") {
        val change = CourseAdjustment.cancelled(source, originalWeek)
        return adjustmentPreview(request, "确认本周停课", source, originalWeek, change, "$from 停课")
    }
    val toDay = args.toolInt("to_weekday")?.also { require(it in 1..7) }
    val toPeriod = args.toolInt("to_start_period")?.also { require(it in 1..15) }
    val toWeek = (args.toolInt("to_week") ?: week).also { require(it in 1..30) }
    if (toDay == null || toPeriod == null) return immediate(request, "missing_destination", "请先确定要调到星期几、第几节开始。")
    if (toWeek > data.semester.totalWeeks || toPeriod + source.span - 1 > data.semester.maxPeriod) {
        return immediate(request, "invalid_destination", "目标周次或结束节次超出本机课表范围。")
    }
    if (week == toWeek && toDay == selected.course.weekday && toPeriod == selected.course.startPeriod) {
        return noChange(request, "这节课已经在指定时段。")
    }
    val withoutOldMove = data.copy(adjustments = data.adjustments.filterNot { it == selected.adjustment })
    withoutOldMove.moveBlocker(source, originalWeek, toDay, toPeriod, toWeek)?.let {
        return immediate(request, "course_conflict", "目标时段与《${it.name.take(80)}》${CourseAdjustmentText.origin(it)}冲突。")
    }
    val change = if (toWeek == originalWeek && toDay == source.weekday && toPeriod == source.startPeriod) null else
        CourseAdjustment.moved(source, originalWeek, toDay, toPeriod, toWeek)
    val target = "第${toWeek}周 · ${CourseAdjustmentText.slot(toDay, toPeriod, toPeriod + source.span - 1)}"
    return adjustmentPreview(request, "确认临时调课", source, originalWeek, change, "$from → $target")
}

private fun Course.sameAdjustmentSlot(other: Course) =
    weekday == other.weekday && startPeriod == other.startPeriod && name.trim() == other.name.trim()

private fun adjustmentPreview(
    request: ChatEvent, title: String, source: Course, week: Int, change: CourseAdjustment?, summary: String,
) = AssistantEditPreview.Approval(
    AssistantConfirmationUi(request.callId, title, source.name, summary, "只影响列出的周次。调课记录保存在本机，教务自动同步会保留。"),
    AssistantTimetableEdit.Adjustment(source, week, change),
)

private fun prepareReminder(request: ChatEvent, data: TimetableData): AssistantEditPreview {
    val args = request.arguments
    val query = requireNotNull(args.toolString("course_name")).also { require(it.isNotBlank() && it.length <= 80) }
    val weekday = args.toolInt("weekday")?.also { require(it in 1..7) }
    val period = args.toolInt("start_period")?.also { require(it in 1..15) }
    val minutes = args.toolInt("minutes_before")?.also { require(it in 0..120) }
    val note = args.toolString("note")?.also { require(it.length <= 80) }
    val all = args.toolBoolean("apply_to_all_matching") == true
    val matches = matchesCourse(data.courses.filter {
        (weekday == null || it.weekday == weekday) && (period == null || it.startPeriod == period)
    }, query, Course::name)
    if (matches.isEmpty()) return immediate(request, "course_not_found", "本机课表没有符合条件的课程。")
    // 教务常把同一门课按周次拆成几行（如 1-8 周、10-16 周），星期和节次都一样：当成同一节课一起改，
    // 否则候选列表会是两条一模一样的文字，模型再怎么补充星期、节次也选不出来。
    val sameSlot = matches.map { Triple(it.name.trim().lowercase(), it.weekday, it.startPeriod) }.distinct().size == 1
    if (matches.size > 1 && !sameSlot && (!all || matches.map { it.name.trim().lowercase() }.distinct().size > 1)) {
        return ambiguous(request, matches.map { "${it.name} · ${CourseAdjustmentText.origin(it)}" })
    }
    val updates = matches.map { before -> before to before.copy(
        reminderMinutes = minutes ?: before.reminderMinutes, reminderNote = note ?: before.reminderNote,
    ) }.filter { (before, after) -> before != after }
    if (updates.isEmpty()) return noChange(request, "课前提醒与原设置相同。")

    fun timing(course: Course): String {
        val n = course.reminderMinutes.takeIf { it >= 0 } ?: data.settings.reminderMinutes
        return if (n == 0) "关闭提醒" else "提前 ${n} 分钟"
    }
    val changes = updates.map { (old, new) -> "${timing(old)} → ${timing(new)}" }.distinct()
    val slots = updates.map { CourseAdjustmentText.origin(it.first) }.distinct()
    val scope = slots.take(4).joinToString("、") + if (updates.size > 4) "等 ${updates.size} 个时段" else ""
    val reminderNote = when {
        note == null -> "沿用原备注"
        note.isBlank() -> "清除备注"
        else -> note
    }
    val summary = "范围：$scope\n提醒：${changes.take(4).joinToString("；")}\n备注：$reminderNote"
    return AssistantEditPreview.Approval(
        AssistantConfirmationUi(request.callId, "确认修改课程提醒", matches.first().name, summary,
            "只更新本机提醒，并按修改后的课表重新排程。"),
        AssistantTimetableEdit.Reminders(updates),
    )
}
