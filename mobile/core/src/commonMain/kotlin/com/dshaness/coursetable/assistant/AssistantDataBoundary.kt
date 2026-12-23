package com.dshaness.coursetable.assistant

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

private val forbiddenKeys = setOf("account", "username", "authorization", "api_key", "session_key")
private val forbiddenParts = listOf("password", "secret", "cookie", "token", "credential")
private val contextKey = Regex("[a-z][a-z0-9_]{0,31}")

fun isPrivateAssistantKey(key: String): Boolean {
    val lower = key.lowercase()
    return lower in forbiddenKeys || forbiddenParts.any { it in lower }
}

fun JsonElement.hasPrivateAssistantKey(): Boolean = when (this) {
    is JsonObject -> any { (key, value) -> isPrivateAssistantKey(key) || value.hasPrivateAssistantKey() }
    is JsonArray -> any { it.hasPrivateAssistantKey() }
    else -> false
}

fun JsonObject.safeAssistantContext(): JsonObject = JsonObject(entries.asSequence().filter { (key, value) ->
    contextKey.matches(key) && !isPrivateAssistantKey(key) && value is JsonPrimitive &&
        if (value.isString) value.content.length <= 120 else value.intOrNull != null || value.booleanOrNull != null
}.take(12).associate { it.key to it.value })
