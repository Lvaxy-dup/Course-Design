package com.dshaness.coursetable.ui

import android.app.Application
import android.net.Uri
import android.os.Build
import android.webkit.CookieManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dshaness.coursetable.AppContainer
import com.dshaness.coursetable.BuildConfig
import com.dshaness.coursetable.JwBackgroundRunner
import com.dshaness.coursetable.JwDiagnosticsExport
import com.dshaness.coursetable.ScheduleApp
import com.dshaness.coursetable.academic.AcademicNotifier
import com.dshaness.coursetable.academic.AcademicWatcher
import com.dshaness.coursetable.assistant.HandbookChat
import com.dshaness.coursetable.assistant.AssistantPermissions
import com.dshaness.coursetable.assistant.isAssistantJwConnected
import com.dshaness.coursetable.data.AppSettings
import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.data.CourseAdjustment
import com.dshaness.coursetable.data.FriendData
import com.dshaness.coursetable.data.JwCache
import com.dshaness.coursetable.data.JwAcademicChange
import com.dshaness.coursetable.data.JwAcademicTerm
import com.dshaness.coursetable.data.OrgData
import com.dshaness.coursetable.data.OrgMember
import com.dshaness.coursetable.data.OrgMemberImport
import com.dshaness.coursetable.data.Organization
import com.dshaness.coursetable.data.Semester
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.parse.PdfParseResult
import com.dshaness.coursetable.parse.CourseParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 导入页的状态机：选文件 → 解析中 → 预览 → 确认写入。 */
data class ImportUiState(
    val parsing: Boolean = false,
    val sourceName: String = "",
    val result: PdfParseResult? = null,
    val error: String? = null,
) {
    val hasPreview: Boolean get() = result != null && result.courses.isNotEmpty()
}

class AppViewModel(application: Application) : AndroidViewModel(application) {

    private val container: AppContainer
        get() = (getApplication() as ScheduleApp).container

    val data: StateFlow<TimetableData> = container.store.data
    val management get() = container.management

    val assistant by lazy {
        HandbookChat(container.handbookClient, viewModelScope, container.assistantTools, container.assistantPermissions)
    }
    val assistantPermissions by lazy { container.assistantPermissions.state }

    suspend fun updateAssistantPermissions(transform: (AssistantPermissions) -> AssistantPermissions) =
        withContext(Dispatchers.IO) { container.assistantPermissions.update(transform) }

    suspend fun assistantJwConnected(): Boolean = withContext(Dispatchers.IO) { isAssistantJwConnected(container) }

    /** 「我的」页的离线缓存（个人信息 / 成绩 / 考试 / 头像）。 */
    val jwCache: StateFlow<JwCache> = container.jwCache.data

    /** 「我的组织」：组织 + 扫进来的成员课表（全部本机、离线）。 */
    val orgs: StateFlow<OrgData> = container.orgStore.data

    fun createOrg(name: String): Organization? =
        container.orgStore.createOrganization(name, System.currentTimeMillis())

    fun deleteOrg(id: String) = container.orgStore.deleteOrganization(id)

    fun addOrgMember(orgId: String, member: OrgMember): OrgMemberImport? =
        container.orgStore.addMember(orgId, member, System.currentTimeMillis())

    fun removeOrgMember(orgId: String, memberId: String) =
        container.orgStore.removeMember(orgId, memberId)

    fun setOrgSelfIdentity(name: String, className: String) =
        container.orgStore.setSelfIdentity(name, className)

    /** 「好友课表」：扫码加进来的同学，课表页切换着看（全部本机、离线）。 */
    val friends: StateFlow<FriendData> = container.friendStore.data

    fun addFriend(member: OrgMember): OrgMemberImport? =
        container.friendStore.add(member, System.currentTimeMillis())

    fun removeFriend(id: String) = container.friendStore.remove(id)
    val ranking = container.ranking.state
    fun refreshRanking() {
        if (ranking.value.busy || management.maintenance("ranking") != null) return
        viewModelScope.launch { container.ranking.refresh(container.jwRunner.credentials()) }
    }

    val charging = container.charging.state

    /** 进充电页 / 回到前台时自动查（有节流）；点刷新按钮时 [force]。 */
    fun refreshCharging(force: Boolean = false) {
        if (management.maintenance("charging") != null) return
        viewModelScope.launch { container.charging.refresh(force) }
    }

    /** 「我的」页取数 / 课表自动同步的进度（内联显示在「我的」页里）。 */
    val jwRun: StateFlow<JwBackgroundRunner.State> = container.jwRunner.state

    /** 后台任务的一次性轻提示（自动同步成功 / 手动刷新结果）。 */
    val jwEvents: SharedFlow<String> = container.jwRunner.events

    /**
     * 「我的」页点「刷新」：无页面后台取数，进度走 [jwRun]，结果写进缓存。
     * 所有请求共用协议层会话。
     */
    fun refreshJw() = container.jwRunner.refreshProfile()

    fun queryAcademic(term: JwAcademicTerm) = container.jwRunner.queryAcademic(term)

    /** 打开 App / 进「我的」时试一次自动同步（节流 + 资格判定都在 runner 里）。 */
    fun maybeAutoSyncJw() = container.jwRunner.maybeAutoSync()

    /** 页面退出时取消未完成的后台读取。 */
    fun cancelJwRunner() = container.jwRunner.cancel()

    /** 打开 App / 回到前台时补查一次成绩/考试更新（资格 + 节流在 :core JwAcademicWatch）。 */
    fun maybeCheckAcademic() {
        container.scope.launch { container.academicWatcher.run(AcademicWatcher.Trigger.AppOpen) }
    }

    /** App 在前台时查到的新成绩 / 考试（界面弹「查看」提示，取走后调 [consumeAcademicAnnouncement]）。 */
    val academicAnnouncements: StateFlow<List<JwAcademicChange>> = container.academicWatcher.announcements

    fun consumeAcademicAnnouncement() = container.academicWatcher.consumeAnnouncement()

    /** MainActivity onResume / onPause：App 在前台时查到新内容只弹应用内提示，不发系统通知。 */
    fun setForeground(visible: Boolean) { container.academicWatcher.foreground = visible }

    /** 点通知 / 提示里的「查看」：成绩页切到有新内容的学期（不止一个时取最新的那个）。 */
    fun focusFreshAcademicTerm() {
        val term = container.jwCache.current.academicFresh.map { it.term }
            .maxWithOrNull(compareBy<JwAcademicTerm>({ it.year }, { it.semester })) ?: return
        container.jwCache.selectAcademicTerm(term)
    }

    /** 在成绩页看过这一学期：清掉「新」标记，通知也撤掉（用户已经打开 App 看过了）。 */
    fun markAcademicSeen(term: JwAcademicTerm) {
        container.jwCache.clearAcademicFresh(term)
        AcademicNotifier.cancel(getApplication())
    }

    /** 失败现场的诊断文本（:core 生成；不含账号 / 密码 / Cookie 值）。 */
    fun jwDiagnosticsText(): String = container.jwClient.diagnosticsText()

    /** 把最近一次读取的诊断写成 txt（noBackupFilesDir），返回文件给界面分享。 */
    fun exportJwDiagnostics(): File? = JwDiagnosticsExport.write(
        getApplication(),
        container.jwClient.diagnosticsBundleText(
            listOf(
                "应用：徐小助 " + BuildConfig.VERSION_NAME + "（" + BuildConfig.VERSION_CODE + "）",
                "系统：Android " + Build.VERSION.RELEASE + "（API " + Build.VERSION.SDK_INT + "）/ " +
                    Build.MANUFACTURER + " " + Build.MODEL,
            ),
        ),
    )

    private val _import = MutableStateFlow(ImportUiState())
    val import: StateFlow<ImportUiState> = _import.asStateFlow()

    // ------------------------------------------------------------ 课程编辑

    fun upsertCourse(course: Course, applyReminderToSameName: Boolean = false) =
        container.store.upsertCourse(course, applyReminderToSameName)

    fun deleteCourse(id: String) = container.store.deleteCourse(id)

    fun clearCourses() = container.store.clearCourses()

    // 只改某一周（调课 / 停课）：单独存，自动同步不覆盖（CourseAdjustment.kt）
    fun moveCourseInWeek(source: Course, week: Int, toWeekday: Int, toStartPeriod: Int, toWeek: Int = week) =
        container.store.moveCourseInWeek(source, week, toWeekday, toStartPeriod, toWeek)

    fun cancelCourseInWeek(source: Course, week: Int) = container.store.cancelCourseInWeek(source, week)

    fun restoreCourseInWeek(source: Course, week: Int) = container.store.restoreCourseInWeek(source, week)

    fun setWeekAdjustment(source: Course, week: Int, adjustment: CourseAdjustment?) =
        container.store.setWeekAdjustment(source, week, adjustment)

    // ------------------------------------------------------------ 「我的」页

    fun clearJwCache() = container.jwCache.clear()

    /**
     * 退出教务登录：清协议会话、网页 Cookie、已保存的账号密码和本机缓存。
     * **不动课表**。CookieManager 必须在主线程调。
     */
    fun logoutJw() {
        container.ranking.clear()
        container.jwRunner.cancel()
        container.jwCredentials.clear()
        container.store.setJwAutoLogin(false)
        container.jwCache.clear()
        AcademicNotifier.cancel(getApplication())
        viewModelScope.launch(Dispatchers.Main) {
            container.jwClient.clear()
            val cookies = CookieManager.getInstance()
            cookies.removeAllCookies(null)
            cookies.flush()
        }
    }

    // ------------------------------------------------------------ 学期设置

    fun updateSemester(transform: (Semester) -> Semester) = container.store.updateSemester(transform)

    fun setSemesterStartDate(isoDate: String) = container.store.setSemesterStartDate(isoDate)

    fun updateSettings(transform: (AppSettings) -> AppSettings) = container.store.updateSettings(transform)

    /** 把选中的图片复制进应用目录，之后就不依赖相册的临时授权了。 */
    fun setBackgroundImage(uri: Uri) {
        viewModelScope.launch(Dispatchers.Default) {
            val app = getApplication<Application>()
            // 文件名带时间戳：换图之后文件名跟着变，界面和主题色才知道要重新读
            // （固定文件名的话，produceState 的 key 没变，会一直显示旧图）
            val name = BACKGROUND_FILE_PREFIX + System.currentTimeMillis() + ".jpg"
            val target = File(app.filesDir, name)
            val ok = runCatching {
                app.contentResolver.openInputStream(uri)?.use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                } != null
            }.getOrDefault(false)
            if (ok) {
                val previous = container.store.data.value.settings.backgroundImage
                if (previous.isNotBlank() && previous != name) {
                    File(app.filesDir, previous).delete()
                }
                container.store.updateSettings { it.copy(backgroundImage = name) }
            }
        }
    }

    fun clearBackgroundImage() {
        viewModelScope.launch(Dispatchers.Default) {
            val previous = container.store.data.value.settings.backgroundImage
            if (previous.isNotBlank()) {
                File(getApplication<Application>().filesDir, previous).delete()
            }
            container.store.updateSettings { it.copy(backgroundImage = "") }
        }
    }

    // ---------------------------------------------------------------- 导入

    fun importPdf(uri: Uri) {
        _import.value = ImportUiState(parsing = true, sourceName = uri.lastPathSegment.orEmpty())
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.Default) {
                runCatching { container.pdfReader.read(uri) }
            }
            _import.value = outcome.fold(
                onSuccess = { result ->
                    ImportUiState(
                        parsing = false,
                        sourceName = uri.lastPathSegment.orEmpty(),
                        result = result,
                        error = if (result.isEmpty) "没能从这份 PDF 里识别出课程" else null,
                    )
                },
                onFailure = { error ->
                    ImportUiState(parsing = false, error = error.message ?: "解析失败")
                },
            )
        }
    }

    /** 粘贴文本导入：走和 PDF 一样的预览 → 确认流程。 */
    fun importText(raw: String) {
        val text = raw.trim()
        if (text.isEmpty()) return
        _import.value = ImportUiState(parsing = true, sourceName = "粘贴的文本")
        viewModelScope.launch {
            val courses = withContext(Dispatchers.Default) { CourseParser.parseFreeText(text) }
            _import.value = ImportUiState(
                parsing = false,
                sourceName = "粘贴的文本",
                result = PdfParseResult(courses),
                error = if (courses.isEmpty()) {
                    "这段文字里没找到「(1-2节)」这样的节次标记"
                } else {
                    null
                },
            )
        }
    }

    /** 把 PDF / 粘贴文本预览里的课程写进课表；教务导入由 JwDataSync 直接处理。 */
    fun commitImport(replace: Boolean): Int {
        val courses = _import.value.result?.courses.orEmpty()
        if (courses.isEmpty()) return 0
        container.store.importCourses(courses, replace)
        _import.value = ImportUiState()
        return courses.size
    }

    fun dismissImport() {
        _import.value = ImportUiState()
    }

    private companion object {
        const val BACKGROUND_FILE_PREFIX = "timetable_background_"
    }
}
