package com.dshaness.coursetable.data

import kotlinx.datetime.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SemesterTest {

    private val semester = Semester(name = "2026 秋", startDate = "2026-08-31", totalWeeks = 20)

    @Test
    fun `开学当天是第1周`() {
        assertEquals(1, semester.weekOf(LocalDate.parse("2026-08-31")))
    }

    @Test
    fun `第一周的周日仍是第1周`() {
        assertEquals(1, semester.weekOf(LocalDate.parse("2026-09-06")))
    }

    @Test
    fun `下一个周一是第2周`() {
        assertEquals(2, semester.weekOf(LocalDate.parse("2026-09-07")))
    }

    @Test
    fun `学期开始之前的日期没有周次`() {
        assertNull(semester.weekOf(LocalDate.parse("2026-08-30")))
    }

    @Test
    fun `超出总周数就没有周次了`() {
        // 第 20 周是 2027-01-11 那一周
        assertEquals(20, semester.weekOf(LocalDate.parse("2027-01-11")))
        assertNull(semester.weekOf(LocalDate.parse("2027-01-18")))
    }

    @Test
    fun `没设置开学日期时周次为空`() {
        assertNull(Semester(startDate = "").weekOf(Clock.System.todayIn(TimeZone.currentSystemDefault())))
    }

    @Test
    fun `每学期第一周的周一可以反推`() {
        assertEquals(LocalDate.parse("2026-08-31"), semester.mondayOfWeek(1))
        assertEquals(LocalDate.parse("2026-09-07"), semester.mondayOfWeek(2))
    }

    // ------------------------------------------------------------ 时间线

    @Test
    fun `晚课从 18 点之后的第一节算起`() {
        // 默认作息里第 11 节 19:00 开始（2026-10-15 换成用户学校的 12 节作息）
        assertEquals(11, semester.firstEveningPeriod)
    }

    @Test
    fun `关掉晚课后课表只显示到傍晚`() {
        val hidden = semester.copy(showEvening = false)
        assertEquals((1..10).toList(), hidden.visiblePeriods.map { it.period })
    }

    @Test
    fun `开着晚课时所有节次都显示`() {
        assertEquals((1..12).toList(), semester.visiblePeriods.map { it.period })
    }

    @Test
    fun `没有晚课的作息不受开关影响`() {
        val morningOnly = semester.copy(
            periods = listOf(
                PeriodTime(1, "08:00", "08:45"),
                PeriodTime(2, "08:55", "09:40"),
            ),
            showEvening = false,
        )
        assertNull(morningOnly.firstEveningPeriod)
        assertEquals(listOf(1, 2), morningOnly.visiblePeriods.map { it.period })
    }

    @Test
    fun `刚好 18 点开始的节次算晚课`() {
        val atSix = semester.copy(
            periods = listOf(
                PeriodTime(1, "08:00", "08:45"),
                PeriodTime(2, "18:00", "18:45"),
            ),
        )
        assertEquals(2, atSix.firstEveningPeriod)
        assertEquals(listOf(1), atSix.copy(showEvening = false).visiblePeriods.map { it.period })
    }

    @Test
    fun `当前时间落在第3节课内`() {
        // 默认作息：第 3 节 09:45-10:25；09:45 正是它的起点 → 下标 2
        val position = semester.periodPositionOf(LocalTime.parse("09:45"))
        assertEquals(2.0f, position!!, 0.01f)
    }

    @Test
    fun `课间时没有时间线`() {
        // 09:25-09:45 是第 2、3 节之间的课间
        assertNull(semester.periodPositionOf(LocalTime.parse("09:30")))
    }

    @Test
    fun `一节课进行到一半时位置在中间`() {
        // 第 3 节 09:45-10:25，10:05 正好一半 → 2.5
        val position = semester.periodPositionOf(LocalTime.parse("10:05"))!!
        assertEquals(2.5f, position, 0.05f)
    }
}
