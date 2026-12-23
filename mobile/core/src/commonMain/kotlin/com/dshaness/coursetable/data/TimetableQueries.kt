package com.dshaness.coursetable.data

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.isoDayNumber

/** 某一天要上的课，按节次排序（这一周的调课 / 停课已套用）。 */
fun TimetableData.coursesOn(date: LocalDate): List<Course> {
    val week = semester.weekOf(date) ?: return emptyList()
    val weekday = date.dayOfWeek.isoDayNumber
    return courses.forWeek(week, adjustments)
        .filter { it.weekday == weekday }
        .sortedBy { it.startPeriod }
}

/** 课程在 [date] 这天的上课时间；作息表里查不到节次时返回 null。 */
fun TimetableData.timeRangeOf(course: Course): Pair<String, String>? {
    val period = semester.validPeriods.firstOrNull { it.period == course.startPeriod } ?: return null
    val end = semester.validPeriods.firstOrNull { it.period == course.endPeriod } ?: period
    return period.start to end.end
}

/** 当前时间是否正处在这节课中。 */
fun TimetableData.isOngoing(course: Course, now: LocalTime): Boolean {
    val period = semester.validPeriods.firstOrNull { it.period == course.startPeriod } ?: return false
    val end = semester.validPeriods.firstOrNull { it.period == course.endPeriod } ?: period
    val start = period.startTime ?: return false
    val endTime = end.endTime ?: return false
    return now >= start && now <= endTime
}

/**
 * 把「现在」换算成节次轴上的浮点位置，用于画实时时间线。
 * 返回值以「第 1 节的开头」为 0，每节课占 1 个单位；不在任何一节课内时返回 null。
 */
fun Semester.periodPositionOf(now: LocalTime): Float? {
    for (period in validPeriods) {
        val start = period.startTime ?: continue
        val end = period.endTime ?: continue
        if (now < start || now > end) continue
        val total = start.minutesUntil(end).coerceAtLeast(1)
        val elapsed = start.minutesUntil(now)
        return (period.period - 1) + elapsed.toFloat() / total
    }
    return null
}

/**
 * 实时时间线画在哪：[position] 的刻度同 [periodPositionOf]；[period] = 正在上的那一节，
 * null 表示课间（含午休、晚饭），这时 [position] 停在下一节的上沿。
 */
data class TimelinePosition(val position: Float, val period: Int?) {
    val inClass: Boolean get() = period != null
}

/**
 * 时间线的位置。以前只认「正在某一节课里」，课间、午休两个钟头线都消失，
 * 中午打开课表反而看不出自己在哪（2026-10-28 用户同意改）。现在：
 * - 上课时同 [periodPositionOf]，并带上是第几节（左侧节次栏跟着高亮）；
 * - 课间停在下一节的上沿——正好落在两节课块之间的缝里，不会压着课名；
 * - 第一节之前、最后一节之后仍然不画。
 */
fun Semester.timelinePositionOf(now: LocalTime): TimelinePosition? {
    val timed = validPeriods.filter { it.startTime != null && it.endTime != null }
    for (period in timed) {
        val start = period.startTime!!
        val end = period.endTime!!
        if (now < start || now > end) continue
        val total = start.minutesUntil(end).coerceAtLeast(1)
        return TimelinePosition((period.period - 1) + start.minutesUntil(now).toFloat() / total, period.period)
    }
    val next = timed.filter { it.startTime!! > now }.minByOrNull { it.startTime!! } ?: return null
    if (timed.none { it.endTime!! < now }) return null
    return TimelinePosition((next.period - 1).toFloat(), null)
}

/** "12:30" → [timelinePositionOf]。没桥 LocalTime 的界面用这个。 */
fun Semester.timelinePositionOfIso(time: String): TimelinePosition? =
    time.toLocalTimeOrNull()?.let { timelinePositionOf(it) }

/**
 * ISO-string variants of the queries above.
 *
 * They exist so a UI on another platform (Swift, for one) can ask "which week is 2026-09-07"
 * without bridging kotlinx-datetime's LocalDate across the language boundary. The UI keeps
 * dates as "yyyy-MM-dd" strings and the parsing stays here, where it is tested.
 */
fun Semester.weekOfIso(isoDate: String): Int? =
    isoDate.toLocalDateOrNull()?.let { weekOf(it) }

fun TimetableData.coursesOnIso(isoDate: String): List<Course> =
    isoDate.toLocalDateOrNull()?.let { coursesOn(it) } ?: emptyList()

/**
 * 第 [week] 周每一天的日期（ISO，周一到周日共 7 个）。
 * 没设置开学日期时返回空列表——界面就当「算不出日期，不显示」。
 */
fun Semester.weekDatesIso(week: Int): List<String> =
    mondayOfWeek(week)?.let { monday -> (0..6).map { monday.plusDays(it).toIsoString() } }
        ?: emptyList()

/** "14:30" → 节次轴上的位置，用于画实时时间线。没桥 LocalTime 的界面用这个。 */
fun Semester.periodPositionOfIso(time: String): Float? =
    time.toLocalTimeOrNull()?.let { periodPositionOf(it) }

/** 星期栏每列下面显示的日期，形如 "10/05"。没设开学日期时是空列表。 */
fun Semester.weekDayLabels(week: Int): List<String> =
    weekDatesIso(week).map { it.toLocalDateOrNull()?.paddedLabel().orEmpty() }

/** 周次栏那行区间，形如 "10/12 - 10/18"。没设开学日期时是空串。 */
fun Semester.weekRangeLabel(week: Int): String {
    val dates = weekDatesIso(week)
    val first = dates.firstOrNull()?.toLocalDateOrNull()?.shortLabel() ?: return ""
    val last = dates.lastOrNull()?.toLocalDateOrNull()?.shortLabel() ?: return ""
    return "$first - $last"
}
