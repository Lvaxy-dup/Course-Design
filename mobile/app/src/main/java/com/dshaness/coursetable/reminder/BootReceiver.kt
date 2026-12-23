package com.dshaness.coursetable.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dshaness.coursetable.ScheduleApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 重启、装/更新、改时间、换时区之后，系统会清掉所有闹钟，必须重新排一遍。
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in HANDLED) return
        val app = context.applicationContext as? ScheduleApp ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                app.container.reminderScheduler.reschedule(app.container.store.current)
                app.container.academicScheduler.sync(app.container.store.current.settings)
                SelectionReminder.reschedule(context)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val HANDLED = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
        )
    }
}
