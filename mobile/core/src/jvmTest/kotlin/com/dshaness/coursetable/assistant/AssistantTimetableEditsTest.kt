package com.dshaness.coursetable.assistant

import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.data.CourseAdjustment
import com.dshaness.coursetable.data.TextFileStore
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.data.TimetableStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AssistantTimetableEditsTest {
    private val monday = Course(name = "示例物理", weekday = 1, startPeriod = 1, endPeriod = 2, reminderMinutes = 8)
    private val friday = Course(name = "示例物理", weekday = 5, startPeriod = 3, endPeriod = 4, reminderMinutes = 16)

    @Test fun multipleMatchesReturnCandidatesAndAnExplicitSlotResolvesOne() {
        val data = TimetableData(courses = listOf(monday, friday))
        val cancel = request("adjust_course_schedule", """{"action":"cancel","week":1,"course_name":"物理"}""")
        val ambiguous = assertIs<AssistantEditPreview.Immediate>(prepareAssistantEdit(cancel, data)).result
        assertEquals("ambiguous_course", ambiguous.error)
        assertEquals(2, ambiguous.result!!.jsonObject.getValue("candidates").jsonArray.size)
        val specified = request("adjust_course_schedule", """{"action":"cancel","week":1,"course_name":"物理","from_weekday":5,"from_start_period":3}""")
        val approval = assertIs<AssistantEditPreview.Approval>(prepareAssistantEdit(specified, data))
        assertTrue(approval.ui.summary.contains("周五"))
    }

    @Test fun reminderTreatsWeekSplitRowsOfTheSameSlotAsOneCourse() {
        // 教务把同一节课拆成「1-8 周」「10-16 周」两行：星期、节次都给了，就该一起改，而不是反复说有歧义。
        val early = monday.copy(weeks = (1..8).toList(), location = "示例楼 101")
        val late = monday.copy(weeks = (10..16).toList(), location = "示例楼 202")
        val data = TimetableData(courses = listOf(early, late, friday))
        val remind = request("set_course_reminder", """{"course_name":"示例物理","weekday":1,"start_period":1,"minutes_before":20}""")
        val approval = assertIs<AssistantEditPreview.Approval>(prepareAssistantEdit(remind, data))
        val edit = assertIs<AssistantTimetableEdit.Reminders>(approval.edit)
        assertEquals(listOf(20, 20), edit.updates.map { it.second.reminderMinutes })
        // 不给时段时仍然要问清楚是周一还是周五那节。
        val vague = request("set_course_reminder", """{"course_name":"示例物理","minutes_before":20}""")
        assertEquals("ambiguous_course", assertIs<AssistantEditPreview.Immediate>(prepareAssistantEdit(vague, data)).result.error)
    }

    @Test fun restoringByDestinationRemovesOnlyTheConfirmedOriginRecord() {
        val moved = CourseAdjustment.moved(monday, 1, 2, 3, 2)
        val otherwiseCancelled = CourseAdjustment.cancelled(monday, 2)
        val data = TimetableData(courses = listOf(monday), adjustments = listOf(moved, otherwiseCancelled))
        val file = MemoryFile()
        val store = TimetableStore(file).apply { update { data } }
        val restore = request("adjust_course_schedule", """{"action":"restore","week":2,"course_name":"物理","from_weekday":2,"from_start_period":3}""")
        val approval = assertIs<AssistantEditPreview.Approval>(prepareAssistantEdit(restore, store.current))
        assertTrue(commitAssistantEdit(store, restore, approval))
        assertEquals(listOf(otherwiseCancelled), TimetableStore(file).current.adjustments)
    }

    @Test fun applyingNoteToAllSameNamedCoursesPreservesTheirSeparateMinuteOverrides() {
        val file = MemoryFile()
        val store = TimetableStore(file).apply { update { it.copy(courses = listOf(monday, friday)) } }
        val reminder = request("set_course_reminder", """{"course_name":"示例物理","note":"带实验报告","apply_to_all_matching":true}""")
        val approval = assertIs<AssistantEditPreview.Approval>(prepareAssistantEdit(reminder, store.current))
        assertTrue(commitAssistantEdit(store, reminder, approval))
        val courses = TimetableStore(file).current.courses
        assertEquals(listOf(8, 16), courses.map { it.reminderMinutes })
        assertEquals(listOf("带实验报告", "带实验报告"), courses.map { it.reminderNote })
    }

    @Test fun newlyConflictingOrUnpersistedChangesNeverBecomeVisible() {
        val file = MemoryFile()
        val store = TimetableStore(file).apply { update { it.copy(courses = listOf(monday)) } }
        val move = request("adjust_course_schedule", """{"action":"move","week":1,"course_name":"物理","to_weekday":5,"to_start_period":3}""")
        val approval = assertIs<AssistantEditPreview.Approval>(prepareAssistantEdit(move, store.current))
        store.update { it.copy(courses = it.courses + friday.copy(name = "新增实验")) }
        assertFalse(commitAssistantEdit(store, move, approval))
        assertTrue(store.current.adjustments.isEmpty())
        store.update { it.copy(courses = listOf(monday)) }
        file.fail = true
        assertFailsWith<IllegalStateException> { commitAssistantEdit(store, move, approval) }
        assertTrue(store.current.adjustments.isEmpty())
        assertTrue(TimetableStore(file).current.adjustments.isEmpty())
    }

    @Test fun shortcutsUseSuccessfulNamedStepsAndDeduplicateDestinations() {
        val names = listOf("get_my_courses", "adjust_course_schedule", "get_grades", "get_exams", "get_academic_ranking",
            "find_free_rooms", "get_teaching_evaluations", "query_course_selection", "get_charging_status")
        val finished = names.map { ChatStep(type = "tool_end", name = it, ok = true) }
        val unsuccessful = listOf(ChatStep(type = "tool_end", name = "find_free_rooms", ok = false),
            ChatStep(type = "tool_start", name = "get_grades"), ChatStep(type = "tool_end", ok = true))
        assertTrue(unsuccessful.assistantShortcuts().isEmpty())
        assertEquals(AssistantShortcut.entries, (unsuccessful + finished).assistantShortcuts())
    }

    private fun request(name: String, arguments: String) = ChatEvent("tool_request", name = name,
        callId = "test-call", arguments = Json.parseToJsonElement(arguments).jsonObject)

    private class MemoryFile : TextFileStore {
        private var text: String? = null
        var fail = false
        override val exists get() = text != null
        override fun readText() = checkNotNull(text)
        override fun writeText(text: String) {
            check(!fail)
            this.text = text
        }
    }
}
