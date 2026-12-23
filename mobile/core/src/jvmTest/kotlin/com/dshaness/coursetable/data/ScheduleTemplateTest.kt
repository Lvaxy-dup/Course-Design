package com.dshaness.coursetable.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduleTemplateTest {

    private val default = ScheduleTemplate()

    @Test
    fun `默认参数排出一整天十二节`() {
        val periods = default.buildPeriods()
        assertEquals(12, periods.size)
        assertEquals(listOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12), periods.map { it.period })
    }

    @Test
    fun `上午的时间按 45 分钟一节 10 分钟课间 第2节后大课间算出来`() {
        val morning = default.buildPeriods().take(4)
        assertEquals(listOf("08:00", "08:55", "10:00", "10:55"), morning.map { it.start })
        assertEquals(listOf("08:45", "09:40", "10:45", "11:40"), morning.map { it.end })
    }

    @Test
    fun `下午和晚上的起始时间互不影响`() {
        val periods = default.buildPeriods()
        assertEquals("14:00", periods[4].start)
        assertEquals("17:40", periods[7].end)
        assertEquals("19:00", periods[8].start)
        assertEquals("22:40", periods[11].end)
    }

    @Test
    fun `关掉大课间之后所有间隔都用小课间`() {
        val template = default.copy(longBreakAfterPeriod = 0)
        val morning = template.buildPeriods().take(4)
        assertEquals(listOf("08:00", "08:55", "09:50", "10:45"), morning.map { it.start })
    }

    @Test
    fun `没有晚课时总节数变少`() {
        val template = default.copy(eveningCount = 0)
        assertEquals(8, template.buildPeriods().size)
        assertEquals(8, template.totalPeriods)
    }

    @Test
    fun `每节时长改成 40 分钟会重新排`() {
        val template = default.copy(periodMinutes = 40, longBreakAfterPeriod = 0, shortBreakMinutes = 5)
        val morning = template.buildPeriods().take(3)
        assertEquals(listOf("08:00", "08:45", "09:30"), morning.map { it.start })
        assertEquals(listOf("08:40", "09:25", "10:10"), morning.map { it.end })
    }

    // -------------------------------------------------------------- 校验

    @Test
    fun `时间格式不对会被拦下来`() {
        assertTrue(default.copy(morningStart = "8点").problems().isNotEmpty())
        assertTrue(default.copy(morningStart = "08:00").problems().isEmpty())
    }

    @Test
    fun `节数超出上限会被拦下来`() {
        assertTrue(default.copy(morningCount = 9).problems().isNotEmpty())
        assertTrue(default.copy(morningCount = 0).problems().isNotEmpty())
    }

    @Test
    fun `总节数太多会被拦下来`() {
        val template = default.copy(morningCount = 8, afternoonCount = 8, eveningCount = 8)
        assertTrue(template.problems().any { it.contains("最多") })
    }

    @Test
    fun `下午和上午时间重叠会给出提醒但不阻止生成`() {
        val template = default.copy(afternoonStart = "09:00")
        assertTrue(template.problems().isEmpty())
        assertTrue(template.warnings().isNotEmpty())
    }

    // ------------------------------------------------------------ 反推参数

    /**
     * 这个功能上线前有人已经手动排过作息，打开面板时要能还原出他原来的参数，
     * 而不是丢给他一堆默认值。
     */
    @Test
    fun `能从现有作息反推出原来的参数`() {
        val guessed = ScheduleTemplate.guessFrom(default.buildPeriods())
        assertEquals(default.periodMinutes, guessed.periodMinutes)
        assertEquals(default.shortBreakMinutes, guessed.shortBreakMinutes)
        assertEquals(default.longBreakAfterPeriod, guessed.longBreakAfterPeriod)
        assertEquals(default.longBreakMinutes, guessed.longBreakMinutes)
        assertEquals(default.morningStart, guessed.morningStart)
        assertEquals(default.morningCount, guessed.morningCount)
        assertEquals(default.afternoonStart, guessed.afternoonStart)
        assertEquals(default.afternoonCount, guessed.afternoonCount)
        assertEquals(default.eveningStart, guessed.eveningStart)
        assertEquals(default.eveningCount, guessed.eveningCount)
    }

    @Test
    fun `只有上午课的作息反推出来没有下午和晚课`() {
        val onlyMorning = default.copy(afternoonCount = 0, eveningCount = 0)
        val guessed = ScheduleTemplate.guessFrom(onlyMorning.buildPeriods())
        assertEquals(4, guessed.morningCount)
        assertEquals(0, guessed.afternoonCount)
        assertEquals(0, guessed.eveningCount)
    }

    @Test
    fun `空作息返回默认参数`() {
        assertEquals(ScheduleTemplate(), ScheduleTemplate.guessFrom(emptyList()))
    }
}
