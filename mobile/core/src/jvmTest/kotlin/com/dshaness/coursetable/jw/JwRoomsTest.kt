package com.dshaness.coursetable.jw

import com.dshaness.coursetable.net.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Test
import kotlin.test.*

/** Fixtures retain only classroom/filter data, with no capture headers or user details. */
class JwRoomsTest {
    private fun fixture(name: String) = javaClass.getResource("/rooms/$name")!!.readText()
    private fun options() = JwRoomParser.options(fixture("options.html"))
    private val dynamic = buildJsonObject {
        put("jcList", JsonArray((1..15).map { buildJsonObject { put("JCMC", it.toString()) } }))
        put("lhList", JsonArray(listOf(buildJsonObject { put("JXLDM", "主楼"); put("JXLMC", "主楼") })))
    }
    private fun query() = JwRoomQuery("2026-3", "3", listOf(14), listOf(1), (1..15).toList())
    private fun scope() = JwRoomParser.scope(options(), "2026-3", "3", dynamic, null)

    @Test fun capturedFiltersUseSchoolIds() {
        val o = options()
        assertEquals("2026-3", o.selectedTerm)
        assertEquals("3", o.selectedCampus)
        assertEquals(listOf("文昌校区", "大学路校区"), o.campuses.map { it.name })
        assertEquals((1..19).toList(), o.weeks)
    }
    @Test fun requestMatchesCapturedWeekDayAndPeriods() {
        val f = JwRoomParser.fields(query(), scope(), emptyMap(), emptyList(), 1).toMap()
        assertEquals("8192", f["zcd"]); assertEquals("32767", f["jcd"]); assertEquals("1", f["xqj"])
        assertEquals("2026", f["xnm"]); assertEquals("3", f["xqm"]); assertEquals("0", f["jyfs"])
    }
    @Test fun masksSupportDisjointAndHighWeeksWithoutDuplicateBits() {
        assertEquals("5", JwRoomRules.mask(listOf(1, 3, 3)))
        assertEquals("4294967297", JwRoomRules.mask(listOf(1, 33)))
        assertFailsWith<IllegalArgumentException> { JwRoomRules.mask(listOf(0)) }
    }
    @Test fun emptyTimeAndInvalidSeatsCannotQuery() {
        assertTrue(JwRoomRules.validation(query().copy(weeks = emptyList())).contains("周次"))
        assertTrue(JwRoomRules.validation(query().copy(days = emptyList())).contains("星期"))
        assertTrue(JwRoomRules.validation(query().copy(periods = emptyList())).contains("节次"))
        assertTrue(JwRoomRules.validation(query().copy(minSeats = "80", maxSeats = "20")).contains("不能大于"))
        assertTrue(JwRoomRules.validation(query().copy(minSeats = "-1")).isNotBlank())
    }
    @Test fun staleBuildingAndPeriodCannotBeSent() {
        assertFailsWith<JwProtocolException> { JwRoomParser.fields(query().copy(building = "不存在的楼宇"), scope(), emptyMap(), emptyList(), 1) }
        assertFailsWith<JwProtocolException> { JwRoomParser.fields(query().copy(periods = listOf(16)), scope(), emptyMap(), emptyList(), 1) }
    }
    @Test fun termChangeUsesReturnedWeeksAndDisablesClosedWeeks() {
        val data = buildJsonObject { put("nxqzcList", JsonArray(listOf(
            buildJsonObject { put("dxqzc", "2"); put("zczt", "1") },
            buildJsonObject { put("dxqzc", "3"); put("zczt", "0") },
        ))) }
        assertEquals(listOf(2), JwRoomParser.scope(options(), "2026-3", "3", dynamic, data).weeks)
    }
    @Test fun capturedResultsMatchScreenshot() {
        val page = JwRoomParser.page(fixture("page.json"), 1)
        assertEquals(187, page.total); assertEquals(15, page.rooms.size)
        assertEquals("主楼-1002", page.rooms.first().name)
        assertEquals("35", page.rooms.first().seats)
        assertEquals("10", page.rooms.first().floor)
    }
    @Test fun realEmptyPageAndInvalidResponsesAreDistinct() {
        assertEquals(0, JwRoomParser.page("""{"currentPage":1,"items":[],"totalResult":0}""", 1).total)
        assertFailsWith<JwProtocolException> { JwRoomParser.page("<html>登录</html>", 1) }
        assertFailsWith<JwProtocolException> { JwRoomParser.page("{}", 1) }
        assertFailsWith<JwProtocolException> { JwRoomParser.page(fixture("page.json"), 2) }
    }
    @Test fun incompletePageDoesNotLookLikeCompleteResults() {
        assertFailsWith<JwProtocolException> { JwRoomParser.page("""{"currentPage":1,"items":[],"totalResult":187}""", 1) }
    }
    @Test fun otherCampusResultsAreRejected() {
        assertFailsWith<JwProtocolException> { JwRoomParser.page(fixture("page.json"), 1, "other-campus") }
    }
    private inner class School : JwHttpTransport {
        val requests = mutableListOf<Pair<String, String>>()
        var expired = false
        override suspend fun execute(method: String, url: String, headers: List<Pair<String, String>>, body: ByteArray?, maxBytes: Int): JwHttpResponse {
            requests += method to url
            val text = when {
                expired -> "<form id='fm1' action='login_slogin.html'><input name='yhm'><input type='password' name='mm'></form>"
                "doType=query" in url -> fixture("page.json")
                "cxXqjc" in url -> dynamic.toString()
                "cxQtlb" in url -> """{"nxqzcList":[{"dxqzc":2,"zczt":"1"}]}"""
                "Ejjxcdlb" in url -> "[]"
                "cxKxcdlb" in url -> fixture("options.html")
                else -> error("Unexpected school request")
            }
            val target = if (expired) "https://school.example/jwglxt/xtgl/login_slogin.html" else url
            return JwHttpResponse(target, 200, listOf("Content-Type" to "text/html; charset=utf-8"), text.encodeToByteArray())
        }
    }
    @Test fun queryUsesSharedSessionAndOnlyReadEndpoints() = runBlocking {
        val school = School(); val client = JwProtocolClient(JwHttp(school))
        assertEquals(187, client.freeRooms("https://school.example", query(), 1, null).total)
        assertTrue(school.requests.any { it.first == "GET" && "cxXqjc" in it.second })
        assertTrue(school.requests.none { "_tj" in it.second || "_bc" in it.second })
        assertFalse(client.diagnosticsBundleText(emptyList()).contains("主楼-1002"))
    }
    @Test fun expiredSessionIsNotReportedAsNoClassrooms() = runBlocking {
        val school = School(); school.expired = true
        assertFailsWith<JwLoginRequired> { JwProtocolClient(JwHttp(school)).freeRooms("https://school.example", query(), 1, null) }
        Unit
    }
    @Test fun changingTermFetchesItsOwnWeeks() = runBlocking {
        val school = School(); val c = JwProtocolClient(JwHttp(school))
        val scope = c.roomScope("https://school.example", "2025-12", "3", null)
        assertEquals(listOf(2), scope.weeks)
        assertTrue(school.requests.any { it.first == "POST" && "cxQtlb" in it.second })
    }
}
