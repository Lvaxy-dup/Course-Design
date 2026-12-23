package com.dshaness.coursetable.ranking

import com.dshaness.coursetable.data.JwCredentials
import com.dshaness.coursetable.data.TextFileStore
import com.dshaness.coursetable.data.JwUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Token 仅保留在进程内；离线数据放 noBackupFilesDir，退出/切号立即清理。 */
class RankingRepository(private val file: TextFileStore, private val client: RankingClient = RankingClient()) {
    @Serializable private data class Cached(val report: RankingReport, val updatedAt: Long)
    private val json = Json { ignoreUnknownKeys = true }
    private val gate = Mutex()
    private var token = ""
    private var username = ""
    @Volatile private var generation = 0L
    private val mutable = MutableStateFlow(runCatching {
        val cached = json.decodeFromString<Cached>(file.readText())
        username = cached.report.studentId
        RankingState(cached.report, cached.updatedAt)
    }.getOrDefault(RankingState()))
    val state = mutable.asStateFlow()

    @Synchronized fun clear() {
        generation++
        token = ""; username = ""
        mutable.value = RankingState()
        file.writeText("")
    }

    /** 自定义教务地址（包括测试站）不能把其凭据发给生产排名服务。 */
    suspend fun afterSchoolLogin(base: String, user: String, password: String): String? {
        if (JwUrl.normalizeBase(base) != JwUrl.normalizeBase(JwUrl.DEFAULT_BASE_URL)) return null
        val credentials = JwCredentials(user.trim(), password, base)
        return refresh(credentials, forceLogin = true)
    }

    suspend fun refresh(saved: JwCredentials?, forceLogin: Boolean = false): String? {
        val expected = synchronized(this) { generation }
        return gate.withLock {
            if (expected != generation) return@withLock null
            val validSaved = saved?.takeIf { JwUrl.normalizeBase(it.baseUrl) == JwUrl.normalizeBase(JwUrl.DEFAULT_BASE_URL) }
            val user = validSaved?.username?.trim() ?: username
            synchronized(this) {
                if (expected != generation) return@withLock null
                if (user != username) { token = ""; username = user; file.writeText(""); mutable.value = RankingState() }
                mutable.value = mutable.value.copy(busy = true, error = "", needsLogin = false)
            }
            try {
                var session = token
                val authenticated = forceLogin || session.isEmpty()
                if (authenticated) {
                    if (validSaved == null) throw RankingException(401, "请重新登录教务账号以读取排名和预警")
                    session = client.login(user, validSaved.password)
                }
                val report = try { client.report(session, user) } catch (e: RankingException) {
                    if (e.status != 401 || validSaved == null || authenticated) throw e
                    session = client.login(user, validSaved.password)
                    client.report(session, user)
                }
                synchronized(this) {
                    if (expected == generation) {
                        token = session
                        val now = System.currentTimeMillis()
                        runCatching { file.writeText(json.encodeToString(Cached(report, now))) }
                        mutable.value = RankingState(report, now)
                    }
                }
                null
            } catch (e: CancellationException) {
                synchronized(this) { if (expected == generation) mutable.value = mutable.value.copy(busy = false) }
                throw e
            } catch (e: Exception) {
                val message = if (e is RankingException) e.message.orEmpty() else "排名与预警读取失败，请检查网络后重试"
                synchronized(this) { if (expected == generation) {
                    val needsLogin = e is RankingException && e.status == 401
                    if (needsLogin) token = ""
                    mutable.value = mutable.value.copy(busy = false, error = message, needsLogin = needsLogin)
                } }
                message
            }
        }
    }
}
