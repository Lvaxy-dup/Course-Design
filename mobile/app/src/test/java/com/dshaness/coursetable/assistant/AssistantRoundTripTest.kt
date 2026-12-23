package com.dshaness.coursetable.assistant

import com.dshaness.coursetable.data.Course
import com.dshaness.coursetable.data.JwCache
import com.dshaness.coursetable.data.TextFileStore
import com.dshaness.coursetable.data.TimetableStore
import com.dshaness.coursetable.ranking.RankingState
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class AssistantRoundTripTest {
    private val server = MockWebServer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val store = AssistantPermissionStore(File())
    private val requests = LinkedBlockingQueue<JsonObject>()
    private val posts = AtomicInteger()
    private val stops = AtomicInteger()
    private val stopped = AtomicBoolean()
    private val cid = "11111111-1111-4111-8111-111111111111"
    private val mid = "22222222-2222-4222-8222-222222222222"
    private val firstStart = ChatStep("tool_start", "step-1", "查询课表")
    private val firstEnd = ChatStep("tool_end", "step-1", "查询课表", "示例课表", true)
    private val secondStart = ChatStep("tool_start", "step-2", "查询下节课")
    private val secondEnd = ChatStep("tool_end", "step-2", "查询下节课", "下节课", true)
    private val citation = ChatCitation(id = "S1", title = "示例资料")
    private var resumptions = 2
    private var saved = true
    @Volatile private var writeRequest: ChatEvent? = null

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (path == "/api/session") return MockResponse().setBody("""{"csrf_token":"synthetic-csrf"}""")
                    .addHeader("Set-Cookie", "xh_handbook_session=synthetic-session; Max-Age=900; HttpOnly; Path=/")
                if (request.getHeader("Cookie") != "xh_handbook_session=synthetic-session" ||
                    (request.method != "GET" && request.getHeader("X-CSRF-Token") != "synthetic-csrf")) {
                    return MockResponse().setResponseCode(403)
                }
                return when (path) {
                    "/api/conversations" -> MockResponse().setBody(
                        if (request.method == "POST") """{"id":"$cid"}""" else """{"conversations":[]}"""
                    )
                    "/api/conversations/$cid/stream" -> {
                        requests += handbookJson.parseToJsonElement(request.body.readUtf8()).jsonObject
                        sse(ChatEvent("meta", messageId = mid), ChatEvent("citation", citation = citation),
                            ChatEvent("tool_start", id = firstStart.id, label = firstStart.label),
                            writeRequest ?: toolRequest(firstStart, "call-1", "get_my_courses"),
                            ChatEvent("done", status = "waiting_tool", messageId = mid, saved = saved))
                    }
                    "/api/conversations/$cid/tool_results" -> {
                        requests += handbookJson.parseToJsonElement(request.body.readUtf8()).jsonObject
                        if (posts.incrementAndGet() < resumptions) sse(
                            ChatEvent("meta", messageId = mid),
                            ChatEvent("tool_end", id = firstEnd.id, label = firstEnd.label, title = firstEnd.title, ok = true),
                            ChatEvent("tool_start", id = secondStart.id, label = secondStart.label),
                            toolRequest(secondStart, "call-2", "get_next_course"),
                            ChatEvent("done", status = "waiting_tool", saved = true, messageId = mid,
                                citations = listOf(citation), steps = listOf(firstStart, firstEnd, secondStart)),
                        ) else sse(
                            ChatEvent("meta", messageId = mid),
                            ChatEvent("tool_end", id = secondEnd.id, label = secondEnd.label, title = secondEnd.title, ok = true),
                            ChatEvent("delta", text = "示例数学在 A101。"),
                            ChatEvent("answer_final", content = "示例数学在 A101。", status = "completed"),
                            ChatEvent("done", saved = true, status = "completed", messageId = mid,
                                content = "示例数学在 A101。", citations = listOf(citation),
                                steps = listOf(firstStart, firstEnd, secondStart, secondEnd)),
                        )
                    }
                    "/api/conversations/$cid/stop" -> {
                        stopped.set(true)
                        stops.incrementAndGet()
                        MockResponse().setBody("""{"ok":true}""")
                    }
                    "/api/conversations/$cid" -> MockResponse().setBody(
                        if (stopped.get()) """{"id":"$cid","generating":false,"messages":[{"id":"$mid","role":"assistant","content":"生成已停止。","status":"cancelled"}]}"""
                        else """{"id":"$cid"}"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
    }

    @After fun close() {
        scope.cancel()
        server.shutdown()
    }

    @Test fun multipleHopsUseOneMessageAndSubmitThroughSameAuthenticatedSession() = runBlocking {
        val seen = mutableListOf<String>()
        val chat = ready(object : AssistantToolBridge {
            override suspend fun clientContext() = buildJsonObject {
                put("current_week", 14)
                put("jw_logged_in", false)
                put("Cookie", "synthetic-private")
            }
            override suspend fun execute(request: ChatEvent): ClientToolResultItem {
                seen += request.name
                return request.toolResult("示例课表", buildJsonObject { put("course_name", "示例数学") })
            }
        })
        assertTrue(chat.send("今天还有什么课？"))
        val final = withTimeout(6000) { chat.state.first { !it.generating && it.messages.size == 2 } }
        val question = requests.remove()
        // 新装默认四项能力全开，12 个手机工具都随问题声明给后端。
        assertEquals(AssistantPermissions().enabledToolNames(), question.getValue("client_tools").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(12, question.getValue("client_tools").jsonArray.size)
        assertEquals(14, question.getValue("client_context").jsonObject.getValue("current_week").jsonPrimitive.content.toInt())
        assertFalse(question.hasPrivateAssistantKey())
        for (call in listOf("call-1", "call-2")) {
            val item = requests.remove().getValue("results").jsonArray.single().jsonObject
            assertEquals(call, item.getValue("call_id").jsonPrimitive.content)
            assertEquals("示例数学", item.getValue("result").jsonObject.getValue("course_name").jsonPrimitive.content)
        }
        assertEquals(listOf("get_my_courses", "get_next_course"), seen)
        assertEquals(mid, final.messages.last().id)
        assertEquals("completed", final.messages.last().status)
        assertEquals("示例数学在 A101。", final.messages.last().content)
        assertEquals(listOf(citation), final.messages.last().citations)
        assertEquals(listOf(firstStart, firstEnd, secondStart, secondEnd), final.messages.last().steps)
    }

    @Test fun stopCancelsLocalToolBeforeSendingAnyResult() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val chat = ready(object : AssistantToolBridge {
            override suspend fun execute(request: ChatEvent): ClientToolResultItem {
                try {
                    started.complete(Unit)
                    awaitCancellation()
                } finally { cancelled.complete(Unit) }
            }
        })
        assertTrue(chat.send("课表查询测试"))
        withTimeout(5000) { started.await() }
        chat.stop()
        withTimeout(5000) { cancelled.await() }
        val final = withTimeout(5000) { chat.state.first { !it.stopping && !it.generating } }
        assertEquals(1, stops.get())
        assertEquals(0, posts.get())
        assertEquals("cancelled", final.messages.last().status)
    }

    @Test fun revokedPermissionDiscardsAnAlreadyReadResult() = runBlocking {
        resumptions = 1
        val chat = ready(object : AssistantToolBridge {
            override suspend fun execute(request: ChatEvent): ClientToolResultItem {
                store.update { it.copy(timetableEnabled = false) }
                return request.toolResult("示例课表", buildJsonObject { put("course_name", "不应上传的示例课") })
            }
        })
        assertTrue(chat.send("权限撤销测试"))
        withTimeout(5000) { chat.state.first { !it.generating && it.messages.isNotEmpty() } }
        requests.remove()
        val item = requests.remove().getValue("results").jsonArray.single().jsonObject
        assertEquals("tool_not_authorized", item.getValue("error").jsonPrimitive.content)
        assertFalse(item.containsKey("result"))
    }

    @Test fun unsavedWaitingFrameDoesNotExecuteTool() = runBlocking {
        saved = false
        val executed = AtomicInteger()
        val chat = ready(object : AssistantToolBridge {
            override suspend fun execute(request: ChatEvent): ClientToolResultItem {
                executed.incrementAndGet()
                return request.toolResult("示例课表", buildJsonObject {})
            }
        })
        assertTrue(chat.send("未保存测试"))
        val final = withTimeout(5000) { chat.state.first { !it.generating && it.messages.isNotEmpty() } }
        assertEquals(0, executed.get())
        assertEquals(0, posts.get())
        assertEquals("interrupted", final.messages.last().status)
    }

    @Test fun approvedMoveWritesAdjustmentsAndRefreshesBeforeSending() = runBlocking {
        val (chat, timetable, refreshed) = launchEdit("adjust_course_schedule",
            """{"course_name":"示例数学","action":"move","week":1,"to_weekday":3,"to_start_period":2}""",
            requiresConfirmation = false)
        val card = withTimeout(5000) { chat.state.first { it.pendingConfirmation != null }.pendingConfirmation!! }
        assertEquals("确认临时调课", card.title)
        assertTrue(timetable.current.adjustments.isEmpty())
        chat.confirmPendingTool("old-call")
        assertEquals(0, refreshed.get())
        chat.confirmPendingTool(card.callId)
        val result = awaitEditResult(chat).getValue("result").jsonObject
        assertEquals("true", result.getValue("changed").jsonPrimitive.content)
        assertEquals("true", result.getValue("outputs_refreshed").jsonPrimitive.content)
        assertEquals(3, timetable.current.adjustments.single().toWeekday)
        assertEquals(2, timetable.current.adjustments.single().toStartPeriod)
        assertEquals(1, refreshed.get())
    }

    @Test fun approvedReminderWritesMinutesAndNote() = runBlocking {
        val (chat, timetable, refreshed) = launchEdit("set_course_reminder",
            """{"course_name":"示例数学","minutes_before":12,"note":"带计算器"}""")
        val card = withTimeout(5000) { chat.state.first { it.pendingConfirmation != null }.pendingConfirmation!! }
        assertTrue(card.summary.contains("提前 12 分钟"))
        chat.confirmPendingTool(card.callId)
        assertTrue(awaitEditResult(chat).containsKey("result"))
        assertEquals(12, timetable.current.courses.single().reminderMinutes)
        assertEquals("带计算器", timetable.current.courses.single().reminderNote)
        assertEquals(1, refreshed.get())
    }

    @Test fun decliningReportsUserDeclinedAndLeavesTimetableUntouched() = runBlocking {
        val (chat, timetable, refreshed) = launchEdit("set_course_reminder",
            """{"course_name":"示例数学","minutes_before":12}""")
        val before = timetable.current
        val card = withTimeout(5000) { chat.state.first { it.pendingConfirmation != null }.pendingConfirmation!! }
        chat.declinePendingTool(card.callId)
        val result = awaitEditResult(chat)
        assertEquals("user_declined", result.getValue("error").jsonPrimitive.content)
        assertEquals("用户在确认卡片上选择了取消。", result.getValue("message").jsonPrimitive.content)
        assertEquals(before, timetable.current)
        assertEquals(0, refreshed.get())
    }

    @Test fun stoppingClosesTheCardAndDropsTheUnconfirmedRequest() = runBlocking {
        val (chat, timetable, refreshed) = launchEdit("set_course_reminder",
            """{"course_name":"示例数学","minutes_before":12}""")
        val before = timetable.current
        val card = withTimeout(5000) { chat.state.first { it.pendingConfirmation != null }.pendingConfirmation!! }
        chat.stop()
        chat.confirmPendingTool(card.callId)
        withTimeout(5000) { chat.state.first { !it.stopping && !it.generating } }
        assertNull(chat.state.value.pendingConfirmation)
        assertEquals(1, stops.get())
        assertEquals(0, posts.get())
        assertEquals(0, refreshed.get())
        assertEquals(before, timetable.current)
    }

    @Test fun conflictingMoveReturnsTheClashWithoutOpeningACard() = runBlocking {
        val blocker = Course(name = "示例实验", weekday = 3, startPeriod = 2, endPeriod = 2)
        val (chat, timetable, refreshed) = launchEdit("adjust_course_schedule",
            """{"course_name":"示例数学","action":"move","week":1,"to_weekday":3,"to_start_period":2}""", blocker)
        val result = awaitEditResult(chat)
        assertEquals("course_conflict", result.getValue("error").jsonPrimitive.content)
        assertTrue(result.getValue("message").jsonPrimitive.content.contains("示例实验"))
        assertTrue(timetable.current.adjustments.isEmpty())
        assertEquals(0, refreshed.get())
    }

    private suspend fun launchEdit(name: String, arguments: String, blocker: Course? = null, requiresConfirmation: Boolean = true):
        Triple<HandbookChat, TimetableStore, AtomicInteger> {
        resumptions = 1
        val timetable = TimetableStore(File()).apply {
            update { it.copy(courses = listOfNotNull(Course(name = "示例数学", weekday = 1), blocker)) }
        }
        val refreshed = AtomicInteger()
        val bridge = AndroidAssistantTools(AssistantToolSources(
            { timetable.current }, { JwCache() }, { false }, { _, _ -> error("Unexpected school query") },
            { RankingState() }, { error("Unexpected charging query") }, { null },
        ), edits = timetable, refreshAfterEdit = { refreshed.incrementAndGet(); true })
        writeRequest = ChatEvent("tool_request", callId = "call-1", stepId = firstStart.id, name = name,
            arguments = handbookJson.parseToJsonElement(arguments).jsonObject, requiresConfirmation = requiresConfirmation)
        return Triple(ready(bridge).also { assertTrue(it.send("课堂操作测试")) }, timetable, refreshed)
    }

    private suspend fun awaitEditResult(chat: HandbookChat): JsonObject {
        withTimeout(5000) { chat.state.first { !it.generating && it.messages.size == 2 } }
        assertNull(chat.state.value.pendingConfirmation)
        requests.remove()
        return requests.remove().getValue("results").jsonArray.single().jsonObject.also {
            assertFalse(it.hasPrivateAssistantKey())
        }
    }

    private suspend fun ready(bridge: AssistantToolBridge): HandbookChat {
        val chat = HandbookChat(HandbookClient(File(), "http://127.0.0.1:${server.port}"), scope, bridge, store)
        chat.load()
        withTimeout(5000) { chat.state.first { it.ready && !it.loading } }
        return chat
    }

    private fun toolRequest(step: ChatStep, call: String, name: String) = ChatEvent("tool_request",
        callId = call, stepId = step.id, name = name, label = step.label, arguments = buildJsonObject { put("week", 14) })
    private fun sse(vararg events: ChatEvent) = MockResponse().addHeader("Content-Type", "text/event-stream")
        .setBody(events.joinToString("") { "data: ${handbookJson.encodeToString(ChatEvent.serializer(), it)}\n\n" })

    private class File : TextFileStore {
        private var text: String? = null
        override val exists get() = text != null
        override fun readText() = checkNotNull(text)
        override fun writeText(text: String) { this.text = text }
    }
}
