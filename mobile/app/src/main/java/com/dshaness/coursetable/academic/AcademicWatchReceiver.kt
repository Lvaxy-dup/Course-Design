package com.dshaness.coursetable.academic

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dshaness.coursetable.ScheduleApp

/** 清晨闹钟响了：交给系统任务去联网检查，顺手排好明天的闹钟（闹钟是一次性的）。 */
class AcademicWatchReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AcademicWatchScheduler.ACTION_CHECK) return
        val app = context.applicationContext as? ScheduleApp ?: return
        val scheduler = app.container.academicScheduler
        scheduler.enqueueCheck()
        scheduler.scheduleNext()
    }
}
