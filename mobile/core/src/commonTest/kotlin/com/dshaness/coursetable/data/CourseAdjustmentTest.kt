package com.dshaness.coursetable.data

import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 只改某一周的调课 / 停课（2026-11-11）。 */
class CourseAdjustmentTest {

    private class MemoryFile(var text: String = "") : TextFileStore {
        override val exists: Boolean get() = text.isNotEmpty()
        override fun readText(): String = text
        override fun writeText(text: String) {
            this.text = text
        }
    }

    /** 开学 2026-09-07（周一）；第 5 周周一是 10-05。 */
    private val semester = Semester(startDate = "2026-09-07", totalWeeks = 20)
    private val math = Course(id = "m", name = "高等数学", weekday = 3, startPeriod = 1, endPeriod = 2, weeks = (1..16).toList())
    private val physics = Course(id = "p", name = "大学物理", weekday = 5, startPeriod = 3, endPeriod = 4, weeks = (1..16).toList())

    private fun store(vararg courses: Course) = TimetableStore(MemoryFile()).also {
        it.update { data -> data.copy(semester = semester, courses = courses.toList()) }
    }

    @Test
    fun `拖到周五只改这一周`() {
        val store = store(math, physics)
        store.moveCourseInWeek(math, 5, 5, 6)
        val week5 = store.current.weekLayout(5)
        val moved = week5.courses.single { it.source.id == "m" }
        assertEquals(5, moved.course.weekday)
        assertEquals(6, moved.course.startPeriod)
        assertEquals(7, moved.course.endPeriod)
        assertTrue(moved.moved)
        assertEquals(listOf("m"), week5.vacated.map { it.source.id })
        // 第 4、6 周照旧
        for (week in listOf(4, 6)) {
            val other = store.current.weekLayout(week)
            assertEquals(3, other.courses.single { it.source.id == "m" }.course.weekday)
            assertTrue(other.vacated.isEmpty())
        }
        // 原课没被改
        assertEquals(math, store.current.courses.first { it.id == "m" })
    }

    @Test
    fun `可以把这一周的课调到另一周`() {
        val store = store(math, physics)
        store.moveCourseInWeek(math, 5, 5, 6, toWeek = 6)
        // 第 5 周空出来，留下原位置的虚线
        val week5 = store.current.weekLayout(5)
        assertTrue(week5.courses.none { it.source.id == "m" })
        assertTrue(week5.vacated.single().source.id == "m")
        // 第 6 周除了原本周三的高数，还多出调过来的周五 6-7 节
        val moved = store.current.weekLayout(6).courses.filter { it.source.id == "m" }
        assertEquals(2, moved.size)
        assertEquals(5, moved.single { it.moved }.course.weekday)
        assertEquals(6, moved.single { it.moved }.course.startPeriod)
        assertEquals(6, moved.single { it.moved }.adjustment?.toWeek)
        // 撞课检查按目标周
        assertNull(store.current.moveBlocker(math, 5, 2, 1, toWeek = 6))
        assertEquals(physics, store.current.moveBlocker(math, 5, 5, 2, toWeek = 6))
    }

    @Test
    fun `同步换掉整张课表后调课还在，课程id变了也认得`() {
        val store = store(math, physics)
        store.moveCourseInWeek(math, 5, 5, 6)
        // 自动同步：教务课表整份换掉，id 全是新的
        store.importCourses(listOf(math.copy(id = "m2"), physics.copy(id = "p2")), replace = true)
        val moved = store.current.weekLayout(5).courses.single { it.source.id == "m2" }
        assertEquals(5, moved.course.weekday)
        assertEquals(1, store.current.adjustments.size)
    }

    @Test
    fun `学校自己也改了这节课，调课自动不生效`() {
        val store = store(math, physics)
        store.moveCourseInWeek(math, 5, 5, 6)
        // 学校课表里第 5 周已经没有周三的高数（教务把它挪走了）
        store.importCourses(listOf(math.copy(weeks = (1..16).filter { it != 5 }), physics), replace = true)
        val week5 = store.current.weekLayout(5)
        assertTrue(week5.courses.none { it.source.name == "高等数学" })
        assertTrue(week5.vacated.isEmpty())
    }

    @Test
    fun `停课这周不显示也不提醒`() {
        val store = store(math)
        store.cancelCourseInWeek(math, 5)
        val week5 = store.current.weekLayout(5)
        assertTrue(week5.courses.isEmpty())
        assertTrue(week5.vacated.single().cancelled)
        // 第 5 周周三 10-07
        assertTrue(store.current.coursesOn(LocalDate(2026, 10, 7)).isEmpty())
        assertEquals(1, store.current.coursesOn(LocalDate(2026, 10, 14)).size)
    }

    @Test
    fun `提醒跟着调过的时间走`() {
        val data = store(math).also { it.moveCourseInWeek(math, 5, 5, 6) }.current
        // 第 5 周周一 08:00（UTC），往后排 7 天
        val now = LocalDateTime(2026, 10, 5, 0, 0).toInstant(TimeZone.UTC).toEpochMilliseconds()
        val plan = planReminders(data.semester, data.courses, now, 30, horizonDays = 7, zone = TimeZone.UTC, adjustments = data.adjustments)
        assertEquals(listOf("2026-10-09"), plan.map { it.dateIso })
        assertEquals("14:00", plan.single().startTimeText)
    }

    @Test
    fun `拖回原位等于恢复，撞课能查出来`() {
        val store = store(math, physics)
        store.moveCourseInWeek(math, 5, 5, 6)
        assertEquals(physics, store.current.moveBlocker(math, 5, 5, 4))
        assertNull(store.current.moveBlocker(math, 5, 5, 1))
        // 别的课可以放进调走后空出来的周三 1-2
        assertNull(store.current.moveBlocker(physics, 5, 3, 1))
        store.moveCourseInWeek(math, 5, 3, 1)
        assertTrue(store.current.adjustments.isEmpty())
    }

    @Test
    fun `手动改课名后调课跟着走，删课一起清掉`() {
        val store = store(math)
        store.moveCourseInWeek(math, 5, 5, 6)
        store.upsertCourse(math.copy(name = "高等数学A"))
        assertEquals("高等数学A", store.current.weekLayout(5).courses.single().course.name)
        assertEquals(5, store.current.weekLayout(5).courses.single().course.weekday)
        store.deleteCourse("m")
        assertTrue(store.current.adjustments.isEmpty())
    }

    @Test
    fun `看好友课表不套我的调课`() {
        val store = store(math)
        store.moveCourseInWeek(math, 5, 5, 6)
        val friend = OrgMember(id = "f", name = "张三", courses = listOf(math))
        assertTrue(FriendTimetable.view(friend, store.current).adjustments.isEmpty())
    }

    @Test
    fun `文案`() {
        val a = CourseAdjustment.moved(math, 5, 5, 6)
        assertEquals("周三 1–2节 → 周五 6–7节", CourseAdjustmentText.summary(math, a))
        assertEquals("周三 1–2节 停课", CourseAdjustmentText.summary(math, CourseAdjustment.cancelled(math, 5)))
    }
}
