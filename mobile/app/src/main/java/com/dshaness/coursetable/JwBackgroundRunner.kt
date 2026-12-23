package com.dshaness.coursetable

import com.dshaness.coursetable.data.JwAutoSync
import com.dshaness.coursetable.data.JwAcademicTerm
import com.dshaness.coursetable.data.JwAcademicWatch
import com.dshaness.coursetable.data.JwCredentials
import com.dshaness.coursetable.data.JwUrl
import com.dshaness.coursetable.jw.JwLoginRequired
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.atomic.AtomicBoolean

/** 统一协议会话的读取协调器；不创建 WebView、不持有 Activity。 */
class JwBackgroundRunner(private val container: AppContainer) {
    enum class Mode { Profile, Sync, Academic }
    data class State(val running: Boolean = false, val mode: Mode? = null, val status: String = "", val step: Int = 0, val stepCount: Int = 0)
    private val mutable = MutableStateFlow(State())
    val state = mutable.asStateFlow()
    private val eventFlow = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events = eventFlow.asSharedFlow()
    private var job: Job? = null
    private var generation = 0
    /** 正在问后台「教务自动同步」开关（最多几秒），期间别再发起一次。 */
    private val askingSwitch = AtomicBoolean(false)

    fun credentials(): JwCredentials? {
        val settings = container.store.current.settings
        if (!settings.jwAutoLogin) return null
        return container.jwCredentials.load()?.takeIf { JwUrl.normalizeBase(it.baseUrl) == JwUrl.normalizeBase(settings.jwBaseUrl) }
    }

    fun refreshProfile() { if (!state.value.running) run(Mode.Profile) }

    fun queryAcademic(term: JwAcademicTerm) {
        if (state.value.running) return
        container.jwCache.selectAcademicTerm(term)
        run(Mode.Academic, term)
    }

    fun maybeAutoSync() {
        if (state.value.running) return
        val settings = container.store.current.settings
        val now = System.currentTimeMillis()
        if (!JwAutoSync.shouldRun(settings, credentials() != null, now)) return
        if (!askingSwitch.compareAndSet(false, true)) return
        // 后台把「教务自动同步」设成维护（学校改版、登录总失败）时不自动登录，免得把账号锁住；
        // 拿不到开关照常同步。手动登录 / 刷新不受影响。
        container.scope.launch(Dispatchers.Main) {
            try {
                if (!container.management.allows("jw_sync") || state.value.running) return@launch
                container.store.setJwAutoSyncResult(now, false)
                run(Mode.Sync)
            } finally { askingSwitch.set(false) }
        }
    }

    fun cancel() {
        generation++
        job?.cancel()
        job = null
        mutable.value = State()
    }

    private fun run(mode: Mode, academicTerm: JwAcademicTerm? = null) {
        val token = ++generation
        val base = container.store.current.settings.jwBaseUrl.ifBlank { JwUrl.DEFAULT_BASE_URL }
        val saved = credentials()
        fun progress(label: String, step: Int, total: Int) { mutable.value = State(true, mode, label, step, total) }
        progress(when (mode) { Mode.Sync -> "正在同步课表…"; Mode.Academic -> "正在读取所选学期…"; Mode.Profile -> "正在读取个人信息…" },
            1, when (mode) { Mode.Sync -> 1; Mode.Academic -> 2; Mode.Profile -> 5 })
        job = container.scope.launch {
            try {
                if (mode == Mode.Sync) {
                    val count = container.jwData.importTimetable(base, saved)
                    if (count == 0) error("未读取到课程，保留原课表")
                    eventFlow.tryEmit("已自动同步 $count 节课")
                } else if (mode == Mode.Academic && academicTerm != null) {
                    var step = 0
                    val refresh = container.jwData.refreshAcademic(base, saved, academicTerm) { progress(it, ++step, 2) }
                    eventFlow.tryEmit(when {
                        refresh.changes.isNotEmpty() -> JwAcademicWatch.title(refresh.changes)
                        refresh.problems.isEmpty() -> "${academicTerm.label}数据已更新"
                        else -> "部分数据未更新，已保留该学期缓存"
                    })
                } else {
                    var step = 0
                    val problems = container.jwData.refreshProfile(base, saved) { label ->
                        progress(label, ++step, 5)
                    }
                    eventFlow.tryEmit(if (problems.isEmpty()) "教务数据已更新" else "部分数据未更新，已保留上次缓存")
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                // 自动同步（Mode.Sync）保持静默：不弹提示；但会话确实过期时也要落标记，
                // 否则「我的」/成绩页会一直以为还登录着，不会提示去重新登录。
                if (e is JwLoginRequired && e.rejected) container.jwCache.setLoginRejected(e.message.orEmpty())
                else if (e is JwLoginRequired) container.jwCache.setSessionExpired(e.message.orEmpty())
                else if (mode != Mode.Sync) container.jwCache.setError(e.message ?: "教务请求失败，请检查网络")
                if (mode != Mode.Sync) eventFlow.tryEmit(e.message ?: "教务请求失败")
            } finally {
                if (generation == token) mutable.value = State()
            }
        }
    }

}
