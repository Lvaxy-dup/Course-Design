package com.dshaness.coursetable.reminder

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.dshaness.coursetable.MainActivity
import com.dshaness.coursetable.R

class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val name = intent.getStringExtra(EXTRA_COURSE_NAME) ?: return
        val location = intent.getStringExtra(EXTRA_LOCATION).orEmpty()
        val periodText = intent.getStringExtra(EXTRA_PERIOD_TEXT).orEmpty()
        val timeText = intent.getStringExtra(EXTRA_TIME_TEXT).orEmpty()
        val minutes = intent.getIntExtra(EXTRA_MINUTES, 30)
        val note = intent.getStringExtra(EXTRA_NOTE).orEmpty()

        Notifications.ensureChannel(context)

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val title = "$minutes 分钟后上《$name》"
        val base = listOf(timeText, periodText, location)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        // 自定义信息单独一行，提醒「带什么」不会被时间和地点挤掉。
        val body = when {
            note.isBlank() -> base
            base.isBlank() -> note
            else -> base + "\n" + note
        }

        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, Notifications.CHANNEL_CLASS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()

        // 用课程名 + 时间做 id，同一节课重复触发时覆盖而不是堆叠
        val id = (name + timeText).hashCode() and 0x7FFFFFFF
        NotificationManagerCompat.from(context).notify(id, notification)
    }

    companion object {
        const val EXTRA_COURSE_NAME = "course_name"
        const val EXTRA_LOCATION = "course_location"
        const val EXTRA_PERIOD_TEXT = "course_period"
        const val EXTRA_TIME_TEXT = "course_time"
        const val EXTRA_MINUTES = "course_minutes"
        const val EXTRA_NOTE = "course_note"
    }
}
