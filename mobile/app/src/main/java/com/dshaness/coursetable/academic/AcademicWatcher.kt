package com.dshaness.coursetable.academic

import android.content.Context
import com.dshaness.coursetable.AppContainer
import com.dshaness.coursetable.data.JwAcademicChange
import com.dshaness.coursetable.data.JwAcademicWatch
import com.dshaness.coursetable.data.JwUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 成绩/考试更新检查的协调器：清晨闹钟、打开 App 补查、调试入口共用。
 *
 * 资格和节流在 :core [JwAcademicWatch]；这里只管：同一时刻只跑一次、记尝试/成功、
 * 等手动刷新跑完再开始（不和它抢同一个教务会话）、查到新的怎么告诉用户——
 * App 在前台就弹应用内提示，否则发通知。
 */
class AcademicWatcher(private val context: Context, private val container: AppContainer) {

    enum class Trigger { Scheduled, AppOpen, Debug }

    private val mutex = Mutex()
    private val pending = MutableStateFlow<List<JwAcademicChange>>(emptyList())

    /**
     * App 在前台时查到的新内容，等界面取走（弹「查看」提示）后清空。
     * 用 StateFlow 而不是一次性事件：冷启动时检查可能比界面开始监听还快，事件会丢。
     */
    val announcements: StateFlow<List<JwAcademicChange>> = pending.asStateFlow()

    /** App 界面是否在前台（MainActivity onResume / onPause 维护）。在前台就不发系统通知。 */
    @Volatile var foreground: Boolean = false

    fun consumeAnnouncement() { pending.value = emptyList() }

    suspend fun run(trigger: Trigger): List<JwAcademicChange> {
        if (!mutex.tryLock()) return emptyList()
        try {
            // 手动刷新 / 自动同步课表正在跑：等它结束再查，最多等一分钟，等不到这次就算了。
            withTimeoutOrNull(60_000) { container.jwRunner.state.first { !it.running } } ?: return emptyList()
            val now = System.currentTimeMillis()
            val settings = container.store.current.settings
            val cache = container.jwCache.current
            val saved = container.jwRunner.credentials()
            val go = when (trigger) {
                Trigger.Scheduled -> JwAcademicWatch.shouldRunScheduled(settings, cache, saved != null, now)
                Trigger.AppOpen -> JwAcademicWatch.shouldRun(settings, cache, saved != null, now)
                Trigger.Debug -> JwAcademicWatch.isEligible(settings.jwAcademicNotify, settings.jwAutoLogin, saved != null, cache.loginRejected)
            }
            if (!go) return emptyList()
            // 后台把「教务自动同步」设成维护时，早上和打开 App 时都不自动登录查成绩（调试入口除外）
            if (trigger != Trigger.Debug && !container.management.allows("jw_sync")) return emptyList()
            container.jwCache.setAcademicCheckResult(now, success = false)
            val base = settings.jwBaseUrl.ifBlank { JwUrl.DEFAULT_BASE_URL }
            val check = try {
                container.jwData.checkAcademicUpdates(base, saved, now)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 学校拒绝了密码：:core 已落 loginRejected，之后后台不再登录；其他失败等下次。都不打扰用户。
                return emptyList()
            }
            if (check.success) container.jwCache.setAcademicCheckResult(System.currentTimeMillis(), success = true)
            if (check.changes.isEmpty()) return emptyList()
            if (foreground) {
                pending.value = pending.value + check.changes
            } else {
                AcademicNotifier.post(context, container.jwCache.current.academicFresh)
            }
            return check.changes
        } finally {
            mutex.unlock()
        }
    }
}
