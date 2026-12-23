package com.dshaness.coursetable.assistant

import com.dshaness.coursetable.data.TextFileStore
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

/** 真 HTTP 验证 Cookie/CSRF、跨客户端恢复与流式断线，不调用线上模型。 */
class HandbookClientTest {
    private val server = MockWebServer()
    private val sessionFile = MemoryFile()
    private val writes = AtomicInteger()
    private val cid = "11111111-1111-4111-8111-111111111111"
    private var truncate = false
    private var rateLimited = false
    private var saved = true
    private var rotateCookie = false
    private var waitForStop = false
    private val stopSignal = CountDownLatch(1)
    private var receivedQuestion = ""
    private val base get() = "http://127.0.0.1:${server.port}"

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val cookie = request.getHeader("Cookie").orEmpty()
                if (path == "/api/session") {
                    return reply(200, """{"csrf_token":"csrf-value"}""").apply {
                        if (!cookie.contains("test-session") || rotateCookie) {
                            val value = if (rotateCookie) "test-session-rotated" else "test-session"
                            addHeader("Set-Cookie", "xh_handbook_session=$value; Max-Age=2592000; HttpOnly; Path=/")
                        }
                    }
                } else if (!cookie.contains("test-session") || (request.method != "GET" && request.getHeader("X-CSRF-Token") != "csrf-value")) {
                    return reply(403, """{"detail":"missing session or csrf"}""")
                } else if (path.endsWith("/stream")) {
                    val payload = handbookJson.parseToJsonElement(request.body.readUtf8()).jsonObject
                    UUID.fromString(payload.getValue("request_id").jsonPrimitive.content)
                    receivedQuestion = payload.getValue("message").jsonPrimitive.content
                    writes.incrementAndGet()
                    if (rateLimited) return reply(429, """{"detail":"请稍后再试"}""")
                    if (waitForStop) check(stopSignal.await(5, TimeUnit.SECONDS))
                    val status = if (waitForStop) "cancelled" else "completed"
                    val frames = ": heartbeat\n\ndata: {\"type\":\"delta\",\"text\":\"你好\"}\n\n" +
                        if (truncate) "" else "data: {\"type\":\"done\",\"content\":\"你好\",\"status\":\"$status\",\"saved\":$saved}\n\n"
                    // 一字节一个 HTTP chunk，覆盖 UTF-8 汉字与 JSON 跨网络分块。
                    return MockResponse().addHeader("Content-Type", "text/event-stream; charset=utf-8").setChunkedBody(frames, 1)
                } else if (path.endsWith("/stop")) {
                    stopSignal.countDown()
                    return reply(200, """{"ok":true}""").apply {
                        if (waitForStop) setBodyDelay(600, TimeUnit.MILLISECONDS)
                    }
                } else if (request.method == "POST") {
                    return reply(201, """{"id":"$cid"}""")
                } else {
                    return reply(200, """{"id":"$cid","messages":[{"id":"m1","role":"assistant","content":"已保存的回答"}]}""")
                }
            }
        }
        server.start()
    }

    @After fun stop() { server.shutdown() }

    @Test fun cookieAndConversationSurviveClientRestart() = runBlocking {
        val first = HandbookClient(sessionFile, base)
        assertNull(first.restore())
        assertEquals(cid, first.createConversation().id)
        val restored = HandbookClient(sessionFile, base).restore()
        assertEquals(cid, restored?.id)
        assertEquals("已保存的回答", restored?.messages?.single()?.content)
    }

    @Test fun postStreamingPreservesUnicodeAndFinalEvent() = runBlocking {
        val client = ready()
        val events = client.stream("转专业条件？").toList()
        assertEquals("转专业条件？", receivedQuestion)
        assertEquals(listOf("delta", "done"), events.map { it.type })
        assertEquals("你好", events.first().text)
        assertEquals(true, events.last().saved)
        client.stop()
    }

    @Test fun renewedSessionDoesNotReuseOldConversation() = runBlocking {
        ready()
        rotateCookie = true
        val client = HandbookClient(sessionFile, base)
        assertNull(client.restore())
        assertEquals("", client.conversationId)
    }

    @Test fun truncatedStreamIsNotReportedAsComplete() = runBlocking {
        truncate = true
        val client = ready()
        try { client.stream("测试断线").toList(); fail("must reject missing done") }
        catch (e: java.io.IOException) { assertTrue(e.message.orEmpty().contains("连接中断")) }
        assertEquals(1, writes.get())
    }

    @Test fun rateLimitIsNotAutomaticallyResubmitted() = runBlocking {
        rateLimited = true
        val client = ready()
        try { client.stream("测试限流").toList(); fail("must reject 429") }
        catch (e: HandbookApiException) { assertEquals(429, e.code); assertEquals("请稍后再试", e.message) }
        assertEquals(1, writes.get())
    }

    @Test fun failedPersistenceRemainsVisibleAndAllowsRefresh() = runBlocking {
        saved = false
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val chat = HandbookChat(HandbookClient(sessionFile, base), scope)
            chat.load()
            withTimeout(5000) { chat.state.first { it.ready && !it.loading } }
            assertTrue(chat.send("保存失败测试"))
            val result = withTimeout(5000) { chat.state.first { !it.generating && it.messages.isNotEmpty() } }
            assertEquals("你好", result.messages.last().content)
            assertTrue(result.error.orEmpty().contains("未能确认保存"))
            chat.load(force = true)
            val restored = withTimeout(5000) { chat.state.first { !it.loading && it.messages.lastOrNull()?.content == "已保存的回答" } }
            assertNull(restored.error)
        } finally { scope.cancel() }
    }

    @Test fun disconnectedTurnKeepsPartialTextAndUnlocksComposer() = runBlocking {
        truncate = true
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val chat = HandbookChat(HandbookClient(sessionFile, base), scope)
            chat.load()
            withTimeout(5000) { chat.state.first { it.ready && !it.loading } }
            assertTrue(chat.send("断线测试"))
            val result = withTimeout(5000) { chat.state.first { !it.generating && it.messages.isNotEmpty() } }
            assertEquals("你好", result.messages.last().content)
            assertEquals("interrupted", result.messages.last().status)
            assertNotNull(result.error)
            assertTrue(result.ready)
            assertEquals(1, writes.get())
        } finally { scope.cancel() }
    }

    @Test fun stopResponseCannotCancelOrJoinTheNextTurn() = runBlocking {
        waitForStop = true
        val client = ready()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val chat = HandbookChat(client, scope)
            chat.load()
            withTimeout(5000) { chat.state.first { it.ready && !it.loading } }
            assertTrue(chat.send("正在生成的问题"))
            chat.stop()
            // SSE 已结束，但 stop 的 HTTP 回包还没到；不能在这个窗口开始下一轮。
            withTimeout(5000) { chat.state.first { !it.generating && it.stopping } }
            assertFalse(chat.send("下一轮问题"))
            val result = withTimeout(5000) { chat.state.first { !it.stopping } }
            assertEquals("cancelled", result.messages.last().status)
            assertEquals(1, writes.get())
        } finally { scope.cancel() }
    }

    private suspend fun ready(): HandbookClient = HandbookClient(sessionFile, base).also { it.restore(); it.createConversation() }
    private fun reply(status: Int, text: String) = MockResponse().setResponseCode(status).setBody(text)
    private class MemoryFile : TextFileStore {
        private var value: String? = null
        override val exists get() = value != null
        override fun readText() = value!!
        override fun writeText(text: String) { value = text }
    }
}
