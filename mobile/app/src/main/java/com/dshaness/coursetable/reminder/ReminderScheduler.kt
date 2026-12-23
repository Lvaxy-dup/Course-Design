package com.dshaness.coursetable.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.data.PeriodTime
import com.dshaness.coursetable.data.Semester
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.data.planReminders
import com.dshaness.coursetable.data.plusDays
import com.dshaness.coursetable.data.toHHmm
import com.dshaness.coursetable.data.toIsoString
import kotlinx.datetime.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.toInstant
import kotlinx.datetime.todayIn

/**
 * 上课提醒。
 *
 * 用 [AlarmManager] 的精确闹钟而不是 WorkManager —— 后者是「尽量在某个时间窗口内执行」，
 * 会被系统合并、延后几分钟，做不到「上课前 10 分钟准时响」。
 *
 * 精确闹钟的权限：
 * - Android 12 / 12L（API 31-32）：需要 SCHEDULE_EXACT_ALARM，用户可在系统设置里关掉，
 *   所以每次排课都要复查 [AlarmManager.canScheduleExactAlarms]，关掉了就退化成非精确提醒。
 * - Android 13+（API 33+）：本应用声明了 USE_EXACT_ALARM，安装即生效。
 */
class ReminderScheduler(private val context: Context) {

    private val alarmManager = context.getSystemService(AlarmManager::class.java)
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 提前排这么多天，够覆盖调休和小长假，又不会一次性塞几百个闹钟。 */
    private val horizonDays = 14
    private val maxAlarms = 60

    fun reschedule(data: TimetableData, today: LocalDate = Clock.System.todayIn(TimeZone.currentSystemDefault())) {
        cancelAll()
        if (data.semester.startMonday == null) return

        // 排期统一走 :core 的 planReminders（包含每门课的覆盖分钟数与自定义信息）。
        val plan = planReminders(
            semester = data.semester,
            courses = data.courses,
            nowMillis = Clock.System.now().toEpochMilliseconds(),
            minutesBefore = data.settings.reminderMinutes,
            horizonDays = horizonDays,
            limit = maxAlarms,
            skipBackToBack = data.settings.skipBackToBackReminders,
            // 调过课的那周按新时间提醒，停课的那周不提醒
            adjustments = data.adjustments,
        )
        val codes = mutableSetOf<String>()
        for (reminder in plan) {
            schedule(
                Alarm(
                    requestCode = requestCode(reminder.courseId, reminder.dateIso),
                    triggerAt = reminder.triggerAtMillis,
                    courseName = reminder.courseName,
                    location = reminder.location,
                    periodText = reminder.periodText,
                    timeText = reminder.startTimeText,
                    minutesBefore = reminder.minutesBefore,
                    note = reminder.note,
                ),
            )
            codes += requestCode(reminder.courseId, reminder.dateIso).toString()
        }
        prefs.edit().putStringSet(KEY_CODES, codes).apply()
    }

    fun cancelAll() {
        val codes = prefs.getStringSet(KEY_CODES, emptySet()).orEmpty()
        for (code in codes) {
            val codeInt = code.toIntOrNull() ?: continue
            alarmManager?.cancel(pendingIntentFor(codeInt, reminderIntent(codeInt)))
        }
        prefs.edit().remove(KEY_CODES).apply()
    }

    /** 精确闹钟权限是否可用（Android 11 及以下恒为 true）。 */
    fun canScheduleExact(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager?.canScheduleExactAlarms() == true

    private fun schedule(alarm: Alarm) {
        val manager = alarmManager ?: return
        val intent = reminderIntent(alarm.requestCode).apply {
            putExtra(ReminderReceiver.EXTRA_COURSE_NAME, alarm.courseName)
            putExtra(ReminderReceiver.EXTRA_LOCATION, alarm.location)
            putExtra(ReminderReceiver.EXTRA_PERIOD_TEXT, alarm.periodText)
            putExtra(ReminderReceiver.EXTRA_TIME_TEXT, alarm.timeText)
            putExtra(ReminderReceiver.EXTRA_MINUTES, alarm.minutesBefore)
            putExtra(ReminderReceiver.EXTRA_NOTE, alarm.note)
        }
        val pending = pendingIntentFor(alarm.requestCode, intent)
        val triggerAt = alarm.triggerAt

        if (canScheduleExact()) {
            // setExactAndAllowWhileIdle 能在 Doze 下唤醒，是"准时"的关键
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        } else {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        }
    }

    private fun reminderIntent(requestCode: Int): Intent =
        Intent(context, ReminderReceiver::class.java).apply {
            // data 唯一，保证不同闹钟的 PendingIntent 不会互相覆盖
            data = android.net.Uri.parse("coursetable://reminder/$requestCode")
        }

    private fun pendingIntentFor(requestCode: Int, intent: Intent): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** 同一门课在不同日期要各自成闹钟，所以把日期也编进请求码。 */
    private fun requestCode(courseId: String, dateIso: String): Int {
        var hash = courseId.hashCode()
        hash = hash * 31 + dateIso.hashCode()
        return hash and 0x7FFFFFFF
    }

    private data class Alarm(
        val requestCode: Int,
        val triggerAt: Long,
        val courseName: String,
        val location: String,
        val periodText: String,
        val timeText: String,
        val minutesBefore: Int,
        val note: String,
    )

    private companion object {
        const val PREFS = "course_reminders"
        const val KEY_CODES = "scheduled_codes"
    }
}
