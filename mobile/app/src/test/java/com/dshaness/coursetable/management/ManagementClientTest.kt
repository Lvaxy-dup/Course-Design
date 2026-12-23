package com.dshaness.coursetable.management

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files
import java.security.MessageDigest

class ManagementClientTest {
    private fun MockWebServer.localUrl(path: String): String = url(path).newBuilder().host("127.0.0.1").build().toString()
    @Test fun rejectsInsecureOrCredentialBearingEndpoints() {
        assertFalse(ManagementClient.validOrigin("http://example.org", false))
        assertFalse(ManagementClient.validOrigin("https://user:password@example.org", false))
        assertFalse(ManagementClient.validOrigin("https://example.org/api", false))
        assertFalse(ManagementClient.validOrigin("https://example.org?token=secret", false))
        assertFalse(ManagementClient.validDownload("file:///tmp/file.apk", true))
        assertFalse(ManagementClient.validDownload("http://192.168.1.1/file.apk", true))
        assertTrue(ManagementClient.validOrigin("https://example.org", false))
        assertTrue(ManagementClient.validOrigin("http://127.0.0.1:8788", true))
    }
    @Test fun publicRequestsHaveNoCredentialsAndDoNotFollowApiRedirects() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val client = ManagementClient(server.localUrl("/").trimEnd('/'), true)
            server.enqueue(MockResponse().setBody("""{"schema_version":1,"server_time":1000,"policy_revision":0,"policy_ttl_seconds":3600,"update_available":false,"force_update":false}""")
                .setHeader("Set-Cookie", "admin=unexpected"))
            assertFalse(client.bootstrap(42, daily = true).forceUpdate)
            val request = server.takeRequest()
            // 日活只是一个「今天第一次」标记：没有设备号、安装号或任何账号信息
            assertEquals("/api/v1/bootstrap?channel=stable&version_code=42&platform=android&daily=1", request.path)
            assertNull(request.getHeader("Authorization")); assertNull(request.getHeader("Cookie"))
            server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/api/admin/overview"))
            assertTrue(runCatching { client.bootstrap(42) }.isFailure)
            val second = server.takeRequest()
            assertEquals("/api/v1/bootstrap?channel=stable&version_code=42&platform=android", second.path)
            assertNull(second.getHeader("Cookie"))
            assertEquals("Infrequent checks must not reuse an idle proxy socket", 0, second.sequenceNumber)
            assertEquals(2, server.requestCount)
        }
    }
    @Test fun downloadsFollowStorageRedirectsButRejectChangedBytesAndRemovePartialFiles() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val directory = Files.createTempDirectory("management-download").toFile()
            try {
                val payload = "synthetic APK bytes"
                val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray()).hex()
                val release = AppRelease(43, "qa", "测试", "说明", server.localUrl("/download"), digest,
                    payload.length.toLong(), "com.example", "a".repeat(64))
                val client = ManagementClient(server.localUrl("/").trimEnd('/'), true)
                server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "/cos-file"))
                server.enqueue(MockResponse().setBody(payload))
                val file = client.download(release, directory) {}
                assertEquals(payload, file.readText())
                assertFalse(directory.resolve("download.part").exists())
                server.enqueue(MockResponse().setBody("x".repeat(payload.length)))
                assertTrue(runCatching { client.download(release, directory) {} }.isFailure)
                assertFalse(directory.resolve("download.part").exists())
            } finally { directory.deleteRecursively() }
        }
    }
}
