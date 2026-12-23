package com.dshaness.coursetable.assistant

import com.dshaness.coursetable.charging.ChargingDevice
import com.dshaness.coursetable.charging.ChargingDeviceStatus
import com.dshaness.coursetable.charging.ChargingLocation
import com.dshaness.coursetable.charging.ChargingLocationStatus
import com.dshaness.coursetable.charging.ChargingPort
import com.dshaness.coursetable.charging.ChargingPortState
import com.dshaness.coursetable.charging.ChargingSnapshot
import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.data.CourseAdjustment
import com.dshaness.coursetable.data.FriendData
import com.dshaness.coursetable.data.JwAcademicResult
import com.dshaness.coursetable.data.JwAcademicTerm
import com.dshaness.coursetable.data.JwCache
import com.dshaness.coursetable.data.JwTable
import com.dshaness.coursetable.data.OrgData
import com.dshaness.coursetable.data.OrgMember
import com.dshaness.coursetable.data.Organization
import com.dshaness.coursetable.data.PeriodTime
import com.dshaness.coursetable.data.Semester
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.data.TextFileStore
import com.dshaness.coursetable.data.TimetableStore
import com.dshaness.coursetable.data.WeekOnlyCourse
import com.dshaness.coursetable.jw.JwLoginRequired
import com.dshaness.coursetable.ranking.AcademicWarning
import com.dshaness.coursetable.ranking.ClassAverage
import com.dshaness.coursetable.ranking.RankingBatch
import com.dshaness.coursetable.ranking.RankingReport
import com.dshaness.coursetable.ranking.RankingState
import com.dshaness.coursetable.ranking.RankingStats
import com.dshaness.coursetable.ranking.WarningRecord
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class AndroidAssistantToolsTest {
    private val now = Instant.parse("2026-12-04T00:15:00Z").toEpochMilli()
    private val term = JwAcademicTerm(2026, 1)
    private val math = Course(name = "示例高等数学", teacher = "张三", location = "A101", weekday = 5)
    private val cancelled = Course(name = "示例停课", weekday = 5, startPeriod = 2, endPeriod = 2)
    private val moved = Course(name = "示例物理", weekday = 4)
    private val timetable = TimetableData(
        semester = Semester(startDate = "2026-11-30", periods = listOf(
            PeriodTime(1, "08:00", "08:45"), PeriodTime(2, "09:00", "09:45"),
            PeriodTime(3, "10:00", "10:45"),
        )),
        courses = listOf(math, cancelled, moved, Course(name = "示例周六实验", weekday = 6)),
        timeUnconfirmed = listOf(WeekOnlyCourse("示例数学实践", weeks = listOf(1))),
        adjustments = listOf(CourseAdjustment.cancelled(cancelled, 1), CourseAdjustment.moved(moved, 1, 5, 3)),
    )
    private val grades = listOf(JwTable(headers = listOf("课程名称", "成绩", "学分", "绩点", "Authorization", "loginToken", "密码", "account"),
        rows = listOf(listOf("示例高等数学", "93", "4", "4.0", "synthetic-redacted", "synthetic-redacted", "synthetic-redacted", "synthetic-redacted"),
            listOf("示例物理", "89", "3", "3.7"))))
    private val exams = listOf(JwTable(headers = listOf("课程名称", "考试时间", "考场", "座位号", "session_key"),
        rows = listOf(listOf("示例高等数学", "2026-12-04 09:00-10:00", "示例 101", "接近门口"),
            listOf("示例旧考试", "2026-12-03 16:30-18:00", "示例 201"),
            listOf("示例待定考试", "待公布", "未知", "", "synthetic-redacted"))))
    private val cached = JwCache(currentAcademicTerm = term, academicResults = listOf(JwAcademicResult(
        term, grades = grades, exams = exams, updatedAtEpochMs = now, gradesLoaded = true, examsLoaded = true,
    )))
    private val report = RankingReport("synthetic-student", listOf(RankingBatch(
        id = 1, name = "示例批次", weightedRank = 3, gpaRank = 2, weightedScore = 91.4, gpa = 3.8, majorTotal = 41,
        className = "示例一班", classTotal = 21, weightedClassRank = 2, gpaClassRank = 1,
        stats = RankingStats(majorAverage = 83.0, classAverages = listOf(ClassAverage("示例一班", 88.0, 21, true))),
    )), AcademicWarning("warned", record = WarningRecord(2.0, "示例预警")))

    private val charging = ChargingSnapshot(listOf(
        location("文昌篮球场", false), location("文昌旧数据", true), location("只有充电中", false, idle = false),
    ), refreshedAtEpochMs = now)

    @Test fun todayAndWeekUseAdjustedCoursesWithoutClaimingUnscheduledPracticeHasATime() = runBlocking {
        val tools = tools()
        val today = tools.result("get_my_courses")
        assertEquals("1", today.value("current_week"))
        assertEquals(listOf("示例高等数学", "示例物理"), today.rows("courses").map { it.value("course_name") })
        assertEquals("第3节", today.rows("courses").last().value("period"))
        assertEquals("10:00", today.rows("courses").last().value("start_time"))
        val weekly = tools.result("get_my_courses", """{"week":1,"weekday":6}""")
        assertEquals("示例周六实验", weekly.rows("courses").single().value("course_name"))
        val match = tools.result("get_my_courses", """{"course_query":"数学"}""")
        assertEquals("示例高等数学", match.rows("courses").single().value("course_name"))
        val practice = match.rows("time_unconfirmed").single()
        assertEquals("示例数学实践", practice.value("course_name"))
        assertFalse(practice.containsKey("start_time"))
    }

    @Test fun nextCourseReportsCurrentTimeAndTomorrowWhenTodayEnds() = runBlocking {
        val tools = tools()
        val current = tools.result("get_next_course", """{"as_of_time":"08:15"}""")
        assertEquals("true", current.value("in_class"))
        assertEquals("30", current.value("minutes_until_class_ends"))
        assertEquals("105", current.value("minutes_until_next_course"))
        assertEquals("示例物理", current.getValue("next_course").jsonObject.value("course_name"))
        val later = tools.result("get_next_course", """{"as_of_time":"22:00"}""")
        assertEquals("false", later.value("in_class"))
        assertFalse(later.containsKey("next_course"))
        assertEquals("示例周六实验", later.getValue("tomorrow_first_course").jsonObject.value("course_name"))
    }

    @Test fun nextCourseLooksPastTheWeekendInsteadOfReturningNothing() = runBlocking {
        // 周五晚上问「下节课」：周六周日没课，应该答下周一那节。
        val mondayOnly = timetable.copy(courses = listOf(Course(name = "示例周一课", weekday = 1)), adjustments = emptyList())
        val result = tools(data = mondayOnly).result("get_next_course", """{"as_of_time":"22:00"}""")
        assertFalse(result.containsKey("tomorrow_first_course"))
        val monday = result.getValue("next_school_day_first_course").jsonObject
        assertEquals("示例周一课", monday.value("course_name"))
        assertEquals("2026-12-07", monday.value("date"))
    }

    @Test fun examsUseTermCacheAndExcludeEndedByDefault() = runBlocking {
        val tools = tools(fetch = { _, _ -> error("Term cache should avoid a network call") })
        val upcoming = tools.result("get_exams").rows("exams")
        assertEquals(listOf("示例高等数学", "示例待定考试"), upcoming.map { it.value("course_name") })
        assertEquals("距开始 45分钟", upcoming.first().value("countdown_label"))
        assertEquals("true", upcoming.first().value("urgent"))
        assertEquals("接近门口", upcoming.first().value("seat"))
        assertTrue(tools.result("get_exams", """{"include_finished":true}""").rows("exams").any { it.value("ended") == "true" })
    }

    @Test fun staleOrEmptyExamCacheIsRereadAndFallsBackWithItsAge() = runBlocking {
        val weeksAgo = now - 30L * 24 * 60 * 60 * 1000
        // 几周前读到的是空表（那时考试还没排），教务连着：重新读一次，用新结果。
        val emptyOld = JwCache(currentAcademicTerm = term, academicResults = listOf(JwAcademicResult(
            term, updatedAtEpochMs = weeksAgo, gradesLoaded = true, examsLoaded = true)))
        val calls = mutableListOf<Pair<JwAcademicTerm, Boolean>>()
        val fresh = tools(cache = emptyOld, fetch = { requested, isExam -> calls += requested to isExam; exams }).result("get_exams")
        assertEquals(listOf(term to true), calls)
        assertEquals("false", fresh.value("from_cache"))
        assertEquals(listOf("示例高等数学", "示例待定考试"), fresh.rows("exams").map { it.value("course_name") })
        // 读不到（比如会话过期）就退回缓存，并把缓存时间交给模型。
        val fallback = tools(cache = emptyOld).result("get_exams")
        assertEquals("true", fallback.value("from_cache"))
        assertEquals(weeksAgo.toString(), fallback.value("updated_at_ms"))
        assertEquals("0", fallback.value("total_count"))
        // 没连教务时不去读，直接用缓存。
        val offline = tools(cache = emptyOld, hasLogin = false, fetch = { _, _ -> error("offline should not fetch") }).result("get_exams")
        assertEquals("true", offline.value("from_cache"))
    }

    @Test fun gradesFetchRequestedTermWithoutMistakingDefaultCacheForIt() = runBlocking {
        val calls = mutableListOf<Pair<JwAcademicTerm, Boolean>>()
        val tools = tools(fetch = { requested, isExam -> calls += requested to isExam; grades })
        val result = tools.result("get_grades", """{"year":2025,"semester":2,"course_query":"数学"}""")
        assertEquals(listOf(JwAcademicTerm(2025, 2) to false), calls)
        assertEquals("2025", result.value("year"))
        assertEquals("1", result.value("total_count"))
        assertEquals("93", result.rows("grades").single().getValue("details").jsonObject.value("成绩"))
    }

    @Test fun rankingIncludesClassComparisonOnlyWhenRequested() = runBlocking {
        val tools = tools()
        val result = tools.result("get_academic_ranking")
        assertEquals("3", result.rows("batches").single().value("weighted_rank"))
        assertEquals("示例预警", result.getValue("warning").jsonObject.value("warning_level"))
        assertFalse(result.rows("batches").single().containsKey("class_averages"))
        val classAverages = tools.result("get_academic_ranking", """{"include_class_averages":true}""").rows("batches").single()
        assertEquals("示例一班", classAverages.rows("class_averages").single().value("class_name"))
        assertFalse(result.toString().contains("synthetic-student"))
    }

    @Test fun chargingExcludesStaleFailuresAndRespectsFilters() = runBlocking {
        val result = tools().result("get_charging_status", """{"location_query":"文昌","only_available":true}""")
        val available = result.rows("locations").single()
        assertEquals("文昌篮球场", available.value("location"))
        assertEquals("1", available.value("available_ports"))
        assertEquals("2", available.value("total_ports_checked"))
        assertEquals("1", available.value("charging_ports"))
        val unavailable = result.rows("locations_without_data").single()
        assertEquals("文昌旧数据", unavailable.value("location"))
        assertFalse(unavailable.containsKey("available_ports"))
    }

    @Test fun missingLoginReturnsSpecificErrorForAllAcademicTools() = runBlocking {
        val tools = tools(cache = JwCache(), hasLogin = false, ranking = RankingState())
        for (name in AssistantPermissions(timetableEnabled = false, academicEnabled = true, chargingEnabled = false, socialEnabled = false).enabledToolNames()) {
            assertEquals("jw_login_required", tools.execute(request(name)).error)
        }
    }

    @Test fun allTwelveOutputsExcludeSensitiveKeysAtEveryDepth() = runBlocking {
        val file = object : TextFileStore {
            var content: String? = null
            override val exists get() = content != null
            override fun readText() = requireNotNull(content)
            override fun writeText(text: String) { content = text }
        }
        val timetableStore = TimetableStore(file).apply { update { timetable } }
        val tools = tools(edits = timetableStore)
        val names = AssistantPermissions(academicEnabled = true, socialEnabled = true).enabledToolNames()
        assertEquals(12, names.size)
        for (name in names) {
            val result = when (name) {
                "adjust_course_schedule" -> {
                    val edit = request(name, """{"action":"cancel","week":1,"course_name":"高等数学"}""")
                    (tools.prepareConfirmation(edit) as AssistantConfirmationPlan.NeedsUserApproval).apply().result!!.jsonObject
                }
                "set_course_reminder" -> {
                    val edit = request(name, """{"course_name":"高等数学","minutes_before":9}""")
                    (tools.prepareConfirmation(edit) as AssistantConfirmationPlan.NeedsUserApproval).apply().result!!.jsonObject
                }
                else -> tools.result(name)
            }
            fun verify(value: JsonElement) {
                when (value) {
                    is JsonObject -> value.forEach { (key, item) ->
                        val lower = key.lowercase()
                        assertFalse(lower in setOf("account", "username", "authorization", "api_key", "session_key"))
                        assertFalse(listOf("password", "secret", "cookie", "token", "credential").any { it in lower })
                        verify(item)
                    }
                    is JsonArray -> value.forEach(::verify)
                    else -> Unit
                }
            }
            verify(result)
            assertFalse(result.hasPrivateAssistantKey())
            assertFalse(result.toString().contains("synthetic-redacted"))
        }
    }

    @Test fun contextReportsSocialDataWithoutSharingDirectoryNames() = runBlocking {
        val context = tools().clientContext()
        assertEquals("true", context.value("has_friends"))
        assertEquals("true", context.value("has_orgs"))
        assertFalse(context.toString().contains("示例好友"))
        assertFalse(context.hasPrivateAssistantKey())
    }

    @Test fun emptyTimetableMaintenanceAndMalformedArgumentsReturnReadableErrors() = runBlocking {
        val tools = tools(data = TimetableData(), chargingMaintenance = "示例维护中")
        assertEquals("timetable_empty", tools.execute(request("get_my_courses")).error)
        assertEquals("maintenance", tools.execute(request("get_charging_status")).error)
        assertEquals("invalid_arguments", this@AndroidAssistantToolsTest.tools().execute(request("get_my_courses", """{"week":31}""")).error)
    }

    private fun tools(
        data: TimetableData = timetable,
        cache: JwCache = cached,
        hasLogin: Boolean = true,
        ranking: RankingState = RankingState(report),
        fetch: suspend (JwAcademicTerm, Boolean) -> List<JwTable> = { _, _ -> throw JwLoginRequired() },
        chargingMaintenance: String? = null,
        edits: TimetableStore? = null,
    ) = AndroidAssistantTools(AssistantToolSources(
        { edits?.current ?: data }, { cache }, { hasLogin }, fetch, { ranking }, { charging },
        { if (it == "charging") chargingMaintenance else null },
    ), AndroidAssistantAdvancedTools(
        friends = { FriendData(listOf(OrgMember(name = "示例好友"))) },
        orgs = { OrgData(listOf(Organization(name = "示例组织"))) },
        rooms = { request, _, _ ->
            if (!hasLogin) throw JwLoginRequired()
            request.toolResult("示例空闲教室", buildJsonObject { put("rooms", JsonArray(emptyList())) })
        },
        evaluation = { if (!hasLogin) throw JwLoginRequired() else emptyList() },
        selection = { request, _ ->
            if (!hasLogin) throw JwLoginRequired()
            request.toolResult("示例选课", buildJsonObject { put("open", false) })
        },
    ), edits = edits) { now }

    private fun location(name: String, failed: Boolean, idle: Boolean = true): ChargingLocationStatus {
        val device = ChargingDevice("demo-$name", "id-$name", 2)
        val ports = listOf(ChargingPort(0, if (idle) ChargingPortState.Idle else ChargingPortState.Charging),
            ChargingPort(1, ChargingPortState.Charging))
        return ChargingLocationStatus(ChargingLocation("site-$name", name, "徐海学院", listOf(device)),
            listOf(ChargingDeviceStatus(device, ports, now, if (failed) "示例查询失败" else "")))
    }

    private fun JsonObject.rows(key: String) = getValue(key).jsonArray.map { it.jsonObject }
    private fun JsonObject.value(key: String) = getValue(key).jsonPrimitive.content
    private fun request(name: String, params: String = "{}") =
        ChatEvent("tool_request", callId = "call-$name", name = name, arguments = handbookJson.parseToJsonElement(params).jsonObject)
    private suspend fun AndroidAssistantTools.result(name: String, params: String = "{}"): JsonObject =
        execute(request(name, params)).let {
            assertNull(it.error, it.error)
            requireNotNull(it.result).jsonObject
        }
}
