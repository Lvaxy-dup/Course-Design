package com.dshaness.coursetable.academic

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.dshaness.coursetable.MainActivity
import com.dshaness.coursetable.R
import com.dshaness.coursetable.data.JwAcademicChange
import com.dshaness.coursetable.data.JwAcademicWatch
import com.dshaness.coursetable.reminder.Notifications

/**
 * 「教务有更新」通知。**只有一条**（固定 id）：内容是所有还没在成绩页看过的新成绩 / 考试，
 * 昨天没看的今天接着列，不会一天叠一条；在成绩页看完就撤掉。
 */
object AcademicNotifier {

    private const val NOTIFICATION_ID = 0x0ACA
    private const val MAX_LINES = 7

    fun post(context: Context, unseen: List<JwAcademicChange>) {
        if (unseen.isEmpty()) return
        Notifications.ensureChannel(context)
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val open = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_OPEN_GRADES, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        // 收起时只有科目名（锁屏上一眼看到的就是这一行）；分数和考场在展开后的逐行里。
        val lines = JwAcademicWatch.lines(unseen)
        val style = NotificationCompat.InboxStyle()
        lines.take(MAX_LINES).forEach(style::addLine)
        if (lines.size > MAX_LINES) style.setSummaryText("还有 ${lines.size - MAX_LINES} 条，打开成绩页查看")

        // 手机设了「锁屏隐藏敏感内容」时，锁屏上只显示这一版，不露科目和分数。
        val public = NotificationCompat.Builder(context, Notifications.CHANNEL_ACADEMIC)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(JwAcademicWatch.PUBLIC_TITLE)
            .setContentText(JwAcademicWatch.PUBLIC_TEXT)
            .build()

        val notification = NotificationCompat.Builder(context, Notifications.CHANNEL_ACADEMIC)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(JwAcademicWatch.title(unseen))
            .setContentText(JwAcademicWatch.summary(unseen))
            .setStyle(style)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()

        NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
    }

    fun cancel(context: Context) = NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
}
