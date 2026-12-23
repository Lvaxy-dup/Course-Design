package com.dshaness.coursetable.data

import kotlinx.datetime.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime

/**
 * 上课提醒的排期计算。
 *
 * 这段逻辑原来只在安卓的 `ReminderScheduler` 里（而且**一行测试都没有**），
 * 现在搬进 core：一是 iOS 要用同一套规则，二是这块逻辑纯函数、最好测——
 * 「哪节课该在什么时候提醒」算错的话用户是会错过课的。
 *
 * 各平台只负责把 [planReminders] 的结果交给自己的通知 API
 * （安卓 AlarmManager、iOS UNUserNotificationCenter）。
 */

/** 一条待触发的上课提醒。 */
data class PlannedReminder(
    val courseId: String,
    val courseName: String,
    val location: String,
    val periodText: String,
    /** 上课时间，如 `08:00` */
    val startTimeText: String,
    /** 提前几分钟 */
    val minutesBefore: Int,
    /** 触发时刻（epoch 毫秒） */
    val triggerAtMillis: Long,
    /** 对应哪一天（ISO 日期）。同一门课不同天各排一条，用它区分。 */
    val dateIso: String,
    /** 课程自定义的提醒信息，比如「带实验报告」 */
    val note: String = "",
) {
    /** 通知标题。两个平台共用同一份文案——所以能在这里测。 */
    val title: String get() = "$minutesBefore 分钟后上《$courseName》"

    /** 通知正文：时间 · 节次 · 地点，再换行追加自定义信息（空的段不留）。 */
    val body: String
        get() {
            val base = listOf(startTimeText, periodText, location)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            return when {
                note.isBlank() -> base
                base.isBlank() -> note
                else -> base + "\n" + note
            }
        }
}

/**
 * 一次最多排多少条。
 *
 * iOS 每个 App 的待触发本地通知上限是 **64** 条（系统会丢掉超出的），
 * 安卓那边原本取 60，这里沿用 60：两个平台留一样的余量。
 */
const val MAX_REMINDERS = 60

/** 往未来排多少天。 */
const val REMINDER_HORIZON_DAYS = 14

/**
 * 算出未来 [horizonDays] 天内要提醒的课，按触发时间排序。
 *
 * @param minutesBefore 全局提前几分钟；**0 或负数 = 全局关闭**。课程可以用
 *   [Course.reminderMinutes] 覆盖（-1 跟随全局、0 单独关闭、>0 单独提前）。
 * @param nowMillis 当前时刻。显式传进来而不是内部取时钟，这样才好测。
 * @param zone 时区。同样是为了可测——不同机器时区不同，结果会差几个小时。
 */
fun planReminders(
    semester: Semester,
    courses: List<Course>,
    nowMillis: Long,
    minutesBefore: Int,
    horizonDays: Int = REMINDER_HORIZON_DAYS,
    limit: Int = MAX_REMINDERS,
    zone: TimeZone = TimeZone.currentSystemDefault(),
    skipBackToBack: Boolean = false,
    adjustments: List<CourseAdjustment> = emptyList(),
): List<PlannedReminder> {
    if (semester.startMonday == null) return emptyList()
    if (courses.isEmpty()) return emptyList()
    // 调过课的那周按新时间提醒、停课的那周不提醒
    val weekly = HashMap<Int, List<Course>>()

    val now = Instant.fromEpochMilliseconds(nowMillis)
    val today = now.toLocalDateTime(zone).date
    val byPeriod = semester.validPeriods.associateBy { it.period }

    val planned = mutableListOf<PlannedReminder>()
    for (offset in 0 until horizonDays) {
        val date = today.plus(offset, DateTimeUnit.DAY)
        // 不在学期内（假期、开学前）直接跳过
        val week = semester.weekOf(date) ?: continue
        val weekday = date.dayOfWeek.isoDayNumber
        val thisWeek = weekly.getOrPut(week) { courses.forWeek(week, adjustments) }
        for (course in thisWeek) {
            if (course.weekday != weekday) continue
            // 上一门结束节次 + 1 正好是这一门开始节次：大课间连堂，可选择不提醒。
            val backToBack = skipBackToBack && thisWeek.any { other ->
                other.id != course.id &&
                    other.weekday == course.weekday &&
                    other.endPeriod + 1 == course.startPeriod
            }
            if (backToBack) continue
            val courseMinutes = if (course.reminderMinutes >= 0) course.reminderMinutes else minutesBefore
            if (courseMinutes <= 0) continue
            val period = byPeriod[course.startPeriod] ?: continue
            val start = period.startTime ?: continue
            val triggerAt = LocalDateTime(date, start).toInstant(zone).toEpochMilliseconds() -
                courseMinutes * 60_000L
            // 已经过去的（比如刚导入完今天的课）不排
            if (triggerAt <= nowMillis) continue
            planned += PlannedReminder(
                courseId = course.id,
                courseName = course.name,
                location = course.location,
                periodText = course.periodText,
                startTimeText = start.toHHmm(),
                minutesBefore = courseMinutes,
                triggerAtMillis = triggerAt,
                dateIso = date.toString(),
                note = course.reminderNote,
            )
        }
    }
    return planned.sortedBy { it.triggerAtMillis }.take(limit)
}

/** 用系统时钟排一次，给界面调用。 */
fun planRemindersNow(
    semester: Semester,
    courses: List<Course>,
    minutesBefore: Int,
    skipBackToBack: Boolean = false,
    adjustments: List<CourseAdjustment> = emptyList(),
): List<PlannedReminder> = planReminders(
    semester = semester,
    courses = courses,
    nowMillis = Clock.System.now().toEpochMilliseconds(),
    minutesBefore = minutesBefore,
    skipBackToBack = skipBackToBack,
    adjustments = adjustments,
)
