package com.dshaness.coursetable.data

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable

@Serializable
enum class JwAcademicChangeKind { Exam, Grade }

/**
 * 一条「新出的」成绩 / 考试安排。存进 [JwCache.academicFresh]，成绩页据此标「新」，
 * 通知也按它来写；用户在成绩页看过之后清掉。
 */
@Serializable
data class JwAcademicChange(
    val term: JwAcademicTerm,
    val kind: JwAcademicChangeKind,
    val course: String,
    /** 成绩是分数；考试是「时间 · 考场」（时间已压短，见 [JwAcademicWatch.examTimeLabel]）。 */
    val detail: String,
    /** true = 以前就有这一门，这次内容变了（改分 / 改时间或考场）；false = 新出的。 */
    val updated: Boolean = false,
)

/**
 * 「早上起来，App 已经告诉我哪几科考试时间出了、哪几科出成绩了」的纯逻辑（安卓 + iOS 共用）。
 *
 * 频率刻意很低：每天清晨 [CHECK_HOUR]:[CHECK_MINUTE] 后台查一次；没查成（没网 / 被系统杀），
 * 打开 App 时补查。这里不碰网络、不碰系统时钟，时间和时区都由调用方传进来：
 * 1. [diff]：同一学期新旧两份数据比一比，挑出新出的（和改了的）成绩 / 考试安排；
 * 2. [isEligible] / [isDue] / [nextCheckAt]：能不能查、该不该查、下次几点查；
 * 3. 通知文案：两端同一套说法。
 *
 * 列名用的是 :core 解析器自己定的表头（JwProtocolParser.grades / exams），不是猜学校字段。
 */
object JwAcademicWatch {

    const val CHECK_HOUR = 6
    const val CHECK_MINUTE = 30

    /** 补查失败后至少隔这么久才再试（打开 App 补查用）；登录失败另有 sessionExpired 兜底，根本不再试。 */
    const val RETRY_GAP_HOURS = 2

    /** 本机最多留这么多条「新」标记，用户很久不看也不会无限涨。 */
    const val MAX_FRESH = 60

    private const val COURSE = "课程名称"
    private const val SCORE = "成绩"
    private const val EXAM_TIME = "考试时间"
    private const val EXAM_PLACE = "考场"
    private const val MILLIS_PER_HOUR = 3_600_000L

    // ------------------------------------------------------------ 能不能查、该不该查

    /**
     * 后台查成绩要先登录，所以规矩和课表自动同步一样严：
     * 开关开着、勾过「记住账号密码」、本机确实有对应地址的凭据。
     * 另外**学校拒绝过这份密码（[JwCache.loginRejected]）就不再试**，等用户自己重新登录——
     * 正方登录失败多了会锁账号，后台绝不能每天去撞一次错密码。
     */
    fun isEligible(
        enabled: Boolean,
        rememberCredentials: Boolean,
        hasCredentials: Boolean,
        loginRejected: Boolean,
    ): Boolean = enabled && rememberCredentials && hasCredentials && !loginRejected

    /**
     * 最近一个「清晨检查点」以来**成功**查过 → 不用查；
     * 否则只要距上次**尝试**超过 [RETRY_GAP_HOURS] 就该查（早上没跑成，打开 App 时补上）。
     * 时钟回拨（记录比现在还晚）当作没查过。
     */
    fun isDue(
        nowEpochMs: Long,
        lastSuccessEpochMs: Long,
        lastAttemptEpochMs: Long,
        zone: TimeZone = TimeZone.currentSystemDefault(),
    ): Boolean {
        val slot = latestCheckAt(nowEpochMs, zone)
        if (lastSuccessEpochMs in slot..nowEpochMs) return false
        val gap = RETRY_GAP_HOURS * MILLIS_PER_HOUR
        if (lastAttemptEpochMs in (nowEpochMs - gap + 1)..nowEpochMs) return false
        return true
    }

    /** 打开 App 补查用（Swift 用不了默认参数，所以参数给全）。 */
    fun shouldRun(settings: AppSettings, cache: JwCache, hasCredentials: Boolean, nowEpochMs: Long): Boolean =
        isEligible(settings.jwAcademicNotify, settings.jwAutoLogin, hasCredentials, cache.loginRejected) &&
            isDue(nowEpochMs, cache.academicCheckSuccessAt, cache.academicCheckAttemptAt)

    /**
     * 清晨闹钟那一次：一天只有一次，不受 [RETRY_GAP_HOURS] 限制——
     * 否则凌晨打开 App 补查失败一次，就会把早上这次也挡掉。
     */
    fun shouldRunScheduled(settings: AppSettings, cache: JwCache, hasCredentials: Boolean, nowEpochMs: Long): Boolean =
        isEligible(settings.jwAcademicNotify, settings.jwAutoLogin, hasCredentials, cache.loginRejected) &&
            isDue(nowEpochMs, cache.academicCheckSuccessAt, 0L)

    /** 现在之后（不含现在）的第一个清晨检查点。 */
    fun nextCheckAt(nowEpochMs: Long, zone: TimeZone = TimeZone.currentSystemDefault()): Long {
        val today = Instant.fromEpochMilliseconds(nowEpochMs).toLocalDateTime(zone).date
        val todayAt = LocalDateTime(today, LocalTime(CHECK_HOUR, CHECK_MINUTE)).toInstant(zone).toEpochMilliseconds()
        return if (todayAt > nowEpochMs) todayAt
        else LocalDateTime(today.plus(DatePeriod(days = 1)), LocalTime(CHECK_HOUR, CHECK_MINUTE)).toInstant(zone).toEpochMilliseconds()
    }

    /** 现在之前（含现在）的最近一个清晨检查点。 */
    fun latestCheckAt(nowEpochMs: Long, zone: TimeZone = TimeZone.currentSystemDefault()): Long {
        val today = Instant.fromEpochMilliseconds(nowEpochMs).toLocalDateTime(zone).date
        val todayAt = LocalDateTime(today, LocalTime(CHECK_HOUR, CHECK_MINUTE)).toInstant(zone).toEpochMilliseconds()
        return if (todayAt <= nowEpochMs) todayAt
        else LocalDateTime(today.minus(DatePeriod(days = 1)), LocalTime(CHECK_HOUR, CHECK_MINUTE)).toInstant(zone).toEpochMilliseconds()
    }

    /**
     * 每次查哪几个学期：学校给的当前学期 + 它的上一学期 + 按日期推的学期，去重。
     *
     * 为什么不只查当前学期：正方常在期末考试周就把课表页的默认学期切到下学期（方便选课），
     * 这时上学期的考试安排和成绩恰恰还在陆续出；反过来学校切得晚，按日期推的学期能兜住。
     * 多一个学期只是多两个查询，同一次登录里完成。
     */
    fun termsToWatch(schoolCurrent: JwAcademicTerm, nowEpochMs: Long): List<JwAcademicTerm> =
        listOfNotNull(schoolCurrent, previous(schoolCurrent), JwAcademicTerm.at(nowEpochMs)).distinct()

    private fun previous(term: JwAcademicTerm): JwAcademicTerm? = runCatching {
        if (term.semester == 2) term.copy(semester = 1) else JwAcademicTerm(term.year - 1, 2)
    }.getOrNull()

    // ------------------------------------------------------------ 新旧对比

    /** 成绩这一半以前有没有成功读到过。 */
    fun gradesKnown(result: JwAcademicResult?): Boolean =
        result != null && (result.gradesLoaded || legacyComplete(result))

    fun examsKnown(result: JwAcademicResult?): Boolean =
        result != null && (result.examsLoaded || legacyComplete(result))

    /**
     * 老版本缓存两个标记都没有：「读到过、上次也没出错」就当两半都读到过，
     * 升级后第一次检查就能比出新成绩，不用再白记一次底。
     */
    private fun legacyComplete(result: JwAcademicResult): Boolean =
        !result.gradesLoaded && !result.examsLoaded && result.updatedAtEpochMs > 0 && result.error.isBlank()

    /**
     * 同一学期：[old] 是本机已有的，[grades] / [exams] 是这次读到的（null = 这一半这次没读到）。
     *
     * - 某一半**以前从没读到过**（第一次查 / 上次就失败了）只记个底，不算「新」——
     *   否则第一次打开功能会把整学期几十门成绩当成新的轰炸用户；
     * - 成绩：以前没有这门（或以前「未公布」）、现在有分数 → 新成绩；以前有分、分数变了 → 成绩更新；
     * - 考试：以前没有时间、现在有了 → 考试安排出了；时间变了，或考场从无到有 / 换了 → 考试有变；
     * - 某门课从表里消失不提醒（多半是学校在调整，不值得半夜报警）。
     */
    fun diff(old: JwAcademicResult?, grades: List<JwTable>?, exams: List<JwTable>?): List<JwAcademicChange> {
        if (old == null) return emptyList()
        val changes = mutableListOf<JwAcademicChange>()
        if (grades != null && gradesKnown(old)) changes += diffGrades(old.term, old.grades.academicRecords(), grades.academicRecords())
        if (exams != null && examsKnown(old)) changes += diffExams(old.term, old.exams.academicRecords(), exams.academicRecords())
        return changes
    }

    private fun diffGrades(term: JwAcademicTerm, before: List<Map<String, String>>, after: List<Map<String, String>>): List<JwAcademicChange> {
        val known = before.groupBy { it.course() }.mapValues { (_, rows) -> rows.map { it.value(SCORE) }.filter(String::isNotBlank) }
        return after.mapNotNull { row ->
            val course = row.course().ifBlank { return@mapNotNull null }
            val score = row.value(SCORE).ifBlank { return@mapNotNull null }
            val previous = known[course].orEmpty()
            when {
                previous.isEmpty() -> JwAcademicChange(term, JwAcademicChangeKind.Grade, course, score)
                score !in previous -> JwAcademicChange(term, JwAcademicChangeKind.Grade, course, score, updated = true)
                else -> null
            }
        }.distinct()
    }

    private fun diffExams(term: JwAcademicTerm, before: List<Map<String, String>>, after: List<Map<String, String>>): List<JwAcademicChange> {
        val known = before.groupBy { it.course() }.mapValues { (_, rows) -> rows.filter { hasExamTime(it.value(EXAM_TIME)) } }
        return after.mapNotNull { row ->
            val course = row.course().ifBlank { return@mapNotNull null }
            val time = row.value(EXAM_TIME)
            if (!hasExamTime(time)) return@mapNotNull null
            val place = row.value(EXAM_PLACE)
            val previous = known[course].orEmpty()
            val sameTime = previous.filter { it.value(EXAM_TIME) == time }
            val updated = when {
                previous.isEmpty() -> false
                sameTime.isEmpty() -> true
                place.isNotBlank() && sameTime.none { it.value(EXAM_PLACE) == place } -> true
                else -> return@mapNotNull null
            }
            JwAcademicChange(term, JwAcademicChangeKind.Exam, course, examDetail(time, place), updated)
        }.distinct()
    }

    /** 「待公布」「待定」或空着都不算排好了时间。 */
    private fun hasExamTime(raw: String): Boolean = raw.isNotBlank() && !raw.contains("待")

    private fun Map<String, String>.course(): String = value(COURSE)
    private fun Map<String, String>.value(header: String): String = this[header].orEmpty().trim()

    /**
     * 同一门同一类只留最新一条（今天又改了一次时间，不该出现两条），新的排在最后，超出 [MAX_FRESH] 丢最早的。
     */
    fun merge(existing: List<JwAcademicChange>, incoming: List<JwAcademicChange>): List<JwAcademicChange> {
        if (incoming.isEmpty()) return existing
        val adjusted = incoming.map { new ->
            // 先前是「新出」还没看，现在又改了一次：对用户来说仍然是新出的。
            val earlier = existing.firstOrNull { it.sameItem(new) }
            if (earlier != null && !earlier.updated) new.copy(updated = false) else new
        }
        return (existing.filterNot { old -> incoming.any { it.sameItem(old) } } + adjusted).takeLast(MAX_FRESH)
    }

    private fun JwAcademicChange.sameItem(other: JwAcademicChange) =
        term == other.term && kind == other.kind && course == other.course

    // ------------------------------------------------------------ 通知文案

    const val PUBLIC_TITLE = "教务有更新"
    const val PUBLIC_TEXT = "有新的考试安排或成绩，解锁后查看"

    /** 「教务更新：2 门考试、3 门成绩」——收起时和「刚刚」挤一行，要短。 */
    fun title(changes: List<JwAcademicChange>): String =
        counts(changes).let { if (it.isEmpty()) PUBLIC_TITLE else "教务更新：$it" }

    /** 「2 门考试、3 门成绩」（成绩页顶部那行提示也用它）。 */
    fun counts(changes: List<JwAcademicChange>): String {
        val exams = changes.count { it.kind == JwAcademicChangeKind.Exam }
        val grades = changes.count { it.kind == JwAcademicChangeKind.Grade }
        return listOfNotNull(
            exams.takeIf { it > 0 }?.let { "$it 门考试" },
            grades.takeIf { it > 0 }?.let { "$it 门成绩" },
        ).joinToString("、")
    }

    /** 收起时那一行：「考试：高等数学、大学英语；成绩：线性代数、大学物理」 */
    fun summary(changes: List<JwAcademicChange>): String = listOfNotNull(
        changes.filter { it.kind == JwAcademicChangeKind.Exam }.takeIf { it.isNotEmpty() }
            ?.let { list -> "考试：" + list.map { it.course }.distinct().joinToString("、") },
        changes.filter { it.kind == JwAcademicChangeKind.Grade }.takeIf { it.isNotEmpty() }
            ?.let { list -> "成绩：" + list.map { it.course }.distinct().joinToString("、") },
    ).joinToString("；")

    /** 展开后每门一行：「考试 · 高等数学 · 1月8日 09:00-11:00 · 示例教学楼 201」「成绩 · 线性代数 92」 */
    fun lines(changes: List<JwAcademicChange>): List<String> {
        val exams = changes.filter { it.kind == JwAcademicChangeKind.Exam }
        val grades = changes.filter { it.kind == JwAcademicChangeKind.Grade }
        return exams.map { (if (it.updated) "考试有变 · " else "考试 · ") + it.course + " · " + it.detail } +
            grades.map { (if (it.updated) "成绩更新 · " else "成绩 · ") + it.course + " " + it.detail }
    }

    /** 成绩页上的小标签。 */
    fun badge(change: JwAcademicChange): String = if (change.updated) "有变" else "新"

    /** 同 [academicRecords]；Swift 调不到 List 上的扩展函数，iOS 成绩页走这个入口。 */
    fun records(tables: List<JwTable>): List<Map<String, String>> = tables.academicRecords()

    private fun examDetail(time: String, place: String): String =
        listOf(examTimeLabel(time), place).filter(String::isNotBlank).joinToString(" · ")

    private val datePattern = Regex("""(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})日?""")
    private val timePattern = Regex("""(\d{1,2})[:：](\d{2})""")

    /**
     * 正方原文「2026-01-08(09:00-11:00)」压成「1月8日 09:00-11:00」，通知一行放得下。
     * 认不出日期就原样返回，不捏造。
     */
    fun examTimeLabel(raw: String): String {
        val date = datePattern.find(raw) ?: return raw.trim()
        val times = timePattern.findAll(raw.substring(date.range.last + 1)).take(2)
            .map { it.groupValues[1].padStart(2, '0') + ":" + it.groupValues[2] }.toList()
        val day = date.groupValues[2].toInt().toString() + "月" + date.groupValues[3].toInt() + "日"
        return if (times.isEmpty()) day else day + " " + times.joinToString("-")
    }
}

/** 表头 + 行 → 「表头 → 值」。成绩页渲染和新旧对比用同一种读法。 */
fun List<JwTable>.academicRecords(): List<Map<String, String>> = flatMap { table ->
    table.rows.map { row -> table.headers.mapIndexed { index, header -> header to row.getOrElse(index) { "" } }.toMap() }
}
