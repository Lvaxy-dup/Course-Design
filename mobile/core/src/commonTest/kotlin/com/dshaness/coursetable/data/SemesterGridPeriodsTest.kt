package com.dshaness.coursetable.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 网格节次的计算。
 *
 * 这条规则是为了修一个真实的显示 bug：导入进来的课可能排到作息表之外
 * （样本里作息只定义到第 8 节，课却排到 8-10 节），网格只按作息排的话，
 * 那块课会画到网格背景外面去。放在 commonTest 里，JVM 和 iOS 都会跑。
 */
class SemesterGridPeriodsTest {

    private fun semester(periodCount: Int, showEvening: Boolean = true) = Semester(
        periods = (1..periodCount).map {
            PeriodTime(period = it, start = "08:00", end = "08:45")
        },
        showEvening = showEvening,
    )

    private fun course(startPeriod: Int, endPeriod: Int) = Course(
        name = "测试课",
        startPeriod = startPeriod,
        endPeriod = endPeriod,
    )

    @Test
    fun `课程没超出生息表时，节次原样不动`() {
        val periods = semester(8).gridPeriods(listOf(course(1, 2)))
        assertEquals(8, periods.size)
        assertEquals((1..8).toList(), periods.map { it.period })
    }

    @Test
    fun `没有课程时也不动`() {
        assertEquals((1..12).toList(), semester(12).gridPeriods(emptyList()).map { it.period })
    }

    @Test
    fun `课程排到作息表之外时，网格要补到那一节`() {
        // 作息到第 8 节，课排到 8-10 节
        val periods = semester(8).gridPeriods(listOf(course(8, 10)))
        assertEquals((1..10).toList(), periods.map { it.period })
    }

    @Test
    fun `补出来的节次只有序号，没有上下课时间`() {
        val periods = semester(8).gridPeriods(listOf(course(8, 10)))
        val nine = periods.first { it.period == 9 }
        assertEquals("", nine.start)
        assertEquals("", nine.end)
        // 原本就有的节次不能被抹掉时间
        val eight = periods.first { it.period == 8 }
        assertEquals("08:00", eight.start)
    }

    @Test
    fun `多门课取最靠后的那一节`() {
        val periods = semester(8).gridPeriods(listOf(course(1, 3), course(5, 11), course(2, 4)))
        assertEquals((1..11).toList(), periods.map { it.period })
    }

    @Test
    fun `解析歪掉的节次不会把网格撑爆`() {
        val periods = semester(8).gridPeriods(listOf(course(1, 999)))
        assertEquals(MAX_GRID_PERIOD, periods.size)
        assertTrue(periods.map { it.period }.max() <= MAX_GRID_PERIOD)
    }

    @Test
    fun `不显示晚课时，补出来的节次接在可见节次后面`() {
        // 上午 1-4 节 + 晚上 9-10 节，关掉晚课只留 1-4
        val evening = Semester(
            periods = listOf(
                PeriodTime(period = 1, start = "08:00", end = "08:45"),
                PeriodTime(period = 2, start = "08:55", end = "09:40"),
                PeriodTime(period = 3, start = "10:00", end = "10:45"),
                PeriodTime(period = 4, start = "10:55", end = "11:40"),
                PeriodTime(period = 9, start = "19:00", end = "19:45"),
            ),
            showEvening = false,
        )
        val periods = evening.gridPeriods(listOf(course(4, 6)))
        assertEquals(listOf(1, 2, 3, 4, 5, 6), periods.map { it.period })
        assertEquals("", periods.first { it.period == 5 }.start)
    }
}
