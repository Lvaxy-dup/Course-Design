package com.dshaness.coursetable.jw

import java.net.URLDecoder
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.*
import org.junit.Test
import org.junit.Assert.*

class JwClassProtocolTest {
    private val page = """<input name="csrftoken" value="class-token"><select id="xnm"><option value="2026" selected>2026-2027</option></select><select name="xqm"><option value="3">1</option></select><select id="jg_id"><option value="">全部</option><option value="D">示例院系</option></select><select id="njdm_id"><option value="2024">2024</option></select><select id="xqh_id"><option value="3">示例校区</option></select>"""
    private val query = JwClassQuery(2026, 1, "2024", "D", "M", "3")
    private val item = """{"bh_id":"C","bj":"示例班级","xnm":"2026","xqm":"3","xnmc":"2026-2027","xqmmc":"1","xqh_id":"3","njdm_id":"2024","zyh_id":"M","tjkbzdm":"1","tjkbzxsdm":"0"}"""
    private val schedule = """{"kbList":[{"kcmc":"后期课程","xqj":"1","jcs":"3-5","zcds":"10,11","zcd":"10-11周"}],"weekNum":[{"zs":"1","rq":"2026-09-07/2026-09-13"},{"zs":"19","rq":"2027-01-11/2027-01-17"}]}"""

    private fun form(req: RecordedRequest) = req.body.readUtf8().split('&').associate {
        val pair = it.split('=', limit = 2)
        URLDecoder.decode(pair[0], "UTF-8") to URLDecoder.decode(pair.getOrElse(1) { "" }, "UTF-8")
    }
    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    @Test fun `复用会话按GET联动和POST查询带真实班级ID令牌Referer且正确取第二页`() = runBlocking {
        val server = MockWebServer()
        var detailCount = 0
        server.dispatcher = object: Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl!!
                if (url.encodedPath.endsWith("bjkbdy_cxBjkbdyIndex.html")) return MockResponse().setHeader("Content-Type", "text/html").setHeader("Set-Cookie", "CLASS_SESSION=test; Path=/jwglxt").setBody(page)
                assertEquals("class-token", request.getHeader("X-CSRF-TOKEN"))
                assertTrue(request.getHeader("Referer")!!.contains("gnmkdm=N214505"))
                assertTrue(request.getHeader("Cookie")!!.contains("CLASS_SESSION=test"))
                assertEquals("XMLHttpRequest", request.getHeader("X-Requested-With"))
                if (url.encodedPath.contains("comm_")) {
                    assertEquals("GET", request.method)
                    assertEquals("D", url.queryParameter("jg_id")); assertEquals("2024", url.queryParameter("njdm_id"))
                    return if (url.encodedPath.contains("Zydm")) json("""[{"zyh_id":"M","zymc":"示例专业"}]""") else json("""[{"bh_id":"C","bj":"示例班级"}]""")
                }
                assertEquals("POST", request.method)
                val fields = form(request)
                assertEquals("C", fields["bh_id"])
                assertEquals("3", fields["xqm"])
                assertEquals("class-token", fields["csrftoken"])
                if (url.encodedPath.contains("TjkbList")) {
                    return if (fields["queryModel.currentPage"] == "1") json("""{"items":[{"bh_id":"OTHER"}],"totalPage":2}""")
                    else json("""{"items":[$item],"totalPage":2}""")
                }
                detailCount++
                assertEquals("1", fields["tjkbzdm"]); assertEquals("ck", fields["kzlx"])
                return json(schedule)
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val client = JwProtocolClient()
            assertEquals("D", client.classOptions(base, null).departments.single().id)
            assertEquals("M", client.classMajors(base, query, null).single().id)
            assertEquals("C", client.classNames(base, query, null).single().id)
            val result = client.classSchedule(base, query, "C", null)
            assertEquals("示例班级", result.className)
            assertFalse(result.courses.single().inWeek(2)); assertTrue(result.courses.single().inWeek(10))
            assertEquals(1, detailCount)
        } finally { server.shutdown() }
    }

    @Test fun `会话失效无凭据不会登录或调用详情接口`() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/jwglxt/xtgl/login_slogin.html"))
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<form action='login_slogin.html'><input id='yhm'><input id='mm'></form>"))
        server.start()
        try {
            try { JwProtocolClient().classOptions(server.url("/").toString(), null); fail("should require login") }
            catch (_: JwLoginRequired) { }
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    @Test fun `空列表和HTML错误不产生可导入课表`() = runBlocking {
        val server = MockWebServer(); server.start()
        try {
            val base = server.url("/").toString()
            val client = JwProtocolClient()
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody(page))
            server.enqueue(json("{\"items\":[],\"totalPage\":0}"))
            try { client.classSchedule(base, query, "C", null); fail("empty result") } catch (_: JwProtocolException) { }
            server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<html><h1>错误提示</h1></html>"))
            try { client.classNames(base, query, null); fail("HTML error") } catch (_: JwProtocolException) { }
        } finally { server.shutdown() }
    }
}
