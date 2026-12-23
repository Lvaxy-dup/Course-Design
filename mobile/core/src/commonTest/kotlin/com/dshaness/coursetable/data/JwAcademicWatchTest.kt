package com.dshaness.coursetable.data

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JwAcademicWatchTest {
    private val term = JwAcademicTerm(2026, 1)
    private val shanghai = TimeZone.of("Asia/Shanghai")

    private fun at(iso: String) = Instant.parse(iso).toEpochMilliseconds()

    private fun grades(vararg rows: Pair<String, String>) =
        listOf(JwTable("课程成绩", listOf("课程名称", "成绩", "学分"), rows.map { listOf(it.first, it.second, "4") }))

    private fun exams(vararg rows: Triple<String, String, String>) =
        listOf(JwTable("考试安排", listOf("课程名称", "考试时间", "考场"), rows.map { listOf(it.first, it.second, it.third) }))

    private fun known(grades: List<JwTable> = emptyList(), exams: List<JwTable> = emptyList()) =
        JwAcademicResult(term, grades, exams, updatedAtEpochMs = 1L, gradesLoaded = true, examsLoaded = true)

    // ------------------------------------------------------------ 对比

    @Test fun firstReadOnlyRecordsABaseline() {
        // 第一次打开功能：整学期已有的成绩不能当成「新出的」轰炸用户。
        assertTrue(JwAcademicWatch.diff(null, grades("高等数学" to "92"), exams(Triple("线性代数", "2026-01-08(09:00-11:00)", "A201"))).isEmpty())
        val neverLoaded = JwAcademicResult(term, updatedAtEpochMs = 1L, error = "成绩：网络不可用")
        assertTrue(JwAcademicWatch.diff(neverLoaded, grades("高等数学" to "92"), null).isEmpty())
    }

    @Test fun reportsNewGradesAndChangedScores() {
        val old = known(grades = grades("高等数学" to "92", "大学物理" to "", "C语言" to "80"))
        val changes = JwAcademicWatch.diff(old, grades("高等数学" to "92", "大学物理" to "85", "C语言" to "83", "线性代数" to "优秀", "体育" to ""), null)
        assertEquals(
            listOf(
                JwAcademicChange(term, JwAcademicChangeKind.Grade, "大学物理", "85"),
                JwAcademicChange(term, JwAcademicChangeKind.Grade, "C语言", "83", updated = true),
                JwAcademicChange(term, JwAcademicChangeKind.Grade, "线性代数", "优秀"),
            ),
            changes,
        )
    }

    @Test fun reportsPublishedExamTimesAndChangedRoomsOnly() {
        val old = known(exams = exams(
            Triple("高等数学", "2026-01-08(09:00-11:00)", "A201"),
            Triple("大学英语", "待公布", ""),
            Triple("线性代数", "2026-01-10(14:00-16:00)", ""),
            Triple("大学物理", "2026-01-12(09:00-11:00)", "B101"),
        ))
        val changes = JwAcademicWatch.diff(old, null, exams(
            Triple("高等数学", "2026-01-08(09:00-11:00)", "A201"),   // 没变
            Triple("大学英语", "2026-01-09(14:00-16:00)", "C305"),   // 时间出了
            Triple("线性代数", "2026-01-10(14:00-16:00)", "D402"),   // 考场出了
            Triple("大学物理", "2026-01-13(09:00-11:00)", "B101"),   // 改了时间
            Triple("思想道德与法治", "待定", ""),                      // 还没排，不报
            Triple("C语言", "2026-01-15 09:00", ""),                 // 新出的一门
        ))
        assertEquals(
            listOf(
                JwAcademicChange(term, JwAcademicChangeKind.Exam, "大学英语", "1月9日 14:00-16:00 · C305"),
                JwAcademicChange(term, JwAcademicChangeKind.Exam, "线性代数", "1月10日 14:00-16:00 · D402", updated = true),
                JwAcademicChange(term, JwAcademicChangeKind.Exam, "大学物理", "1月13日 09:00-11:00 · B101", updated = true),
                JwAcademicChange(term, JwAcademicChangeKind.Exam, "C语言", "1月15日 09:00"),
            ),
            changes,
        )
    }

    @Test fun onlyComparesTheHalfThatWasReadBeforeAndNow() {
        // 上次成绩那一半失败过（只有考试读到）：这次读到成绩只记底；考试照常比。
        val old = JwAcademicResult(term, exams = exams(Triple("高等数学", "待公布", "")), updatedAtEpochMs = 1L,
            error = "成绩：网络不可用", examsLoaded = true)
        val changes = JwAcademicWatch.diff(old, grades("高等数学" to "92"), exams(Triple("高等数学", "2026-01-08 09:00", "A201")))
        assertEquals(listOf(JwAcademicChangeKind.Exam), changes.map { it.kind })
        // 这次考试没读到（null）：不能把「没读到」当成「全没了」，也不报新。
        assertTrue(JwAcademicWatch.diff(known(exams = exams(Triple("高等数学", "待公布", ""))), null, null).isEmpty())
    }

    @Test fun legacyCacheWithoutFlagsCountsAsKnownWhenLastRefreshWasClean() {
        val legacy = JwAcademicResult(term, grades = grades("高等数学" to "92"), updatedAtEpochMs = 5L)
        assertTrue(JwAcademicWatch.gradesKnown(legacy))
        assertEquals(listOf("线性代数"), JwAcademicWatch.diff(legacy, grades("高等数学" to "92", "线性代数" to "88"), null).map { it.course })
        assertFalse(JwAcademicWatch.gradesKnown(legacy.copy(error = "考试：网络不可用")))
        // 新版本写下的「只有考试读到过」不能被当成老缓存推断成两半都读到过。
        assertFalse(JwAcademicWatch.gradesKnown(JwAcademicResult(term, updatedAtEpochMs = 5L, examsLoaded = true)))
    }

    @Test fun mergeKeepsOneEntryPerCourseAndStaysNewUntilSeen() {
        val first = JwAcademicChange(term, JwAcademicChangeKind.Exam, "大学英语", "1月9日 14:00-16:00")
        val again = first.copy(detail = "1月9日 14:00-16:00 · C305", updated = true)
        val grade = JwAcademicChange(term, JwAcademicChangeKind.Grade, "大学英语", "90")
        val merged = JwAcademicWatch.merge(listOf(first, grade), listOf(again))
        assertEquals(listOf(grade, again.copy(updated = false)), merged)
        val many = (1..80).map { JwAcademicChange(term, JwAcademicChangeKind.Grade, "课程$it", "90") }
        assertEquals(JwAcademicWatch.MAX_FRESH, JwAcademicWatch.merge(emptyList(), many).size)
        assertEquals("课程80", JwAcademicWatch.merge(emptyList(), many).last().course)
    }

    // ------------------------------------------------------------ 时间

    @Test fun checkPointIsHalfPastSixLocalTime() {
        // 上海 2026-10-28 05:00 → 今天 06:30；06:30 整 → 明天 06:30
        assertEquals(at("2026-10-27T22:30:00Z"), JwAcademicWatch.nextCheckAt(at("2026-10-27T21:00:00Z"), shanghai))
        assertEquals(at("2026-10-28T22:30:00Z"), JwAcademicWatch.nextCheckAt(at("2026-10-27T22:30:00Z"), shanghai))
        assertEquals(at("2026-10-26T22:30:00Z"), JwAcademicWatch.latestCheckAt(at("2026-10-27T21:00:00Z"), shanghai))
        assertEquals(at("2026-10-27T22:30:00Z"), JwAcademicWatch.latestCheckAt(at("2026-10-28T10:00:00Z"), shanghai))
    }

    @Test fun dueOncePerMorningWithRetryGapAndClockRollback() {
        val now = at("2026-10-28T01:00:00Z") // 上海 09:00，最近检查点 06:30
        assertTrue(JwAcademicWatch.isDue(now, 0L, 0L, shanghai))
        assertFalse(JwAcademicWatch.isDue(now, at("2026-10-27T22:40:00Z"), at("2026-10-27T22:40:00Z"), shanghai))
        // 昨晚成功过、今早还没查：该查
        assertTrue(JwAcademicWatch.isDue(now, at("2026-10-27T13:00:00Z"), at("2026-10-27T13:00:00Z"), shanghai))
        // 一小时前失败过：先别再试；三小时前失败：可以补查
        assertFalse(JwAcademicWatch.isDue(now, 0L, now - 3_600_000L, shanghai))
        assertTrue(JwAcademicWatch.isDue(now, 0L, now - 3 * 3_600_000L, shanghai))
        // 时钟回拨：记录比现在还晚，当作没查过
        assertTrue(JwAcademicWatch.isDue(now, now + 86_400_000L, now + 86_400_000L, shanghai))
    }

    @Test fun neverRunsWithoutRememberedCredentialsOrAfterFailedLogin() {
        assertTrue(JwAcademicWatch.isEligible(enabled = true, rememberCredentials = true, hasCredentials = true, loginRejected = false))
        assertFalse(JwAcademicWatch.isEligible(enabled = false, rememberCredentials = true, hasCredentials = true, loginRejected = false))
        assertFalse(JwAcademicWatch.isEligible(enabled = true, rememberCredentials = false, hasCredentials = true, loginRejected = false))
        assertFalse(JwAcademicWatch.isEligible(enabled = true, rememberCredentials = true, hasCredentials = false, loginRejected = false))
        assertFalse(JwAcademicWatch.isEligible(enabled = true, rememberCredentials = true, hasCredentials = true, loginRejected = true))
        // 只是会话过期（不是密码被拒）：每天的检查照常跑，重登一次就好。
        assertTrue(JwAcademicWatch.shouldRun(AppSettings(jwAutoLogin = true), JwCache(sessionExpired = true), true, at("2026-10-28T01:00:00Z")))
        assertFalse(JwAcademicWatch.shouldRun(AppSettings(jwAutoLogin = true), JwCache(sessionExpired = true, loginRejected = true), true, at("2026-10-28T01:00:00Z")))
        val settings = AppSettings(jwAutoLogin = true)
        assertTrue(settings.jwAcademicNotify)
        val now = at("2026-10-28T01:00:00Z")
        val failedJustNow = JwCache(academicCheckAttemptAt = now - 60_000L)
        assertFalse(JwAcademicWatch.shouldRun(settings, failedJustNow, hasCredentials = true, nowEpochMs = now))
        // 清晨闹钟那一次不受补查间隔限制
        assertTrue(JwAcademicWatch.shouldRunScheduled(settings, failedJustNow, hasCredentials = true, nowEpochMs = now))
    }

    @Test fun watchesPreviousTermBecauseSchoolsSwitchEarly() {
        // 学校 1 月就把默认学期切到下学期：上学期的成绩还在出，要一起查。
        assertEquals(
            listOf(JwAcademicTerm(2026, 2), JwAcademicTerm(2026, 1)),
            JwAcademicWatch.termsToWatch(JwAcademicTerm(2026, 2), at("2027-01-10T00:00:00Z")),
        )
        // 学校切得晚（3 月还是第一学期）：按日期推的第二学期也查。
        assertEquals(
            listOf(JwAcademicTerm(2026, 1), JwAcademicTerm(2025, 2), JwAcademicTerm(2026, 2)),
            JwAcademicWatch.termsToWatch(JwAcademicTerm(2026, 1), at("2027-03-10T00:00:00Z")),
        )
    }

    // ------------------------------------------------------------ 文案

    @Test fun notificationTextNamesCoursesAndDetails() {
        val changes = listOf(
            JwAcademicChange(term, JwAcademicChangeKind.Grade, "线性代数", "92"),
            JwAcademicChange(term, JwAcademicChangeKind.Exam, "高等数学", "1月8日 09:00-11:00 · A201"),
            JwAcademicChange(term, JwAcademicChangeKind.Exam, "大学英语", "1月9日 14:00", updated = true),
            JwAcademicChange(term, JwAcademicChangeKind.Grade, "C语言", "83", updated = true),
        )
        assertEquals("教务更新：2 门考试、2 门成绩", JwAcademicWatch.title(changes))
        assertEquals("考试：高等数学、大学英语；成绩：线性代数、C语言", JwAcademicWatch.summary(changes))
        assertEquals(
            listOf("考试 · 高等数学 · 1月8日 09:00-11:00 · A201", "考试有变 · 大学英语 · 1月9日 14:00", "成绩 · 线性代数 92", "成绩更新 · C语言 83"),
            JwAcademicWatch.lines(changes),
        )
        assertEquals("教务更新：1 门成绩", JwAcademicWatch.title(changes.take(1)))
        assertEquals(JwAcademicWatch.PUBLIC_TITLE, JwAcademicWatch.title(emptyList()))
        assertFalse(JwAcademicWatch.PUBLIC_TEXT.contains("92"))
    }

    @Test fun examTimeLabelShortensSchoolFormatsAndKeepsUnknownText() {
        assertEquals("1月8日 09:00-11:00", JwAcademicWatch.examTimeLabel("2026-01-08(09:00-11:00)"))
        assertEquals("12月25日 09:00", JwAcademicWatch.examTimeLabel("2026-12-25 09:00"))
        assertEquals("6月5日 08:00-10:00", JwAcademicWatch.examTimeLabel("2026年6月5日 8:00-10:00"))
        assertEquals("1月8日", JwAcademicWatch.examTimeLabel("2026/01/08"))
        assertEquals("第18周周三上午", JwAcademicWatch.examTimeLabel(" 第18周周三上午 "))
    }

    @Test fun recordsMatchesTheListExtensionForSwift() {
        val tables = grades("高等数学" to "92", "大学物理" to "") + exams(Triple("线性代数", "2026-01-08(09:00-11:00)", "A201"))
        assertEquals(tables.academicRecords(), JwAcademicWatch.records(tables))
        assertEquals("92", JwAcademicWatch.records(tables)[0]["成绩"])
        assertEquals("A201", JwAcademicWatch.records(tables)[2]["考场"])
    }

    // ------------------------------------------------------------ 缓存

    @Test fun freshMarksPersistAndClearPerTerm() {
        val file = MemoryFile()
        val cache = JwCacheStore(file)
        val other = JwAcademicTerm(2025, 2)
        cache.addAcademicFresh(listOf(
            JwAcademicChange(term, JwAcademicChangeKind.Grade, "线性代数", "92"),
            JwAcademicChange(other, JwAcademicChangeKind.Grade, "大学物理", "85"),
        ))
        cache.setAcademicCheckResult(100L, success = true)
        cache.setAcademicCheckResult(200L, success = false)
        val restored = JwCacheStore(file)
        assertEquals(2, restored.current.academicFresh.size)
        assertEquals(100L, restored.current.academicCheckSuccessAt)
        assertEquals(200L, restored.current.academicCheckAttemptAt)
        restored.clearAcademicFresh(term)
        assertEquals(listOf("大学物理"), restored.current.academicFresh.map { it.course })
        restored.clear()
        assertTrue(restored.current.academicFresh.isEmpty())
        assertEquals(0L, restored.current.academicCheckSuccessAt)
    }

    @Test fun loginRejectedOnlyClearsOnProvenSession() {
        val cache = JwCacheStore(MemoryFile())
        cache.setLoginRejected("登录失败，请核对学号和密码；本次未自动重试")
        assertTrue(cache.current.sessionExpired && cache.current.loginRejected)
        cache.setSessionExpired("教务会话已过期，请重新登录")
        assertTrue(cache.current.loginRejected, "普通过期不能把「被拒」的标记冲掉")
        // 只写了一次学期结果（可能整次都没读到）不算会话正常。
        cache.setAcademicResult(JwAcademicResult(term, error = "成绩：网络不可用；考试：网络不可用"))
        assertTrue(cache.current.loginRejected)
        cache.clearLoginRejected()
        assertFalse(cache.current.loginRejected)
        cache.setLoginRejected("登录失败")
        cache.setProfile(JwProfile(name = "示例"), 1L)
        assertFalse(cache.current.loginRejected, "读到个人信息 = 登录成功")
    }

    @Test fun quietResultLeavesTopLevelStatusAlone() {
        val cache = JwCacheStore(MemoryFile())
        cache.setError("个人信息：网络不可用")
        cache.setAcademicResultQuietly(known(grades = grades("高等数学" to "92")))
        assertEquals("个人信息：网络不可用", cache.current.lastError)
        assertEquals(0L, cache.current.updatedAtEpochMs)
        assertEquals("92", cache.current.academicResults.single().grades.single().rows.single()[1])
    }

    @Test fun oldCacheJsonWithoutNewFieldsStillLoads() {
        val file = MemoryFile("""{"academicResults":[{"term":{"year":2026,"semester":1},"updatedAtEpochMs":5}]}""")
        val cache = JwCacheStore(file).current
        assertTrue(cache.academicFresh.isEmpty())
        assertFalse(cache.academicResults.single().gradesLoaded)
        assertTrue(JwAcademicWatch.gradesKnown(cache.academicResults.single()))
    }

    private class MemoryFile(private var text: String = "") : TextFileStore {
        override val exists: Boolean get() = text.isNotEmpty()
        override fun readText(): String = text
        override fun writeText(text: String) { this.text = text }
    }
}
