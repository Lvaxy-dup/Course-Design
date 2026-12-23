package com.dshaness.coursetable.jw

import com.dshaness.coursetable.data.JwUrl
import com.dshaness.coursetable.net.JwHttp
import com.dshaness.coursetable.parse.JwTimetableParser
import java.io.File
import java.math.BigInteger
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import kotlinx.coroutines.runBlocking
import org.junit.Assume
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 端到端：真起 tools/fake_jw_server.py（带临时 RSA 密钥），用 :core 的协议客户端
 * 登录 → 读课表 / 成绩 / 考试。**不碰真实教务系统**，也不读任何真实账号。
 *
 * 其中一个用例用 `--require-csrf` 让假站要求成绩/考试查询带页面里的 CSRF 令牌：
 * 缺令牌时假站和真实正方一样回 HTTP 200 +「错误提示」HTML（2204 字节）。
 * 对照组直接用 [JwHttp] 发一个不带令牌的查询，证明这条分支真的会拒绝。
 */
class JwProtocolFakeServerTest {

    @Test
    fun loginAndFetchTimetableAgainstLocalFakeServer() = runBlocking {
        Assume.assumeTrue("本机没有 python3，跳过假站集成用例", pythonAvailable())
        fakeServer(requireCsrf = false).use { server ->
            val client = JwProtocolClient()
            client.login(server.base, "testuser", "fakepass123")
            val raw = client.timetable(server.base, null)
            val parsed = JwTimetableParser.parse(raw)
            assertEquals(23, parsed.courses.size)
            assertTrue(parsed.courses.any { it.name == "操作系统" })
            val stats = URL(server.base + "/__stats").readText()
            assertTrue(stats.contains("\"logins\": 1"), "服务端登录次数应为 1，实际：$stats")
            client.clear()
        }
    }

    @Test
    fun loginThenGradesAndExamsWithCsrfRequired() = runBlocking {
        Assume.assumeTrue("本机没有 python3，跳过假站集成用例", pythonAvailable())
        fakeServer(requireCsrf = true).use { server ->
            val client = JwProtocolClient()
            client.login(server.base, "testuser", "fakepass123")

            val grades = client.tables(server.base, null, exams = false).single()
            assertEquals("高等数学", grades.rows.single().first())
            val exams = client.tables(server.base, null, exams = true).single()
            assertEquals("高等数学", exams.rows.single().first())

            val stats = URL(server.base + "/__stats").readText()
            assertTrue(stats.contains("\"logins\": 1"), "服务端登录次数应为 1，实际：$stats")
            assertTrue(stats.contains("\"csrfRejected\": 0"), "修复后不应再被 CSRF 拒绝，实际：$stats")
            val queries = queryStats(stats)
            assertEquals(2, queries.size, "成绩、考试各应查询一次，实际：$stats")
            assertEquals(setOf("grades", "exams"), queries.map { it["kind"] }.toSet())
            for (query in queries) {
                val token = query.getValue("csrfHeader")
                assertTrue(token.isNotBlank(), "查询必须带 X-CSRF-TOKEN：$query")
                assertEquals(token, query.getValue("csrfParam"), "表单参数 csrftoken 应与头一致：$query")
            }
            val gradesQuery = queries.single { it["kind"] == "grades" }
            assertTrue(
                gradesQuery.getValue("referer").endsWith("/jwglxt/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005"),
                "成绩查询的 Referer 应是成绩页：$gradesQuery",
            )
            val examsQuery = queries.single { it["kind"] == "exams" }
            assertTrue(
                examsQuery.getValue("referer").endsWith("/jwglxt/kwgl/kscx_cxXsksxxIndex.html?gnmkdm=N358105"),
                "考试查询的 Referer 应是考试页：$examsQuery",
            )
            client.clear()
        }
    }

    @Test
    fun missingCsrfIsRejectedWithTheSameErrorPage() = runBlocking {
        Assume.assumeTrue("本机没有 python3，跳过假站集成用例", pythonAvailable())
        fakeServer(requireCsrf = true).use { server ->
            val client = JwProtocolClient()
            client.login(server.base, "testuser", "fakepass123")
            // 复用同一个会话的 Cookie，但故意不带 CSRF：模拟修复前的协议客户端。
            val cookie = client.browserCookies(server.base, "/xsxxxggl/xsgrxxwh_cxXsgrxx.html", null)
                .map { it.first.substringBefore(';') }
                .joinToString("; ")
            val response = JwHttp().post(
                url = JwUrl.resolve(server.base, "/cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005"),
                body = ("xnm=2026&xqm=3&_search=false&queryModel.showCount=100" +
                    "&queryModel.currentPage=1").encodeToByteArray(),
                headers = listOf(
                    "Cookie" to cookie,
                    "Referer" to JwUrl.resolve(server.base, "/cjcx/cjcx_cxDgXscj.html?gnmkdm=N305005"),
                ),
            )
            assertTrue(response.text.contains("<title>错误提示</title>"), "缺 token 应回错误提示页，实际：${response.text.take(200)}")
            assertEquals(2204, response.body.size, "假站应模拟真实站点的 2204 字节错误页")
            val stats = URL(server.base + "/__stats").readText()
            assertTrue(stats.contains("\"csrfRejected\": 1"), "假站应记录到一次 CSRF 拒绝，实际：$stats")
            client.clear()
        }
    }

    /**
     * 服务端拒绝查询（错误提示页）时，诊断必须直接把现场抓下来：
     * 最终 URL、状态 200、参数、CSRF 是否携带、正文（含「您的请求参数有误」），
     * 而且不能出现密码 / 账号。这是用户真机复现时唯一能带回来的证据。
     */
    @Test
    fun serverRejectedQueryIsCapturedInDiagnosticsWithoutSecrets() = runBlocking {
        Assume.assumeTrue("本机没有 python3，跳过假站集成用例", pythonAvailable())
        fakeServer(requireCsrf = true, rejectQueries = true).use { server ->
            val client = JwProtocolClient()
            client.login(server.base, "testuser", "fakepass123")
            try {
                client.tables(server.base, null, exams = false)
                error("服务端回错误页时不能当成绩数据")
            } catch (_: JwProtocolException) {
            }
            val failure = client.lastFailure ?: error("错误页没有记进诊断")
            assertEquals(200, failure.status)
            assertEquals(2204, failure.bodyBytes, "假站应回和真实站点同样大小的错误页")
            assertTrue(failure.bodyPreview.contains("<title>错误提示</title>"), "诊断里要有错误页正文：${failure.bodyPreview}")
            assertTrue(failure.params.any { it.first == "xnm" && it.second == "2026" }, "诊断里要有本次查询参数：${failure.params}")
            assertTrue(failure.csrfHeader && failure.csrfParam, "诊断里要能看出 CSRF 已携带")
            assertEquals(32, failure.csrfTokenLength)
            assertTrue(
                failure.requestUrl.contains("/jwglxt/cjcx/cjcx_cxDgXscj.html?doType=query&gnmkdm=N305005"),
                "诊断里要有最初请求的完整 URL：${failure.requestUrl}",
            )
            val text = client.diagnosticsText()
            assertTrue(text.contains("您的请求参数有误"), "诊断缺少错误页原文：\n$text")
            assertTrue(text.contains("HTTP 状态：200"), "诊断缺少状态：\n$text")
            assertFalse(text.contains("fakepass123"), "诊断不能有密码：\n$text")
            assertFalse(text.contains("testuser"), "诊断不能有账号：\n$text")

            val stats = URL(server.base + "/__stats").readText()
            assertTrue(stats.contains("\"queryRejected\": 1"), "假站应记录到一次服务端拒绝，实际：$stats")
            client.clear()
        }
    }

    /** 从 /__stats 里取出成绩/考试查询记录（假站只输出可控的测试数据）。 */
    private fun queryStats(stats: String): List<Map<String, String>> {
        val pattern = Regex(
            """\{"kind": "(grades|exams)", "year": "([^"]*)", "term": "([^"]*)", """ +
                """"csrfHeader": "([^"]*)", "csrfParam": "([^"]*)", "referer": "([^"]*)"\}"""
        )
        return pattern.findAll(stats).map { match ->
            mapOf(
                "kind" to match.groupValues[1],
                "year" to match.groupValues[2],
                "term" to match.groupValues[3],
                "csrfHeader" to match.groupValues[4],
                "csrfParam" to match.groupValues[5],
                "referer" to match.groupValues[6],
            )
        }.toList()
    }

    private fun fakeServer(requireCsrf: Boolean, rejectQueries: Boolean = false): FakeServer {
        val root = repoRoot()
        val keyFile = File.createTempFile("ct-fake-jw-", ".json").apply { deleteOnExit() }
        writeKey(keyFile)
        val port = ServerSocket(0).use { it.localPort }
        val args = mutableListOf(
            pythonCommand(),
            File(root, "tools/fake_jw_server.py").path,
            "--host", "127.0.0.1",
            "--port", port.toString(),
            "--rsa-key", keyFile.path,
            "--sample", File(root, "core/src/jvmTest/resources/jw_kblist.json").path,
        )
        if (requireCsrf) args += "--require-csrf"
        if (rejectQueries) args += "--reject-queries"
        val process = ProcessBuilder(args)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        waitForPort(port, process)
        return FakeServer(process, keyFile, "http://127.0.0.1:" + port)
    }

    private class FakeServer(
        private val process: Process,
        private val keyFile: File,
        val base: String,
    ) : AutoCloseable {
        override fun close() {
            process.destroy()
            keyFile.delete()
        }
    }

    private fun pythonAvailable(): Boolean = runCatching {
        ProcessBuilder(pythonCommand(), "--version")
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
            .waitFor() == 0
    }.getOrDefault(false)

    // Windows 的 python3 可能是 Microsoft Store 占位程序；允许明确选择已安装的解释器。
    private fun pythonCommand(): String = System.getenv("COURSETABLE_PYTHON")?.takeIf { it.isNotBlank() } ?: "python3"

    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        repeat(6) {
            if (dir != null && File(dir, "tools/fake_jw_server.py").isFile) return dir!!
            dir = dir?.parentFile
        }
        error("找不到仓库根目录（tools/fake_jw_server.py）")
    }

    private fun waitForPort(port: Int, process: Process) {
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            if (!process.isAlive) error("假教务站进程退出了（exit=" + process.exitValue() + "）")
            try {
                Socket("127.0.0.1", port).use { return }
            } catch (_: Exception) {
                Thread.sleep(100)
            }
        }
        error("假教务站 15 秒内没有开始监听")
    }

    private fun writeKey(file: File) {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val public = pair.public as RSAPublicKey
        val private = pair.private as RSAPrivateKey
        file.writeText(
            "{\"modulus\":\"" + unsignedBase64(public.modulus) +
                "\",\"exponent\":\"" + unsignedBase64(public.publicExponent) +
                "\",\"private_exponent\":\"" + unsignedBase64(private.privateExponent) + "\"}"
        )
    }

    private fun unsignedBase64(value: BigInteger): String {
        val bytes = value.toByteArray()
        val trimmed = if (bytes.isNotEmpty() && bytes[0] == 0.toByte()) bytes.copyOfRange(1, bytes.size) else bytes
        return Base64.getEncoder().encodeToString(trimmed)
    }
}
