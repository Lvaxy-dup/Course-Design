package com.dshaness.coursetable.management

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import com.dshaness.coursetable.BuildConfig
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import java.io.File
import java.security.MessageDigest

data class ManagementState(
    val configured: Boolean,
    val busy: Boolean = false,
    val bootstrap: AppBootstrap? = null,
    val message: String = "",
    val announcements: List<AppAnnouncement> = emptyList(),
    val announcementError: String = "",
    val nextCursor: Int? = null,
    val loadingMore: Boolean = false,
    val readIds: Set<Int> = emptySet(),
    val foreground: Long = 0,
) {
    fun maintenance(key: String): String? = bootstrap?.maintenanceMessage(key)
}

data class UpdateTransfer(val busy: Boolean = false, val bytes: Long = 0, val total: Long = 0,
                          val file: File? = null, val message: String = "", val release: AppRelease? = null)

class AppManagement(private val context: Context, private val scope: CoroutineScope) {
    private val client = ManagementClient(BuildConfig.MANAGEMENT_BASE_URL, BuildConfig.LOCAL_MANAGEMENT_TEST)
    private val prefs = context.getSharedPreferences("app_management", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(ManagementState(client.configured,
        readIds = prefs.getStringSet("read_ids", emptySet()).orEmpty().mapNotNull { it.toIntOrNull() }.toSet()))
    val state = mutable.asStateFlow()
    private val transferMutable = MutableStateFlow(UpdateTransfer())
    val transfer = transferMutable.asStateFlow()
    private val mutex = Mutex()
    private val moreMutex = Mutex()
    private var checkedAt: Long? = null
    private var receivedAt: Long = 0
    private var expiry: Job? = null
    private var downloading: Job? = null
    private val directory = File(context.cacheDir, "app_updates")
    private var serverOffset = 0L

    fun maintenance(key: String): String? = state.value.maintenance(key)

    /** 普通更新点了「稍后」：同一个版本当天不再弹（强制更新不看这个）。 */
    fun snoozed(versionCode: Int): Boolean = prefs.getInt("snooze_code", 0) == versionCode &&
        prefs.getLong("snooze_day", -1) == java.time.LocalDate.now().toEpochDay()

    fun snooze(versionCode: Int) {
        prefs.edit().putInt("snooze_code", versionCode).putLong("snooze_day", java.time.LocalDate.now().toEpochDay()).apply()
    }


    fun refresh(manual: Boolean = false) {
        if (!client.configured) {
            mutable.update { it.copy(message = "还没有连上更新服务。") }; return
        }
        scope.launch { if (mutex.tryLock()) load(manual, countDaily = true) }
    }

    /**
     * 自动登录教务这类自动任务开跑前问一下开关。有新鲜规则直接看；没有就现取一次（最多等 8 秒），
     * 正在检查就等它。取不到按开放处理，和其他开关一样不因为联网失败挡住功能。
     * 后台任务问的这一次不计入「今天在用」（不然早上查成绩会把没打开 App 的人也算进去）。
     */
    suspend fun allows(key: String): Boolean {
        if (!client.configured) return true
        withTimeoutOrNull(8_000) {
            mutex.lock()
            val recent = checkedAt?.let { SystemClock.elapsedRealtime() - it in 0 until 60_000 } == true
            if (freshBootstrap() != null || recent) mutex.unlock() else load(manual = true, countDaily = false)
        }
        return freshBootstrap()?.maintenanceMessage(key) == null
    }

    private fun freshBootstrap(): AppBootstrap? =
        state.value.bootstrap?.takeIf { it.isFresh(receivedAt, SystemClock.elapsedRealtime()) }

    /** 调用前已经拿到 [mutex]，结束时在这里放开。 */
    private suspend fun load(manual: Boolean, countDaily: Boolean) {
            try {
                val now = SystemClock.elapsedRealtime()
                val interval = if (state.value.bootstrap?.mustUpdate(BuildConfig.VERSION_CODE) == true) 30_000 else 15 * 60_000
                if (!manual && checkedAt?.let { now >= it && now - it < interval } == true) return
                checkedAt = now
                mutable.update { it.copy(busy = true, message = "正在检查…") }
                val today = java.time.LocalDate.now().toEpochDay()
                val daily = countDaily && prefs.getLong("usage_day", -1L) != today
                val rawBootstrap = client.bootstrap(BuildConfig.VERSION_CODE, daily)
                if (daily) prefs.edit().putLong("usage_day", today).apply()
                val release = rawBootstrap.release
                require(release == null || release.packageName != context.packageName ||
                    ManagementClient.validDownload(release.downloadUrl, BuildConfig.LOCAL_MANAGEMENT_TEST))
                // 测试包也能读公告：后台的 APK 更新只属于正式包名，包名不匹配时忽略更新，
                // 不能因此让整个 bootstrap 失败（否则测试包连公告都看不到）。
                val bootstrap = if (release != null && release.packageName != context.packageName) {
                    rawBootstrap.copy(updateAvailable = false, forceUpdate = false, release = null, reason = "")
                } else rawBootstrap
                receivedAt = SystemClock.elapsedRealtime()
                serverOffset = bootstrap.serverTime - System.currentTimeMillis() / 1000
                expiry?.cancel()
                mutable.update { it.copy(bootstrap = bootstrap, message = if (bootstrap.hasUpdate(BuildConfig.VERSION_CODE))
                    "有新版本可以更新" else "已是最新版本") }
                expiry = scope.launch {
                    delay(bootstrap.ttlSeconds.coerceIn(1, 3600) * 1000)
                    mutable.update { it.copy(bootstrap = null, message = "有一阵子没检查了，点「检查更新」再看看。") }
                }
                try {
                    val page = client.announcements(BuildConfig.VERSION_CODE)
                    mutable.update { it.copy(announcements = visible(page.items), nextCursor = page.nextCursor, announcementError = "") }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { mutable.update { it.copy(announcementError = "公告没刷新成功，下面可能不是最新的。") } }
            } catch (e: CancellationException) { throw e }
            catch (error: Exception) {
                if (BuildConfig.LOCAL_MANAGEMENT_TEST) {
                    // No exception message/HTTP body/URL is logged; just class and source location for local QA.
                    android.util.Log.w("ManagementQA", error.javaClass.simpleName + " " + error.stackTrace.take(4).joinToString(" | "))
                }
                expiry?.cancel()
                mutable.update { it.copy(bootstrap = null, message = "暂时连不上，稍后再试。课表不受影响。",
                    announcementError = "公告没刷新成功，稍后再试。") }
            } finally { mutable.update { it.copy(busy = false) }; mutex.unlock() }
    }

    private var lastPrompt = -1L
    private val imageCache = android.util.LruCache<String, android.graphics.Bitmap>(3)

    suspend fun noticeImage(id: Int, cover: Boolean, revision: Int): android.graphics.Bitmap? = withContext(Dispatchers.IO) {
        val key = "$id:$revision:$cover"
        imageCache.get(key)?.let { return@withContext it }
        try {
            val bytes = client.noticeImage(id, cover, BuildConfig.VERSION_CODE)
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth !in 1..1600 || bounds.outHeight !in 1..1600) return@withContext null
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also { imageCache.put(key, it) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { null }
    }

    // 一个前台周期只展示一条。划走不等于已读，频率与已读状态独立。
    fun nextPrompt(): AppAnnouncement? {
        val current = state.value
        if (lastPrompt == current.foreground) return null
        val day = java.time.LocalDate.now().toString()
        val eligible = visible(current.announcements).filter {
            it.id !in current.readIds && it.shouldPrompt(prefs.getString("notice_" + it.id, "").orEmpty(), day)
        }
        val item = ImportantAnnouncementPrompt.pick(eligible, current.readIds) ?: eligible.firstOrNull() ?: return null
        lastPrompt = current.foreground
        prefs.edit().putString("notice_" + item.id, day).apply()
        return item
    }

    fun onForeground(newSession: Boolean = true) {
        state.value.bootstrap?.let {
            if (!it.isFresh(receivedAt, SystemClock.elapsedRealtime())) mutable.update { s -> s.copy(bootstrap = null) }
        }
        mutable.update { it.copy(announcements = visible(it.announcements), foreground = if (newSession) it.foreground + 1 else it.foreground) }
        refresh()
    }

    private fun visible(items: List<AppAnnouncement>): List<AppAnnouncement> = items.filter {
        (it.platform == "all" || it.platform == "android") && it.visibleAt(System.currentTimeMillis() / 1000 + serverOffset, BuildConfig.VERSION_CODE, "stable")
    }.distinctBy { it.id }

    fun loadMore() { scope.launch {
        if (state.value.busy) return@launch
        if (!moreMutex.tryLock()) return@launch
        try {
            val cursor = state.value.nextCursor ?: return@launch
            mutable.update { it.copy(loadingMore = true) }
            val page = client.announcements(BuildConfig.VERSION_CODE, cursor)
            mutable.update { it.copy(announcements = visible(it.announcements + page.items),
                nextCursor = page.nextCursor?.takeIf { next -> next < cursor }, announcementError = "") }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { mutable.update { it.copy(announcementError = "没加载出来，再试一次吧。") } }
        finally { mutable.update { it.copy(loadingMore = false) }; moreMutex.unlock() }
    } }

    fun markRead(id: Int) = markRead(listOf(id))

    fun markRead(ids: List<Int>) {
        mutable.update { it.copy(readIds = (it.readIds + ids).sortedDescending().take(1000).toSet()) }
        prefs.edit().putStringSet("read_ids", state.value.readIds.map { it.toString() }.toSet()).apply()
    }

    fun download() {
        if (downloading?.isActive == true) return
        val release = state.value.bootstrap?.release?.takeIf { it.versionCode > BuildConfig.VERSION_CODE } ?: return
        downloading = scope.launch {
            transferMutable.value = UpdateTransfer(true, total = release.size, release = release)
            try {
                withContext(Dispatchers.IO) { directory.listFiles()?.forEach { it.delete() } }
                var lastProgress = 0L
                val file = client.download(release, directory) { bytes ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastProgress >= 150 || bytes == release.size) {
                        lastProgress = now; transferMutable.update { it.copy(bytes = bytes) }
                    }
                }
                withContext(Dispatchers.IO) { verifyApk(file, release) }
                transferMutable.value = UpdateTransfer(bytes = release.size, total = release.size, file = file,
                    message = "下载好了，点「安装更新」。", release = release)
            } catch (e: CancellationException) {
                transferMutable.value = UpdateTransfer(message = "已取消下载。")
                throw e
            } catch (_: Exception) {
                withContext(Dispatchers.IO) { directory.listFiles()?.forEach { it.delete() } }
                transferMutable.value = UpdateTransfer(message = "下载没成功，再试一次吧。")
            }
        }
    }

    fun cancelDownload() { downloading?.cancel() }

    @Suppress("DEPRECATION")
    private fun verifyApk(file: File, release: AppRelease) {
        check(file.isFile && file.length() == release.size)
        check(file.inputStream().use { input ->
            val hash = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(65536)
            while (true) { val n = input.read(buffer); if (n < 0) break; hash.update(buffer, 0, n) }
            hash.digest().hex().equals(release.sha256, true)
        })
        val pm = context.packageManager
        val archive = pm.getPackageArchiveInfo(file.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES) ?: error("APK 无效")
        val installed = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        fun identity(info: android.content.pm.PackageInfo) = ApkIdentity(info.packageName, info.longVersionCode,
            info.versionName.orEmpty(), info.signingInfo?.apkContentsSigners.orEmpty().map {
                MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).hex()
            })
        check(ReleaseVerification.matches(release, identity(installed), identity(archive)))
    }

    fun install() {
        val transfer = transfer.value
        val file = transfer.file ?: return
        val release = transfer.release ?: return
        if (!context.packageManager.canRequestPackageInstalls()) {
            runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            transferMutable.update { it.copy(message = "请在系统设置里允许徐小助安装应用，回来后再点一次「安装更新」。") }
            return
        }
        scope.launch {
            try {
                withContext(Dispatchers.IO) { verifyApk(file, release) }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (_: Exception) { transferMutable.update { it.copy(message = "没能打开安装，请重新下载试试。", file = null) } }
        }
    }
}
