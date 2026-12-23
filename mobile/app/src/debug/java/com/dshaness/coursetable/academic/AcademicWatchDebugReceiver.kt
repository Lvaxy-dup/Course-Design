package com.dshaness.coursetable.academic

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dshaness.coursetable.ScheduleApp

/**
 * **只在 debug 包里**：模拟器上手动触发一次「清晨检查」，不用等到 6:30。
 *
 *     adb shell am broadcast -a com.dshaness.coursetable.debug.ACADEMIC_CHECK -p com.dshaness.coursetable.debug
 *
 * 走的是和闹钟一样的系统任务那条路（有网才跑），只是跳过「今天已经查过了」的节流；
 * 资格（记住密码 / 有凭据 / 没有登录失败）照样要满足。
 */
class AcademicWatchDebugReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val app = context.applicationContext as? ScheduleApp ?: return
        app.container.academicScheduler.enqueueCheck(force = true)
    }

    private companion object {
        const val ACTION = "com.dshaness.coursetable.debug.ACADEMIC_CHECK"
    }
}
