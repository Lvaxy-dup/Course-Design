package com.dshaness.coursetable.assistant

import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

private const val MaxToolRounds = 6
private const val ToolTimeoutMs = 20_000L
private const val ConfirmationTimeoutMs = 110_000L
private const val ToolBatchBudgetMs = 160_000L

data class HandbookChatState(
    val messages: List<ChatMessage> = emptyList(),
    val conversationId: String = "",
    val title: String = "新对话",
    val conversations: List<ChatConversationSummary> = emptyList(),
    val loading: Boolean = false,
    val loadingHistory: Boolean = false,
    val historyError: String? = null,
    val mutating: Boolean = false,
    val generating: Boolean = false,
    val remoteGenerating: Boolean = false,
    val stopping: Boolean = false,
    val progress: String = "",
    val error: String? = null,
    val ready: Boolean = false,
    val hasMore: Boolean = false,
    val loadingOlder: Boolean = false,
    val scrollEpoch: Int = 0,
    val feedbackPending: Set<String> = emptySet(),
    val pendingConfirmation: AssistantConfirmationUi? = null,
) {
    val busy: Boolean get() = loading || mutating || generating || remoteGenerating || stopping || loadingOlder
}

/** 会话列表与当前对话独立加载；切换标签保留状态，生成期间不切换或删除会话。 */
class HandbookChat(
    private val client: HandbookClient,
    private val scope: CoroutineScope,
    private val toolBridge: AssistantToolBridge? = null,
    private val permissions: AssistantPermissionStore? = null,
) {
    private val mutable = MutableStateFlow(HandbookChatState())
    val state = mutable.asStateFlow()
    private var sendJob: Job? = null
    private var historyJob: Job? = null
    private var historyVersion = 0
    private var executingTools = false
    private var decision: Pair<String, CompletableDeferred<Boolean>>? = null

    fun confirmPendingTool(callId: String) = resolvePendingTool(callId, true)
    fun declinePendingTool(callId: String) = resolvePendingTool(callId, false)

    private fun resolvePendingTool(callId: String, approved: Boolean) {
        if (!state.value.stopping) decision?.takeIf { it.first == callId }?.second?.complete(approved)
    }

    fun load(force: Boolean = false) {
        if (state.value.loading || state.value.generating || state.value.mutating || state.value.stopping || state.value.loadingOlder || (state.value.ready && !force)) return
        mutable.update { it.copy(loading = true, error = null) }
        scope.launch {
            try {
                val conversation = client.restore()
                mutable.update { current -> current.withConversation(conversation).copy(ready = true, scrollEpoch = current.scrollEpoch + 1) }
                refreshHistory()
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { mutable.update { it.copy(error = readableError(e), ready = false) }
            } finally { mutable.update { it.copy(loading = false) } }
        }
    }

    fun refreshHistory() {
        if (!state.value.ready) { if (!state.value.loading) load(force = true); return }
        historyJob?.cancel()
        val version = ++historyVersion
        mutable.update { it.copy(loadingHistory = true, historyError = null) }
        historyJob = scope.launch {
            try {
                val conversations = client.conversations()
                if (version == historyVersion) mutable.update { current ->
                    current.copy(conversations = conversations,
                        title = conversations.firstOrNull { it.id == current.conversationId }?.title ?: current.title)
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                if (version == historyVersion) mutable.update { it.copy(historyError = readableError(e)) }
            } finally { if (version == historyVersion) mutable.update { it.copy(loadingHistory = false) } }
        }
    }

    fun openConversation(id: String): Boolean = changeConversation {
        val conversation = client.openConversation(id)
        mutable.update { current -> current.withConversation(conversation).copy(scrollEpoch = current.scrollEpoch + 1) }
    }

    fun newConversation(): Boolean = changeConversation {
        client.newConversation()
        mutable.update { current -> current.withConversation(null).copy(scrollEpoch = current.scrollEpoch + 1) }
    }

    fun renameConversation(id: String, title: String): Boolean {
        if (title.trim().isEmpty() || title.trim().length > 80) return false
        return changeConversation {
            client.renameConversation(id, title)
            mutable.update { current -> current.copy(
                title = if (current.conversationId == id) title.trim() else current.title,
                conversations = current.conversations.map { if (it.id == id) it.copy(title = title.trim()) else it },
            ) }
        }
    }

    fun deleteConversation(id: String): Boolean = changeConversation {
        client.deleteConversation(id)
        mutable.update { current ->
            val next = if (current.conversationId == id) current.withConversation(null).copy(scrollEpoch = current.scrollEpoch + 1) else current
            next.copy(conversations = next.conversations.filterNot { it.id == id })
        }
    }

    private fun changeConversation(action: suspend () -> Unit): Boolean {
        if (!state.value.ready || state.value.busy || state.value.loadingOlder) return false
        mutable.update { it.copy(mutating = true, error = null) }
        scope.launch {
            try { action(); refreshHistory()
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                mutable.update { it.copy(error = readableError(e), ready = e !is HandbookApiException || e.code != 401) }
            } finally { mutable.update { it.copy(mutating = false) } }
        }
        return true
    }

    fun loadOlder() {
        val snapshot = state.value
        val before = snapshot.messages.firstOrNull()?.createdAt ?: return
        if (!snapshot.hasMore || snapshot.busy || snapshot.loadingOlder || before <= 0) return
        mutable.update { it.copy(loadingOlder = true, error = null) }
        scope.launch {
            try {
                val older = client.history(snapshot.conversationId, before)
                mutable.update { current ->
                    if (current.conversationId != snapshot.conversationId) current else current.copy(
                        messages = older.messages.filterNot { olderMessage -> current.messages.any { it.id == olderMessage.id } } + current.messages,
                        hasMore = older.hasMore,
                    )
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { mutable.update { it.copy(error = readableError(e)) }
            } finally { mutable.update { it.copy(loadingOlder = false) } }
        }
    }

    fun feedback(messageId: String, value: Int) {
        if (state.value.busy || messageId in state.value.feedbackPending || value !in -1..1) return
        val message = state.value.messages.firstOrNull { it.id == messageId && it.role == "assistant" } ?: return
        if (message.status != "completed") return
        mutable.update { it.copy(feedbackPending = it.feedbackPending + messageId) }
        scope.launch {
            try {
                client.feedback(messageId, value)
                mutable.update { current -> current.copy(messages = current.messages.map { if (it.id == messageId) it.copy(feedback = value) else it }) }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { mutable.update { it.copy(error = readableError(e)) }
            } finally { mutable.update { it.copy(feedbackPending = it.feedbackPending - messageId) } }
        }
    }

    fun send(raw: String): Boolean {
        val text = raw.trim()
        if (text.isEmpty() || text.length > 4000 || !state.value.ready || state.value.busy || state.value.loadingOlder) return false
        val user = ChatMessage(UUID.randomUUID().toString(), "user", text, createdAt = System.currentTimeMillis() / 1000.0)
        val bot = ChatMessage(UUID.randomUUID().toString(), "assistant", status = "generating")
        mutable.update { it.copy(messages = it.messages + user + bot, generating = true, progress = "正在连接…", error = null, scrollEpoch = it.scrollEpoch + 1) }
        sendJob = scope.launch {
            var completed = false
            var waitingForResults = false
            try {
                if (client.conversationId.isBlank()) client.createConversation()
                mutable.update { it.copy(conversationId = client.conversationId) }
                val allowed = if (toolBridge != null) permissions?.state?.value?.enabledToolNames().orEmpty() else emptyList()
                val context = if (allowed.isNotEmpty()) toolBridge?.clientContext() else null
                var stream = client.stream(text, allowed, context ?: JsonObject(emptyMap()))
                var rounds = 0
                while (true) {
                    val requests = mutableListOf<ChatEvent>()
                    var done: ChatEvent? = null
                    stream.collect { event ->
                        if (event.type == "meta") waitingForResults = false
                        if (event.type == "tool_request") requests += event
                        if (event.type == "done") done = event
                        applyEvent(event)
                    }
                    val end = done ?: throw IOException()
                    if (end.status != "waiting_tool") {
                        completed = true
                        break
                    }
                    waitingForResults = end.saved == true
                    if (state.value.stopping) break
                    if (!waitingForResults || requests.size !in 1..8 || requests.any { it.callId.isBlank() || it.callId.length > 120 } ||
                        requests.map { it.callId }.toSet().size != requests.size
                    ) throw HandbookApiException(0, "手机工具请求未能确认，请刷新对话后重试。")
                    if (++rounds > MaxToolRounds) throw HandbookApiException(0, "这次调用手机工具次数较多，请拆成几个问题再试。")

                    executingTools = true
                    val startedAt = System.nanoTime()
                    fun remainingMs(): Long = ToolBatchBudgetMs - (System.nanoTime() - startedAt) / 1_000_000
                    val results = try {
                        requests.map { request ->
                            mutable.update { it.copy(progress = "正在执行：${request.label.ifBlank { "手机工具" }}…") }
                            executeTool(request, allowed, ::remainingMs)
                        }
                    } finally {
                        executingTools = false
                    }
                    if (state.value.stopping) break
                    val authorizedResults = requests.zip(results).map { (request, result) ->
                        if (canUseTool(request.name, allowed)) result else authorizationRequired(request)
                    }
                    mutable.update { it.copy(progress = "正在提交查询结果…") }
                    stream = client.submitToolResults(authorizedResults)
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                if (waitingForResults && !state.value.stopping) {
                    try {
                        client.stop()
                        waitingForResults = false
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) { /* 刷新或停止时仍可处理后端挂起的对话。 */ }
                }
                mutable.update { it.copy(
                    error = readableError(e), ready = e !is HandbookApiException || e.code != 401,
                    remoteGenerating = waitingForResults && !it.stopping,
                ) }
            } finally {
                mutable.update { current -> current.copy(generating = false, progress = "", pendingConfirmation = null,
                    messages = if (completed) current.messages else current.messages.dropLast(1) + current.messages.last().copy(status = "interrupted")) }
                refreshHistory()
            }
        }
        return true
    }

    private fun applyEvent(event: ChatEvent) {
        mutable.update { current -> current.copy(
            messages = current.messages.dropLast(1) + current.messages.last().withEvent(event),
            progress = if (current.stopping) "正在停止…" else when (event.type) {
                "status" -> event.message
                "tool_start" -> event.label.ifBlank { "正在查阅资料" }
                "delta" -> "正在整理回答…"
                else -> current.progress
            },
            error = when {
                event.type == "error" -> event.message
                event.type == "done" && event.saved != true -> "回答未能确认保存，请刷新对话核实。"
                else -> current.error
            },
        ) }
    }

    private fun canUseTool(name: String, allowed: List<String>) =
        name in allowed && permissions?.state?.value?.enabledToolNames()?.contains(name) == true

    private fun authorizationRequired(request: ChatEvent) =
        ClientToolResultItem(request.callId, error = "tool_not_authorized", message = "本次对话未授权使用此手机工具。")

    private suspend fun executeTool(request: ChatEvent, allowed: List<String>, remainingMs: () -> Long): ClientToolResultItem {
        if (!canUseTool(request.name, allowed) || toolBridge == null) return authorizationRequired(request)
        return try {
            val result = if (request.requiresConfirmation || request.name in assistantWriteTools) {
                confirmedTool(request, allowed, toolBridge, remainingMs)
            } else withTimeoutOrNull(minOf(ToolTimeoutMs, remainingMs())) { toolBridge.execute(request) }
            when {
                result == null -> ClientToolResultItem(request.callId, error = "tool_timeout", message = "手机查询超时，请稍后重试。")
                result.result?.hasPrivateAssistantKey() == true -> ClientToolResultItem(request.callId,
                    error = "private_result", message = "手机查询结果含有无法分享的字段。")
                else -> result.copy(callId = request.callId)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ClientToolResultItem(request.callId, error = "tool_failed", message = "手机查询失败，请稍后再试。")
        }
    }

    private suspend fun confirmedTool(
        request: ChatEvent, allowed: List<String>, bridge: AssistantToolBridge, remainingMs: () -> Long,
    ): ClientToolResultItem? {
        val plan = withTimeoutOrNull(minOf(ToolTimeoutMs, remainingMs())) { bridge.prepareConfirmation(request) } ?: return null
        if (plan is AssistantConfirmationPlan.ImmediateResult) return plan.result
        plan as AssistantConfirmationPlan.NeedsUserApproval
        if (!canUseTool(request.name, allowed)) return authorizationRequired(request)
        val wait = CompletableDeferred<Boolean>()
        decision = request.callId to wait
        mutable.update { it.copy(pendingConfirmation = plan.ui.copy(callId = request.callId), progress = "等待你确认操作…") }
        val approved = try {
            withTimeoutOrNull(minOf(ConfirmationTimeoutMs, remainingMs())) { wait.await() }
        } finally {
            decision = null
            wait.cancel()
            mutable.update { it.copy(pendingConfirmation = null) }
        }
        if (approved != true) return request.toolError("user_declined",
            if (approved == false) "用户在确认卡片上选择了取消。" else "未在等待时间内确认，本次操作已取消。")
        if (!canUseTool(request.name, allowed)) return authorizationRequired(request)
        if (state.value.stopping) return request.toolError("user_declined", "用户停止了本次操作。")
        mutable.update { it.copy(progress = "正在保存本机修改…") }
        return plan.apply()
    }

    fun stop() {
        if ((!state.value.generating && !state.value.remoteGenerating) || state.value.stopping) return
        mutable.update { it.copy(stopping = true, progress = "正在停止…", pendingConfirmation = null) }
        val stoppingJob = sendJob
        val localGeneration = state.value.generating
        val localTool = executingTools
        if (localTool) stoppingJob?.cancel()
        scope.launch {
            try {
                if (client.conversationId.isNotBlank()) client.stop()
                if (localGeneration && !localTool) {
                    if (client.conversationId.isBlank() || withTimeoutOrNull(10_000) { stoppingJob?.join(); true } != true) stoppingJob?.cancelAndJoin()
                } else {
                    if (localTool) stoppingJob?.join()
                    var conversation = client.history()
                    repeat(12) { if (conversation.generating) { delay(250); conversation = client.history() } }
                    mutable.update { it.withConversation(conversation) }
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { mutable.update { it.copy(error = "停止失败，请重试。" + readableError(e),
                remoteGenerating = localTool || it.remoteGenerating) }
            } finally { mutable.update { it.copy(stopping = false) } }
        }
    }

    private fun HandbookChatState.withConversation(value: ChatConversation?) = copy(
        conversationId = value?.id.orEmpty(), title = value?.title ?: "新对话",
        messages = value?.messages.orEmpty(), hasMore = value?.hasMore == true,
        remoteGenerating = value?.generating == true, error = null, progress = "",
    )

    private fun readableError(e: Exception): String = when (e) {
        is HandbookApiException -> e.message.orEmpty()
        is IOException -> "暂时连接不上，请检查网络后重试。已有对话会保留。"
        else -> "暂时无法完成请求，请刷新后重试。"
    }
}
