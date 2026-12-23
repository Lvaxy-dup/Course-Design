package com.dshaness.coursetable.assistant

import kotlinx.serialization.json.JsonObject

interface AssistantToolBridge {
    suspend fun clientContext(): JsonObject = JsonObject(emptyMap())
    suspend fun execute(request: ChatEvent): ClientToolResultItem
    suspend fun prepareConfirmation(request: ChatEvent): AssistantConfirmationPlan =
        AssistantConfirmationPlan.ImmediateResult(request.toolError("tool_not_supported", "这个操作目前无法在手机确认后执行。"))
}

sealed interface AssistantConfirmationPlan {
    data class ImmediateResult(val result: ClientToolResultItem) : AssistantConfirmationPlan
    data class NeedsUserApproval(
        val ui: AssistantConfirmationUi,
        val apply: suspend () -> ClientToolResultItem,
    ) : AssistantConfirmationPlan
}
