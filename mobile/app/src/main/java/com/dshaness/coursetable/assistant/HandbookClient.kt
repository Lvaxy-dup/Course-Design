package com.dshaness.coursetable.assistant

import com.dshaness.coursetable.data.TextFileStore
import java.net.HttpCookie
import java.net.URL
import java.util.UUID
import java.util.concurrent.TimeUnit
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class HandbookApiException(val code: Int, message: String) : Exception(message)

@Serializable
private data class HandbookSession(
    val cookie: String = "",
    val expiresAt: Long = 0,
    val conversationId: String = "",
)

@Serializable
private data class ConversationList(val conversations: List<ChatConversationSummary> = emptyList())

/** 独立 Cookie，不与教务会话混用，也不把用户会话设置成全局 CookieHandler。 */
class HandbookClient(
    private val file: TextFileStore,
    private val baseUrl: String = "https://assistant.example.invalid",
) {
    private var session = runCatching {
        if (file.exists) handbookJson.decodeFromString<HandbookSession>(file.readText()) else HandbookSession()
    }.getOrDefault(HandbookSession())
    @Volatile private var csrf = ""
    // 不自动重发（免得重复提问），所以空闲连接只留 10 秒：低于服务器（uvicorn 15 秒）和代理关闭空闲连接的时间，
    // 不会拿一条对方刚好在关的旧连接去发问题或回传工具结果，导致「暂时连接不上」。
    private val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectionPool(ConnectionPool(5, 10, TimeUnit.SECONDS))
        .retryOnConnectionFailure(false).connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS).writeTimeout(15, TimeUnit.SECONDS).build()
    val conversationId: String get() = session.conversationId

    init {
        val url = URL(baseUrl)
        require(url.protocol == "https" || url.host in setOf("127.0.0.1", "localhost"))
    }

    private fun save(next: HandbookSession) {
        // 会话持久化失败时停止本次请求，避免产生用户重启后找不到的对话。
        file.writeText(handbookJson.encodeToString(HandbookSession.serializer(), next))
        session = next
    }

    suspend fun restore(): ChatConversation? = withContext(Dispatchers.IO) {
        val result = handbookJson.parseToJsonElement(request("/session")).jsonObject
        csrf = result.getValue("csrf_token").jsonPrimitive.content
        if (conversationId.isBlank()) return@withContext null
        try {
            history()
        } catch (e: HandbookApiException) {
            if (e.code != 404) throw e
            save(session.copy(conversationId = ""))
            null
        }
    }

    suspend fun createConversation(): ChatConversation = withContext(Dispatchers.IO) {
        val conversation = handbookJson.decodeFromString<ChatConversation>(request("/conversations", "POST", "{}"))
        save(session.copy(conversationId = conversation.id))
        conversation
    }

    suspend fun conversations(): List<ChatConversationSummary> = withContext(Dispatchers.IO) {
        handbookJson.decodeFromString<ConversationList>(request("/conversations")).conversations
    }

    suspend fun history(id: String = conversationId, before: Double? = null): ChatConversation = withContext(Dispatchers.IO) {
        val cursor = if (before != null) "?before=$before" else ""
        handbookJson.decodeFromString(request("/conversations/${checkedId(id)}$cursor"))
    }

    suspend fun openConversation(id: String): ChatConversation = withContext(Dispatchers.IO) {
        val conversation = history(id)
        save(session.copy(conversationId = conversation.id))
        conversation
    }

    suspend fun newConversation() = withContext(Dispatchers.IO) {
        // 真正发送第一条问题时再创建服务端会话，避免产生空白历史。
        save(session.copy(conversationId = ""))
    }

    suspend fun renameConversation(id: String, title: String) = withContext(Dispatchers.IO) {
        val clean = title.trim()
        require(clean.isNotEmpty() && clean.length <= 80)
        request("/conversations/${checkedId(id)}", "PATCH", buildJsonObject { put("title", clean) }.toString())
        Unit
    }

    suspend fun deleteConversation(id: String) = withContext(Dispatchers.IO) {
        request("/conversations/${checkedId(id)}", "DELETE", "{}")
        if (id == conversationId) save(session.copy(conversationId = ""))
    }

    suspend fun feedback(messageId: String, value: Int) = withContext(Dispatchers.IO) {
        require(value in -1..1)
        request("/messages/${checkedId(messageId)}/feedback", "POST", buildJsonObject { put("value", value) }.toString())
        Unit
    }

    private fun checkedId(id: String): String = UUID.fromString(id).toString()

    suspend fun stop() = withContext(Dispatchers.IO) {
        request("/conversations/$conversationId/stop", "POST", "{}")
        Unit
    }

    fun stream(
        message: String,
        clientTools: List<String> = emptyList(),
        clientContext: JsonObject = JsonObject(emptyMap()),
    ): Flow<ChatEvent> {
        val payload = buildJsonObject {
            put("request_id", UUID.randomUUID().toString())
            put("message", message)
            if (clientTools.isNotEmpty()) {
                put("client_tools", JsonArray(clientTools.map(::JsonPrimitive)))
                put("client_context", clientContext.safeAssistantContext())
            }
        }.toString()
        return eventStream("stream", payload)
    }

    fun submitToolResults(results: List<ClientToolResultItem>): Flow<ChatEvent> {
        require(results.size in 1..8 && results.map { it.callId }.toSet().size == results.size)
        val payload = ToolResultsPayload(results)
        val json = handbookJson.encodeToJsonElement(ToolResultsPayload.serializer(), payload)
        require(!json.hasPrivateAssistantKey())
        return eventStream("tool_results", json.toString())
    }

    private fun eventStream(endpoint: String, payload: String): Flow<ChatEvent> = callbackFlow {
        val call = open("/conversations/${checkedId(conversationId)}/$endpoint", "POST", payload)
        val worker = launch(Dispatchers.IO) {
            try {
                call.execute().use { response ->
                    checkResponse(response)
                    check(response.header("Content-Type").orEmpty().startsWith("text/event-stream")) { "问答服务返回了无法识别的响应" }
                    val decoder = ChatEventDecoder()
                    var done = false
                    checkNotNull(response.body).byteStream().bufferedReader(Charsets.UTF_8).use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            val event = decoder.line(line) ?: continue
                            if (trySendBlocking(event).isFailure) break
                            if (event.type == "done") { done = true; break }
                        }
                    }
                    if (!done) throw java.io.IOException("连接中断，回答可能尚未完成。请刷新对话后查看。")
                }
                close()
            } catch (e: Exception) {
                close(e)
            } finally {
                call.cancel()
            }
        }
        // ViewModel 销毁或用户取消时，关闭阻塞读，让服务器也能结束生成。
        awaitClose { call.cancel(); worker.cancel() }
    }.flowOn(Dispatchers.IO)

    private fun open(path: String, method: String, body: String? = null): Call {
        val request = Request.Builder().url(baseUrl.trimEnd('/') + "/api" + path).apply {
            method(method, body?.toRequestBody("application/json; charset=utf-8".toMediaType()))
            header("Accept", "application/json, text/event-stream")
            if (session.cookie.isNotBlank() && session.expiresAt > System.currentTimeMillis()) {
                header("Cookie", "xh_handbook_session=" + session.cookie)
            }
            if (method != "GET") header("X-CSRF-Token", csrf)
        }
        return http.newCall(request.build())
    }

    private fun request(path: String, method: String = "GET", body: String? = null): String {
        open(path, method, body).execute().use { response ->
            checkResponse(response)
            if (path == "/session") {
                response.headers.values("Set-Cookie").flatMap { HttpCookie.parse(it) }
                    .firstOrNull { it.name == "xh_handbook_session" }?.let { cookie ->
                        val changed = cookie.value != session.cookie
                        save(HandbookSession(
                            cookie = cookie.value,
                            expiresAt = System.currentTimeMillis() + cookie.maxAge.coerceAtLeast(0) * 1000,
                            conversationId = if (changed) "" else session.conversationId,
                        ))
                    }
            }
            return response.body?.string().orEmpty()
        }
    }

    private fun checkResponse(response: Response) {
        val code = response.code
        if (code in 200..299) return
        val detail = runCatching {
            val body = response.body?.string().orEmpty()
            handbookJson.parseToJsonElement(body).jsonObject["detail"]?.jsonPrimitive?.content
        }.getOrNull()
        throw HandbookApiException(code, detail ?: when (code) {
            401 -> "会话已过期，请刷新后重试"
            429 -> "提问较频繁，请稍后再试"
            else -> "问答服务暂时不可用（$code）"
        })
    }
}
