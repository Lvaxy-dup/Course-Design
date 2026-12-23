package com.dshaness.coursetable.ui.tools

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dshaness.coursetable.ScheduleApp
import com.dshaness.coursetable.jw.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 选课助手的页面状态与流程（界面在 SelectionScreen / SelectionParts）。
 *
 * 放在 ViewModel 里：切深色模式、调字体、旋转屏幕会重建页面，清单和正在进行的尝试不能因此丢掉
 * （首版放在 remember 里，一切深色清单就没了）。仍然**只在内存**：不落盘，App 进程结束就没；
 * 重新读取选课条件会清空清单。离开工具 / 切到后台 / 锁屏照旧停止后续尝试（由界面调用 [halt]）。
 */
internal class SelectionModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as ScheduleApp).container
    private val client = container.jwClient

    var workspace by mutableStateOf<JwSelectionContext?>(null)
        private set
    var category by mutableStateOf<JwSelectionCategory?>(null)
        private set
    var courses by mutableStateOf(emptyList<JwSelectionCourse>())
        private set
    var expanded by mutableStateOf<String?>(null)
        private set
    val offers = mutableStateMapOf<String, List<JwSelectionOffer>>()
    var chosen by mutableStateOf(emptyList<JwSelectionChosen>())
        private set
    var chosenNote by mutableStateOf("")
        private set
    val plans = mutableStateListOf<JwSelectionPlan>()
    /** 按课程记最近一次尝试的结果。 */
    val results = mutableStateMapOf<String, JwSelectionAttempt>()
    val logs = mutableStateListOf<String>()
    var busy by mutableStateOf(false)
        private set
    var running by mutableStateOf(false)
        private set
    var round by mutableIntStateOf(0)
        private set
    var countdown by mutableIntStateOf(0)
        private set
    var message by mutableStateOf("")
        private set
    var status by mutableStateOf("")
        private set
    // 页面上的选择也放这里，重建后停在原来的栏和弹窗
    var tab by mutableIntStateOf(0)
    var search by mutableStateOf("")
    var confirm by mutableStateOf<List<JwSelectionPlan>?>(null)
    var automatic by mutableStateOf(false)

    /** 界面每次组合时更新：底部提示、选上时震动。 */
    var onMessage: (String) -> Unit = {}
    var onConfirmed: () -> Unit = {}

    private var stop = true
    private var permit: JwSelectionPermit? = null

    val available: Boolean get() = workspace?.open == true
    val pending: List<JwSelectionPlan> get() = plans.filter { results[it.courseId]?.result?.retryable ?: true }

    fun halt() { stop = true; permit?.cancel() }

    override fun onCleared() { halt() }

    private fun action(block: suspend () -> Unit) {
        if (busy || running) return
        busy = true
        viewModelScope.launch {
            try { message = ""; block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "教务请求失败，请稍后重试" }
            finally { busy = false }
        }
    }

    private suspend fun refreshChosen(w: JwSelectionContext) {
        try { chosen = client.selectionChosen(w); chosenNote = "" }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { chosenNote = "已选列表暂时读不到，冲突提醒只对比清单里的课。" }
    }

    fun readCategory(c: JwSelectionCategory) = action {
        courses = emptyList(); expanded = null; category = c
        courses = client.selectionCourses(workspace ?: return@action, c)
        if (courses.isEmpty()) message = "当前类别暂无可选课程。"
    }

    fun connect() = action {
        workspace = null; category = null; courses = emptyList(); expanded = null; offers.clear()
        chosen = emptyList(); chosenNote = ""
        plans.clear(); results.clear(); logs.clear()
        val w = client.openSelection(container.store.current.settings.jwBaseUrl, container.jwRunner.credentials())
        workspace = w
        if (w.open) {
            refreshChosen(w)
            val first = w.categories.first()
            category = first
            courses = client.selectionCourses(w, first)
        }
    }

    fun toggle(course: JwSelectionCourse) {
        if (expanded == course.id) { expanded = null; return }
        expanded = course.id
        if (offers[course.id] == null) action {
            val list = client.selectionSections(workspace ?: return@action, course)
            offers[course.id] = list
            if (list.isEmpty()) message = "《${course.name}》当前没有可选教学班。"
        }
    }

    fun clashesOf(offer: JwSelectionOffer): List<JwSelectionClash> = JwSelectionPlanner.clashes(offer, chosen, plans)

    fun planOf(courseId: String): JwSelectionPlan? = plans.firstOrNull { it.courseId == courseId }

    /** 改了志愿就清掉这门课上次的结果，免得显示和现在的志愿对不上。 */
    fun replacePlan(courseId: String, plan: JwSelectionPlan?) {
        val i = plans.indexOfFirst { it.courseId == courseId }
        if (i < 0) return
        if (plan == null) plans.removeAt(i) else plans[i] = plan
        results.remove(courseId)
    }

    fun addChoice(offer: JwSelectionOffer) {
        val plan = planOf(offer.courseId)
        val warn = if (clashesOf(offer).isNotEmpty()) "，注意时间冲突" else ""
        when {
            plan == null && plans.size >= JwSelectionPolicy.MAX_QUEUE -> onMessage("清单最多放 ${JwSelectionPolicy.MAX_QUEUE} 门课")
            plan == null -> { plans.add(JwSelectionPlan(listOf(offer))); onMessage("已加入清单：${offer.name}$warn") }
            else -> plan.adding(offer)?.let {
                replacePlan(offer.courseId, it)
                onMessage("已设为第 ${it.choices.size} 志愿：${offer.teacher.ifBlank { "这个班" }}$warn")
            } ?: onMessage("每门课最多 ${JwSelectionPolicy.MAX_CHOICES} 个志愿")
        }
    }

    fun removeChoice(offer: JwSelectionOffer) { planOf(offer.courseId)?.let { replacePlan(offer.courseId, it.removing(offer)) } }

    fun promote(offer: JwSelectionOffer) { planOf(offer.courseId)?.let { replacePlan(offer.courseId, it.promoting(offer)) } }

    fun execute(targets: List<JwSelectionPlan>, repeat: Boolean, active: Boolean) {
        val w = workspace ?: return
        if (busy || running || !active) return
        stop = false; running = true; round = 0; countdown = 0; permit = JwSelectionPermit()
        viewModelScope.launch {
            var gotOne = false
            try {
                val rounds = if (repeat) JwSelectionPolicy.MAX_ROUNDS else 1
                for (r in 1..rounds) {
                    if (stop) break
                    round = r
                    for (plan in targets) {
                        if (stop) break
                        val prior = results[plan.courseId]
                        if (prior != null && !prior.result.retryable) continue
                        status = "正在核对 ${plan.name}"
                        // 已发出的写请求即使离开页面也要等它回来并核实，不能半路丢掉。
                        val attempt = withContext(NonCancellable) { client.enrollChoices(w, plan.choices, permit) }
                        results[plan.courseId] = attempt
                        val who = attempt.offer?.let { o -> " · 第 ${plan.rank(o)} 志愿" }.orEmpty()
                        logs.add(0, "第 $r 轮 · ${plan.name}$who · ${attempt.result.message}")
                        while (logs.size > 20) logs.removeAt(logs.lastIndex)
                        val picked = attempt.offer
                        if (attempt.result.confirmed && picked != null) {
                            gotOne = true
                            onConfirmed()
                            // 学校已核实选上：状态卡先 +1，整轮结束后再以学校已选列表为准
                            if (chosen.none { it.courseId == picked.courseId }) chosen = chosen + JwSelectionChosen(
                                picked.courseId, picked.id, picked.name, picked.teacher, picked.schedule, picked.location, picked.credits)
                        }
                        if (!attempt.result.confirmed && !attempt.result.retryable) { stop = true; break }
                    }
                    if (stop || targets.all { results[it.courseId]?.result?.confirmed == true }) break
                    if (r < rounds) for (left in JwSelectionPolicy.INTERVAL_SECONDS downTo 1) {
                        if (stop) break
                        countdown = left
                        delay(1000)
                    }
                    countdown = 0
                }
                if (stop) onMessage("尝试已停止，已发出的请求会保留核实结果")
                if (gotOne) {
                    refreshChosen(w)
                    onMessage("选上了！到「我的」刷新一下课表")
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "请求失败，已停止自动尝试" }
            finally { running = false; stop = true; countdown = 0; status = "" }
        }
    }
}
