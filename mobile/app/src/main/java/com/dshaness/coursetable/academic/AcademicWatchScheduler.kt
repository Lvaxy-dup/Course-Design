package com.dshaness.coursetable.academic

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.PersistableBundle
import com.dshaness.coursetable.data.AppSettings
import com.dshaness.coursetable.data.JwAcademicWatch

/**
 * 每天清晨的成绩/考试检查：**闹钟定点 + 系统任务联网**两段。
 *
 * - 闹钟和课前提醒一样用 `AllowWhileIdle`：手机一夜没动进了 Doze 也能在 6:30 叫醒；
 *   有精确闹钟权限就精确，没有就退化成「大概这个时间」，差几分钟无所谓。
 * - 闹钟只负责「到点了」，真正联网交给 [JobScheduler]：要求有网才跑，Android 12+ 用加急任务
 *   （Doze 里也会尽快跑）。加急额度用完或系统更老就退成普通任务——那样最晚在用户亮屏后跑。
 *
 * 不用 WorkManager：项目刻意没引它（见小组件那段说明），平台自带的两样够用。
 */
class AcademicWatchScheduler(private val context: Context) {

    private val alarms = context.getSystemService(AlarmManager::class.java)
    private val jobs = context.getSystemService(JobScheduler::class.java)

    /** 开关开着就排好下一个清晨检查点，关了就连闹钟带没跑的任务一起撤掉。 */
    fun sync(settings: AppSettings) {
        if (settings.jwAcademicNotify) scheduleNext() else cancel()
    }

    fun scheduleNext(nowEpochMs: Long = System.currentTimeMillis()) {
        val manager = alarms ?: return
        val at = JwAcademicWatch.nextCheckAt(nowEpochMs)
        val pending = alarmIntent()
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager.canScheduleExactAlarms()
        if (exact) manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        else manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
    }

    fun cancel() {
        alarms?.cancel(alarmIntent())
        jobs?.cancel(JOB_ID)
    }

    /** 到点了：交给系统在有网时跑一次检查。[force] 只给调试入口用（跳过「今天查过了」）。 */
    fun enqueueCheck(force: Boolean = false) {
        val scheduler = jobs ?: return
        val builder = JobInfo.Builder(JOB_ID, ComponentName(context, AcademicWatchJobService::class.java))
            .setRequiredNetwork(anyNetwork())
            .setExtras(PersistableBundle().apply { putBoolean(EXTRA_FORCE, force) })
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setExpedited(true)
            if (schedule(scheduler, builder.build())) return
            builder.setExpedited(false)
        }
        schedule(scheduler, builder.build())
    }

    /**
     * 有个能上网的网络就行，**不要求「已验证」、允许 VPN**。
     *
     * `NETWORK_TYPE_ANY` 会附带 VALIDATED：系统得先连上它的联网检测服务器才算数。
     * 模拟器连不上谷歌那台就永远「未验证」，任务一直排队不跑（2026-10-28 实测）；
     * 真机上要网页认证的校园网、连学校 VPN 访问教务的情况也可能一样。教务站能不能连上，
     * 让请求自己去试，失败了照常记一次尝试。
     */
    private fun anyNetwork(): NetworkRequest = NetworkRequest.Builder()
        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
        .build()

    private fun schedule(scheduler: JobScheduler, job: JobInfo): Boolean =
        runCatching { scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS }.getOrDefault(false)

    private fun alarmIntent(): PendingIntent = PendingIntent.getBroadcast(
        context,
        ALARM_REQUEST_CODE,
        Intent(context, AcademicWatchReceiver::class.java).setAction(ACTION_CHECK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val ACTION_CHECK = "com.dshaness.coursetable.action.ACADEMIC_CHECK"
        const val EXTRA_FORCE = "force"
        private const val JOB_ID = 0x0ACA
        private const val ALARM_REQUEST_CODE = 0x0ACA
    }
}
