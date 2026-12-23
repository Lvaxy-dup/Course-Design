package com.dshaness.coursetable.management

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Separate cookie-free HTTP client; build-time endpoint, HTTPS in normal builds. */
class ManagementClient(val origin: String, private val allowLocal: Boolean = false) {
    val configured get() = origin.isNotBlank()
    private val http = OkHttpClient.Builder().cookieJar(CookieJar.NO_COOKIES)
        // Checks are infrequent. Close idle sockets instead of reusing a stale ADB/proxy connection.
        .connectionPool(ConnectionPool(0, 1, TimeUnit.SECONDS))
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
    init { if (configured) require(validOrigin(origin, allowLocal)) { "管理服务地址必须是 HTTPS origin" } }

    /** [daily] = 今天第一次前台检查：后台只给当天这个版本的计数 +1，不带任何设备标识。 */
    suspend fun bootstrap(code: Int, daily: Boolean = false): AppBootstrap =
        ManagementProtocol.parseBootstrap(get("bootstrap", code, daily = daily))
    suspend fun announcements(code: Int, before: Int? = null): AnnouncementPage =
        ManagementProtocol.parseAnnouncements(get("announcements", code, before))

    suspend fun noticeImage(id: Int, cover: Boolean, code: Int): ByteArray = withContext(Dispatchers.IO) {
        check(configured && id > 0)
        val slot = if (cover) "cover" else "image"
        val url = "$origin/api/v1/announcements/$id/images/$slot?channel=stable&platform=android&version_code=$code"
        http.newCall(Request.Builder().url(url).build()).await().use { response ->
            check(response.isSuccessful && response.header("Content-Type")?.substringBefore(';') == "image/jpeg")
            val bytes = response.peekBody(262145L).bytes()
            check(bytes.size in 1..262144)
            bytes
        }
    }

    private suspend fun get(path: String, code: Int, before: Int? = null, daily: Boolean = false): String {
        check(configured)
        val url = "$origin/api/v1/$path".toHttpUrl().newBuilder()
            .addQueryParameter("channel", "stable").addQueryParameter("version_code", code.toString())
            .apply {
                addQueryParameter("platform", "android")
                if (daily) addQueryParameter("daily", "1")
                if (before != null) addQueryParameter("before_id", before.toString())
            }.build()
        return http.newCall(Request.Builder().url(url).get().build()).await().use { response ->
            check(response.isSuccessful) { "服务暂时不可用，请稍后重试" }
            withContext(Dispatchers.IO) {
                val source = response.body ?: error("服务返回为空")
                check(source.contentLength() <= 1024 * 1024) { "响应超过大小限制" }
                val output = ByteArrayOutputStream()
                source.byteStream().use { input ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        check(output.size() + n <= 1024 * 1024) { "响应超过大小限制" }
                        output.write(buffer, 0, n)
                    }
                }
                output.toString("UTF-8")
            }
        }
    }

    suspend fun download(release: AppRelease, directory: File, progress: (Long) -> Unit): File = withContext(Dispatchers.IO) {
        directory.mkdirs()
        val target = File(directory, release.sha256.lowercase() + ".apk")
        val partial = File(directory, "download.part")
        partial.delete()
        try {
            var url = release.downloadUrl.toHttpUrl()
            var response: Response? = null
            for (redirect in 0..5) {
                check(validDownload(url.toString(), allowLocal)) { "拒绝不安全的安装包地址" }
                val next = http.newCall(Request.Builder().url(url).get().build()).await()
                if (next.code in listOf(301, 302, 303, 307, 308)) {
                    val destination = next.header("Location")?.let { url.resolve(it) }
                    next.close()
                    check(destination != null && redirect < 5) { "下载地址重定向异常" }
                    url = destination
                } else { response = next; break }
            }
            (response ?: error("下载地址不可用")).use { result ->
                check(result.isSuccessful) { "安装包已暂停下载或暂时不可用" }
                val body = result.body ?: error("安装包为空")
                check(body.contentLength() == -1L || body.contentLength() == release.size) { "安装包大小不一致" }
                var count = 0L
                val hash = MessageDigest.getInstance("SHA-256")
                body.byteStream().use { input -> partial.outputStream().use { output ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        count += n
                        check(count <= release.size && count <= ManagementProtocol.MAX_APK_BYTES) { "安装包超过大小限制" }
                        hash.update(buffer, 0, n); output.write(buffer, 0, n); progress(count)
                    }
                } }
                check(count == release.size && hash.digest().hex().equals(release.sha256, true)) { "安装包校验失败，请重新下载" }
            }
            if (target.exists()) check(target.delete())
            check(partial.renameTo(target)) { "无法保存安装包" }
            target
        } catch (e: Throwable) { partial.delete(); throw e }
    }

    companion object {
        fun validOrigin(value: String, allowLocal: Boolean): Boolean = runCatching {
            val u = value.toHttpUrl()
            u.encodedUsername.isEmpty() && u.encodedPassword.isEmpty() && u.encodedPath == "/" &&
                u.query == null && u.fragment == null && validDownload(value, allowLocal)
        }.getOrDefault(false)
        fun validDownload(value: String, allowLocal: Boolean): Boolean = runCatching {
            val u = value.toHttpUrl()
            u.encodedUsername.isEmpty() && u.encodedPassword.isEmpty() && u.fragment == null &&
                (u.isHttps || (allowLocal && u.scheme == "http" && u.host == "127.0.0.1"))
        }.getOrDefault(false)
    }
}

internal suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (continuation.isActive) continuation.resumeWithException(e) }
        override fun onResponse(call: Call, response: Response) {
            continuation.resume(response) { _, value, _ -> value.close() }
        }
    })
}
internal fun ByteArray.hex(): String = joinToString("") { "%02x".format(it.toInt() and 255) }
