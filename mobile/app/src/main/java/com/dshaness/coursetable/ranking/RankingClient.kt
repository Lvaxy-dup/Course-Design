package com.dshaness.coursetable.ranking

import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class RankingException(val status: Int, message: String) : Exception(message)

/** 独立 Bearer 会话；不使用全局 Cookie，不跟随携带密码/Token 的重定向。 */
class RankingClient internal constructor(private val base: String, allowLocalTest: Boolean) {
    constructor() : this("https://ranking.example.invalid", false)
    private val json = Json { ignoreUnknownKeys = true }
    init {
        val uri = URI(base)
        require(uri.userInfo == null && uri.query == null && uri.fragment == null)
        require(base == "https://ranking.example.invalid" || (allowLocalTest && uri.scheme == "http" && uri.host in listOf("localhost", "127.0.0.1")))
    }
    @Serializable private data class Login(val token: String, val student_id: String)

    suspend fun login(username: String, password: String): String {
        val raw = request("/api/student/login", body = buildJsonObject { put("username", username); put("password", password) }.toString())
        val result = json.decodeFromString<Login>(raw)
        if (result.student_id != username || result.token.isBlank()) throw RankingException(502, "排名服务返回的登录身份不一致")
        return result.token
    }

    suspend fun report(token: String, username: String): RankingReport {
        val result = json.decodeFromString<RankingReport>(request("/api/student/ranks", token = token))
        if (result.studentId != username) throw RankingException(502, "排名数据的身份不一致，未展示")
        return result
    }

    private suspend fun request(path: String, token: String? = null, body: String? = null): String = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        val connection = URL(base + path).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 25_000
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Cache-Control", "no-store")
            token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (output.size() <= 2_000_000) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: byteArrayOf()
            currentCoroutineContext().ensureActive()
            if (bytes.size > 2_000_000) throw RankingException(502, "排名服务响应过大")
            val text = bytes.toString(Charsets.UTF_8)
            if (status !in 200..299) {
                val detail = runCatching { json.parseToJsonElement(text).jsonObject["detail"]?.jsonPrimitive?.contentOrNull }.getOrNull()
                throw RankingException(status, detail?.take(300) ?: "排名服务暂不可用（$status）")
            }
            text
        } finally { connection.disconnect() }
    }
}
