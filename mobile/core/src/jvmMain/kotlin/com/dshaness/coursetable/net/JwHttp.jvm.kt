package com.dshaness.coursetable.net

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

actual fun createJwHttpTransport(): JwHttpTransport = UrlConnectionTransport()

/**
 * JVM / Android 的实现：HttpURLConnection，不跟重定向（由 common 层决定），
 * 超时与旧 JwProtocolClient 一致（连接 10s、读取 20s）。
 */
private class UrlConnectionTransport : JwHttpTransport {

    override suspend fun execute(
        method: String,
        url: String,
        headers: List<Pair<String, String>>,
        body: ByteArray?,
        maxBytes: Int,
    ): JwHttpResponse = withContext(Dispatchers.IO) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            connectTimeout = 10_000
            readTimeout = 20_000
            requestMethod = method
            headers.forEach { (name, value) -> setRequestProperty(name, value) }
        }
        try {
            if (body != null) {
                connection.doOutput = true
                if (headers.none { it.first.equals("Content-Type", ignoreCase = true) }) {
                    connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                }
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            coroutineContext.ensureActive()
            val responseHeaders = buildList {
                connection.headerFields.forEach { (name, values) ->
                    if (name != null) values.orEmpty().forEach { add(name to it) }
                }
            }
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val bytes = stream?.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (output.size() <= maxBytes) {
                    coroutineContext.ensureActive()
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            JwHttpResponse(
                url = connection.url?.toString() ?: url,
                status = status,
                headers = responseHeaders,
                body = bytes,
            )
        } catch (e: IOException) {
            throw JwHttpException("网络不可用：" + (e.message ?: e.javaClass.simpleName))
        } finally {
            connection.disconnect()
        }
    }
}
