package com.dshaness.coursetable.ui.assistant

import com.dshaness.coursetable.assistant.AssistantPermissions
import com.dshaness.coursetable.assistant.ChatStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantTimelineTest {
    private fun start(id: String, name: String, label: String) = ChatStep("tool_start", id, label, "", null, name)
    private fun end(id: String, name: String, label: String, ok: Boolean?, title: String = "") = ChatStep("tool_end", id, label, title, ok, name)

    @Test fun startAndEndOfTheSameCallMergeIntoOneRowInOrder() {
        val rows = listOf(
            start("a", "get_next_course", "查询下节课"),
            start("b", "get_charging_status", "查询充电桩空闲"),
            end("a", "get_next_course", "查询下节课", ok = true, title = "12月5日"),
            end("b", "get_charging_status", "查询充电桩空闲", ok = false),
        ).timeline(live = false)
        assertEquals(listOf("a", "b"), rows.map { it.id })
        assertEquals(StepState.Done, rows[0].state)
        assertEquals("12月5日", rows[0].title)
        assertEquals(StepState.Failed, rows[1].state)
    }

    @Test fun unfinishedStepIsRunningWhileLiveAndStoppedAfterwards() {
        val steps = listOf(start("a", "get_my_courses", "查询课表"))
        assertEquals(StepState.Running, steps.timeline(live = true).single().state)
        assertEquals(StepState.Stopped, steps.timeline(live = false).single().state)
    }

    /** 服务器最终快照可能只带 tool_end；ok 为空（老后端）也按完成算。 */
    @Test fun endOnlySnapshotsAndMissingOkCountAsDone() {
        val rows = listOf(end("s1", "search_text", "查找关键词", ok = null), end("s2", "read_section", "阅读原文", ok = true)).timeline(live = false)
        assertEquals(listOf(StepState.Done, StepState.Done), rows.map { it.state })
    }

    @Test fun stepsWithoutIdsStayDistinct() {
        val rows = listOf(end("", "search_text", "查找关键词", ok = true), end("", "search_text", "查找关键词", ok = true)).timeline(live = false)
        assertEquals(2, rows.size)
    }

    @Test fun captionsReadNaturallyAndDeclinedWritesAreNotCalledErrors() {
        val row = TimelineStep("a", "adjust_course_schedule", "临时调课或停课", "", StepState.Running)
        assertEquals("正在临时调课或停课", row.caption())
        assertEquals("临时调课或停课", row.copy(state = StepState.Done).caption())
        assertEquals("临时调课或停课没有完成", row.copy(state = StepState.Failed).caption())
        assertEquals("正在查阅资料", row.copy(label = "").caption())
    }

    @Test fun progressLosesTheExecutePrefixAndEllipsis() {
        assertEquals("查询课表", cleanProgress("正在执行：查询课表…"))
        assertEquals("正在整理回答", cleanProgress("正在整理回答…"))
        assertEquals("正在思考", cleanProgress(""))
    }

    @Test fun startersFollowEnabledCapabilitiesAndAlwaysOfferPublicQuestions() {
        val all = starters(AssistantPermissions(timetableEnabled = true, academicEnabled = true, chargingEnabled = true)).map { it.text }
        assertEquals(listOf("下节课在哪上？", "现在哪里有空的充电桩？", "最近有哪些考试？", "转专业有哪些申请条件？"), all)
        val none = starters(AssistantPermissions(timetableEnabled = false, academicEnabled = false, chargingEnabled = false, socialEnabled = false)).map { it.text }
        assertEquals(listOf("转专业有哪些申请条件？", "周末回市区的班车几点？"), none)
        assertTrue(starters(AssistantPermissions()).size <= 4)
    }
}
