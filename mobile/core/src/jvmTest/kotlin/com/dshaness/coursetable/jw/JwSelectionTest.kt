package com.dshaness.coursetable.jw

import com.dshaness.coursetable.net.*
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.*

/** Entirely synthetic school. No real credentials, cookies or enrollment requests. */
class JwSelectionTest {
    private val index = """<input id="iskxk" value="1"><input id="xkxnm" value="2026"><input id="xkxqm" value="3">
        <input id="rwlx" value="2"><input id="xklc" value="2"><input id="njdm_id" value="2024"><input id="zyh_id" value="major">
        <a onclick="queryCourse(this,'10','round-A','2024','major')">通识选修</a>"""
    private val display = """<input id="rwlx" value="2"><input id="xklc" value="2">"""
    private val course = """{"kch_id":"C1","kcmc":"摄影艺术","xf":"2"}"""
    private val section = """{"jxb_id":"S1","do_jxb_id":"opaque-test-only","jsxx":"示例老师","sksj":"星期一第3-4节{1-8周}","jxdd":"示例教室"}"""
    private class School(val handle: (String, String) -> String) : JwHttpTransport {
        val writes = mutableListOf<String>()
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().public as RSAPublicKey
        override suspend fun execute(method: String, url: String, headers: List<Pair<String, String>>, body: ByteArray?, maxBytes: Int): JwHttpResponse {
            val form = body?.decodeToString().orEmpty()
            val text = when {
                url.contains("login_getPublicKey") -> """{"modulus":"${java.util.Base64.getEncoder().encodeToString(key.modulus.toByteArray().dropWhile { it == 0.toByte() }.toByteArray())}","exponent":"AQAB"}"""
                url.contains("login_slogin") && method == "GET" -> """<input id="csrftoken" value="fake-csrf">"""
                url.contains("login_slogin") -> "<html>成功</html>"
                url.contains("index_initMenu") -> "<html>教务首页</html>"
                else -> {
                    if (url.contains(JwSelectionParser.SUBMIT)) writes += form
                    handle(url, form)
                }
            }
            val finalUrl = if (url.contains("login_slogin") && method == "POST") "https://school.example/jwglxt/xtgl/index_initMenu.html" else url
            return JwHttpResponse(finalUrl, 200, listOf("Content-Type" to "text/html; charset=utf-8"), text.encodeToByteArray())
        }
    }
    private fun school(overrides: (String, String) -> String? = { _, _ -> null }): School = School { url, form ->
        overrides(url, form) ?: when {
            url.contains("YzbIndex") -> index
            url.contains("YzbDisplay") -> display
            url.contains(JwSelectionParser.COURSES) -> """{"tmpList":[$course]}"""
            url.contains(JwSelectionParser.SECTIONS) -> "[$section]"
            url.contains(JwSelectionParser.SELECTED) -> "[]"
            url.contains(JwSelectionParser.SUBMIT) -> """{"flag":"0","msg":"选课人数已满"}"""
            else -> error("Unexpected test request")
        }
    }
    private suspend fun client(school: School): JwProtocolClient = JwProtocolClient(JwHttp(school)).also { it.login("https://school.example", "fake-student", "fake-password") }
    private suspend fun target(c: JwProtocolClient): Pair<JwSelectionContext, JwSelectionOffer> {
        val context = c.openSelection("https://school.example", null)
        val courses = c.selectionCourses(context, context.categories.single())
        return context to c.selectionSections(context, courses.single()).single()
    }
    @Test fun closedIsNotAValidEmptySchedule() {
        val c = JwSelectionParser.context(index.replace("value=\"1\"", "value=\"0\""), 1)
        assertFalse(c.open); assertTrue(c.message.contains("未开放"))
    }
    @Test fun missingOpenFlagDisablesSubmission() { assertFalse(JwSelectionParser.context(index.replace("id=\"iskxk\"", "id=\"unknown\""), 1).open) }
    @Test fun independentRoundIdentifiers() {
        val c = JwSelectionParser.context(index.replace("round-A", "round-B"), 1)
        assertEquals("round-B", c.categories.single().fields["xkkz_id"])
        assertNull(c.categories.single().fields["xkkz_xh"])
        assertFailsWith<JwProtocolException> { JwSelectionParser.merge(c, c.categories.single(), """<input id="xkkz_id" value="different-round">""") }
    }
    @Test fun fullOnlyIsRetryableAndSecretsExcludedFromDiagnostics() = runBlocking {
        val s = school(); val c = client(s); val (context, offer) = target(c)
        val result = c.enrollSelection(context, offer)
        assertFalse(result.confirmed); assertTrue(result.retryable); assertFalse(result.uncertain)
        assertEquals(1, s.writes.size)
        assertTrue(s.writes.single().contains("jxb_ids=opaque-test-only"))
        val diagnostics = c.diagnosticsBundleText(emptyList())
        assertFalse(diagnostics.contains("opaque-test-only")); assertFalse(diagnostics.contains("round-A"))
    }
    @Test fun successNeedsMatchingSelectedSection() = runBlocking {
        var submitted = false
        val s = school { url, _ -> when {
            url.contains(JwSelectionParser.SUBMIT) -> { submitted = true; """{"flag":"1"}""" }
            url.contains(JwSelectionParser.SELECTED) && submitted -> """[{"kch_id":"C1","jxb_id":"S1"}]"""
            else -> null
        } }
        val c = client(s); val (ctx, offer) = target(c)
        assertTrue(c.enrollSelection(ctx, offer).confirmed)
        assertEquals(1, s.writes.size)
        assertTrue(c.enrollSelection(ctx, offer).confirmed)
        assertEquals(1, s.writes.size, "Already selected must not submit again")
    }
    @Test fun falseSuccessBecomesUncertain() = runBlocking {
        val s = school { url, _ -> if (url.contains(JwSelectionParser.SUBMIT)) """{"flag":"1"}""" else null }
        val c = client(s); val (ctx, offer) = target(c)
        assertTrue(c.enrollSelection(ctx, offer).uncertain)
        assertEquals(1, s.writes.size)
    }
    @Test fun lostResponseNeverReplaysWrite() = runBlocking {
        val s = school { url, _ -> if (url.contains(JwSelectionParser.SUBMIT)) throw JwHttpException("synthetic timeout") else null }
        val c = client(s); val (ctx, offer) = target(c)
        assertTrue(c.enrollSelection(ctx, offer).uncertain); assertEquals(1, s.writes.size)
        assertFalse(c.diagnosticsBundleText(emptyList()).contains("opaque-test-only"))
    }
    @Test fun logoutInvalidatesWorkspace() = runBlocking {
        val s = school(); val c = client(s); val (ctx, offer) = target(c); c.clear()
        assertFailsWith<JwLoginRequired> { c.enrollSelection(ctx, offer) }; assertTrue(s.writes.isEmpty())
    }
    @Test fun otherClientCannotReuseWorkspace() = runBlocking {
        val s = school(); val a = client(s); val b = client(s); val (ctx, offer) = target(a)
        assertFailsWith<JwLoginRequired> { b.enrollSelection(ctx, offer) }; assertTrue(s.writes.isEmpty())
    }
    @Test fun changedTeacherNeverSelectsOrFallsBack() = runBlocking {
        var changed = false
        val s = school { url, _ -> if (url.contains(JwSelectionParser.SECTIONS) && changed) "[${section.replace("示例老师", "其他老师")}]" else null }
        val c = client(s); val (ctx, offer) = target(c); changed = true
        assertFalse(c.enrollSelection(ctx, offer).confirmed); assertTrue(s.writes.isEmpty())
    }
    @Test fun roundChangedStopsBeforeWrite() = runBlocking {
        var changed = false
        val s = school { url, _ -> if (url.contains("YzbIndex") && changed) index.replace("round-A", "round-B") else null }
        val c = client(s); val (ctx, offer) = target(c); changed = true
        assertFailsWith<JwProtocolException> { c.enrollSelection(ctx, offer) }; assertTrue(s.writes.isEmpty())
    }
    @Test fun paginationFetchesBeyondFifty() = runBlocking {
        val s = school { url, form -> if (url.contains(JwSelectionParser.COURSES)) {
            if (form.contains("kspage=1&")) """{"tmpList":[${(1..50).joinToString(",") { course.replace("C1", "C$it") }}]}"""
            else """{"tmpList":[${course.replace("C1", "C51")}]}"""
        } else null }
        val c = client(s); val ctx = c.openSelection("https://school.example", null)
        assertEquals(51, c.selectionCourses(ctx, ctx.categories.single()).size)
    }
    @Test fun sectionRowsOfSameCourseAreMergedNotRejected() = runBlocking {
        // 正方常见：一个教学班一行，同一门课多个班重复出现
        val rows = listOf("S1", "S2", "S3").joinToString(",") { """{"kch_id":"C1","kcmc":"摄影艺术","xf":"2","jxb_id":"$it"}""" } +
            "," + """{"kch_id":"C2","kcmc":"音乐鉴赏","xf":"1","jxb_id":"T1"}"""
        val s = school { url, _ -> if (url.contains(JwSelectionParser.COURSES)) """{"tmpList":[$rows]}""" else null }
        val c = client(s); val ctx = c.openSelection("https://school.example", null)
        val courses = c.selectionCourses(ctx, ctx.categories.single())
        assertEquals(listOf("C1", "C2"), courses.map { it.id })
        assertEquals(listOf(3, 1), courses.map { it.sections })
    }
    @Test fun repeatedWholePageStillStops() = runBlocking {
        val page = """{"tmpList":[${(1..50).joinToString(",") { course.replace("C1", "C$it") }}]}"""
        val s = school { url, _ -> if (url.contains(JwSelectionParser.COURSES)) page else null }
        val c = client(s); val ctx = c.openSelection("https://school.example", null)
        assertFailsWith<JwProtocolException> { c.selectionCourses(ctx, ctx.categories.single()) }
        Unit
    }
    @Test fun chosenListIsReadOnlyAndParsed() = runBlocking {
        val s = school { url, _ -> if (url.contains(JwSelectionParser.SELECTED))
            """[{"kch_id":"M1","jxb_id":"M1-A","kcmc":"线性代数","xf":"2","jsxx":"示例老师","sksj":"星期四第11-12节{1-8周}","jxdd":"示例楼"}]""" else null }
        val c = client(s); val ctx = c.openSelection("https://school.example", null)
        val chosen = c.selectionChosen(ctx).single()
        assertEquals("线性代数", chosen.name); assertEquals("周四 11–12节 · 1–8周", chosen.timeLabel)
        assertTrue(s.writes.isEmpty())
    }
    // ───── 志愿（同一门课 1–3 个教学班）
    private val two = """[{"jxb_id":"S1","do_jxb_id":"opaque-one","jsxx":"甲老师","sksj":"星期一第3-4节{1-8周}","jxdd":"教室一","yxzrs":"30","jxbrl":"30"},
        {"jxb_id":"S2","do_jxb_id":"opaque-two","jsxx":"乙老师","sksj":"星期二第3-4节{1-8周}","jxdd":"教室二","yxzrs":"10","jxbrl":"30"}]"""
    private suspend fun choicesOf(c: JwProtocolClient): Pair<JwSelectionContext, List<JwSelectionOffer>> {
        val context = c.openSelection("https://school.example", null)
        val course = c.selectionCourses(context, context.categories.single()).single()
        return context to c.selectionSections(context, course)
    }
    @Test fun firstChoiceShownFullGoesStraightToSecond() = runBlocking {
        var submitted = ""
        val s = school { url, form -> when {
            url.contains(JwSelectionParser.SECTIONS) -> two
            url.contains(JwSelectionParser.SUBMIT) -> { submitted = form; """{"flag":"1"}""" }
            url.contains(JwSelectionParser.SELECTED) && submitted.isNotEmpty() -> """[{"kch_id":"C1","jxb_id":"S2"}]"""
            else -> null
        } }
        val c = client(s); val (ctx, offers) = choicesOf(c)
        val attempt = c.enrollChoices(ctx, offers)
        assertTrue(attempt.result.confirmed); assertEquals("S2", attempt.offer?.id)
        assertEquals(1, s.writes.size, "满员的第一志愿不提交"); assertTrue(submitted.contains("jxb_ids=opaque-two"))
    }
    @Test fun serverFullOnFirstTriesSecondInSameRound() = runBlocking {
        val open = two.replace("\"yxzrs\":\"30\"", "\"yxzrs\":\"29\"")
        val s = school { url, form -> when {
            url.contains(JwSelectionParser.SECTIONS) -> open
            url.contains(JwSelectionParser.SUBMIT) && form.contains("opaque-one") -> """{"flag":"0","msg":"该教学班人数已满"}"""
            url.contains(JwSelectionParser.SUBMIT) -> """{"flag":"0","msg":"选课人数已满"}"""
            else -> null
        } }
        val c = client(s); val (ctx, offers) = choicesOf(c)
        val attempt = c.enrollChoices(ctx, offers)
        assertFalse(attempt.result.confirmed); assertTrue(attempt.result.retryable)
        assertEquals(2, s.writes.size)
    }
    @Test fun allChoicesUnavailableWaitsWithoutWriting() = runBlocking {
        var gone = false
        val s = school { url, _ -> if (url.contains(JwSelectionParser.SECTIONS)) (if (gone) "\"0\"" else two) else null }
        val c = client(s); val (ctx, offers) = choicesOf(c); gone = true
        val attempt = c.enrollChoices(ctx, offers)
        assertNull(attempt.offer); assertTrue(attempt.result.retryable); assertTrue(s.writes.isEmpty())
    }
    @Test fun otherSectionAlreadyChosenNeverSubmits() = runBlocking {
        var chosen = false
        val s = school { url, _ -> when {
            url.contains(JwSelectionParser.SECTIONS) -> two
            url.contains(JwSelectionParser.SELECTED) && chosen -> """[{"kch_id":"C1","jxb_id":"S9"}]"""
            else -> null
        } }
        val c = client(s); val (ctx, offers) = choicesOf(c); chosen = true
        val attempt = c.enrollChoices(ctx, offers)
        assertFalse(attempt.result.confirmed); assertFalse(attempt.result.retryable); assertTrue(s.writes.isEmpty())
    }
    @Test fun choicesMustBeOneCourse() = runBlocking {
        val s = school { url, _ -> if (url.contains(JwSelectionParser.SECTIONS)) two else null }
        val c = client(s); val (ctx, offers) = choicesOf(c)
        assertFailsWith<JwProtocolException> { c.enrollChoices(ctx, offers + offers.first()) }
        assertFailsWith<JwProtocolException> { c.enrollChoices(ctx, emptyList()) }
        assertTrue(s.writes.isEmpty())
    }
    @Test fun submittedCourseNameUsesNumericCodeAndTrimmedCredits() = runBlocking {
        var submitted = ""
        val s = school { url, form -> when {
            url.contains(JwSelectionParser.COURSES) -> """{"tmpList":[{"kch_id":"LONG-ID","kch":"207786","kcmc":"风光摄影","xf":"2.0","jxb_id":"S1"}]}"""
            url.contains(JwSelectionParser.SECTIONS) -> "[$section]"
            url.contains(JwSelectionParser.SUBMIT) -> { submitted = java.net.URLDecoder.decode(form, "UTF-8"); """{"flag":"0","msg":"已满"}""" }
            else -> null
        } }
        val c = client(s); val (ctx, offers) = choicesOf(c)
        c.enrollChoices(ctx, offers)
        assertTrue(submitted.contains("kcmc=(207786)风光摄影 - 2 学分"), submitted)
        assertTrue(submitted.contains("kch_id=LONG-ID"))
    }
    @Test fun stoppedDuringPreflightNeverSubmits() = runBlocking {
        val permit = JwSelectionPermit()
        var stopOnDetail = false
        val s = school { url, _ -> if (stopOnDetail && url.contains(JwSelectionParser.SECTIONS)) permit.cancel(); null }
        val c = client(s); val (ctx, offer) = target(c)
        stopOnDetail = true
        assertFalse(c.enrollSelection(ctx, offer, permit).confirmed); assertTrue(s.writes.isEmpty())
    }
    @Test fun missingOpaqueNeverSubmits() = runBlocking {
        val s = school { url, _ -> if (url.contains(JwSelectionParser.SECTIONS)) "[${section.replace("opaque-test-only", "")}]" else null }
        val c = client(s); val (ctx, offer) = target(c)
        assertFailsWith<JwProtocolException> { c.enrollSelection(ctx, offer) }; assertTrue(s.writes.isEmpty())
    }
    @Test fun disappearedSectionNeverFallsBack() = runBlocking {
        var changed = false
        val s = school { url, _ -> if (url.contains(JwSelectionParser.SECTIONS) && changed) "[${section.replace("S1", "S2")}]" else null }
        val c = client(s); val (ctx, offer) = target(c); changed = true
        val result = c.enrollSelection(ctx, offer)
        // 目标班从详情里消失（正方满员时常见）：不提交、不改选别的班，但允许下一轮继续等
        assertFalse(result.confirmed); assertTrue(result.retryable); assertTrue(s.writes.isEmpty())
    }
    @Test fun wholeCourseZeroMeansWaitNotSubmit() = runBlocking {
        var full = false
        val s = school { url, _ -> if (url.contains(JwSelectionParser.SECTIONS) && full) "\"0\"" else null }
        val c = client(s); val (ctx, offer) = target(c); full = true
        val result = c.enrollSelection(ctx, offer)
        assertFalse(result.confirmed); assertTrue(result.retryable); assertTrue(s.writes.isEmpty())
    }
    @Test fun numericCourseCodeIsShownInsteadOfLongId() = runBlocking {
        val s = school { url, _ -> if (url.contains(JwSelectionParser.COURSES))
            """{"tmpList":[{"kch_id":"AE21844A697640EE6DA6E7A415CACC00","kch":"207786","kcmc":"风光摄影","xf":"2.0","jxb_id":"S1"}]}""" else null }
        val c = client(s); val ctx = c.openSelection("https://school.example", null)
        val course = c.selectionCourses(ctx, ctx.categories.single()).single()
        assertEquals("207786", course.code); assertEquals("AE21844A697640EE6DA6E7A415CACC00", course.id)
    }
    @Test fun malformedFlagIsUncertainAndNotRetryable() = runBlocking {
        val s = school { url, _ -> if (url.contains(JwSelectionParser.SUBMIT)) """{"flag":{"unexpected":true},"msg":[]} """ else null }
        val c = client(s); val (ctx, offer) = target(c)
        val result = c.enrollSelection(ctx, offer)
        assertTrue(result.uncertain); assertFalse(result.retryable); assertEquals(1, s.writes.size)
    }
}
