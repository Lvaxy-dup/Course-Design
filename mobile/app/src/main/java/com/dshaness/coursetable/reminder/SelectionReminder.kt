package com.dshaness.coursetable.reminder

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.dshaness.coursetable.MainActivity
import com.dshaness.coursetable.R
import com.dshaness.coursetable.jw.JwSelectionReminder

/**
 * 选课开始提醒：用户照学校通知填开始时间，提前 5 分钟发一条通知。
 *
 * **只提醒，不会自动开始选课**——到点后仍要用户自己打开选课助手读取、提交。
 * 时间存在本机 SharedPreferences（不含任何账号信息）；闹钟和课前提醒一样用 AllowWhileIdle，
 * 有精确闹钟权限就精确。重启 / 改时间后由 [BootReceiver] 重新排。
 */
object SelectionReminder {
    private const val PREFS = "selection_reminder"
    private const val KEY_START = "start_epoch_ms"
    private const val REQUEST_CODE = 0x5E1C
    const val ACTION = "com.dshaness.coursetable.action.SELECTION_REMINDER"

    /** 已设置且还没到的开始时间；过期的自动当作没设。 */
    fun startAt(context: Context, now: Long = System.currentTimeMillis()): Long? =
        prefs(context).getLong(KEY_START, 0L).takeIf { it > now }

    fun set(context: Context, startEpochMs: Long) {
        prefs(context).edit().putLong(KEY_START, startEpochMs).apply()
        schedule(context, startEpochMs)
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_START).apply()
        context.getSystemService(AlarmManager::class.java)?.cancel(pending(context))
    }

    /** 重启、装新版、改时间之后系统会清掉闹钟，这里按存下的时间补排。 */
    fun reschedule(context: Context) {
        startAt(context)?.let { schedule(context, it) } ?: prefs(context).edit().remove(KEY_START).apply()
    }

    fun notificationsAllowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun schedule(context: Context, startEpochMs: Long) {
        val manager = context.getSystemService(AlarmManager::class.java) ?: return
        // 离开始已不足 5 分钟：一秒后就提醒，不要错过
        val at = JwSelectionReminder.fireAt(startEpochMs).coerceAtLeast(System.currentTimeMillis() + 1_000L)
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()
        if (exact) manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(context))
        else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending(context))
    }

    private fun pending(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, REQUEST_CODE,
        Intent(context, SelectionReminderReceiver::class.java).setAction(ACTION),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

class SelectionReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != SelectionReminder.ACTION) return
        // 一次性提醒：响过就清掉，「选课助手」里不再显示
        SelectionReminder.clear(context)
        Notifications.ensureChannel(context)
        if (!SelectionReminder.notificationsAllowed(context)) return
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, Notifications.CHANNEL_SELECTION)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(JwSelectionReminder.TITLE)
            .setContentText(JwSelectionReminder.BODY)
            .setStyle(NotificationCompat.BigTextStyle().bigText(JwSelectionReminder.BODY))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        NotificationManagerCompat.from(context).notify(0x5E1C, notification)
    }
}
