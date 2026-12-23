package com.dshaness.coursetable.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json

/**
 * 「我的」页数据的本地缓存（离线可看）。
 *
 * 和 TimetableStore 一样走 [TextFileStore] 这条缝：安卓落在 filesDir，iOS 落在 Documents。
 * **单独一个文件**（jw_cache.json），不和 timetable.json 混在一起——
 * 「清除本机缓存」只清这一份，课表不动。
 *
 * 里面的内容是用户真实个人信息，所以文件本身不能被备份/导出（平台侧负责，见 HANDOFF）。
 */
class JwCacheStore(private val file: TextFileStore) {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val _data = MutableStateFlow(load())
    val data: StateFlow<JwCache> = _data.asStateFlow()

    val current: JwCache get() = _data.value

    private fun load(): JwCache = runCatching {
        if (!file.exists) return@runCatching JwCache()
        json.decodeFromString(JwCache.serializer(), file.readText())
    }.getOrElse { JwCache() }

    private fun persist(data: JwCache) {
        runCatching { file.writeText(json.encodeToString(JwCache.serializer(), data)) }
    }

    fun update(transform: (JwCache) -> JwCache) {
        val next = transform(_data.value)
        if (next == _data.value) return
        _data.value = next
        persist(next)
    }

    fun setProfile(profile: JwProfile, epochMs: Long) = update {
        it.copy(profile = profile, updatedAtEpochMs = epochMs, lastError = "", sessionExpired = false, loginRejected = false)
    }

    /**
     * 课表接口顺带带回的基本信息（xsxx）：只补空缺字段，**不覆盖**个人信息页已经读到的内容，
     * 也不改「上次更新」时间/错误状态。这样个人信息页坏掉时，名片仍然有姓名/学号/班级可显示。
     */
    fun mergeBasicProfile(basic: JwProfile) = update { cache ->
        val current = cache.profile
        if (current == null) return@update cache.copy(profile = basic)
        // 换了账号（学号明确不同）时不能把上一个人的姓名/班级留下来，直接用新的兜底名片。
        if (current.studentId.isNotBlank() && basic.studentId.isNotBlank() && current.studentId != basic.studentId) {
            return@update cache.copy(profile = basic)
        }
        val merged = current.copy(
            name = current.name.ifBlank { basic.name },
            studentId = current.studentId.ifBlank { basic.studentId },
            college = current.college.ifBlank { basic.college },
            major = current.major.ifBlank { basic.major },
            className = current.className.ifBlank { basic.className },
            groups = if (current.groups.any { group -> group.fields.any { it.value.isNotBlank() } }) {
                current.groups
            } else {
                basic.groups
            },
        )
        if (merged == current) cache else cache.copy(profile = merged)
    }

    fun setTables(grades: List<JwTable>, exams: List<JwTable>, epochMs: Long) = update {
        it.copy(grades = grades, exams = exams, updatedAtEpochMs = epochMs, lastError = "", sessionExpired = false)
    }

    fun setAcademicOptions(options: JwAcademicOptions) = update {
        it.copy(academicYears = options.years, currentAcademicTerm = options.current,
            selectedAcademicTerm = it.selectedAcademicTerm ?: options.current)
    }

    fun selectAcademicTerm(term: JwAcademicTerm) = update { it.copy(selectedAcademicTerm = term) }

    fun setAcademicResult(result: JwAcademicResult) = update {
        it.copy(academicResults = it.academicResults.filterNot { old -> old.term == result.term } + result,
            grades = result.grades, exams = result.exams, updatedAtEpochMs = result.updatedAtEpochMs,
            lastError = result.error, sessionExpired = false)
    }

    /**
     * 后台检查用：只换掉这一学期的那份结果，不动顶层的成绩/错误/「上次更新」——
     * 清晨悄悄查了一次，不该让「我的」页的状态跟着变，也不该把手动刷新的失败现场冲掉。
     * 只在这次确实读到了数据时调用（读到了 = 会话是好的，所以顺手清掉过期标记）。
     */
    fun setAcademicResultQuietly(result: JwAcademicResult) = update {
        it.copy(academicResults = it.academicResults.filterNot { old -> old.term == result.term } + result,
            sessionExpired = false)
    }

    /** 新出的成绩 / 考试并进「新」标记（同一门同一类只留最新一条）。 */
    fun addAcademicFresh(changes: List<JwAcademicChange>) = update {
        if (changes.isEmpty()) it else it.copy(academicFresh = JwAcademicWatch.merge(it.academicFresh, changes))
    }

    /** 在成绩页看过这一学期之后，清掉它的「新」标记。 */
    fun clearAcademicFresh(term: JwAcademicTerm) = update {
        it.copy(academicFresh = it.academicFresh.filterNot { change -> change.term == term })
    }

    /** 记一次成绩/考试更新检查：成功失败都更新尝试时间，成功才推进成功时间。 */
    fun setAcademicCheckResult(epochMs: Long, success: Boolean) = update {
        it.copy(academicCheckAttemptAt = epochMs,
            academicCheckSuccessAt = if (success) epochMs else it.academicCheckSuccessAt)
    }

    /** 头像 base64。取不到照片时传空串（界面退回姓名首字）。 */
    fun setPhotoBase64(base64: String) = update { it.copy(photoBase64 = base64) }

    /** 从教务首页 DOM 读到的真实菜单名。 */
    fun setMenuTitles(titles: Map<String, String>) = update {
        if (titles.isEmpty()) it else it.copy(menuTitles = it.menuTitles + titles)
    }

    /** 标记一次成功的取数（哪怕只取到一部分）。 */
    fun markUpdated(epochMs: Long) = update {
        it.copy(updatedAtEpochMs = epochMs, lastError = "", sessionExpired = false)
    }

    /** 记一次普通失败：**不清掉**已有的旧数据，界面照旧能离线看，只是标上「上次刷新失败」。 */
    fun setError(message: String) = update { it.copy(lastError = message, sessionExpired = false) }

    /**
     * 记一次「教务会话过期」失败。界面据此多给一个「去登录」按钮。
     *
     * 和 [setError] 分开是因为 Swift 看不到 Kotlin 的默认参数；而且这个标记是 UI 的
     * 显式分支，不该从错误文案里猜。
     */
    fun setSessionExpired(message: String) = update {
        it.copy(lastError = message, sessionExpired = true)
    }

    /** 学校明确拒绝了用已保存密码的登录：同时算会话过期（界面给「重新登录」），后台检查也停手。 */
    fun setLoginRejected(message: String) = update {
        it.copy(lastError = message, sessionExpired = true, loginRejected = true)
    }

    /**
     * 确实读到了受保护的数据（会话是好的）才调：清掉「密码被拒」。
     * 只是写了一次结果（可能整次都没读到）不算数，所以不放进各个 set 里顺带清。
     */
    fun clearLoginRejected() = update { if (it.loginRejected) it.copy(loginRejected = false) else it }

    /** 清除本机缓存（退出登录 / 用户手动清）。 */
    fun clear() = update { JwCache() }
}

/**
 * epoch 毫秒 → 「2026-10-16 14:05」。0 / 负数返回空串。
 *
 * 放在 :core 里是因为两端都要显示同一串；用 kotlinx-datetime 的当前时区，
 * 不碰任何平台 API（CorePurityTest 允许 kotlinx.*）。
 */
fun epochMillisLabel(epochMs: Long): String {
    if (epochMs <= 0L) return ""
    val dt = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.currentSystemDefault())
    fun two(value: Int): String = value.toString().padStart(2, '0')
    return dt.year.toString() + "-" + two(dt.monthNumber) + "-" + two(dt.dayOfMonth) +
        " " + two(dt.hour) + ":" + two(dt.minute)
}
