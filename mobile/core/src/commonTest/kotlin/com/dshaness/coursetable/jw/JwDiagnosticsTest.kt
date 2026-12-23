package com.dshaness.coursetable.jw

import com.dshaness.coursetable.net.JwHttpTrace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 诊断文本 / 脱敏的回归：这是「不能再靠猜」的证据来源，绝不能把密码或 Cookie 写出去。 */
class JwDiagnosticsTest {

    private val trace = JwHttpTrace(
        url = "http://jw.example.edu.cn/jwglxt/cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005",
        status = 200,
        redirectCount = 2,
        bodyPreview = "<html><head><title>错误提示</title></head><body>您的请求参数有误</body></html>",
        method = "POST",
        requestUrl = "http://jw.example.edu.cn/jwglxt/cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005",
        redirectChain = listOf(
            "http://jw.example.edu.cn/jwglxt/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005",
            "http://jw.example.edu.cn/jwglxt/xtgl/login_slogin.html",
            "http://jw.example.edu.cn/jwglxt/cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005",
        ),
        params = JwDiagnostics.sanitizeParams(listOf(
            "xnm" to "2025", "xqm" to "12", "queryModel.currentPage" to "1",
            "csrftoken" to "super-secret-token-value",
        )),
        referer = "http://jw.example.edu.cn/jwglxt/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005",
        csrfHeader = true,
        csrfParam = true,
        csrfTokenLength = "super-secret-token-value".length,
        contentType = "text/html; charset=utf-8",
        bodyBytes = 2204,
        atEpochMs = 1_760_777_411_000,
        durationMs = 123,
        note = "成绩查询页：本次新 GET 的页面；页面 csrftoken 已取到（26 位）；Referer 用该查询页",
        error = "教务系统返回的是登录/错误提示页，需要重新登录后再试",
    )

    @Test
    fun describeContainsEverythingNeededToDiagnoseTheError() {
        val text = JwDiagnostics.describe(trace)
        assertTrue(text.contains("POST http://jw.example.edu.cn/jwglxt/cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005"), text)
        assertTrue(text.contains("HTTP 状态：200"), text)
        assertTrue(text.contains("重定向：2 次"), text)
        assertTrue(text.contains("1. http://jw.example.edu.cn/jwglxt/cjcx/"), text)
        assertTrue(text.contains("最终 URL："), text)
        assertTrue(text.contains("查询参数（URL）"), text)
        assertTrue(text.contains("doType = query"), text)
        assertTrue(text.contains("gnmkdm = N305005"), text)
        assertTrue(text.contains("xnm = 2025"), text)
        assertTrue(text.contains("xqm = 12"), text)
        assertTrue(text.contains("请求头 X-CSRF-TOKEN 已带（24 位）"), text)
        assertTrue(text.contains("表单参数 csrftoken 已带（24 位）"), text)
        assertTrue(text.contains("响应体前"), text)
        assertTrue(text.contains("您的请求参数有误"), text)
        assertTrue(text.contains("失败原因：教务系统返回的是登录/错误提示页"), text)
        assertTrue(text.contains("说明：成绩查询页"), text)
    }

    @Test
    fun paramsAndBodyNeverContainSecrets() {
        val params = JwDiagnostics.sanitizeParams(
            listOf("yhm" to "2023000000", "mm" to "hunter2", "csrftoken" to "abc123token", "xnm" to "2025"),
        )
        val paramText = params.joinToString { (k, v) -> k + "=" + v }
        assertFalse(paramText.contains("2023000000"), paramText)
        assertFalse(paramText.contains("hunter2"), paramText)
        assertFalse(paramText.contains("abc123token"), paramText)
        assertTrue(paramText.contains("yhm=（已隐藏）"), paramText)
        assertTrue(paramText.contains("mm=（已隐藏）"), paramText)
        assertTrue(paramText.contains("csrftoken=（已带，11 位"), paramText)
        assertTrue(paramText.contains("xnm=2025"), paramText)

        val html = """
            <html><head>
            <meta name="csrf-token" content="meta-secret-token">
            </head><body>
            <input type="hidden" id="csrftoken" name="csrftoken" value="page-secret-token"/>
            <p>账号 2023000000 登录失败</p>
            </body></html>
        """.trimIndent()
        val body = JwDiagnostics.sanitizeBody(html, secrets = listOf("2023000000"))
        assertFalse(body.contains("meta-secret-token"), body)
        assertFalse(body.contains("page-secret-token"), body)
        assertFalse(body.contains("2023000000"), body)
        assertTrue(body.contains("meta name=\"csrf-token\" content=\"（已隐藏）\""), body)
        assertTrue(body.contains("value=\"（已隐藏）\""), body)
        assertTrue(body.contains("账号 （已隐藏） 登录失败"), body)
    }

    @Test
    fun paramSanitizationIsIdempotentAndKeepsTheTokenLength() {
        val once = JwDiagnostics.sanitizeParams(listOf("csrftoken" to "a".repeat(32), "mm" to "hunter2"))
        val twice = JwDiagnostics.sanitizeParams(once)
        assertEquals(once, twice)
        assertTrue(twice.first().second.contains("32 位"), twice.first().second)
    }

    @Test
    fun bodyPreviewIsCappedAtTwoThousandCharacters() {
        val long = "x".repeat(5000)
        val described = JwDiagnostics.describe(trace.copy(bodyPreview = long))
        assertTrue(described.contains("响应体前 2000 字"), described.take(300))
        assertFalse(described.contains("x".repeat(2001)), "正文超过 2000 字")
    }

    @Test
    fun bundleIsNewestFirstAndCarriesNoSecrets() {
        val older = trace.copy(
            atEpochMs = 1_760_777_400_000,
            params = JwDiagnostics.sanitizeParams(listOf("yhm" to "2023000000", "mm" to "hunter2")),
            bodyPreview = "第一张页面",
        )
        val newer = trace.copy(atEpochMs = 1_760_777_411_000, bodyPreview = "第二张页面")
        val bundle = JwDiagnostics.bundle(
            listOf(older, newer),
            extraLines = listOf("应用：徐小助 test", "系统：测试机"),
            nowEpochMs = 1_760_777_420_000,
        )
        assertTrue(bundle.contains("徐小助 · 教务诊断包"), bundle)
        assertTrue(bundle.contains("应用：徐小助 test"), bundle)
        assertTrue(bundle.contains("请求记录：2 条"), bundle)
        assertTrue(bundle.indexOf("第二张页面") < bundle.indexOf("第一张页面"), "最新一条要排在前面")
        assertTrue(bundle.contains("不含密码和 Cookie 值"), bundle)
        assertFalse(bundle.contains("2023000000"), bundle)
        assertFalse(bundle.contains("hunter2"), bundle)
        assertFalse(bundle.contains("super-secret-token-value"), bundle)
    }

    @Test
    fun fileNameIsSortableAndHasTxtSuffix() {
        val name = JwDiagnostics.fileName(1_760_777_411_000)
        assertTrue(Regex("""jw_diagnostics_\d{8}_\d{6}\.txt""").matches(name), name)
    }

    @Test
    fun failedReflectsStatusAndErrorPage() {
        assertFalse(trace.copy(error = "").failed)
        assertTrue(trace.copy(error = "错误提示页").failed)
        assertTrue(trace.copy(status = 503).failed)
        assertTrue(trace.copy(status = 0).failed)
    }
}
