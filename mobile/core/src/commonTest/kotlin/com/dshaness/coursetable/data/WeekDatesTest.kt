package com.dshaness.coursetable.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 周次栏 / 星期栏要用的日期换算。
 *
 * 这几个是以「ISO 字符串」为出口的：iOS 那边不想把 kotlinx-datetime 的 LocalDate
 * 桥过语言边界（和 `weekOfIso` / `coursesOnIso` 一个理由），所以日期计算留在这儿、
 * 出去的是字符串。放 commonTest，JVM 和 iOS 都会跑。
 */
class WeekDatesTest {

    private val semester = Semester(name = "测试学期", startDate = "2026-08-31", totalWeeks = 20)

    @Test
    fun `第1周就是开学那一周`() {
        assertEquals(
            listOf(
                "2026-08-31", "2026-09-01", "2026-09-02", "2026-09-03",
                "2026-09-04", "2026-09-05", "2026-09-06",
            ),
            semester.weekDatesIso(1),
        )
    }

    @Test
    fun `每一周都是周一到周日`() {
        val week4 = semester.weekDatesIso(4)
        assertEquals(7, week4.size)
        // 2026-08-31 是周一，第 4 周从 09-21 起
        assertEquals("2026-09-21", week4.first())
        assertEquals("2026-09-27", week4.last())
    }

    @Test
    fun `没设开学日期时算不出日期`() {
        assertTrue(Semester(startDate = "").weekDatesIso(1).isEmpty())
    }

    @Test
    fun `星期栏的日期是补零的 MM-dd`() {
        assertEquals(
            listOf("08/31", "09/01", "09/02", "09/03", "09/04", "09/05", "09/06"),
            semester.weekDayLabels(1),
        )
    }

    @Test
    fun `周次栏的区间不补零`() {
        assertEquals("8/31 - 9/6", semester.weekRangeLabel(1))
        assertEquals("9/21 - 9/27", semester.weekRangeLabel(4))
    }

    @Test
    fun `实时时间线的位置：按 HH-mm 串算`() {
        val semester = Semester(
            periods = listOf(
                PeriodTime(period = 1, start = "08:00", end = "08:45"),
                PeriodTime(period = 2, start = "08:55", end = "09:40"),
            ),
        )
        // 第 1 节开头 = 0
        assertEquals(0f, semester.periodPositionOfIso("08:00") ?: -1f, 0.001f)
        // 第 1 节的一半
        assertEquals(0.5f, semester.periodPositionOfIso("08:22") ?: -1f, 0.05f)
        // 第 2 节开头 = 1
        assertEquals(1f, semester.periodPositionOfIso("08:55") ?: -1f, 0.001f)
        // 不在任何一节课里（课间 / 半夜）返回 null
        assertNull(semester.periodPositionOfIso("08:50"))
        assertNull(semester.periodPositionOfIso("03:00"))
        // 串不合法也不崩
        assertNull(semester.periodPositionOfIso("不是时间"))
    }

    @Test
    fun `时间线课间停在下一节上沿，上课时带节次，首节前和末节后不画`() {
        val semester = Semester(
            periods = listOf(
                PeriodTime(period = 1, start = "08:00", end = "08:45"),
                PeriodTime(period = 2, start = "08:55", end = "09:40"),
                PeriodTime(period = 3, start = "14:00", end = "14:45"),
            ),
        )
        val inClass = semester.timelinePositionOfIso("08:22")!!
        assertEquals(1, inClass.period)
        assertEquals(0.5f, inClass.position, 0.05f)
        assertTrue(semester.timelinePositionOfIso("08:30")!!.inClass)
        // 课间 10 分钟、午休都停在下一节的上沿，标成「不在上课」
        assertEquals(TimelinePosition(1f, null), semester.timelinePositionOfIso("08:50"))
        assertEquals(TimelinePosition(2f, null), semester.timelinePositionOfIso("12:30"))
        // 下课那一分钟还算这一节（和 periodPositionOf 一致）
        assertEquals(2, semester.timelinePositionOfIso("09:40")?.period)
        // 第一节之前、最后一节之后、作息没填时间都不画
        assertNull(semester.timelinePositionOfIso("07:30"))
        assertNull(semester.timelinePositionOfIso("20:00"))
        assertNull(Semester(periods = listOf(PeriodTime(1, "", ""))).timelinePositionOfIso("08:30"))
    }

    @Test
    fun `没设开学日期时标签都是空的，不抛异常`() {
        val blank = Semester(startDate = "")
        assertTrue(blank.weekDayLabels(1).isEmpty())
        assertEquals("", blank.weekRangeLabel(1))
    }
}
