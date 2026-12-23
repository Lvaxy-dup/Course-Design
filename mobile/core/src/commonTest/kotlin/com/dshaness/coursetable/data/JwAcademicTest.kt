package com.dshaness.coursetable.data

import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JwAcademicTest {
    private val now = Instant.parse("2026-10-16T00:00:00Z").toEpochMilliseconds() // 上海 08:00

    @Test fun mapsTwoSchoolTermsAndYearBoundary() {
        assertEquals("3", JwAcademicTerm(2026, 1).schoolTerm)
        assertEquals("12", JwAcademicTerm(2025, 2).schoolTerm)
        assertEquals(JwAcademicTerm(2025, 2), JwAcademicTerm.fromSchool("2025", "12"))
        assertNull(JwAcademicTerm.fromSchool("2025", "2"))
        assertEquals(JwAcademicTerm(2026, 1), JwAcademicTerm.at(now))
        assertEquals(JwAcademicTerm(2025, 1), JwAcademicTerm.at(Instant.parse("2026-01-16T00:00:00Z").toEpochMilliseconds()))
        assertEquals(JwAcademicTerm(2025, 2), JwAcademicTerm.at(Instant.parse("2026-03-16T00:00:00Z").toEpochMilliseconds()))
    }

    @Test fun countdownUsesSchoolTimezoneAndExamTimeRange() {
        assertEquals("距开始 2小时0分", JwExamCountdown.status("2026-10-16(10:00-12:00)", now).label)
        assertEquals("正在考试", JwExamCountdown.status("2026-10-16(07:30-10:00)", now).label)
        assertTrue(JwExamCountdown.status("2026-10-16(06:30-08:00)", now).ended)
        assertEquals("已开始", JwExamCountdown.status("2026-10-16 07:00", now).label)
    }

    @Test fun countdownHandlesFuturePastDateOnlyAndMissingDates() {
        assertEquals("明天考试", JwExamCountdown.status("2026-10-17 09:00", now).label)
        assertTrue(JwExamCountdown.status("2026年10月18日 09:00", now).urgent)
        assertEquals("还有 5 天", JwExamCountdown.status("2026-10-21", now).label)
        assertFalse(JwExamCountdown.status("2026-10-21", now).urgent)
        assertEquals("今天考试", JwExamCountdown.status("2026-10-16", now).label)
        assertTrue(JwExamCountdown.status("2026-10-15 10:00", now).ended)
        assertNull(JwExamCountdown.status("待安排", now).startsAt)
        assertNull(JwExamCountdown.status("2026-99-99 09:00", now).startsAt)
    }

    @Test fun cacheKeepsSemestersSeparateAcrossRestartAndLogout() {
        val file = MemoryFile()
        val cache = JwCacheStore(file)
        val current = JwAcademicTerm(2026, 1)
        val previous = JwAcademicTerm(2025, 2)
        cache.setAcademicOptions(JwAcademicOptions(current, listOf(2026, 2025)))
        cache.setAcademicResult(JwAcademicResult(current, grades = listOf(JwTable(title = "课程成绩"))))
        cache.selectAcademicTerm(previous)
        assertNull(cache.current.academicResults.firstOrNull { it.term == previous })
        cache.setAcademicResult(JwAcademicResult(previous, grades = listOf(JwTable(rows = listOf(listOf("数学", "92"))))))
        val restored = JwCacheStore(file).current
        assertEquals(previous, restored.selectedAcademicTerm)
        assertTrue(restored.academicResults.first { it.term == current }.grades.single().rows.isEmpty())
        assertEquals("92", restored.academicResults.first { it.term == previous }.grades.single().rows.single()[1])
        cache.clear()
        assertTrue(JwCacheStore(file).current.academicResults.isEmpty())
    }

    private class MemoryFile : TextFileStore {
        private var text = ""
        override val exists get() = text.isNotBlank()
        override fun readText() = text
        override fun writeText(text: String) { this.text = text }
    }
}
