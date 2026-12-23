package com.dshaness.coursetable.data

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 上课提醒的排期。这段逻辑以前只存在于安卓的 AlarmManager 调度里、一行测试都没有，
 * 现在在 core 里、两个平台共用，所以把边界都钉住。
 *
 * 时区显式传 UTC，结果才和跑测的机器无关（否则换台机器就红）。
 */
class ReminderPlanTest {

    private val utc = TimeZone.UTC

    /** 2026-10-12 是周一，第 7 周（开学 2026-08-31）。 */
    private val semester = Semester(
        name = "2026 秋",
        startDate = "2026-08-31",
        totalWeeks = 20,
        periods = listOf(
            PeriodTime(period = 1, start = "08:00", end = "08:45"),
            PeriodTime(period = 2, start = "08:55", end = "09:40"),
            PeriodTime(period = 3, start = "14:00", end = "14:45"),
        ),
    )

    private fun at(dateTime: String): Long =
        LocalDateTime.parse(dateTime).toInstant(utc).toEpochMilliseconds()

    private fun course(
        id: String = "c1",
        name: String = "高等数学",
        weekday: Int = 1,
        startPeriod: Int = 1,
        weeks: List<Int> = emptyList(),
        location: String = "教三-201",
    ) = Course(
        id = id,
        name = name,
        weekday = weekday,
        startPeriod = startPeriod,
        endPeriod = startPeriod,
        weeks = weeks,
        location = location,
    )

    @Test
    fun `提前十分钟提醒周一第一节`() {
        // 周一 00:00 时往后排
        val plan = planReminders(
            semester = semester,
            courses = listOf(course()),
            nowMillis = at("2026-10-12T00:00:00"),
            minutesBefore = 10,
            zone = utc,
        )
        val first = plan.first()
        assertEquals("高等数学", first.courseName)
        assertEquals(at("2026-10-12T07:50:00"), first.triggerAtMillis, "08:00 的课要 07:50 提醒")
        assertEquals("08:00", first.startTimeText)
        assertEquals("2026-10-12", first.dateIso)
    }

    @Test
    fun `通知文案和安卓一致`() {
        val plan = planReminders(
            semester = semester,
            courses = listOf(course()),
            nowMillis = at("2026-10-12T00:00:00"),
            minutesBefore = 10,
            zone = utc,
        )
        val first = plan.first()
        assertEquals("10 分钟后上《高等数学》", first.title)
        assertEquals("08:00 · 第1节 · 教三-201", first.body)
    }

    @Test
    fun `地点为空时正文不留空段`() {
        val plan = planReminders(
            semester = semester,
            courses = listOf(course(location = "")),
            nowMillis = at("2026-10-12T00:00:00"),
            minutesBefore = 5,
            zone = utc,
        )
        assertEquals("08:00 · 第1节", plan.first().body)
    }

    @Test
    fun `连续课程可以跳过下一门的提醒`() {
        val courses = listOf(
            course(id = "p2", startPeriod = 2),
            course(id = "p3", startPeriod = 3),
        )
        val skipped = planReminders(
            semester = semester,
            courses = courses,
            nowMillis = at("2026-10-12T00:00:00"),
            minutesBefore = 10,
            zone = utc,
            skipBackToBack = true,
        ).filter { it.dateIso == "2026-10-12" }
        assertEquals(listOf("p2"), skipped.map { it.courseId }, "只提醒前一门")

        val all = planReminders(
            semester = semester,
            courses = courses,
            nowMillis = at("2026-10-12T00:00:00"),
            minutesBefore = 10,
            zone = utc,
            skipBackToBack = false,
        ).filter { it.dateIso == "2026-10-12" }
        assertEquals(listOf("p2", "p3"), all.map { it.courseId })
    }

    @Test
    fun `课程可以单独覆盖分钟数并在正文追加自定义信息`() {
        val plan = planReminders(
            semester = semester,
            courses = listOf(
                course().copy(reminderMinutes = 30, reminderNote = "带实验报告"),
            ),
            nowMillis = at("2026-10-12T00:00:00"),
            minutesBefore = 10,
            zone = utc,
        )
        val first = plan.first()
        assertEquals(30, first.minutesBefore)
        assertEquals(at("2026-10-12T07:30:00"), first.triggerAtMillis)
        assertEquals("30 分钟后上《高等数学》", first.title)
        assertEquals("08:00 · 第1节 · 教三-201\n带实验报告", first.body)
    }

    @Test
    fun `课程可以单独关闭而全局仍开着`() {
        val plan = planReminders(
            semester = semester,
            courses = listOf(course().copy(reminderMinutes = 0)),
            nowMillis = at("2026-10-12T00:00:00"),
            minutesBefore = 30,
            zone = utc,
        )
        assertTrue(plan.isEmpty())
    }

    @Test
    fun `全局关闭时课程仍可用自己的分钟数`() {
        val plan = planReminders(
            semester = semester,
            courses = listOf(course().copy(reminderMinutes = 15)),
            nowMillis = at("2026-10-12T00:00:00"),
            minutesBefore = 0,
            zone = utc,
        )
        assertEquals(at("2026-10-12T07:45:00"), plan.first().triggerAtMillis)
    }

    @Test
    fun `关闭提醒时不排任何东西`() {
        for (minutes in listOf(0, -1)) {
            val plan = planReminders(
                semester = semester,
                courses = listOf(course()),
                nowMillis = at("2026-10-12T00:00:00"),
                minutesBefore = minutes,
                zone = utc,
            )
            assertTrue(plan.isEmpty(), "提前 $minutes 分钟应当是关闭")
        }
    }

    @Test
    fun `已经过去的课不排`() {
        // 周一 08:30：07:50 那个提醒点已经过了
        val plan = planReminders(
            semester = semester,
            courses = listOf(course()),
            nowMillis = at("2026-10-12T08:30:00"),
            minutesBefore = 10,
            zone = utc,
        )
        // 只剩下一周（10-19）的那次
        assertEquals(1, plan.size)
        assertEquals("2026-10-19", plan.first().dateIso)
    }

    @Test
    fun `同一门课每周都会排一次，按时间排序`() {
        val plan = planReminders(
            semester = semester,
            courses = listOf(course()),
            nowMillis = at("2026-10-12T00:00:00"),
            minutesBefore = 10,
            horizonDays = 14,
            zone = utc,
        )
        // 14 天里有两个周一：10-12 和 10-19
        assertEquals(2, plan.size)
        assertTrue(plan[0].triggerAtMillis < plan[1].triggerAtMillis)
    }

    @Test
    fun `不在周次里的课不排`() {
        val plan = planReminders(
            semester = semester,
            courses = listOf(course(weeks = listOf(1, 2))),
            nowMillis = at("2026-10-12T00:00:00"),
            minutesBefore = 10,
            zone = utc,
        )
        assertTrue(plan.isEmpty(), "第 7 周不在 1-2 周里")
    }

    @Test
    fun `假期和开学前不排`() {
        // 2026-08-24 是开学前一周
        val plan = planReminders(
            semester = semester,
            courses = listOf(course()),
            nowMillis = at("2026-08-24T00:00:00"),
            minutesBefore = 10,
            horizonDays = 3,
            zone = utc,
        )
        assertTrue(plan.isEmpty(), "开学前不该有提醒")
    }

    @Test
    fun `没有开学日期就一条都不排`() {
        val plan = planReminders(
            semester = semester.copy(startDate = ""),
            courses = listOf(course()),
            nowMillis = at("2026-10-12T00:00:00"),
            minutesBefore = 10,
            zone = utc,
        )
        assertTrue(plan.isEmpty())
    }

    @Test
    fun `节次时间里没有开始时间的课跳过`() {
        val noTime = semester.copy(periods = listOf(PeriodTime(period = 1, start = "", end = "")))
        val plan = planReminders(
            semester = noTime,
            courses = listOf(course()),
            nowMillis = at("2026-10-12T00:00:00"),
            minutesBefore = 10,
            zone = utc,
        )
        assertTrue(plan.isEmpty())
    }

    @Test
    fun `多门课按触发时间排好序`() {
        val plan = planReminders(
            semester = semester,
            courses = listOf(
                course(id = "c3", name = "第三节的课", startPeriod = 3),
                course(id = "c1", name = "第一节的课", startPeriod = 1),
                course(id = "c2", name = "第二节的课", startPeriod = 2),
            ),
            nowMillis = at("2026-10-12T00:00:00"),
            minutesBefore = 5,
            horizonDays = 1,
            zone = utc,
        )
        assertEquals(listOf("第一节的课", "第二节的课", "第三节的课"), plan.map { it.courseName })
    }

    @Test
    fun `条数会被上限截断`() {
        val plan = planReminders(
            semester = semester,
            courses = listOf(course()),
            nowMillis = at("2026-10-12T00:00:00"),
            minutesBefore = 10,
            horizonDays = 14,
            limit = 1,
            zone = utc,
        )
        assertEquals(1, plan.size)
        assertEquals("2026-10-12", plan.first().dateIso, "截断要保留最近的")
    }

    @Test
    fun `默认上限不超过 iOS 的 64 条待触发通知限制`() {
        assertTrue(MAX_REMINDERS <= 60, "iOS 每个 App 最多 64 条待触发本地通知，要留余量")
    }
}
