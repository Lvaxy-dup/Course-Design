package com.dshaness.coursetable.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 一周可用性表：7 行 × 上午/下午，按作息时间切，18:00 后的晚课先归下午。 */
class OrgAvailabilityTest {

    @Test
    fun `12 点前算上午 12 点起算下午 18 点后仍算下午`() {
        assertEquals(DayPart.Morning, OrgAvailability.dayPartOf("08:00"))
        assertEquals(DayPart.Morning, OrgAvailability.dayPartOf("11:59"))
        assertEquals(DayPart.Afternoon, OrgAvailability.dayPartOf("12:00"))
        assertEquals(DayPart.Afternoon, OrgAvailability.dayPartOf("17:59"))
        assertEquals(DayPart.Afternoon, OrgAvailability.dayPartOf("18:00"))
        assertEquals(DayPart.Afternoon, OrgAvailability.dayPartOf("19:00"))
        assertEquals(DayPart.Afternoon, OrgAvailability.dayPartOf("23:30"))
    }

    @Test
    fun `时间解析不了时按上午兜底`() {
        assertEquals(DayPart.Morning, OrgAvailability.dayPartOf(null))
        assertEquals(DayPart.Morning, OrgAvailability.dayPartOf(""))
        assertEquals(DayPart.Morning, OrgAvailability.dayPartOf("上午"))
        assertEquals(DayPart.Morning, OrgAvailability.dayPartOf("25:99"))
    }

    @Test
    fun `课程按成员自己作息的开始时间归类`() {
        val course = Course(name = "晚课", weekday = 1, startPeriod = 11, endPeriod = 12)
        assertEquals(DayPart.Afternoon, OrgAvailability.dayPartOfCourse(course, OrgFixtures.periodStarts))

        val morning = Course(name = "早课", weekday = 1, startPeriod = 5, endPeriod = 5)
        assertEquals(DayPart.Morning, OrgAvailability.dayPartOfCourse(morning, OrgFixtures.periodStarts))
    }

    @Test
    fun `成员没带作息时用兜底作息 再没有就按节次兜底`() {
        val sixth = Course(name = "第六节", weekday = 1, startPeriod = 6, endPeriod = 6)
        // 成员没带 -> 用本机作息（第 6 节 14:00）
        assertEquals(DayPart.Afternoon, OrgAvailability.dayPartOfCourse(sixth, emptyList(), OrgFixtures.periods))
        // 两边都没有 -> 1–5 上午、6 起下午
        assertEquals(DayPart.Afternoon, OrgAvailability.dayPartOfCourse(sixth, emptyList(), emptyList()))
        val fifth = sixth.copy(startPeriod = 5, endPeriod = 5)
        assertEquals(DayPart.Morning, OrgAvailability.dayPartOfCourse(fifth, emptyList(), emptyList()))
    }

    @Test
    fun `整张表 7 行 无人有课时写无人有课`() {
        val rows = OrgAvailability.table(listOf(OrgFixtures.availabilityMember()))
        assertEquals(7, rows.size)
        assertEquals(listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日"), rows.map { it.label })
        assertEquals("张三有课", rows[0].morning.text)
        assertEquals("张三有课", rows[0].afternoon.text)
        assertEquals("无人有课", rows[1].morning.text)
        assertEquals("无人有课", rows[1].afternoon.text)
        assertFalse(rows[1].morning.busy)
    }

    @Test
    fun `多人同格写全名字 一个人只出现一次`() {
        val members = listOf(
            OrgFixtures.availabilityMember(name = "张三"),
            OrgFixtures.availabilityMember(
                name = "李四",
                courses = listOf(
                    Course(name = "英语", weekday = 1, startPeriod = 3, endPeriod = 3),
                    Course(name = "体育", weekday = 1, startPeriod = 4, endPeriod = 4),
                    Course(name = "晚课", weekday = 1, startPeriod = 11, endPeriod = 11),
                ),
            ),
            OrgFixtures.availabilityMember(
                name = "王小明",
                courses = listOf(Course(name = "电路", weekday = 1, startPeriod = 7, endPeriod = 7)),
            ),
        )
        val monday = OrgAvailability.table(members).first()
        assertEquals("张三、李四有课", monday.morning.text)
        assertEquals("张三、李四、王小明有课", monday.afternoon.text)
    }

    @Test
    fun `晚上 18 点后的课归入下午`() {
        val member = OrgFixtures.availabilityMember(
            name = "李四",
            courses = listOf(Course(name = "晚课", weekday = 3, startPeriod = 11, endPeriod = 12)),
            periodStarts = OrgFixtures.periodStarts,
        )
        val wednesday = OrgAvailability.table(listOf(member))[2]
        assertEquals("无人有课", wednesday.morning.text)
        assertEquals("李四有课", wednesday.afternoon.text)
    }

    @Test
    fun `跨过中午的课只按开始时间归上午`() {
        val member = OrgFixtures.availabilityMember(
            name = "张三",
            courses = listOf(Course(name = "跨午", weekday = 2, startPeriod = 5, endPeriod = 6)),
        )
        val tuesday = OrgAvailability.table(listOf(member))[1]
        assertEquals("张三有课", tuesday.morning.text)
        assertEquals("无人有课", tuesday.afternoon.text)
    }

    @Test
    fun `空名字的人不会出现在表里`() {
        val rows = OrgAvailability.table(
            listOf(
                OrgFixtures.availabilityMember(name = "  "),
                OrgFixtures.availabilityMember(name = "张三"),
            ),
        )
        assertEquals("张三有课", rows[0].morning.text)
    }

    @Test
    fun `作息表摊成开始时间数组时按节次对齐`() {
        val starts = OrgAvailability.periodStarts(
            listOf(PeriodTime(1, "08:00", "08:40"), PeriodTime(3, "10:00", "10:40")),
        )
        assertEquals(listOf("08:00", "", "10:00"), starts)
        assertTrue(OrgAvailability.periodStarts(emptyList()).isEmpty())
    }
}
