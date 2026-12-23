package com.dshaness.coursetable.assistant

import com.dshaness.coursetable.data.TextFileStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** 助手可以用的手机能力。2026-12-05 起新装默认四项全开（用户要求）；用户改过的选择以本机保存为准。 */
data class AssistantPermissions(
    val timetableEnabled: Boolean = true,
    val academicEnabled: Boolean = true,
    val chargingEnabled: Boolean = true,
    val socialEnabled: Boolean = true,
) {
    fun enabledToolNames(): List<String> = buildList {
        if (timetableEnabled) addAll(listOf("get_my_courses", "get_next_course", "adjust_course_schedule", "set_course_reminder"))
        if (academicEnabled) addAll(listOf("get_exams", "get_grades", "get_academic_ranking",
            "find_free_rooms", "get_teaching_evaluations", "query_course_selection"))
        if (chargingEnabled) add("get_charging_status")
        if (socialEnabled) add("get_social_availability")
    }
}

/**
 * 本机保存的格式。缺省值故意保留 1.3.1 以前的默认（课表、充电开，教务、社交关）：
 * 旧版用不写默认值的 handbookJson 保存，只记下和当时默认不同的项，缺的项必须按旧默认理解，
 * 否则改了默认值就会把用户关着的教务、社交悄悄打开。现在写入一律四项写全（encodeDefaults）。
 * 文件损坏时也按这套保守值读，不会因此打开教务。
 */
@Serializable
private data class StoredPermissions(
    val timetableEnabled: Boolean = true,
    val academicEnabled: Boolean = false,
    val chargingEnabled: Boolean = true,
    val socialEnabled: Boolean = false,
) {
    fun toPermissions() = AssistantPermissions(timetableEnabled, academicEnabled, chargingEnabled, socialEnabled)
}

private val permissionJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

class AssistantPermissionStore(private val file: TextFileStore) {
    private val changes = Mutex()
    /** 从没保存过（新装、或从没动过开关）才用新默认四项全开。 */
    private val mutable = MutableStateFlow(runCatching {
        if (file.exists) permissionJson.decodeFromString<StoredPermissions>(file.readText()).toPermissions() else AssistantPermissions()
    }.getOrDefault(StoredPermissions().toPermissions()))
    val state = mutable.asStateFlow()

    suspend fun update(transform: (AssistantPermissions) -> AssistantPermissions) = changes.withLock {
        val next = transform(mutable.value)
        if (next != mutable.value) {
            val stored = StoredPermissions(next.timetableEnabled, next.academicEnabled, next.chargingEnabled, next.socialEnabled)
            file.writeText(permissionJson.encodeToString(StoredPermissions.serializer(), stored))
            mutable.value = next
        }
    }
}
