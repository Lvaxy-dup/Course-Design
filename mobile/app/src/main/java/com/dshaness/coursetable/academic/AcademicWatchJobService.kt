package com.dshaness.coursetable.academic

import android.app.job.JobParameters
import android.app.job.JobService
import com.dshaness.coursetable.ScheduleApp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 系统在有网时调起这里，跑一次成绩/考试检查。失败不让系统重试：节流和下次时间由 [AcademicWatcher] 管。 */
class AcademicWatchJobService : JobService() {

    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as? ScheduleApp ?: return false
        val trigger = if (params.extras.getBoolean(AcademicWatchScheduler.EXTRA_FORCE)) {
            AcademicWatcher.Trigger.Debug
        } else {
            AcademicWatcher.Trigger.Scheduled
        }
        work = app.container.scope.launch {
            try {
                app.container.academicWatcher.run(trigger)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return false
    }
}
