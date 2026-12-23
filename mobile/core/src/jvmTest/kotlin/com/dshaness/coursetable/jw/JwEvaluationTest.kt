package com.dshaness.coursetable.jw

import com.dshaness.coursetable.net.*
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.*

/** 合成问卷，验证学校脚本的嵌套表单、逐老师约束和有副作用请求的边界。 */
class JwEvaluationTest {
    private fun row(teacher: String = "T1", status: String = "-1") = """{"jxb_id":"C1","kch_id":"K1","jgh_id":"$teacher","xsdm":"01","pjmbmcb_id":"M1","kcmc":"测试课程","jzgmc":"测试老师","tjzt":"$status"}"""
    private fun page(teacher: String = "T1", saved: Boolean = false): String = """
        <input id="xspjpykz" value="1"><input id="xspjpybtkz" value="1"><input id="xspjpyzszs" value="2">
        <div class="xspj-body" data-jxb_id="C1" data-kch_id="K1" data-jgh_id="$teacher" data-xsdm="01" data-ztpjbl="100" data-jszdpjbl="0" data-xykzpjbl="0">
        <div class="panel-pjdx" data-pjmbmcb_id="M1" data-pjdxdm="01" data-fxzgf="" data-xspfb_id="">
        <table class="table-xspj" data-pjzbxm_id="P1">
        ${(1..3).joinToString("") { i -> """<tr class="tr-xspj" data-pjzbxm_id="Q$i" data-pfdjdmb_id="R1" data-zsmbmcb_id="M1" data-dtlx="2" data-sfbt="1"><td>教学项目$i</td><td><div class="form-group"><label><input type="radio" data-pfdjdmxmb_id="A$i" ${if (saved && i != 1) "checked" else ""}>优秀</label><label><input type="radio" data-pfdjdmxmb_id="B$i" ${if (saved && i == 1) "checked" else ""}>良好</label></div></td></tr>""" }}
        </table><textarea id="M1_py" maxlength="200">${if (saved) "真实体验" else ""}</textarea></div></div>
    """.trimIndent()
    private fun course(teacher: String = "T1") = JwEvaluationParser.rows("""{"items":[${row(teacher)}]}""").first.single()
    private fun form() = JwEvaluationParser.questionnaire(course(), page())
    private fun valid(f: JwEvaluationForm) = f.questions.mapIndexed { i, q -> q.key to q.options[if (i == 0) 1 else 0].id }.toMap()

    @Test fun everyTeacherNeedsTheirOwnNonExcellentAnswer() {
        val a = form()
        val b = JwEvaluationParser.questionnaire(course("T2"), page("T2"))
        assertEquals("", a.validation(valid(a), "真实体验"))
        assertTrue(b.validation(b.fillEmpty(emptyMap(), "优秀"), "真实体验").contains("非优秀"))
    }
    @Test fun quickFillKeepsExistingNonExcellentAnswer() {
        val f = form(); val q = f.questions.first()
        val answers = f.fillEmpty(mapOf(q.key to q.options[1].id), "优秀")
        assertEquals(q.options[1].id, answers[q.key])
        assertEquals("", f.validation(answers, "真实体验"))
    }
    @Test fun missingRequiredQuestionAndUnknownOptionAreRejected() {
        val f = form()
        assertTrue(f.validation(valid(f) - f.questions.last().key, "真实体验").contains("请完成"))
        assertTrue(f.validation(valid(f) + (f.questions[0].key to "not-a-real-option"), "真实体验").contains("选项"))
    }
    @Test fun commentsRespectSchoolMinimumAndMaximum() {
        val f = form()
        assertTrue(f.validation(valid(f), "好").contains("至少"))
        assertTrue(f.validation(valid(f), "好".repeat(201)).contains("最多"))
    }
    @Test fun nestedFieldsAndDoubleEncodedCommentMatchSchoolScript() {
        val f = form(); val fields = JwEvaluationParser.form(f, valid(f), "真实体验", true).toMap()
        assertEquals("P1", fields["modelList[0].xspjList[0].pjzbxm_id"])
        assertEquals("Q1", fields["modelList[0].xspjList[0].childXspjList[0].pjzbxm_id"])
        assertEquals("B1", fields["modelList[0].xspjList[0].childXspjList[0].pfdjdmxmb_id"])
        assertTrue(fields.getValue("modelList[0].py").startsWith("%"))
        assertEquals("1", fields["tjzt"])
    }
    @Test fun unknownQuestionAndMismatchedTeacherDoNotProduceWritableForms() {
        assertFailsWith<JwProtocolException> { JwEvaluationParser.questionnaire(course(), page().replace("data-dtlx=\"2\"", "data-dtlx=\"3\"")) }
        assertFailsWith<JwProtocolException> { JwEvaluationParser.questionnaire(course(), page("T2")) }
        assertFailsWith<JwProtocolException> { JwEvaluationParser.questionnaire(course(), page() + "<input id='xmsfgldj' value='1'>") }
    }
    @Test fun progressHelpersCountAnswersAndNonExcellent() {
        val f = form()
        val allExcellent = f.fillEmpty(emptyMap(), "优秀")
        assertEquals(0, f.answered(emptyMap()))
        assertEquals(3, f.answered(allExcellent))
        assertFalse(f.hasNonExcellent(allExcellent))
        assertTrue(f.hasNonExcellent(valid(f)))
        assertTrue(JwEvaluationParser.rows("""{"items":[${row(status = "0")}]}""").first.single().saved)
        assertFalse(JwEvaluationParser.rows("""{"items":[${row(status = "1")}]}""").first.single().saved)
    }
    @Test fun savedCompletionAndSubmittedAreDistinct() {
        assertFalse(JwEvaluationParser.rows("""{"items":[${row(status = "0")}]}""").first.single().submitted)
        assertTrue(JwEvaluationParser.rows("""{"items":[${row(status = "1")}]}""").first.single().submitted)
    }

    private inner class School : JwHttpTransport {
        var status = "-1"
        var writes = 0
        var lost = false
        var falseSuccess = false
        var changed = false
        var saved = false
        var redirectWrite = false
        val key = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().public as RSAPublicKey
        override suspend fun execute(method: String, url: String, headers: List<Pair<String, String>>, body: ByteArray?, maxBytes: Int): JwHttpResponse {
            val text = when {
                "login_getPublicKey" in url -> """{"modulus":"${java.util.Base64.getEncoder().encodeToString(key.modulus.toByteArray().dropWhile { it == 0.toByte() }.toByteArray())}","exponent":"AQAB"}"""
                "login_slogin" in url -> "<input id='csrftoken' value='fake'>"
                "index_initMenu" in url -> "<html>教务首页</html>"
                "doType=details" in url -> "<table id='tempGrid'></table>"
                "doType=query" in url -> """{"items":[${row(status = status)}],"totalResult":1}"""
                "cxXspjDisplay" in url -> page(saved = saved).let { if (changed) it.replace("教学项目1", "修改后题目") else it }
                "xspj_tjXspj" in url || "xspj_bcXspj" in url -> {
                    writes++
                    if (redirectWrite) return JwHttpResponse(url, 307, listOf("Location" to url), byteArrayOf())
                    if (lost) throw JwHttpException("synthetic timeout")
                    if (!falseSuccess) { status = if ("tjXspj" in url) "1" else "0"; saved = true }
                    "\"${if ("tjXspj" in url) "提交成功" else "保存成功"}\""
                }
                else -> error("Unexpected request")
            }
            val final = if ("login_slogin" in url && method == "POST") "https://school.example/jwglxt/xtgl/index_initMenu.html" else url
            return JwHttpResponse(final, 200, listOf("Content-Type" to "text/html;charset=utf-8"), text.encodeToByteArray())
        }
    }
    private suspend fun client(s: School) = JwProtocolClient(JwHttp(s)).also { it.login("https://school.example", "test-only", "fake-password") }
    private suspend fun target(c: JwProtocolClient): Pair<JwEvaluationWorkspace, JwEvaluationForm> {
        val w = c.openEvaluation("https://school.example", null)
        return w to c.evaluationQuestions(w, w.courses.single())
    }
    @Test fun submitIsVerifiedAndDuplicateSubmitDoesNotWriteAgain() = runBlocking {
        val s = School(); val c = client(s); val (w, f) = target(c)
        assertTrue(c.saveEvaluation(w, f, valid(f), "真实体验", true).confirmed)
        assertEquals(1, s.writes)
        assertFailsWith<JwProtocolException> { c.saveEvaluation(w, f, valid(f), "真实体验", true) }
        assertEquals(1, s.writes)
    }
    @Test fun savingVerifiesAnswersAndRemainsUnsubmitted() = runBlocking {
        val s = School(); val c = client(s); val (w, f) = target(c)
        assertTrue(c.saveEvaluation(w, f, valid(f), "真实体验", false).confirmed)
        assertEquals("0", s.status)
        val reloaded = c.evaluationQuestions(w, f.course)
        assertEquals(valid(f), reloaded.questions.associate { it.key to it.initial })
        assertTrue(c.saveEvaluation(w, reloaded, valid(reloaded), "真实体验", true).confirmed)
    }
    @Test fun timeoutBlocksReplayAndSensitiveAnswersStayOutOfDiagnostics() = runBlocking {
        val s = School(); val c = client(s); val (w, f) = target(c); s.lost = true
        assertTrue(c.saveEvaluation(w, f, valid(f), "真实体验", true).uncertain)
        assertFailsWith<JwProtocolException> { c.saveEvaluation(w, f, valid(f), "真实体验", true) }
        assertEquals(1, s.writes)
        assertFalse(c.diagnosticsBundleText(emptyList()).contains("真实体验"))
    }
    @Test fun apparentSuccessWithoutServerStateIsUncertain() = runBlocking {
        val s = School(); val c = client(s); val (w, f) = target(c); s.falseSuccess = true
        assertTrue(c.saveEvaluation(w, f, valid(f), "真实体验", true).uncertain)
    }
    @Test fun redirectDoesNotReplayWrite() = runBlocking {
        val s = School(); val c = client(s); val (w, f) = target(c); s.redirectWrite = true
        assertTrue(c.saveEvaluation(w, f, valid(f), "真实体验", true).uncertain)
        assertEquals(1, s.writes)
    }
    @Test fun anotherClientCannotUseWorkspace() = runBlocking {
        val s = School(); val c = client(s); val (w, f) = target(c)
        val other = client(s)
        assertFailsWith<JwLoginRequired> { other.saveEvaluation(w, f, valid(f), "真实体验", true) }
        assertEquals(0, s.writes)
    }
    @Test fun changedQuestionnaireAndLogoutStopBeforeWriting() = runBlocking {
        val s = School(); val c = client(s); val (w, f) = target(c); s.changed = true
        assertFailsWith<JwProtocolException> { c.saveEvaluation(w, f, valid(f), "真实体验", true) }
        c.clear()
        assertFailsWith<JwLoginRequired> { c.saveEvaluation(w, f, valid(f), "真实体验", true) }
        assertEquals(0, s.writes)
    }
}
