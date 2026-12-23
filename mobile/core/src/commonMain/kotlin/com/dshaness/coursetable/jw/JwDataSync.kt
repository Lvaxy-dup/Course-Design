package com.dshaness.coursetable.jw

import com.dshaness.coursetable.data.JwAutoSync
import com.dshaness.coursetable.data.JwCacheStore
import com.dshaness.coursetable.data.JwCredentials
import com.dshaness.coursetable.data.JwImportMode
import com.dshaness.coursetable.data.JwProfile
import com.dshaness.coursetable.data.JwAcademicTerm
import com.dshaness.coursetable.data.JwAcademicResult
import com.dshaness.coursetable.data.JwAcademicChange
import com.dshaness.coursetable.data.JwAcademicWatch
import com.dshaness.coursetable.data.JwSessionRecovery
import com.dshaness.coursetable.data.TimetableStore
import com.dshaness.coursetable.parse.JwMenuParser
import com.dshaness.coursetable.parse.JwProfileParser
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.datetime.Clock

/**
 * 登录后的初始化与手动刷新共用读取逻辑；局部接口失败不撤销已成功导入的数据。
 *
 * **会话过期 → 自动重登一次 → 重试原来那次取数**的节流在这里：
 * 每个对外的入口（登录后初始化 / 手动刷新 / 成绩查询 / 自动同步取课表）各建**一份**
 * :core 的 [JwSessionRecovery]，传给同一次读取里的所有协议请求。
 * 所以整次刷新最多自动重登一次，失败不重试（正方 dlsbsdsj 会锁账号）。
 */
class JwDataSync(
    private val client: JwProtocolClient,
    private val store: TimetableStore,
    private val cache: JwCacheStore,
) {
    data class Result(val courseCount: Int?, val problems: List<String>) {
        val summary: String get() = buildString {
            append("登录成功")
            courseCount?.let { append(if (it > 0) "，已自动导入 $it 节课" else "，本学期暂无课程") }
            if (problems.isNotEmpty()) append("；部分数据未更新：" + problems.joinToString("；"))
        }
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun afterLogin(base: String, saved: JwCredentials?, progress: (String) -> Unit): Result {
        client.resetDiagnostics()
        try {
            // 整次「登录后初始化」共用一份节流器：课表 + 个人信息 + 成绩/考试合计最多重登一次。
            val recovery = recoveryFor(saved)
            val problems = mutableListOf<String>()
            progress("登录成功，正在读取并导入课表…")
            val count = part("课表", problems) { importTimetableOnce(base, saved, recovery) }
            problems += refreshProfileOnce(base, saved, recovery, progress)
            if (problems.isNotEmpty()) cache.setError(problems.joinToString("；"))
            return Result(count, problems)
        } catch (e: JwLoginRequired) {
            markLoginRequired(e)
            throw e
        }
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun importTimetable(base: String, saved: JwCredentials?): Int = try {
        // 自动同步**不清诊断**：它可能在用户查看失败现场之前自己跑一次，
        // 清掉就会让「成绩查询失败」的证据消失。诊断环形缓冲会自然淘汰旧记录。
        importTimetableOnce(base, saved, recoveryFor(saved))
    } catch (e: JwLoginRequired) {
        markLoginRequired(e)
        throw e
    }

    private suspend fun importTimetableOnce(base: String, saved: JwCredentials?, recovery: JwSessionRecovery): Int {
        val parsed = client.personalTimetable(base, saved, recovery, readCalendar = !store.current.semester.startDateManuallySet)
        // 课表接口的 xsxx 里也有姓名/学号/班级：个人信息页坏掉时先垫上，别让「我的」页显示「未获取」。
        parsed.student?.let(cache::mergeBasicProfile)
        // 空课表不会把用户原有的课程清空。
        if (parsed.courses.isEmpty()) return 0
        val replace = JwAutoSync.importReplace(store.current.settings.jwLastImportMode)
        store.importSchoolCourses(parsed.courses, replace, parsed.semesterName, parsed.schoolStartDate)
        store.setJwLastImportMode(if (replace) JwImportMode.Replace else JwImportMode.Append)
        store.setJwAutoSyncResult(Clock.System.now().toEpochMilliseconds(), true)
        return parsed.courses.size
    }

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun refreshProfile(base: String, saved: JwCredentials?, progress: (String) -> Unit): List<String> {
        client.resetDiagnostics()
        return try {
            refreshProfileOnce(base, saved, recoveryFor(saved), progress)
        } catch (e: JwLoginRequired) {
            markLoginRequired(e)
            throw e
        }
    }

    private suspend fun refreshProfileOnce(
        base: String,
        saved: JwCredentials?,
        recovery: JwSessionRecovery,
        progress: (String) -> Unit,
    ): List<String> {
        val problems = mutableListOf<String>()
        // 个人信息页回空页：先不用它覆盖缓存，等首页/课表兜底都走完再决定要不要报这句。
        var profilePageEmpty = false
        progress("正在读取个人信息…")
        val profile = part("个人信息", problems) { JwProfileParser.parse(client.html(base, PROFILE, saved, recovery)) }
        if (profile != null) {
            if (!profile.hasContent) {
                profilePageEmpty = true
            } else {
                cache.setProfile(profile.mergedWith(cache.current.profile), Clock.System.now().toEpochMilliseconds())
            }
        }
        progress("正在读取学年学期…")
        val options = part("学年学期", problems) { client.academicOptions(base, saved, recovery) }
        options?.let(cache::setAcademicOptions)
        val selected = cache.current.selectedAcademicTerm ?: options?.current
        if (selected != null) problems += refreshAcademicOnce(base, saved, selected, recovery, progress, quiet = false).problems
        progress("正在读取教务菜单…")
        val home = part("教务菜单", problems) { client.html(base, MENU_PAGE, saved, recovery) }
        home?.let { html ->
            JwMenuParser.parse(html)?.let { if (it.isNotEmpty()) cache.setMenuTitles(it) }
            // 用户反馈：个人信息页也查不了。登录后的教务首页本身就带姓名/学号/班级，
            // 复用同一套「按标签找字段」的解析器，不猜 id/class；读不到就保留已有名片。
            val basic = JwProfileParser.parse(html)
            if (basic.hasContent) cache.mergeBasicProfile(basic)
        }
        profile?.photoPath?.takeIf { it.isNotBlank() }?.let { path ->
            part("头像", problems) { client.photo(base, path, saved, recovery) }?.let(cache::setPhotoBase64)
        }
        // 个人信息页空了，但首页/课表 xsxx 已经能给出姓名/学号/班级：不把这句报给用户，
        // 「我的」页要正常显示基础资料；诊断包里仍然留着那次空响应。
        if (profilePageEmpty && cache.current.profile?.hasContent != true) {
            problems += "个人信息页面没有解析到内容，已保留上次缓存"
        }
        if (problems.isNotEmpty()) cache.setError(problems.joinToString("；"))
        return problems
    }

    /** 读一个学期的结果：没读到的部分 + 和本机相比新出的成绩 / 考试（成绩页据此标「新」）。 */
    data class AcademicRefresh(val problems: List<String>, val changes: List<JwAcademicChange>)

    /** 后台检查的结果：[success] = 至少一个学期的成绩或考试读到了。 */
    data class AcademicCheck(val changes: List<JwAcademicChange>, val success: Boolean)

    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun refreshAcademic(base: String, saved: JwCredentials?, term: JwAcademicTerm, progress: (String) -> Unit): AcademicRefresh {
        client.resetDiagnostics()
        val read = refreshAcademicOnce(base, saved, term, recoveryFor(saved), progress, quiet = false)
        return AcademicRefresh(read.problems, read.changes)
    }

    /**
     * 清晨检查 / 打开 App 补查：先读学校的当前学期，再把 [JwAcademicWatch.termsToWatch] 里几个学期的
     * 成绩和考试各读一遍，返回和本机相比新出的。
     *
     * **静默**：不清诊断（同 [importTimetable]），失败也不往学期结果里写错误——
     * 用户早上打开成绩页，不该因为后台没查成先看到一片红字和展开的诊断面板。
     * 学校**明确拒绝**了登录（密码不对 / 验证码）才落标记，后台从此不再登录，等用户自己重新登录；
     * 重登时断网、会话没建立这类情况只算一次失败的尝试，下次照常查（2026-10-28 模拟器上真碰到过）。
     */
    @Throws(JwLoginRequired::class, JwProtocolException::class, CancellationException::class)
    suspend fun checkAcademicUpdates(base: String, saved: JwCredentials?, nowEpochMs: Long): AcademicCheck = try {
        val recovery = recoveryFor(saved)
        // 学年学期页没读到就用上次记下的当前学期，不为这一步放弃整次检查。
        val options = part("学年学期", mutableListOf()) { client.academicOptions(base, saved, recovery) }
        options?.let(cache::setAcademicOptions)
        val current = options?.current ?: cache.current.currentAcademicTerm ?: JwAcademicTerm.at(nowEpochMs)
        val reads = JwAcademicWatch.termsToWatch(current, nowEpochMs).map { term ->
            refreshAcademicOnce(base, saved, term, recovery, {}, quiet = true)
        }
        AcademicCheck(reads.flatMap { it.changes }, reads.any { it.loaded })
    } catch (e: JwLoginRequired) {
        if (e.rejected) cache.setLoginRejected(e.message.orEmpty())
        throw e
    }

    private class AcademicRead(val problems: List<String>, val changes: List<JwAcademicChange>, val loaded: Boolean)

    private suspend fun refreshAcademicOnce(
        base: String,
        saved: JwCredentials?,
        term: JwAcademicTerm,
        recovery: JwSessionRecovery,
        progress: (String) -> Unit,
        quiet: Boolean,
    ): AcademicRead {
        val problems = mutableListOf<String>()
        val old = cache.current.academicResults.firstOrNull { it.term == term }
        progress("正在读取${term.label}成绩…")
        val grades = part("成绩", problems) { client.tables(base, saved, exams = false, selectedTerm = term, recovery = recovery) }
        progress("正在读取考试安排…")
        val exams = part("考试", problems) { client.tables(base, saved, exams = true, selectedTerm = term, recovery = recovery) }
        val changes = JwAcademicWatch.diff(old, grades, exams)
        val result = JwAcademicResult(term, grades ?: old?.grades.orEmpty(), exams ?: old?.exams.orEmpty(),
            if (grades != null || exams != null) Clock.System.now().toEpochMilliseconds() else old?.updatedAtEpochMs ?: 0L,
            when {
                !quiet -> problems.joinToString("；")
                problems.isEmpty() -> ""
                else -> old?.error.orEmpty()
            },
            gradesLoaded = grades != null || JwAcademicWatch.gradesKnown(old),
            examsLoaded = exams != null || JwAcademicWatch.examsKnown(old))
        val loaded = grades != null || exams != null
        // 后台检查一样都没读到（断网 / 学校在维护）：什么都不写，也不去动登录状态。
        if (!quiet) cache.setAcademicResult(result) else if (loaded) cache.setAcademicResultQuietly(result)
        if (loaded) cache.clearLoginRejected()
        cache.addAcademicFresh(changes)
        return AcademicRead(problems, changes, loaded)
    }

    /** 学校明确拒绝登录 → 另记一笔（后台检查据此停手）；其他情况只算会话过期。 */
    private fun markLoginRequired(e: JwLoginRequired) {
        if (e.rejected) cache.setLoginRejected(e.message.orEmpty()) else cache.setSessionExpired(e.message.orEmpty())
    }

    /**
     * 一次读取共用一份节流器：**有已保存凭据、或进程内已经登录过**才允许自动重登。
     * 两者都没有时 [JwSessionRecovery] 直接给 GIVE_UP —— 不提交任何密码。
     */
    private fun recoveryFor(saved: JwCredentials?): JwSessionRecovery =
        JwSessionRecovery(hasCredentials = saved != null || client.hasSession)

    private suspend fun <T> part(label: String, problems: MutableList<String>, block: suspend () -> T): T? = try { block() }
    catch (e: CancellationException) { throw e }
    catch (e: JwLoginRequired) { throw e }
    catch (e: Exception) { problems += "$label：${e.message ?: "网络不可用"}"; null }

    /**
     * 个人信息页只解析出一部分时，用缓存里已有的字段补空缺（例如 xsxx 兜底的学号/班级）。
     * 学号明确不同（换账号）就**不合并**，免得把上一个人的名片带过来。
     */
    private fun JwProfile.mergedWith(old: JwProfile?): JwProfile {
        if (old == null) return this
        if (studentId.isNotBlank() && old.studentId.isNotBlank() && studentId != old.studentId) return this
        return copy(
            name = name.ifBlank { old.name },
            studentId = studentId.ifBlank { old.studentId },
            college = college.ifBlank { old.college },
            major = major.ifBlank { old.major },
            className = className.ifBlank { old.className },
            groups = if (groups.any { group -> group.fields.any { it.value.isNotBlank() } }) groups else old.groups,
            photoPath = photoPath.ifBlank { old.photoPath },
        )
    }

    companion object {
        const val PROFILE = "/xsxxxggl/xsgrxxwh_cxXsgrxx.html"
        /** 登录后的教务首页：除了菜单，也带姓名/学号/班级等基本信息。 */
        const val MENU_PAGE = "/xtgl/index_initMenu.html"
    }
}
