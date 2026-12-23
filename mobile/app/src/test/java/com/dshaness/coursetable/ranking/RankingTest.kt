package com.dshaness.coursetable.ranking

import com.dshaness.coursetable.data.JwCredentials
import com.dshaness.coursetable.data.JwUrl
import com.dshaness.coursetable.data.TextFileStore
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/** 全部使用本机假服务、合成身份；不触碰真实学校和排名登录。 */
class RankingTest {
    private val server = MockWebServer()
    private lateinit var client: RankingClient
    private val file = MemoryFile()
    private lateinit var repository: RankingRepository
    private val saved = JwCredentials("testuser", "fakepass123", JwUrl.DEFAULT_BASE_URL)
    private val login = """{"token":"test-token","student_id":"testuser"}"""
    private val report = """{"student_id":"testuser","batches":[{"batch_id":1,"batch_name":"2025-2026 第二学期","weighted_rank":2,"gpa_rank":3,"weighted_score":88.2,"gpa":3.7,"major_total":100,"class_info":{"enabled":false,"status":"partial"},"class_total":null,"stats":{"major_avg":80.2}},{"batch_id":2,"batch_name":"2025-2026 学年总成绩","weighted_rank":4,"gpa_rank":5,"weighted_score":85.1,"gpa":3.5,"major_total":100}],"warning":{"status":"clear","publication":{"name":"2026 秋","published_at":"2026-10-01"},"record":null}}"""
    @Before fun setup() {
        server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
        client = RankingClient("http://127.0.0.1:${server.port}", true)
        repository = RankingRepository(file, client)
    }
    @After fun close() { server.shutdown() }
    private fun response(text: String, status: Int = 200) = MockResponse().setResponseCode(status).setBody(text).addHeader("Content-Type", "application/json")
    private fun enqueueSuccess(data: String = report) { server.enqueue(response(login)); server.enqueue(response(data)) }

    @Test fun loginReadsOnlyOwnDataAndCachesNoSecrets() = runBlocking {
        enqueueSuccess()
        assertNull(repository.refresh(saved))
        val signIn = server.takeRequest()
        assertEquals("/api/student/login", signIn.path)
        assertTrue(signIn.body.readUtf8().contains("fakepass123"))
        assertNull(signIn.getHeader("Cookie"))
        val request = server.takeRequest()
        assertEquals("/api/student/ranks", request.path)
        assertEquals("Bearer test-token", request.getHeader("Authorization"))
        assertEquals(2, repository.state.value.report!!.batches.size)
        assertNull(repository.state.value.report!!.warning!!.record) // 未列入不等于挂科学分为零。
        assertFalse(file.text.contains("test-token")); assertFalse(file.text.contains("fakepass123"))
        val restarted = RankingRepository(file, client)
        assertNotNull(restarted.state.value.report)
        restarted.refresh(null)
        assertTrue(restarted.state.value.needsLogin)
        assertEquals(2, server.requestCount)
    }
    @Test fun supportsListedAndUnpublishedWarningsWithoutRankings() = runBlocking {
        for (warning in listOf("""{"status":"unpublished","publication":null,"record":null}""", """{"status":"listed","publication":{"name":"2026 秋"},"record":{"failed_credits":12.5,"warning_level":"黄色预警"}}""")) {
            repository.clear()
            enqueueSuccess("""{"student_id":"testuser","batches":[],"warning":$warning}""")
            repository.refresh(saved)
            val data = repository.state.value.report!!
            assertTrue(data.batches.isEmpty())
            if (data.warning!!.status == "listed") assertEquals(12.5, data.warning.record!!.failedCredits, 0.01)
            else assertNull(data.warning.record)
        }
    }
    @Test fun mismatchedIdentityIsNeverShown() = runBlocking {
        enqueueSuccess(report.replace("testuser", "someone-else"))
        repository.refresh(saved)
        assertNull(repository.state.value.report)
        assertTrue(repository.state.value.error.contains("身份不一致"))
    }
    @Test fun errorsRetainOnlySameIdentityOfflineData() = runBlocking {
        enqueueSuccess(); repository.refresh(saved)
        server.enqueue(response("""{"detail":"服务暂不可用"}""", 503))
        repository.refresh(null)
        assertNotNull(repository.state.value.report)
        assertEquals("服务暂不可用", repository.state.value.error)
        server.enqueue(response("""{"detail":"密码错误"}""", 401))
        repository.refresh(saved.copy(username = "new-user"))
        assertNull(repository.state.value.report)
        assertFalse(file.text.contains("testuser"))
        assertTrue(repository.state.value.needsLogin)
    }
    @Test fun expiredTokenReauthenticatesOnce() = runBlocking {
        enqueueSuccess(); repository.refresh(saved)
        server.enqueue(response("{}", 401)); enqueueSuccess()
        assertNull(repository.refresh(saved))
        assertEquals(5, server.requestCount)
    }
    @Test fun failedNewTokenDoesNotLoopLogin() = runBlocking {
        server.enqueue(response(login)); server.enqueue(response("{}", 401))
        repository.refresh(saved)
        assertEquals(2, server.requestCount)
        assertTrue(repository.state.value.needsLogin)
    }
    @Test fun logoutDuringRequestCannotRestorePrivateCache() = runBlocking {
        val entered = CountDownLatch(1); val release = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/api/student/login") return response(login)
                entered.countDown(); release.await(5, TimeUnit.SECONDS)
                return response(report)
            }
        }
        val pending = async(kotlinx.coroutines.Dispatchers.Default) { repository.refresh(saved) }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        repository.clear(); release.countDown(); pending.await()
        assertNull(repository.state.value.report); assertEquals("", file.text)
    }
    @Test fun customSchoolNeverSendsPasswordToRanking() = runBlocking {
        repository.afterSchoolLogin("http://localhost:8767", "testuser", "fakepass123")
        repository.refresh(saved.copy(baseUrl = "http://localhost:8767"))
        assertEquals(0, server.requestCount)
    }
    @Test fun redirectsAreNotFollowed() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(307).addHeader("Location", server.url("/steal")))
        try { client.login("testuser", "fakepass123"); fail("must reject redirect") } catch (e: RankingException) { assertEquals(307, e.status) }
        assertEquals(1, server.requestCount)
    }
    private class MemoryFile : TextFileStore {
        var text = ""
        override val exists get() = text.isNotBlank()
        override fun readText() = text
        override fun writeText(text: String) { this.text = text }
    }
}
