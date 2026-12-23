package com.dshaness.coursetable.ui.profile

import com.dshaness.coursetable.data.OrgMember
import com.dshaness.coursetable.data.Semester
import com.dshaness.coursetable.jw.JwClassOption
import com.dshaness.coursetable.jw.JwClassOptions
import com.dshaness.coursetable.jw.JwClassQuery
import com.dshaness.coursetable.jw.JwClassSchedule
import com.dshaness.coursetable.jw.JwLoginRequired
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 班级导入的网络能力。生产实现包 [com.dshaness.coursetable.jw.JwProtocolClient]，
 * 测试实现直接返回 fixture；[ClassImportFlow] 不知道 HTTP、Cookie 或 Compose。
 */
internal interface ClassImportGateway {
    suspend fun options(): JwClassOptions
    suspend fun majors(query: JwClassQuery): List<JwClassOption>
    suspend fun classes(query: JwClassQuery): List<JwClassOption>
    suspend fun schedule(query: JwClassQuery, classId: String): JwClassSchedule
}

/** 保存一位班级成员的结果；UI 只负责把这个结果翻译成自己的提示条。 */
internal data class ClassImportOutcome(
    val success: Boolean,
    val title: String,
    val message: String,
    val notice: String = title,
)

/** 保存接缝：好友和组织各自提供自己的实现。 */
internal fun interface ClassImportSink {
    fun save(member: OrgMember): ClassImportOutcome
}

/**
 * 班级导入的界面状态。筛选、搜索、预览、错误和确认卡都在这一个状态里，
 * 页面只渲染它，不再自己维护请求顺序。
 */
internal data class ClassImportState(
    val options: JwClassOptions? = null,
    val year: Int = 0,
    val term: Int = 1,
    val department: String = "",
    val grade: String = "",
    val campus: String = "",
    val majors: List<JwClassOption> = emptyList(),
    val major: String = "",
    val classes: List<JwClassOption> = emptyList(),
    val selected: JwClassOption? = null,
    val search: String = "",
    val name: String = "",
    val preview: JwClassSchedule? = null,
    val busy: Boolean = false,
    val message: String = "",
    val sheetOpen: Boolean = false,
    val previewError: String = "",
    val previewNeedsLogin: Boolean = false,
    val saveError: String = "",
    val filtersExpanded: Boolean = true,
)

/**
 * 一个深模块：把「读取筛选条件 → 联动专业/班级 → 预览 → 保存」的顺序、
 * 缓存、登录过期和错误处理收在一个接口后面。页面只调用命令和读 [state]。
 */
internal class ClassImportFlow(
    private val gateway: ClassImportGateway,
    private val sink: ClassImportSink,
    private val semester: () -> Semester,
    private val rememberedQuery: () -> JwClassQuery?,
    private val persistQuery: (JwClassQuery) -> Unit,
    private val onLoginRequired: (JwLoginRequired) -> Unit,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(ClassImportState())
    val state: StateFlow<ClassImportState> = _state.asStateFlow()

    /** 上次记住的专业，只在首次联动时尝试还原一次。 */
    private var pendingMajor = ""

    fun load() = run {
        val loaded = gateway.options()
        val remembered = rememberedQuery()
        val year = remembered?.year?.takeIf { it > 0 } ?: loaded.term.year
        val term = remembered?.semester ?: loaded.term.semester
        val department = loaded.departments.firstOrNull { it.id == remembered?.department }?.id
            ?: loaded.departments.first().id
        val grade = loaded.grades.firstOrNull { it.id == remembered?.grade }?.id
            ?: loaded.grades.first().id
        val campus = loaded.campuses.firstOrNull { it.id == remembered?.campus }?.id ?: ""
        pendingMajor = remembered?.major.orEmpty()
        _state.update {
            it.copy(
                options = loaded, year = year, term = term, department = department,
                grade = grade, campus = campus, filtersExpanded = true,
            )
        }
        fetchMajorsAndClasses()
    }

    fun setYear(value: Int) {
        _state.update { it.copy(year = value) }
        cascade()
    }

    fun setTerm(value: Int) {
        _state.update { it.copy(term = value) }
        cascade()
    }

    fun setDepartment(value: String) {
        _state.update { it.copy(department = value) }
        cascade()
    }

    fun setGrade(value: String) {
        _state.update { it.copy(grade = value) }
        cascade()
    }

    fun setCampus(value: String) {
        _state.update { it.copy(campus = value) }
        cascade()
    }

    fun setMajor(value: String) {
        _state.update {
            it.copy(major = value, classes = emptyList(), selected = null, preview = null, search = "")
        }
        loadClasses()
    }

    fun setSearch(value: String) = _state.update { it.copy(search = value) }

    fun setName(value: String) = _state.update {
        it.copy(name = value.take(40), saveError = "")
    }

    fun toggleFilters() = _state.update { it.copy(filtersExpanded = !it.filtersExpanded) }

    fun dismissSheet() = _state.update { it.copy(sheetOpen = false) }

    fun selectClass(chosen: JwClassOption) {
        val current = _state.value
        if (current.selected?.id == chosen.id && current.preview != null) {
            _state.update { it.copy(sheetOpen = true) }
            return
        }
        if (current.busy) return
        _state.update {
            it.copy(
                selected = chosen,
                name = if (it.selected?.id == chosen.id) it.name else "",
                preview = null, previewError = "", previewNeedsLogin = false, saveError = "",
                sheetOpen = true,
            )
        }
        run(fail = { error ->
            _state.update {
                it.copy(
                    previewError = error.message ?: "读取失败，请重试",
                    previewNeedsLogin = error is JwLoginRequired,
                )
            }
        }) {
            val query = query()
            val schedule = gateway.schedule(query, chosen.id)
            _state.update { it.copy(preview = schedule) }
        }
    }

    fun retryPreview() {
        _state.value.selected?.let(::selectClass)
    }

    /** 同步保存；返回 null 表示没有可保存内容或正在忙。 */
    fun save(): ClassImportOutcome? {
        val current = _state.value
        val schedule = current.preview ?: return null
        if (current.busy || (schedule.courses.isEmpty() && schedule.timeUnconfirmed.isEmpty())) return null
        val outcome = sink.save(schedule.member(current.name, semester()))
        if (!outcome.success) {
            _state.update { it.copy(saveError = outcome.title + "：" + outcome.message) }
            return outcome
        }
        persistQuery(query())
        _state.update { it.copy(sheetOpen = false) }
        return outcome
    }

    private fun cascade() = run {
        fetchMajorsAndClasses()
    }

    private suspend fun fetchMajorsAndClasses() {
        _state.update {
            it.copy(
                majors = emptyList(), major = "", classes = emptyList(), selected = null,
                preview = null, search = "", message = "",
            )
        }
        val loadedMajors = gateway.majors(query())
        if (loadedMajors.isEmpty()) {
            _state.update { it.copy(message = "该院系和年级未返回专业，请调整院系或年级") }
            return
        }
        val major = loadedMajors.firstOrNull { it.id == pendingMajor }?.id ?: loadedMajors.first().id
        pendingMajor = ""
        _state.update { it.copy(majors = loadedMajors, major = major) }
        loadClassesNow()
    }

    private fun loadClasses() = run {
        loadClassesNow()
    }

    private suspend fun loadClassesNow() {
        _state.update {
            it.copy(classes = emptyList(), selected = null, preview = null, search = "")
        }
        val loaded = gateway.classes(query())
        if (loaded.isEmpty()) {
            _state.update { it.copy(message = "没有找到班级，请调整院系、年级或专业") }
        } else {
            _state.update { it.copy(classes = loaded, filtersExpanded = false) }
        }
    }

    private fun query() = JwClassQuery(
        year = _state.value.year,
        semester = _state.value.term,
        grade = _state.value.grade,
        department = _state.value.department,
        major = _state.value.major,
        campus = _state.value.campus,
    )

    private fun run(fail: (Exception) -> Unit = { error ->
        _state.update { it.copy(message = error.message ?: "读取失败，请重试") }
    }, action: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, message = "") }
        scope.launch {
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (error is JwLoginRequired) onLoginRequired(error)
                fail(error)
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }
}
