package com.dshaness.coursetable.jw

import com.dshaness.coursetable.data.JwCredentials
import com.dshaness.coursetable.data.JwAcademicTerm
import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.data.JwCacheStore
import com.dshaness.coursetable.data.JwImportMode
import com.dshaness.coursetable.data.TextFileStore
import com.dshaness.coursetable.data.TimetableStore
import java.net.URLDecoder
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*

/** 全部是假账号、临时 RSA 密钥和本地 HTTP，不触碰真实学校登录接口。 */
class JwProtocolClientTest {
    private val server = MockWebServer()
    private val key = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair()
    private val client = JwProtocolClient()
    private val logins = AtomicInteger()
    private var generation = 0
    private var reject = false
    private var captcha = false
    private var pageCount = 1
    private var redirect = ""
    private var timetableJson = """{"kbList":[],"xsxx":{}}"""
    private var classCalendarJson: String? = null
    private val classCalendarReads = AtomicInteger()
    private var gradesUnavailable = false
    /** 考试接口也挂了（配合 [gradesUnavailable] 模拟整次都读不到）。 */
    private var examsUnavailable = false
    /** 成绩接口额外多给的一行（模拟学校新发布了一门成绩）。 */
    private var extraGrade = ""
    /** 考试接口额外多给的一行（模拟学校新排了一门考试）。 */
    private var extraExam = ""
    /** 个人信息页偶尔直接渲染登录页（URL 不变）——验证 HTML 过期判定。 */
    private var loginHtmlOnce = false
    /** 个人信息页回空/错误页——验证不会用空解析覆盖名片，课表接口的 xsxx 能兜底。 */
    private var emptyProfile = false
    /** 登录后的教务首页带基本信息——验证个人信息页坏掉时也能从首页兜底。 */
    private var homeProfile = false
    /** 课表查询页反复弹登录页——验证「整次刷新最多重登一次」。 */
    private var timetablePageBounces = false
    /** 成绩/考试查询必须带页面里的 CSRF（模拟真实正方 v9 的 doType=query）。 */
    private var requireCsrf = false
    /** 服务端即使收到令牌也回错误页——验证协议错误不会触发重登/重复提交密码。 */
    private var csrfRejectedByServer = false
    private val gradesPageToken = "grades-page-token"
    private val examsPageToken = "exams-page-token"
    private val gradePageGets = AtomicInteger()
    private val academicForms = mutableListOf<Map<String, String>>()
    private val base get() = "http://localhost:${server.port}"
    private val saved get() = JwCredentials("testuser", "fakepass123", base)
    private val loginPage get() = """<input id="csrftoken" value="csrf&amp;value"><input id="yhm"><input id="mm">${if (captcha) "<input id='yzm'>" else ""}"""

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath
                if (path.endsWith("login_getPublicKey.html")) {
                    assertTrue(request.getHeader("Cookie").orEmpty().contains("PRELOGIN=ready"))
                    val public = key.public as RSAPublicKey
                    val n = Base64.getEncoder().encodeToString(public.modulus.toByteArray())
                    val e = Base64.getEncoder().encodeToString(public.publicExponent.toByteArray())
                    return json("""{"modulus":"$n","exponent":"$e"}""")
                }
                if (path.endsWith("login_slogin.html")) {
                    if (request.method == "GET") return html(loginPage).addHeader("Set-Cookie", "PRELOGIN=ready; Path=/")
                    logins.incrementAndGet()
                    val form = form(request)
                    assertEquals("csrf&value", form["csrftoken"])
                    assertEquals("testuser", form["yhm"])
                    assertNotEquals("fakepass123", form["mm"])
                    val decrypt = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.DECRYPT_MODE, key.private) }
                    assertEquals("fakepass123", String(decrypt.doFinal(Base64.getDecoder().decode(form.getValue("mm"))), Charsets.UTF_8))
                    if (reject) return html(loginPage)
                    return MockResponse().setResponseCode(302).addHeader("Location", "/jwglxt/xtgl/index_initMenu.html")
                        .addHeader("Set-Cookie", "JSESSIONID=valid$generation; Path=/jwglxt; HttpOnly")
                }
                if (!request.getHeader("Cookie").orEmpty().contains("JSESSIONID=valid$generation")) {
                    return MockResponse().setResponseCode(302).addHeader("Location", "/jwglxt/xtgl/login_slogin.html")
                }
                // 反复弹登录页的课表查询页：用来验证「整次刷新最多自动重登一次」。
                if (timetablePageBounces && path.endsWith("xskbcx_cxXskbcxIndex.html")) {
                    return MockResponse().setResponseCode(302).addHeader("Location", "/jwglxt/xtgl/login_slogin.html")
                }
                // URL 不变、服务端把登录页渲染在请求路径上：验证 HTML 过期判定。
                if (loginHtmlOnce && path.endsWith("xsgrxxwh_cxXsgrxx.html")) {
                    loginHtmlOnce = false
                    return html(loginPage)
                }
                if (emptyProfile && path.endsWith("xsgrxxwh_cxXsgrxx.html")) {
                    return html("<html><body><h1>错误提示</h1><p>个人信息暂时不可用</p></body></html>")
                }
                // 成绩/考试查询页：和真实正方一样先 GET 一张带 csrftoken 的 HTML，再 POST doType=query。
                if (path.endsWith("cjcx_cxDgXscj.html") && request.method == "GET") {
                    gradePageGets.incrementAndGet()
                    return html("""<html><body><input type="hidden" id="csrftoken" name="csrftoken" value="$gradesPageToken"></body></html>""")
                }
                if (path.endsWith("kscx_cxXsksxxIndex.html") && request.method == "GET") {
                    return html("""<html><body><input type="hidden" id="csrftoken" name="csrftoken" value="$examsPageToken"></body></html>""")
                }
                if (redirect.isNotEmpty()) return MockResponse().setResponseCode(302).addHeader("Location", redirect)
                return when {
                    path.endsWith("index_initMenu.html") -> if (homeProfile) html(
                        "<html><body><table>" +
                            "<tr><th>姓名</th><td>首页同学</td></tr>" +
                            "<tr><th>学号</th><td>2023000001</td></tr>" +
                            "<tr><th>班级名称</th><td>示例2302</td></tr>" +
                            "</table></body></html>",
                    ) else html("<h1>已登录的教务主页</h1>")
                    path.endsWith("xskbcx_cxXskbcxIndex.html") -> html("""<select id="xnm"><option value="2026" selected>2026</option><option value="2025">2025</option></select><input id="xqm" value="3">""")
                    path.endsWith("xskbcx_cxXsgrkb.html") -> {
                        val form = form(request)
                        assertEquals("2026", form["xnm"]); assertEquals("3", form["xqm"])
                        json(timetableJson)
                    }
                    path.endsWith("bjkbdy_cxBjkbdyIndex.html") -> html("""<input id="csrftoken" value="class-page">""")
                    path.endsWith("comm_cxBjdmList.html") -> {
                        assertEquals("2025", request.requestUrl!!.queryParameter("njdm_id"))
                        assertEquals("major", request.requestUrl!!.queryParameter("zyh_id"))
                        json("""[{"bh_id":"class-3","bj":"物联网2025-3班"}]""")
                    }
                    path.endsWith("bjkbdy_cxBjkbdyTjkbList.html") -> {
                        val posted = form(request)
                        assertEquals("class-3", posted["bh_id"])
                        assertEquals("2026", posted["xnm"])
                        assertEquals("3", posted["xqm"])
                        json("""{"items":[{"bh_id":"class-3","bj":"物联网2025-3班","xnm":"2026","xqm":"3"}],"totalPage":1}""")
                    }
                    path.endsWith("bjkbdy_cxBjKb.html") -> {
                        classCalendarReads.incrementAndGet()
                        assertEquals("class-3", form(request)["bh_id"])
                        classCalendarJson?.let(::json) ?: MockResponse().setResponseCode(503)
                    }
                    path.endsWith("cjcx_cxDgXscj.html") -> {
                        val posted = form(request)
                        if (csrfRejectedByServer) {
                            return html("""<html><head><title>错误提示</title></head><body>缺少 CSRF 令牌</body></html>""")
                        }
                        if (requireCsrf) {
                            assertEquals(gradesPageToken, request.getHeader("X-CSRF-TOKEN"))
                            assertEquals(gradesPageToken, posted["csrftoken"])
                            assertEquals(
                                "$base/jwglxt/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005",
                                request.getHeader("Referer"),
                            )
                        }
                        academicForms += posted
                        if (gradesUnavailable) return MockResponse().setResponseCode(503)
                        val p = posted.getValue("queryModel.currentPage")
                        json("""{"items":[{"kcmc":"示例课程$p","cj":"92"}$extraGrade],"totalPage":$pageCount}""")
                    }
                    path.endsWith("kscx_cxXsksxxIndex.html") -> {
                        val posted = form(request)
                        if (requireCsrf) {
                            assertEquals(examsPageToken, request.getHeader("X-CSRF-TOKEN"))
                            assertEquals(examsPageToken, posted["csrftoken"])
                            assertEquals(
                                "$base/jwglxt/kwgl/kscx_cxXsksxxIndex.html?gnmkdm=N358105",
                                request.getHeader("Referer"),
                            )
                        }
                        academicForms += posted
                        if (examsUnavailable) return MockResponse().setResponseCode(503)
                        json("""{"items":[{"kcmc":"示例考试","kssj":"2026-12-25"}$extraExam],"totalPage":1}""")
                    }
                    else -> html("<table><tr><th>姓名</th><td>示例学生</td></tr></table>")
                }
            }
        }
        server.start()
    }

    @After fun stop() { server.shutdown() }

    @Test fun rsaLoginAndAllReadsReuseOneSession() = runBlocking {
        client.login(base, saved.username, saved.password)
        assertTrue(client.html(base, "/profile", null).contains("示例学生"))
        assertTrue(client.timetable(base, null).contains("kbList"))
        assertEquals("示例课程1", client.tables(base, null, false).single().rows.single().first())
        assertEquals(1, logins.get())
    }
    @Test fun loginAutomaticallyImportsAndLoadsOtherDataWithoutRememberingPassword() = runBlocking {
        timetableJson = sampleTimetable
        val store = TimetableStore(MemoryFile())
        store.importCourses(listOf(Course(name = "手动课程")), replace = false)
        val cache = JwCacheStore(MemoryFile())
        val sync = JwDataSync(client, store, cache)
        client.login(base, saved.username, saved.password)
        val result = sync.afterLogin(base, null) { }
        assertEquals(1, result.courseCount)
        assertTrue(result.problems.isEmpty())
        assertEquals(setOf("手动课程", "协议课程"), store.current.courses.map { it.name }.toSet())
        assertEquals("append", store.current.settings.jwLastImportMode)
        assertTrue(store.current.settings.jwLastAutoSyncAt > 0)
        assertEquals(1, cache.current.grades.single().rows.size)
        assertEquals(1, cache.current.exams.single().rows.size)
        sync.afterLogin(base, null) { }
        assertEquals(2, store.current.courses.size) // 再次读取不重复追加。
        assertEquals(1, logins.get())
    }
    /**
     * 个人信息页回错误页时，不能用空解析把名片覆盖成「未获取」；
     * 课表接口的 xsxx 已经带回姓名/学号/班级，应该照常显示。
     */
    @Test fun emptyProfilePageKeepsBasicInfoFromTimetable() = runBlocking {
        timetableJson = """{"kbList":[{"kcmc":"协议课程","xqj":"2","jcs":"3-4","zcd":"1-16周"}],"xsxx":{"XM":"测试同学","XH":"2023000000","BJMC":"示例2301","ZYMC":"示例专业"}}"""
        emptyProfile = true
        val store = TimetableStore(MemoryFile())
        val cache = JwCacheStore(MemoryFile())
        client.login(base, saved.username, saved.password)
        val result = JwDataSync(client, store, cache).afterLogin(base, null) { }

        assertEquals("名片不该因为个人信息页报错变成空", "测试同学", cache.current.profile?.name)
        assertEquals("2023000000", cache.current.profile?.studentId)
        assertEquals("示例2301", cache.current.profile?.className)
        assertEquals("示例专业", cache.current.profile?.major)
        assertTrue(
            "已经有 xsxx 兜底时，不要再把「个人信息页为空」报给用户：${result.problems}",
            result.problems.none { it.contains("个人信息") },
        )
        assertFalse(cache.current.sessionExpired)
        assertEquals(1, store.current.courses.size)
    }

    /** 个人信息页查不了时，登录后的教务首页就是第二个来源（按标签解析，不猜 id）。 */
    @Test fun emptyProfilePageFallsBackToHomePageBasicInfo() = runBlocking {
        timetableJson = """{"kbList":[],"xsxx":{}}"""
        emptyProfile = true
        homeProfile = true
        val cache = JwCacheStore(MemoryFile())
        client.login(base, saved.username, saved.password)
        val result = JwDataSync(client, TimetableStore(MemoryFile()), cache).afterLogin(base, null) { }

        assertEquals("首页同学", cache.current.profile?.name)
        assertEquals("2023000001", cache.current.profile?.studentId)
        assertEquals("示例2302", cache.current.profile?.className)
        assertTrue(
            "首页已经兜底出姓名时，不要再把「个人信息页为空」报给用户：${result.problems}",
            result.problems.none { it.contains("个人信息") },
        )
    }

    /** 既没有 xsxx、首页也没有字段时，才把「个人信息页为空」作为问题报出来。 */
    @Test fun emptyProfilePageWithoutFallbackIsReported() = runBlocking {
        timetableJson = """{"kbList":[],"xsxx":{}}"""
        emptyProfile = true
        homeProfile = false
        val cache = JwCacheStore(MemoryFile())
        client.login(base, saved.username, saved.password)
        val result = JwDataSync(client, TimetableStore(MemoryFile()), cache).afterLogin(base, null) { }

        assertNull(cache.current.profile)
        assertTrue(
            "没有任何兜底时必须报「个人信息页为空」：${result.problems}",
            result.problems.any { it.contains("个人信息") },
        )
    }

    @Test fun gradeFailureDoesNotUndoTimetableOrPreventExams() = runBlocking {
        timetableJson = sampleTimetable
        gradesUnavailable = true
        val store = TimetableStore(MemoryFile())
        val cache = JwCacheStore(MemoryFile())
        client.login(base, saved.username, saved.password)
        val result = JwDataSync(client, store, cache).afterLogin(base, null) { }
        assertEquals(1, store.current.courses.size)
        assertTrue(result.problems.single().startsWith("成绩"))
        assertEquals(1, cache.current.exams.single().rows.size)
        assertTrue(cache.current.lastError.contains("成绩"))
        assertEquals(1, logins.get())
    }
    @Test fun emptySchoolTimetableNeverClearsExistingCourses() = runBlocking {
        val store = TimetableStore(MemoryFile())
        store.importCourses(listOf(Course(name = "手动课程")), replace = false)
        store.setJwLastImportMode(JwImportMode.Replace)
        client.login(base, saved.username, saved.password)
        val result = JwDataSync(client, store, JwCacheStore(MemoryFile())).afterLogin(base, null) { }
        assertEquals(0, result.courseCount)
        assertEquals("手动课程", store.current.courses.single().name)
    }
    @Test fun failedPasswordIsSubmittedOnlyOnce() = runBlocking {
        reject = true
        try { client.html(base, "/profile", saved); fail("must fail") }
        catch (e: JwLoginRequired) { assertTrue(e.message.orEmpty().contains("未自动重试")) }
        assertEquals(1, logins.get())
    }
    @Test fun expiredSessionRecoversOnceEvenForConcurrentReads() = runBlocking {
        client.login(base, saved.username, saved.password)
        generation++
        val first = async { client.html(base, "/profile", saved) }
        val second = async { client.timetable(base, saved) }
        first.await(); second.await()
        assertEquals(2, logins.get())
    }
    @Test fun paginationKeepsAllGrades() = runBlocking {
        pageCount = 2
        val table = client.tables(base, saved, false).single()
        assertEquals(listOf("示例课程1", "示例课程2"), table.rows.map { it.first() })
        assertEquals(1, logins.get())
    }
    /** 服务端拒绝 CSRF 时只给可读错误，不能把错误页当登录页触发自动重登、重复提交密码。 */
    @Test fun csrfErrorPageDoesNotTriggerReloginOrResubmitPassword() = runBlocking {
        requireCsrf = true
        csrfRejectedByServer = true
        client.login(base, saved.username, saved.password)
        try {
            client.tables(base, saved, exams = false)
            fail("服务端回错误页时必须失败，而不是把 HTML 当 JSON")
        } catch (e: JwProtocolException) {
            assertTrue("应给可读提示，实际：${e.message}", e.message.orEmpty().contains("重新登录"))
        }
        assertEquals("协议错误不能重登、不能重复提交密码", 1, logins.get())
        assertEquals("成绩页令牌本身已经取到，只是服务端拒绝", 1, gradePageGets.get())
    }
    /**
     * 真机 bug 的回归：成绩/考试查询先 GET 查询页拿 CSRF，再 POST doType=query；
     * 令牌同时放进 X-CSRF-TOKEN 头和 csrftoken 参数，Referer 用对应的查询页。
     * 同一会话的第二次查询复用缓存的页面令牌（不再重复 GET 成绩页）。
     */
    @Test fun dataQueriesSendFreshPageCsrfTokenAndPageReferer() = runBlocking {
        requireCsrf = true
        client.login(base, saved.username, saved.password)
        assertEquals("示例课程1", client.tables(base, saved, exams = false).single().rows.single().first())
        assertEquals(1, gradePageGets.get())
        client.tables(base, saved, exams = false)
        assertEquals("成绩页令牌应缓存、不重复 GET", 1, gradePageGets.get())
        assertEquals("示例考试", client.tables(base, saved, exams = true).single().rows.single().first())
        assertEquals(1, logins.get())
    }
    /**
     * 真机失败现场的证据链：教务回「错误提示」页时，lastFailure 必须带着这次查询的
     * 最终 URL、参数、CSRF 是否携带、正文前 2000 字；导出的诊断包不能出现密码 / 账号 / 令牌值。
     */
    @Test fun errorPageIsCapturedWithParamsCsrfAndBodyButNoSecrets() = runBlocking {
        requireCsrf = true
        csrfRejectedByServer = true
        client.login(base, saved.username, saved.password)
        try {
            client.tables(base, saved, exams = false)
            fail("错误页不能当成绩数据")
        } catch (_: JwProtocolException) {
        }
        val failure = requireNotNull(client.lastFailure)
        assertEquals(200, failure.status)
        assertTrue("要记下最初请求的完整 URL：${failure.requestUrl}",
            failure.requestUrl.contains("cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005"))
        assertTrue("要记下错误页正文：${failure.bodyPreview}", failure.bodyPreview.contains("错误提示"))
        assertTrue("失败原因要落到记录里：${failure.error}", failure.error.contains("重新登录"))
        assertTrue("成绩查询参数要完整记下：${failure.params}",
            failure.params.any { it.first == "xnm" && it.second == "2026" })
        assertTrue("要能看出这次带了 CSRF", failure.csrfHeader && failure.csrfParam)
        assertEquals(gradesPageToken.length, failure.csrfTokenLength)
        assertTrue("请求耗时要记下来", failure.durationMs >= 0)

        val text = client.diagnosticsText()
        assertTrue("诊断缺少最终 URL：\n$text", text.contains("最终 URL："))
        assertTrue("诊断缺少状态：\n$text", text.contains("HTTP 状态：200"))
        assertTrue("诊断缺少查询参数：\n$text", text.contains("查询参数（URL）："))
        assertTrue("诊断缺少 doType：\n$text", text.contains("doType = query"))
        assertTrue("诊断缺少 gnmkdm：\n$text", text.contains("gnmkdm = N305005"))
        assertTrue("诊断缺少 CSRF 是否携带：\n$text", text.contains("请求头 X-CSRF-TOKEN 已带"))
        assertTrue("诊断缺少响应体：\n$text", text.contains("响应体前"))
        assertFalse("诊断里不能出现密码：\n$text", text.contains("fakepass123"))
        assertFalse("诊断里不能出现账号：\n$text", text.contains("testuser"))
        assertFalse("诊断里不能出现令牌值：\n$text", text.contains(gradesPageToken))

        val bundle = client.diagnosticsBundleText(listOf("应用：徐小助 test", "系统：单元测试"))
        assertTrue("诊断包缺少标题：\n$bundle", bundle.contains("徐小助 · 教务诊断包"))
        assertTrue("诊断包缺少教务地址：\n$bundle", bundle.contains("教务地址：" + base))
        assertTrue("诊断包缺少平台信息：\n$bundle", bundle.contains("应用：徐小助 test"))
        assertTrue("诊断包缺少错误页正文：\n$bundle", bundle.contains("错误提示"))
        assertFalse("诊断包不能有密码：\n$bundle", bundle.contains("fakepass123"))
        assertFalse("诊断包不能有账号：\n$bundle", bundle.contains("testuser"))
        assertFalse("诊断包不能有令牌值：\n$bundle", bundle.contains(gradesPageToken))
        assertFalse("登录页的 csrftoken 值也要抹掉：\n$bundle", bundle.contains("csrf&value"))
    }

    /** 自动同步可能在用户查看失败现场之前自己跑一次，不能把成绩失败的证据冲掉。 */
    @Test fun autoSyncDoesNotEraseGradesFailureEvidence() = runBlocking {
        requireCsrf = true
        csrfRejectedByServer = true
        client.login(base, saved.username, saved.password)
        val sync = JwDataSync(client, TimetableStore(MemoryFile()), JwCacheStore(MemoryFile()))
        sync.refreshAcademic(base, null, JwAcademicTerm(2026, 1)) { }
        val failure = requireNotNull(client.lastFailure)
        assertTrue("成绩/考试错误页要留下证据：${failure.requestUrl}", failure.requestUrl.contains("cjcx_cxDgXscj.html"))
        csrfRejectedByServer = false
        sync.importTimetable(base, null)
        assertEquals(failure.requestUrl, client.lastFailure?.requestUrl)
        assertTrue(client.diagnosticsText(), client.diagnosticsText().contains("错误提示"))
    }

    @Test fun personalImportUsesSchoolCalendarAndKeepsLastDateWhenCalendarReadFails() = runBlocking {
        val store = TimetableStore(MemoryFile())
        val sync = JwDataSync(client, store, JwCacheStore(MemoryFile()))
        val courses = """"kbList":[{"kcmc":"个人选修","xqj":"1","jcs":"1-2","zcd":"1-2周"}]"""
        val student = """"xsxx":{"BJMC":"物联网2025-3班","NJDM_ID":"2025","ZYH_ID":"major"}"""
        timetableJson = """{$courses,$student,"weekNum":[{"zs":1,"rq":"2026-09-14/2026-09-20"}]}"""
        client.login(base, saved.username, saved.password)
        sync.importTimetable(base, null)
        assertEquals("2026-09-14", store.current.semester.startDate)
        assertEquals(0, classCalendarReads.get())

        timetableJson = """{$courses,$student}"""
        classCalendarJson = """{"kbList":[],"weekNum":[{"zs":1,"rq":"2026-09-21/2026-09-27"},{"zs":2,"rq":"2026-09-28/2026-10-04"}]}"""
        sync.importTimetable(base, null)
        assertEquals("2026-09-21", store.current.semester.startDate)
        assertEquals(1, classCalendarReads.get())

        classCalendarJson = """{"weekNum":[{"zs":1,"rq":"2026-09-28"},{"zs":2,"rq":"2026-10-12"}]}"""
        assertEquals(1, sync.importTimetable(base, null))
        assertEquals("2026-09-21", store.current.semester.startDate)
        classCalendarJson = null
        assertEquals(1, sync.importTimetable(base, null))
        assertEquals("2026-09-21", store.current.semester.startDate)
        classCalendarJson = "{broken"
        assertEquals(1, sync.importTimetable(base, null))
        assertEquals("2026-09-21", store.current.semester.startDate)
        assertEquals("个人选修", store.current.courses.single().name)

        store.setSemesterStartDate("2026-09-07")
        assertEquals(1, sync.importTimetable(base, null))
        assertEquals("2026-09-07", store.current.semester.startDate)
        assertEquals(4, classCalendarReads.get())
        assertEquals(1, logins.get())
    }

    @Test fun resetDiagnosticsClearsTheLastFailure() = runBlocking {
        requireCsrf = true
        csrfRejectedByServer = true
        try {
            client.tables(base, saved, exams = false)
            fail("错误页不能当成绩数据")
        } catch (_: JwProtocolException) {
        }
        assertNotNull(client.lastFailure)
        client.resetDiagnostics()
        assertNull(client.lastFailure)
        assertNull(client.lastTrace)
        assertEquals("还没有教务请求记录。", client.diagnosticsText())
    }

    @Test fun selectedHistoricalSemesterQueriesBothApisWithoutChangingTimetable() = runBlocking {
        val store = TimetableStore(MemoryFile())
        store.importCourses(listOf(Course(name = "原课表")), replace = false)
        val cache = JwCacheStore(MemoryFile())
        client.login(base, saved.username, saved.password)
        val options = client.academicOptions(base, null)
        assertEquals(listOf(2026, 2025), options.years)
        val historical = JwAcademicTerm(2025, 2)
        JwDataSync(client, store, cache).refreshAcademic(base, null, historical) { }
        assertEquals(2, academicForms.size)
        assertTrue(academicForms.all { it["xnm"] == "2025" && it["xqm"] == "12" })
        assertEquals("原课表", store.current.courses.single().name)
        assertEquals(historical, cache.current.academicResults.single().term)
        assertEquals(1, logins.get())
    }
    @Test fun failedHistoricalQueryNeverUsesCurrentSemesterGrades() = runBlocking {
        val cache = JwCacheStore(MemoryFile())
        val sync = JwDataSync(client, TimetableStore(MemoryFile()), cache)
        client.login(base, saved.username, saved.password)
        val current = JwAcademicTerm(2026, 1)
        val historical = JwAcademicTerm(2025, 2)
        sync.refreshAcademic(base, null, current) { }
        gradesUnavailable = true
        sync.refreshAcademic(base, null, historical) { }
        assertTrue(cache.current.academicResults.first { it.term == historical }.grades.isEmpty())
        assertTrue(cache.current.academicResults.first { it.term == historical }.error.contains("成绩"))
        assertTrue(cache.current.academicResults.first { it.term == current }.grades.isNotEmpty())
    }
    /** 清晨检查：第一次只记底；学校新发布了成绩和考试后，第二次能挑出来，且整次检查只登录一次。 */
    @Test fun academicCheckFindsNewlyPublishedGradesAndExams() = runBlocking {
        val cache = JwCacheStore(MemoryFile())
        val sync = JwDataSync(client, TimetableStore(MemoryFile()), cache)
        val now = java.time.Instant.parse("2026-12-20T00:00:00Z").toEpochMilli() // 第一学期，上一学期是 2025-2026 第 2 学期
        val first = sync.checkAcademicUpdates(base, saved, now)
        assertTrue(first.success)
        assertTrue("第一次查只记底，不能把整学期当成新的：${first.changes}", first.changes.isEmpty())
        assertEquals(1, logins.get())
        assertEquals(setOf(JwAcademicTerm(2026, 1), JwAcademicTerm(2025, 2)), cache.current.academicResults.map { it.term }.toSet())
        assertEquals(4, academicForms.size)

        extraGrade = """,{"kcmc":"线性代数","cj":"88"}"""
        extraExam = """,{"kcmc":"大学英语","kssj":"2027-01-09(14:00-16:00)","cdmc":"示例教学楼 305"}"""
        val second = sync.checkAcademicUpdates(base, saved, now)
        assertEquals(1, logins.get())
        val current = second.changes.filter { it.term == JwAcademicTerm(2026, 1) }
        assertEquals(listOf("大学英语", "线性代数"), current.map { it.course }.sorted())
        assertEquals("1月9日 14:00-16:00 · 示例教学楼 305", current.single { it.course == "大学英语" }.detail)
        assertTrue(cache.current.academicFresh.containsAll(second.changes))
        // 再查一次没有新东西：不重复报。
        assertTrue(sync.checkAcademicUpdates(base, saved, now).changes.isEmpty())
    }

    /** 后台检查失败不往学期结果里写错误：用户早上打开成绩页不该先看到红字。 */
    @Test fun failedAcademicCheckStaysQuiet() = runBlocking {
        val cache = JwCacheStore(MemoryFile())
        val sync = JwDataSync(client, TimetableStore(MemoryFile()), cache)
        val now = java.time.Instant.parse("2026-12-20T00:00:00Z").toEpochMilli()
        gradesUnavailable = true
        val check = sync.checkAcademicUpdates(base, saved, now)
        assertTrue("考试读到了就算查过：$check", check.success)
        assertTrue(cache.current.academicResults.all { it.error.isBlank() })
        assertEquals("", cache.current.lastError)
        assertFalse(cache.current.academicResults.first().gradesLoaded)
        assertTrue(cache.current.academicResults.first().examsLoaded)
    }

    /** 一样都没读到（学校维护 / 断网）：什么都不写，也不能顺手清掉别处记下的「会话过期」。 */
    @Test fun academicCheckThatReadsNothingLeavesCacheAlone() = runBlocking {
        val cache = JwCacheStore(MemoryFile())
        val sync = JwDataSync(client, TimetableStore(MemoryFile()), cache)
        cache.setSessionExpired("教务会话已过期，请重新登录")
        gradesUnavailable = true
        examsUnavailable = true
        val check = sync.checkAcademicUpdates(base, saved, java.time.Instant.parse("2026-12-20T00:00:00Z").toEpochMilli())
        assertFalse(check.success)
        assertTrue(cache.current.academicResults.isEmpty())
        assertTrue(cache.current.sessionExpired)
    }

    @Test fun academicCheckWithWrongPasswordMarksSessionExpiredOnce() = runBlocking {
        reject = true
        val cache = JwCacheStore(MemoryFile())
        val sync = JwDataSync(client, TimetableStore(MemoryFile()), cache)
        try {
            sync.checkAcademicUpdates(base, saved, java.time.Instant.parse("2026-12-20T00:00:00Z").toEpochMilli())
            fail("密码错误必须停下")
        } catch (_: JwLoginRequired) {
        }
        assertEquals("整次检查最多提交一次密码", 1, logins.get())
        assertTrue("落了过期标记", cache.current.sessionExpired)
        assertTrue("学校拒绝了密码：后台之后不再登录", cache.current.loginRejected)
    }

    /** 登录成功了、页面却还是弹回登录页（会话没留住 / 重登时断网）：只算一次失败，不能让每天的检查从此停掉。 */
    @Test fun academicCheckWithoutSessionDoesNotStopFutureChecks() = runBlocking {
        timetablePageBounces = true
        val cache = JwCacheStore(MemoryFile())
        val sync = JwDataSync(client, TimetableStore(MemoryFile()), cache)
        try {
            sync.checkAcademicUpdates(base, saved, java.time.Instant.parse("2026-12-20T00:00:00Z").toEpochMilli())
            fail("会话没建立必须停下")
        } catch (e: JwLoginRequired) {
            assertFalse(e.rejected)
        }
        assertEquals("整次检查最多提交一次密码", 1, logins.get())
        assertFalse(cache.current.loginRejected)
        assertFalse("后台检查静默：不给成绩页挂「会话过期」", cache.current.sessionExpired)
    }

    @Test fun captchaDoesNotSubmitAnyPassword() = runBlocking {
        captcha = true
        try { client.login(base, saved.username, saved.password); fail("captcha must block") }
        catch (e: JwLoginRequired) { assertTrue(e.message.orEmpty().contains("验证码")) }
        assertEquals(0, logins.get())
    }
    @Test fun savedCredentialsAreNotSentToDifferentBase() = runBlocking {
        val mismatch = saved.copy(baseUrl = "https://other.invalid")
        try { client.html(base, "/profile", mismatch); fail("no matching credentials") }
        catch (_: JwLoginRequired) { }
        assertEquals(0, logins.get())
    }
    @Test fun logoutRemovesTemporaryIdentity() = runBlocking {
        client.login(base, saved.username, saved.password)
        client.clear()
        try { client.html(base, "/profile", null); fail("must need login") }
        catch (_: JwLoginRequired) { }
        assertEquals(1, logins.get())
    }
    @Test fun crossOriginRedirectDoesNotForwardSession() = runBlocking {
        client.login(base, saved.username, saved.password)
        redirect = "https://other.invalid/steal"
        try { client.html(base, "/profile", null); fail("redirect must be blocked") }
        catch (e: JwProtocolException) { assertTrue(e.message.orEmpty().contains("其他站点")) }
    }
    // -------------------------------------- 会话过期 → 自动重登（协议链路，2026-10-16 补强）

    @Test fun refreshAfterExpiryAutoReloginsOnceAndRetries() = runBlocking {
        val store = TimetableStore(MemoryFile())
        val cache = JwCacheStore(MemoryFile())
        client.login(base, saved.username, saved.password)
        generation++ // 服务端把旧会话判过期
        val problems = JwDataSync(client, store, cache).refreshProfile(base, saved) { }
        assertTrue("重登后重试应成功：" + problems, problems.isEmpty())
        assertNotNull("重登后应重新读到个人信息", cache.current.profile)
        assertTrue("初始登录 1 次 + 自动重登 1 次", logins.get() == 2)
    }

    @Test fun loginPageRenderedAtRequestedUrlAlsoTriggersRecovery() = runBlocking {
        val store = TimetableStore(MemoryFile())
        val cache = JwCacheStore(MemoryFile())
        client.login(base, saved.username, saved.password)
        loginHtmlOnce = true // URL 没变、服务端把登录页渲染在请求路径上
        val problems = JwDataSync(client, store, cache).refreshProfile(base, saved) { }
        assertTrue("HTML 登录页也要能判定过期并重登：" + problems, problems.isEmpty())
        assertNotNull(cache.current.profile)
        assertTrue(logins.get() == 2)
    }

    @Test fun rejectedReloginIsNotRetried() = runBlocking {
        val store = TimetableStore(MemoryFile())
        val cache = JwCacheStore(MemoryFile())
        client.login(base, saved.username, saved.password)
        generation++
        reject = true // 保存的密码已失效
        try {
            JwDataSync(client, store, cache).refreshProfile(base, saved) { }
            fail("密码被拒时不应无限重试")
        } catch (e: JwLoginRequired) {
            assertTrue(e.message.orEmpty().contains("未自动重试"))
        }
        assertTrue("只允许重登一次，失败就放弃", logins.get() == 2)
    }

    @Test fun noCredentialsGivesUpWithoutSubmittingAnyPassword() = runBlocking {
        val store = TimetableStore(MemoryFile())
        val cache = JwCacheStore(MemoryFile())
        try {
            JwDataSync(client, store, cache).refreshProfile(base, null) { }
            fail("没有凭据时必须直接放弃")
        } catch (_: JwLoginRequired) {
        }
        assertTrue("没有凭据时一个密码都不许提交", logins.get() == 0)
    }

    @Test fun oneRefreshAutoReloginsAtMostOnceAcrossItsSteps() = runBlocking {
        val store = TimetableStore(MemoryFile())
        val cache = JwCacheStore(MemoryFile())
        client.login(base, saved.username, saved.password)
        generation++ // 会话过期
        timetablePageBounces = true // 这个页面反复弹登录页
        try {
            JwDataSync(client, store, cache).refreshProfile(base, saved) { }
            fail("页面一直弹登录页时必须放弃，而不是反复提交密码")
        } catch (_: JwLoginRequired) {
        }
        assertTrue("整次刷新最多自动重登一次", logins.get() == 2)
    }

    private fun html(body: String) = MockResponse().addHeader("Content-Type", "text/html; charset=utf-8").setBody(body)
    private fun json(body: String) = MockResponse().addHeader("Content-Type", "application/json; charset=utf-8").setBody(body)
    private fun form(request: RecordedRequest) = request.body.clone().readUtf8().split('&').associate { part ->
        val pair = part.split('=', limit = 2)
        URLDecoder.decode(pair[0], "UTF-8") to URLDecoder.decode(pair.getOrElse(1) { "" }, "UTF-8")
    }
    private val sampleTimetable = """{"kbList":[{"kcmc":"协议课程","xqj":"2","jcs":"3-4","zcd":"1-16周"}],"xsxx":{}}"""
    private class MemoryFile : TextFileStore {
        private var text = ""
        override val exists get() = text.isNotEmpty()
        override fun readText() = text
        override fun writeText(text: String) { this.text = text }
    }
}
