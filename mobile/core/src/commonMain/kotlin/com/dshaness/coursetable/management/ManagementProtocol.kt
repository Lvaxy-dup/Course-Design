package com.dshaness.coursetable.management

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class AppRelease(
    @SerialName("version_code") val versionCode: Int,
    @SerialName("version_name") val versionName: String,
    val title: String,
    val notes: String,
    @SerialName("download_url") val downloadUrl: String,
    val sha256: String,
    val size: Long,
    @SerialName("package") val packageName: String,
    val certificate: String,
)

@Serializable
data class ManagedFeature(val key: String, val enabled: Boolean, val message: String = "")

@Serializable
data class AppBootstrap(
    @SerialName("schema_version") val schemaVersion: Int,
    @SerialName("server_time") val serverTime: Long,
    @SerialName("policy_revision") val revision: Int,
    @SerialName("policy_ttl_seconds") val ttlSeconds: Long,
    @SerialName("update_available") val updateAvailable: Boolean,
    @SerialName("force_update") val forceUpdate: Boolean,
    val reason: String = "",
    val release: AppRelease? = null,
    val features: List<ManagedFeature> = emptyList(),
) {
    // Only process-memory snapshots use monotonic time. Never restore an old forced rule after reboot.
    fun isFresh(receivedAt: Long, elapsedNow: Long): Boolean =
        elapsedNow >= receivedAt && elapsedNow - receivedAt < ttlSeconds.coerceIn(0, 3600) * 1000

    fun hasUpdate(installedCode: Int): Boolean = updateAvailable && release != null && release.versionCode > installedCode

    fun mustUpdate(installedCode: Int): Boolean = forceUpdate && hasUpdate(installedCode) && reason.isNotBlank()

    /** 后台没写原因时给用户看的话；标题已经写了「暂时维护中」，这里不再重复。 */
    fun maintenanceMessage(key: String): String? = features.firstOrNull { it.key == key && !it.enabled }
        ?.message?.ifBlank { DEFAULT_MAINTENANCE }
}

@Serializable
data class AppAnnouncement(
    val id: Int,
    val title: String,
    val body: String,
    val severity: String,
    val channel: String,
    @SerialName("min_code") val minCode: Int,
    @SerialName("max_code") val maxCode: Int? = null,
    @SerialName("starts_at") val startsAt: Long,
    @SerialName("ends_at") val endsAt: Long? = null,
    val status: String,
    @SerialName("created_at") val createdAt: Long,
    val platform: String = "all",
    val category: String = "system",
    val frequency: String = if (severity == "normal") "once" else "daily",
    val action: String = "",
    @SerialName("action_label") val actionLabel: String = "",
    @SerialName("has_cover") val hasCover: Boolean = false,
    @SerialName("has_image") val hasImage: Boolean = false,
    @SerialName("action_url") val actionUrl: String = "",
    val revision: Int = 1,
) {
    val priority: Int get() = when (severity) { "urgent" -> 2; "important" -> 1; else -> 0 }
    val destination: String get() = action.takeIf {
        it in setOf("timetable", "assistant", "grades", "rooms", "selection", "evaluation", "charging") &&
            actionLabel.isNotBlank() && actionLabel.length <= 48
    }.orEmpty()
    val externalUrl: String get() = if (action == "external" && actionLabel.isNotBlank() && actionLabel.length <= 48)
        NoticeLinks.safeUrl(actionUrl).takeIf { it.startsWith("https://", true) }.orEmpty() else ""
    val summary: String get() = NoticeLinks.plainBody(body, false).replace(Regex("\\s+"), " ").take(180)
    fun shouldPrompt(lastDay: String, today: String): Boolean =
        lastDay.isEmpty() || frequency == "always" || (frequency == "daily" && lastDay != today)

    fun visibleAt(serverNow: Long, versionCode: Int, appChannel: String): Boolean = status == "published" &&
        (channel == "all" || channel == appChannel) && versionCode >= minCode &&
        (maxCode == null || versionCode <= maxCode) && serverNow >= startsAt && (endsAt == null || serverNow < endsAt)
}

@Serializable
data class AnnouncementPage(val items: List<AppAnnouncement>, @SerialName("next_cursor") val nextCursor: Int? = null)

/** Public read-only protocol. No admin cookies, school credentials or personal charging tokens. */
object ManagementProtocol {
    private val json = Json { ignoreUnknownKeys = true }
    @Throws(Exception::class)
    fun parseBootstrap(text: String): AppBootstrap = json.decodeFromString(AppBootstrap.serializer(), text).also { result ->
        require(result.schemaVersion == 1 && result.serverTime > 0 && result.revision >= 0 && result.ttlSeconds > 0)
        require(result.features.size <= 100 && result.features.map { it.key }.distinct().size == result.features.size)
        result.release?.let {
            require(it.versionCode > 0 && it.versionName.isNotBlank() && it.versionName.length <= 100)
            require(it.size in 1..MAX_APK_BYTES && it.sha256.matches(Regex("[a-fA-F0-9]{64}")))
            require(it.certificate.matches(Regex("[a-fA-F0-9]{64}")) && it.packageName.isNotBlank())
        }
    }
    @Throws(Exception::class)
    fun parseAnnouncements(text: String): AnnouncementPage = json.decodeFromString(AnnouncementPage.serializer(), text).also {
        require(it.items.size <= 30 && (it.nextCursor == null || it.nextCursor > 0))
        require(it.items.all { a -> a.id > 0 && a.title.length <= 200 && a.body.length <= 20000 })
    }
    const val MAX_APK_BYTES: Long = 100L * 1024 * 1024
}

const val DEFAULT_MAINTENANCE = "开发团队正在处理，请稍后再来看看。"
