package com.dshaness.coursetable.assistant

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** 网页与原生端共用后端协议；模型和手册读取仍由服务器负责。 */
val handbookJson = Json { ignoreUnknownKeys = true }

@Serializable
data class ChatCitation(
    val id: String = "",
    val title: String = "",
    val excerpt: String = "",
    @SerialName("section_id") val sectionId: String = "",
    val edition: String = "",
)

@Serializable
data class ChatStep(
    val type: String = "",
    val id: String = "",
    val label: String = "",
    val title: String = "",
    val ok: Boolean? = null,
    val name: String = "",
)

@Serializable
data class ChatMessage(
    val id: String,
    val role: String,
    val content: String = "",
    val status: String = "completed",
    val citations: List<ChatCitation> = emptyList(),
    @SerialName("created_at") val createdAt: Double = 0.0,
    val steps: List<ChatStep> = emptyList(),
    val feedback: Int = 0,
)

@Serializable
data class ChatConversationSummary(
    val id: String,
    val title: String = "新对话",
    @SerialName("created_at") val createdAt: Double = 0.0,
    @SerialName("updated_at") val updatedAt: Double = 0.0,
    val generating: Boolean = false,
)

@Serializable
data class ChatConversation(
    val id: String,
    val messages: List<ChatMessage> = emptyList(),
    val generating: Boolean = false,
    val title: String = "新对话",
    @SerialName("has_more") val hasMore: Boolean = false,
)

@Serializable
data class ChatEvent(
    val type: String,
    val text: String = "",
    val content: String = "",
    val message: String = "",
    val label: String = "",
    val status: String = "",
    @SerialName("message_id") val messageId: String = "",
    val citation: ChatCitation? = null,
    val citations: List<ChatCitation> = emptyList(),
    val saved: Boolean? = null,
    val id: String = "",
    val title: String = "",
    val ok: Boolean? = null,
    val steps: List<ChatStep> = emptyList(),
    @SerialName("call_id") val callId: String = "",
    @SerialName("step_id") val stepId: String = "",
    val name: String = "",
    val arguments: JsonObject = JsonObject(emptyMap()),
    @SerialName("requires_confirmation") val requiresConfirmation: Boolean = false,
)

@Serializable
data class ClientToolResultItem(
    @SerialName("call_id") val callId: String,
    val result: JsonElement? = null,
    val error: String? = null,
    val message: String? = null,
    val title: String? = null,
)

@Serializable
data class ToolResultsPayload(val results: List<ClientToolResultItem>)

/** 按 SSE 帧解析，不能把 TCP 分块或一行 data 当成完整 JSON；忽略心跳与未知字段。 */
class ChatEventDecoder {
    private val data = mutableListOf<String>()

    fun line(line: String): ChatEvent? {
        if (line.isEmpty()) {
            if (data.isEmpty()) return null
            val frame = data.joinToString("\n")
            data.clear()
            return handbookJson.decodeFromString<ChatEvent>(frame)
        }
        if (line.startsWith("data:")) data += line.removePrefix("data:").removePrefix(" ")
        return null
    }
}

/** 工具调用前的文字是进度；最终消息是权威快照，必须替换而非再追加一遍。 */
fun ChatMessage.withEvent(event: ChatEvent): ChatMessage = when (event.type) {
    "meta" -> copy(id = event.messageId.ifBlank { id })
    "delta" -> copy(content = content + event.text)
    "tool_start", "tool_end" -> copy(
        content = if (event.type == "tool_start") "" else content,
        steps = steps.filterNot { it.id == event.id && it.type == event.type } +
            ChatStep(event.type, event.id, event.label, event.title, event.ok, event.name),
    )
    "citation" -> event.citation?.let { cite ->
        copy(citations = citations.filterNot { it.id == cite.id } + cite)
    } ?: this
    "done" -> if (event.status == "waiting_tool") copy(
        content = event.content,
        status = event.status,
        citations = (citations + event.citations).associateBy { it.id }.values.toList(),
        steps = (steps + event.steps).associateBy { it.id to it.type }.values.toList(),
    ) else withEvent(event.copy(type = "answer_final"))
    "answer_final" -> copy(
        content = event.content,
        citations = event.citations,
        status = event.status.ifBlank { status },
        steps = event.steps,
    )
    else -> this
}
