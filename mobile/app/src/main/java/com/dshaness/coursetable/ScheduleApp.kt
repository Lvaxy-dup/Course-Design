package com.dshaness.coursetable

import android.app.Application
import com.dshaness.coursetable.reminder.Notifications
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class ScheduleApp : Application() {

    /** 懒加载：小组件跑在 :widgetProvider 独立进程里，那边根本用不到这些。 */
    val container: AppContainer by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { AppContainer(this) }

    override fun onCreate() {
        super.onCreate()
        Notifications.ensureChannel(this)

        // 只有主进程负责重排提醒和刷新小组件。
        // 小组件进程如果也跑这套逻辑，会变成「刷新自己触发刷新」。
        if (Application.getProcessName() != packageName) return

        // 课表一变：重排提醒 + 刷新桌面小组件。
        // 数据变更点很少（导入一次、手动改几次），不需要再做 debounce。
        container.scope.launch {
            container.store.data.collect { container.refreshTimetableOutputs() }
        }
        // 「成绩/考试更新通知」开关一变就排 / 撤清晨闹钟；进程每次启动也补排一次（幂等）。
        container.scope.launch {
            container.store.data.map { it.settings.jwAcademicNotify }.distinctUntilChanged().collect {
                container.academicScheduler.sync(container.store.current.settings)
            }
        }
    }
}
