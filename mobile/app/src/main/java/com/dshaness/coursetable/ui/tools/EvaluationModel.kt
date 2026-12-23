package com.dshaness.coursetable.ui.tools

import android.app.Application
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dshaness.coursetable.ScheduleApp
import com.dshaness.coursetable.jw.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal class EvaluationModel(application: Application) : AndroidViewModel(application) {
    private val container = (application as ScheduleApp).container
    private val client = container.jwClient
    var workspace by mutableStateOf<JwEvaluationWorkspace?>(null)
        private set
    val forms = mutableStateMapOf<String, JwEvaluationForm>()
    val answers = mutableStateMapOf<String, Map<String, String>>()
    val comments = mutableStateMapOf<String, String>()
    val notices = mutableStateMapOf<String, String>()
    val finished = mutableStateMapOf<String, Boolean>()
    val blocked = mutableStateMapOf<String, Boolean>()
    var selected by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf("")
        private set
    var progress by mutableStateOf("")
        private set
    private var stopped = false

    val courses get() = workspace?.courses.orEmpty()
    fun halt() { stopped = true }
    fun validation(key: String): String = forms[key]?.validation(answers[key].orEmpty(), comments[key].orEmpty()) ?: "请先读取问卷"
    fun ready() = courses.filter { !it.submitted && finished[it.key] != true && blocked[it.key] != true && validation(it.key).isEmpty() }

    private fun action(block: suspend () -> Unit) {
        if (busy) return
        busy = true; stopped = false; message = ""
        viewModelScope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "教务请求失败，请稍后重试" }
            finally { busy = false; progress = "" }
        }
    }

    fun connect() = action {
        workspace = null; selected = null; forms.clear(); answers.clear(); comments.clear(); notices.clear(); finished.clear(); blocked.clear()
        workspace = client.openEvaluation(container.store.current.settings.jwBaseUrl, container.jwRunner.credentials())
        if (courses.isEmpty()) message = "学校当前没有可评价的课程，开放时间请留意学校通知。"
    }

    private suspend fun load(course: JwEvaluationCourse) {
        val w = workspace ?: return
        val form = client.evaluationQuestions(w, course)
        forms[course.key] = form
        answers[course.key] = form.questions.associate { it.key to it.initial }
        comments[course.key] = form.comment
        notices.remove(course.key)
    }

    fun open(course: JwEvaluationCourse) {
        if (busy) return
        selected = course.key
        if (forms[course.key] == null && !course.submitted && finished[course.key] != true) action { load(course) }
    }

    fun readAll() = action {
        for (course in courses.filter { !it.submitted && forms[it.key] == null && finished[it.key] != true }) {
            if (stopped) break
            progress = "读取 ${course.name} · ${course.teacher}"
            try { load(course) }
            catch (e: CancellationException) { throw e }
            catch (e: JwLoginRequired) { throw e }
            catch (e: Exception) { notices[course.key] = e.message ?: "问卷读取失败" }
        }
    }

    fun fill(key: String, label: String) {
        if (busy) return
        forms[key]?.let { answers[key] = it.fillEmpty(answers[key].orEmpty(), label) }
    }

    fun answer(key: String, question: String, value: String) {
        if (!busy) answers[key] = answers[key].orEmpty() + (question to value)
    }

    /** 只复制题目、顺序、选项标签完全相同的问卷；编号依各老师自己的问卷映射。 */
    fun applyToOthers(key: String) {
        if (busy || validation(key).isNotEmpty()) return
        val source = forms[key] ?: return
        var count = 0
        for ((targetKey, target) in forms) {
            if (key == targetKey || finished[targetKey] == true || blocked[targetKey] == true) continue
            if (source.questions.map { it.title to it.options.map { o -> o.label } } != target.questions.map { it.title to it.options.map { o -> o.label } }) continue
            val mapped = source.questions.zip(target.questions).associate { (from, to) ->
                val value = answers[key]?.get(from.key).orEmpty()
                to.key to if (to.written) value else to.options.firstOrNull { it.label == from.options.firstOrNull { o -> o.id == value }?.label }?.id.orEmpty()
            }
            val comment = comments[key].orEmpty()
            if (target.validation(mapped, comment).isEmpty()) { answers[targetKey] = mapped; comments[targetKey] = comment; count++ }
        }
        message = "已应用到 $count 份相同题目的问卷，请逐位老师检查后再提交。"
    }

    fun write(keys: List<String>, submit: Boolean) = action {
        val w = workspace ?: return@action
        // 在任何写请求之前整批校验；后续遇到失败或不确定立即停止。
        keys.forEach { key -> validation(key).takeIf { it.isNotEmpty() }?.let { throw JwProtocolException(it) } }
        for (key in keys) {
            if (stopped) { message = "已停止后续操作，请检查每门课的结果。"; break }
            val form = forms[key] ?: continue
            progress = "${if (submit) "提交" else "保存"} ${form.course.name} · ${form.course.teacher}"
            val result = client.saveEvaluation(w, form, answers[key].orEmpty(), comments[key].orEmpty(), submit)
            notices[key] = result.message
            blocked[key] = result.uncertain
            if (result.confirmed) {
                if (submit) finished[key] = true
                else {
                    load(form.course)
                    notices[key] = result.message
                }
            }
            if (!result.confirmed || result.uncertain) { message = result.message; break }
        }
    }
}
