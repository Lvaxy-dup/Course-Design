package com.dshaness.coursetable.ui.profile

import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.data.JwAcademicTerm
import com.dshaness.coursetable.data.OrgMember
import com.dshaness.coursetable.data.Semester
import com.dshaness.coursetable.data.WeekOnlyCourse
import com.dshaness.coursetable.jw.JwClassOption
import com.dshaness.coursetable.jw.JwClassOptions
import com.dshaness.coursetable.jw.JwClassQuery
import com.dshaness.coursetable.jw.JwClassSchedule
import com.dshaness.coursetable.jw.JwLoginRequired
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassImportFlowTest {
    private val term = JwAcademicTerm(2026, 1)
    private val options = JwClassOptions(
        term = term,
        years = listOf(JwClassOption("2026", "2026-2027")),
        departments = listOf(JwClassOption("D1", "计算机系")),
        grades = listOf(JwClassOption("2025", "2025")),
        campuses = listOf(JwClassOption("C1", "文昌校区")),
    )
    private val majors = listOf(JwClassOption("M1", "物联网工程"))
    private val classes = listOf(
        JwClassOption("CLASS1", "物联网2025-1班"),
        JwClassOption("CLASS2", "物联网2025-2班"),
    )
    private val schedule = JwClassSchedule(
        classId = "CLASS1",
        className = "物联网2025-1班",
        term = term,
        courses = listOf(
            Course(name = "操作系统", weekday = 1, startPeriod = 3, endPeriod = 5, weeks = listOf(1, 2)),
        ),
        startDate = "2026-09-07",
        totalWeeks = 19,
        timeUnconfirmed = listOf(
            WeekOnlyCourse(name = "认知实习", teacher = "王老师", weeks = listOf(15)),
        ),
    )

    private class FakeGateway(
        val options: JwClassOptions,
        val majors: List<JwClassOption>,
        val classes: List<JwClassOption>,
        val schedule: JwClassSchedule,
    ) : ClassImportGateway {
        var scheduleCalls = 0
        var scheduleError: Exception? = null
        var majorCalls = 0

        override suspend fun options() = options
        override suspend fun majors(query: JwClassQuery): List<JwClassOption> {
            majorCalls++
            return majors
        }
        override suspend fun classes(query: JwClassQuery) = classes
        override suspend fun schedule(query: JwClassQuery, classId: String): JwClassSchedule {
            scheduleCalls++
            scheduleError?.let { throw it }
            return schedule.copy(classId = classId)
        }
    }

    private class FakeSink : ClassImportSink {
        var saved: OrgMember? = null
        var outcome = ClassImportOutcome(true, "已添加", "已添加", "已添加")
        override fun save(member: OrgMember): ClassImportOutcome {
            saved = member
            return outcome
        }
    }

    private fun flow(
        gateway: FakeGateway = FakeGateway(options, majors, classes, schedule),
        sink: FakeSink = FakeSink(),
        remembered: JwClassQuery? = null,
    ): Triple<ClassImportFlow, FakeGateway, FakeSink> {
        val f = ClassImportFlow(
            gateway = gateway,
            sink = sink,
            semester = { Semester(startDate = "2026-09-07", totalWeeks = 19) },
            rememberedQuery = { remembered },
            persistQuery = {},
            onLoginRequired = {},
            scope = CoroutineScope(Dispatchers.Unconfined),
        )
        return Triple(f, gateway, sink)
    }

    @Test
    fun loadRestoresRememberedFiltersAndAutoLoads() {
        val remembered = JwClassQuery(2026, 1, "2025", "D1", "M1", "C1")
        val (f, gateway, _) = flow(remembered = remembered)
        f.load()
        val state = f.state.value
        assertEquals("D1", state.department)
        assertEquals("2025", state.grade)
        assertEquals("M1", state.major)
        assertEquals(classes, state.classes)
        assertFalse(state.busy)
        assertEquals(1, gateway.majorCalls)
    }

    @Test
    fun sameClassReopensCachedPreview() {
        val (f, gateway, _) = flow()
        f.load()
        f.selectClass(classes[0])
        assertEquals(1, gateway.scheduleCalls)
        assertNotNull(f.state.value.preview)
        f.setName("小明")
        f.dismissSheet()
        f.selectClass(classes[0])
        assertEquals(1, gateway.scheduleCalls)
        assertTrue(f.state.value.sheetOpen)
        assertEquals("小明", f.state.value.name)
    }

    @Test
    fun anotherClassClearsNoteAndShowsLoginError() {
        val (f, gateway, _) = flow()
        f.load()
        f.selectClass(classes[0])
        f.setName("小明")
        gateway.scheduleError = JwLoginRequired("请重新登录")
        f.selectClass(classes[1])
        assertEquals("", f.state.value.name)
        assertTrue(f.state.value.previewNeedsLogin)
        assertTrue(f.state.value.previewError.contains("重新登录"))
    }

    @Test
    fun saveReturnsOutcomeAndPreservesPendingCourse() {
        val (f, _, sink) = flow()
        f.load()
        f.selectClass(classes[0])
        f.setName("小明")
        val outcome = f.save()
        assertTrue(outcome?.success == true)
        assertFalse(f.state.value.sheetOpen)
        assertEquals("小明", sink.saved?.name)
        assertEquals(listOf("认知实习"), sink.saved?.timeUnconfirmed?.map { it.name })
        assertTrue(sink.saved?.courses?.isNotEmpty() == true)
    }

    @Test
    fun failedSaveKeepsSheetOpen() {
        val (f, _, sink) = flow()
        f.load()
        f.selectClass(classes[0])
        sink.outcome = ClassImportOutcome(false, "已存在", "请稍后重试")
        val outcome = f.save()
        assertFalse(outcome?.success == true)
        assertTrue(f.state.value.sheetOpen)
        assertTrue(f.state.value.saveError.contains("已存在"))
    }

    @Test
    fun onlyPendingArrangementsAreStillSaveable() {
        val onlyPending = schedule.copy(courses = emptyList())
        val gateway = FakeGateway(options, majors, classes, onlyPending)
        val (f, _, sink) = flow(gateway = gateway)
        f.load()
        f.selectClass(classes[0])
        assertTrue(f.save()?.success == true)
        assertEquals(1, sink.saved?.timeUnconfirmed?.size)
    }
}
