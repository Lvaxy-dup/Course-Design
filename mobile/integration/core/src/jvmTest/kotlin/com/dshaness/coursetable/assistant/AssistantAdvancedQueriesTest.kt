package com.dshaness.coursetable.assistant

import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.data.FriendData
import com.dshaness.coursetable.data.OrgData
import com.dshaness.coursetable.data.OrgMember
import com.dshaness.coursetable.data.Organization
import com.dshaness.coursetable.data.PeriodTime
import com.dshaness.coursetable.data.Semester
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.jw.JwEvaluationCourse
import com.dshaness.coursetable.jw.JwFreeRoom
import com.dshaness.coursetable.jw.JwRoomOption
import com.dshaness.coursetable.jw.JwRoomOptions
import com.dshaness.coursetable.jw.JwRoomPage
import com.dshaness.coursetable.jw.JwRoomScope
import com.dshaness.coursetable.jw.JwSelectionCategory
import com.dshaness.coursetable.jw.JwSelectionChosen
import com.dshaness.coursetable.jw.JwSelectionContext
import com.dshaness.coursetable.jw.JwSelectionCourse
import com.dshaness.coursetable.jw.JwSelectionOffer
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AssistantAdvancedQueriesTest {
    private val now = Instant.parse("2026-12-04T00:15:00Z").toEpochMilli()
    private val term = JwRoomOption("test-term", "示例学期")
    private val campus = JwRoomOption("test-campus", "文昌校区")
    private val building = JwRoomOption("test-building", "示例教学楼")
    private val semester = Semester(startDate = "2026-11-30", periods = listOf(
        PeriodTime(1, "08:00", "08:45"), PeriodTime(2, "09:00", "09:45"), PeriodTime(3, "10:00", "10:45"),
    ))
    private val timetable = TimetableData(semester = semester,
        courses = listOf(Course(name = "本机示例数学", weekday = 5, startPeriod = 1, endPeriod = 1)))
    private val roomScope = JwRoomScope(term, campus, listOf(1), (1..3).map { JwRoomOption("$it", "$it") },
        listOf(building), emptyList())

    @Test fun roomsUseCampusAndDatesToProjectSafePagedResults() {
        val request = request("find_free_rooms", """{"date":"2026-12-04","campus":"文昌","building":"教学楼","start_period":1,"end_period":2,"min_seats":20,"limit":21}""")
        val options = JwRoomOptions(listOf(term), listOf(campus), emptyList(), term.id, campus.id, listOf(1),
            mapOf("csrf_token" to "synthetic-redacted"))
        assertEquals(campus.id, assistantRoomCampus(request, options))
        val search = assistantRoomSearch(request, roomScope, timetable, now)
        assertEquals(listOf(1), search.query.weeks)
        assertEquals(listOf(5), search.query.days)
        assertEquals(listOf(1, 2), search.query.periods)
        assertEquals(building.id, search.query.building)
        assertEquals("20", search.query.minSeats)
        fun room(n: Int) = JwFreeRoom("synthetic-redacted-$n", "test-number", "示例$n", campus.name, building.name, "2", "普通", "80", "30")
        val result = assistantRoomResult(request, search, JwRoomPage((1..15).map(::room), 22, 1),
            JwRoomPage((16..22).map(::room), 22, 2)).safeResult()
        assertEquals("22", result.value("total_count"))
        assertEquals(21, result.getValue("rooms").jsonArray.size)
        assertTrue(result.value("query_summary").contains("周五"))
        assertEquals("80", result.getValue("rooms").jsonArray.first().jsonObject.value("seats"))
    }

    @Test fun roomsReportNoResultsInvalidWeekAndEndOfDaySeparately() {
        val request = request("find_free_rooms")
        val search = assistantRoomSearch(request, roomScope, timetable, now)
        assertEquals("0", assistantRoomResult(request, search, JwRoomPage(emptyList(), 0, 1)).safeResult().value("total_count"))
        val nextWeek = request("find_free_rooms", """{"date":"2026-12-11"}""")
        assertEquals("invalid_week", assertFailsWith<AssistantQueryError> { assistantRoomSearch(nextWeek, roomScope, timetable, now) }.code)
        val late = Instant.parse("2026-12-04T15:00:00Z").toEpochMilli()
        assertEquals("no_periods", assertFailsWith<AssistantQueryError> { assistantRoomSearch(request, roomScope, timetable, late) }.code)
    }

    @Test fun evaluationCountsDraftsAsUnsubmittedAndOmitsUnderlyingFields() {
        val courses = listOf(
            JwEvaluationCourse("test-1", "已交示例", "示例老师", "", true, emptyMap()),
            JwEvaluationCourse("test-2", "草稿示例", "示例老师", "", false, mapOf("tjzt" to "0", "csrf_token" to "synthetic-redacted")),
            JwEvaluationCourse("test-3", "待填示例", "示例老师", "", false, emptyMap()),
        )
        val pending = assistantEvaluationResult(request("get_teaching_evaluations"), courses).safeResult()
        assertEquals("3", pending.value("total_count"))
        assertEquals("1", pending.value("submitted_count"))
        assertEquals("2", pending.value("unsubmitted_count"))
        assertEquals(listOf("已保存未提交", "待评价"), pending.getValue("courses").jsonArray.map { it.jsonObject.value("status_label") })
        val all = request("get_teaching_evaluations", """{"only_unsubmitted":false}""")
        assertEquals(3, assistantEvaluationResult(all, courses).safeResult().getValue("courses").jsonArray.size)
        assertEquals("0", assistantEvaluationResult(all, emptyList()).safeResult().value("returned_count"))
    }

    @Test fun selectionIncludesRemainingSeatsAndConflictsFromBothTimetables() {
        val category = JwSelectionCategory("fixture-category", "示例选课", emptyMap())
        val termFields = mapOf("xkxnm" to "2026", "xkxqm" to "3")
        val context = JwSelectionContext(1, termFields, listOf(category), true, "", "示例学期")
        val course = JwSelectionCourse("synthetic-redacted", "示例选修", "2", category, mapOf("kch" to "21001"))
        val schedule = "星期五第1节{1-2周}"
        val offer = JwSelectionOffer("test-offer", course.name, "示例老师", schedule, "示例楼", "", "2", course,
            mapOf("yxzrs" to "30", "jxbrl" to "40", "session_key" to "synthetic-redacted"))
        val chosen = JwSelectionChosen("other", "other-offer", "已选示例", "", schedule, "", "3.5")
        val offers = listOf(AssistantSelectionOffers(course, listOf(offer)))
        val thisTerm = timetable.copy(semester = semester.copy(name = "2026-2027 第1学期"))
        val result = assistantSelectionResult(request("query_course_selection"), context, listOf(chosen), offers, thisTerm, 1, false).safeResult()
        val section = result.getValue("sections").jsonArray.single().jsonObject
        assertEquals("3.5", result.value("chosen_credits"))
        assertEquals("21001", section.value("course_code"))
        assertEquals("10", section.value("remaining"))
        assertEquals(setOf("已选示例", "本机示例数学"), section.getValue("conflict_courses").jsonArray.map { it.jsonPrimitive.content }.toSet())
        assertEquals("true", result.value("local_timetable_compared"))
        // 选的是下学期的课：本机课表（本学期）不参与比较，只和已选课程比。
        val nextTerm = JwSelectionContext(1, mapOf("xkxnm" to "2026", "xkxqm" to "12"), listOf(category), true, "", "示例学期")
        val ahead = assistantSelectionResult(request("query_course_selection"), nextTerm, listOf(chosen), offers, thisTerm, 1, false).safeResult()
        assertEquals("false", ahead.value("local_timetable_compared"))
        assertEquals(listOf("已选示例"), ahead.getValue("sections").jsonArray.single().jsonObject.getValue("conflict_courses").jsonArray.map { it.jsonPrimitive.content })
        // 补退选查自己已经在上的课：同名课程不算冲突。
        val enrolled = thisTerm.copy(courses = listOf(Course(name = course.name, weekday = 5, startPeriod = 1, endPeriod = 1)))
        val self = assistantSelectionResult(request("query_course_selection"), context, emptyList(), offers, enrolled, 1, false).safeResult()
        assertTrue(self.getValue("sections").jsonArray.single().jsonObject.getValue("conflict_courses").jsonArray.isEmpty())
        val noCheck = request("query_course_selection", """{"check_conflict":false}""")
        val unchecked = assistantSelectionResult(noCheck, context, listOf(chosen), offers, timetable, 1, false).safeResult()
        assertFalse(unchecked.getValue("sections").jsonArray.single().jsonObject.containsKey("conflict_courses"))
        val closed = JwSelectionContext(1, emptyMap(), emptyList(), false, "还未开放", "示例学期")
        val unavailable = assistantSelectionResult(noCheck, closed, emptyList(), emptyList(), timetable, 0, false).safeResult()
        assertEquals("false", unavailable.value("open"))
        assertEquals("还未开放", unavailable.value("message"))
    }

    @Test fun socialAvailabilityUsesSavedDatesAndReportsEmptyDirectory() {
        val request = request("get_social_availability")
        assertTrue(assistantSocialResult(request, FriendData(), OrgData(), timetable, now).safeResult().value("message").contains("扫码"))
        val friend = OrgMember(name = "示例好友", className = "示例班", semesterStart = "2026-11-23",
            courses = listOf(Course(name = "示例实验", weekday = 5, startPeriod = 2, endPeriod = 2, weeks = listOf(2))))
        val friends = FriendData(listOf(friend))
        val orgs = OrgData(listOf(Organization(name = "示例社团", members = listOf(friend))))
        val list = assistantSocialResult(request, friends, orgs, timetable, now).safeResult()
        assertEquals("示例班", list.getValue("friends").jsonArray.single().jsonObject.value("class_name"))
        val day = assistantSocialResult(request("get_social_availability", """{"target_name":"示例好友","date":"2026-12-04"}"""),
            friends, orgs, timetable, now).safeResult()
        assertEquals(listOf("2"), day.getValue("friend_busy_periods").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("第 3 节"), day.getValue("shared_free_period_ranges").jsonArray.map { it.jsonPrimitive.content })
        val week = assistantSocialResult(request("get_social_availability", """{"target_name":"示例好友","week":1}"""),
            friends, orgs, timetable, now).safeResult()
        val morning = week.getValue("days").jsonArray[4].jsonObject.getValue("morning").jsonObject
        assertEquals("true", morning.value("my_busy"))
        assertEquals("true", morning.value("friend_busy"))
        val org = assistantSocialResult(request("get_social_availability", """{"mode":"org","target_name":"示例社团","week":1}"""),
            friends, orgs, timetable, now).safeResult()
        assertEquals(7, org.getValue("days").jsonArray.size)
        val friday = org.getValue("days").jsonArray[4].jsonObject
        assertEquals("false", friday.getValue("morning").jsonObject.value("everyone_free"))
        assertEquals("true", friday.getValue("afternoon").jsonObject.value("everyone_free"))
    }

    private fun request(name: String, arguments: String = "{}") = ChatEvent("tool_request", name = name,
        callId = "test-call", arguments = Json.parseToJsonElement(arguments).jsonObject)

    private fun ClientToolResultItem.safeResult() = requireNotNull(result).jsonObject.also {
        assertFalse(it.hasPrivateAssistantKey())
        assertFalse(it.toString().contains("synthetic-redacted"))
    }

    private fun JsonObject.value(key: String) = getValue(key).jsonPrimitive.content
}
