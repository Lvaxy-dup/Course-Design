package com.dshaness.coursetable.reminder

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build

object Notifications {

    const val CHANNEL_CLASS = "class_reminder"

    /** 成绩/考试更新：清晨发出来，不响铃不震动，只在通知栏放着。 */
    const val CHANNEL_ACADEMIC = "academic_updates"

    /** 选课开始前 5 分钟的提醒：用户自己设的一次性提醒，要响。 */
    const val CHANNEL_SELECTION = "selection_reminder"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_CLASS) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_CLASS,
                    "上课提醒",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "课前提醒，精确到分钟"
                    enableVibration(true)
                },
            )
        }
        if (manager.getNotificationChannel(CHANNEL_ACADEMIC) == null) {
            manager.createNotificationChannel(
                // IMPORTANCE_LOW：没有声音和震动。用户想要响铃可以在系统设置里单独调这个渠道。
                NotificationChannel(
                    CHANNEL_ACADEMIC,
                    "成绩与考试更新",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "每天清晨检查一次，新出考试安排或成绩时提醒，不响铃"
                },
            )
        }
        if (manager.getNotificationChannel(CHANNEL_SELECTION) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_SELECTION,
                    "选课开始提醒",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "在选课助手里设的开始时间，提前 5 分钟提醒；不会自动选课"
                    enableVibration(true)
                },
            )
        }
    }
}
