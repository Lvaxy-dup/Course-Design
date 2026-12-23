package com.dshaness.coursetable.assistant

import com.dshaness.coursetable.data.TextFileStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okhttp3.mockwebserver.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class ConversationHistoryTest {
    private val server = MockWebServer()
    private val file = MemoryFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val first = "11111111-1111-4111-8111-111111111111"
    private val second = "22222222-2222-4222-8222-222222222222"
    private val answer = "33333333-3333-4333-8333-333333333333"
    private var title = "转专业条件"
    private var removed = false
    private var failOpen = false
    private var failMutation = false
    private var failList = false
    private var remoteGenerating = false
    private var feedbackValue = 0
    private val posts = AtomicInteger()
    private val mutations = AtomicInteger()
    private lateinit var client: HandbookClient
    private lateinit var chat: HandbookChat

    @Before fun setup() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                val path = r.path.orEmpty()
                if (path == "/api/session") return json("""{"csrf_token":"csrf"}""").addHeader("Set-Cookie", "xh_handbook_session=history-test; Max-Age=2592000; Path=/")
                if (!r.getHeader("Cookie").orEmpty().contains("history-test")) return json("{}", 401)
                if (r.method != "GET") {
                    if (r.getHeader("X-CSRF-Token") != "csrf") return json("{}", 403)
                    mutations.incrementAndGet()
                    if (failMutation) return json("""{"detail":"暂时不能修改"}""", 500)
                }
                if (path == "/api/conversations" && r.method == "GET") return if (failList) json("{}", 503) else json(
                    """{"conversations":[{"id":"$first","title":"$title","updated_at":102.1234},{"id":"$second","title":"奖学金","updated_at":50.0}]}""")
                if (path == "/api/conversations" && r.method == "POST") { posts.incrementAndGet(); return json("""{"id":"$first"}""", 201) }
                if (path == "/api/conversations/$first" && r.method == "PATCH") {
                    title = handbookJson.parseToJsonElement(r.body.readUtf8()).let { it.toString().substringAfter(":\"").substringBeforeLast('"') }
                    return json("""{"ok":true}""")
                }
                if (path == "/api/conversations/$first" && r.method == "DELETE") { removed = true; return json("""{"ok":true}""") }
                if (path == "/api/messages/$answer/feedback") { feedbackValue = r.body.readUtf8().substringAfter(':').substringBefore('}').toInt(); return json("""{"ok":true}""") }
                if (path.startsWith("/api/conversations/$first?before=")) return json("""{"id":"$first","messages":[{"id":"old","role":"user","content":"更早的问题","created_at":1.25},{"id":"$answer","role":"assistant","content":"旧分页重叠","created_at":101.25}],"has_more":false}""")
                if (path == "/api/conversations/$second") return if (failOpen) json("{}", 500) else json("""{"id":"$second","title":"奖学金","messages":[]}""")
                if (path == "/api/conversations/$first") return if (removed) json("{}", 404) else json(
                    """{"id":"$first","title":"$title","generating":$remoteGenerating,"messages":[{"id":"$answer","role":"assistant","content":"当前已保存回答","created_at":101.25,"feedback":$feedbackValue}],"has_more":true}""")
                return json("{}", 404)
            }
        }
        server.start()
        client = HandbookClient(file, "http://127.0.0.1:${server.port}")
        chat = HandbookChat(client, scope)
    }
    @After fun teardown() { scope.cancel(); server.shutdown() }

    private suspend fun ready() { chat.load(); await { it.ready && !it.loading && !it.loadingHistory } }
    private suspend fun await(predicate: (HandbookChatState) -> Boolean): HandbookChatState = withTimeout(5000) { chat.state.first(predicate) }

    @Test fun historySwitchAndFreshChatPersistWithoutCreatingEmptyServerRows() = runBlocking {
        ready(); assertEquals(2, chat.state.value.conversations.size)
        assertTrue(chat.openConversation(first)); await { !it.mutating && it.conversationId == first }
        assertEquals("当前已保存回答", chat.state.value.messages.single().content)
        assertEquals(first, HandbookClient(file, "http://127.0.0.1:${server.port}").restore()?.id)
        assertTrue(chat.newConversation()); await { !it.mutating && it.conversationId.isBlank() }
        assertTrue(chat.state.value.messages.isEmpty())
        assertNull(HandbookClient(file, "http://127.0.0.1:${server.port}").restore())
        assertEquals(0, posts.get())
    }

    @Test fun failedSwitchRetainsBothVisibleTranscriptAndPersistedPointer() = runBlocking {
        ready(); chat.openConversation(first); await { !it.mutating && it.conversationId == first }
        failOpen = true; chat.openConversation(second)
        val result = await { !it.mutating && it.error != null }
        assertEquals(first, result.conversationId); assertEquals(first, client.conversationId)
        assertEquals("当前已保存回答", result.messages.single().content)
    }

    @Test fun renameAndDeleteUseCsrfAndClearOnlyTheDeletedActiveConversation() = runBlocking {
        ready(); chat.openConversation(first); await { !it.mutating && it.conversationId == first }
        assertTrue(chat.renameConversation(first, "新的标题")); await { !it.mutating && it.title == "新的标题" }
        assertTrue(chat.deleteConversation(first)); await { !it.mutating && it.conversationId.isBlank() }
        assertEquals("", client.conversationId); assertTrue(removed); assertEquals(2, mutations.get())
    }

    @Test fun rejectedDeleteDoesNotEraseTheTranscript() = runBlocking {
        ready(); chat.openConversation(first); await { !it.mutating && it.conversationId == first }
        failMutation = true; chat.deleteConversation(first)
        val result = await { !it.mutating && it.error != null }
        assertEquals(first, result.conversationId); assertEquals(1, result.messages.size); assertFalse(removed)
    }

    @Test fun olderMessagesUseTimestampCursorAndDoNotScrollOrDuplicate() = runBlocking {
        ready(); chat.openConversation(first); val opened = await { !it.mutating && it.conversationId == first }
        chat.loadOlder(); val result = await { !it.loadingOlder && !it.hasMore }
        assertEquals(listOf("old", answer), result.messages.map { it.id })
        assertEquals(opened.scrollEpoch, result.scrollEpoch)
        assertEquals("当前已保存回答", result.messages.last().content)
    }

    @Test fun listFailureDoesNotDiscardCurrentConversationOrMarkItUnusable() = runBlocking {
        ready(); chat.openConversation(first); await { !it.mutating && it.conversationId == first && !it.loadingHistory }
        failList = true; chat.refreshHistory()
        val result = await { !it.loadingHistory && it.historyError != null }
        assertTrue(result.ready); assertEquals(first, result.conversationId); assertEquals(1, result.messages.size)
    }

    @Test fun backgroundGenerationBlocksNewMessagesAndDestructiveActions() = runBlocking {
        ready(); remoteGenerating = true; chat.openConversation(first)
        await { !it.mutating && it.remoteGenerating }
        assertFalse(chat.send("新的问题")); assertFalse(chat.newConversation()); assertFalse(chat.deleteConversation(first))
        assertEquals(0, mutations.get())
    }

    @Test fun feedbackIsSavedAndRestoredFromTheSameConversation() = runBlocking {
        ready(); chat.openConversation(first); await { !it.mutating && it.conversationId == first }
        chat.feedback(answer, 1); await { it.feedbackPending.isEmpty() && it.messages.single().feedback == 1 }
        assertEquals(1, feedbackValue)
        assertEquals(1, client.history().messages.single().feedback)
    }

    private fun json(body: String, status: Int = 200) = MockResponse().setResponseCode(status).addHeader("Content-Type", "application/json").setBody(body)
    private class MemoryFile : TextFileStore {
        @Volatile private var text: String? = null
        override val exists get() = text != null
        override fun readText() = text!!
        override fun writeText(text: String) { this.text = text }
    }
}
