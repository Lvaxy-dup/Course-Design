package com.dshaness.coursetable.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.datetime.daysUntil
import kotlinx.serialization.json.Json
import kotlin.math.floor

/**
 * 「好友课表」：在课表页切换着看同学的课。
 *
 * 好友就是一份 [OrgMember]（姓名 + 班级 + 作息 + 课表），和「我的组织」**用同一张二维码**，
 * 但单独存一份 `friends.json`：组织是「一群人凑空闲时间」，好友是「随时看某个人的课」，
 * 删组织不该带走好友，删好友也不该动组织。
 */
@Serializable
data class FriendData(
    val friends: List<OrgMember> = emptyList(),
)

/**
 * 好友列表的唯一真相来源：本地 JSON + StateFlow，**完全离线**。
 * 安卓落在 `noBackupFilesDir/friends.json`（别人的个人信息，不参与云备份）。
 */
class FriendStore(private val file: TextFileStore) {

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    private val _data = MutableStateFlow(load())
    val data: StateFlow<FriendData> = _data.asStateFlow()

    val current: FriendData get() = _data.value

    private fun load(): FriendData = runCatching {
        if (!file.exists) return@runCatching FriendData()
        json.decodeFromString(FriendData.serializer(), file.readText())
    }.getOrElse { FriendData() }

    private fun update(transform: (FriendData) -> FriendData) {
        val next = transform(_data.value)
        if (next == _data.value) return
        _data.value = next
        runCatching { file.writeText(json.encodeToString(FriendData.serializer(), next)) }
    }

    fun friend(id: String): OrgMember? = _data.value.friends.firstOrNull { it.id == id }

    /**
     * 扫码加一位好友。同班同名视为同一个人：换成这次扫到的课表、**保留原 id**
     * （课表页正看着他的话不会被踢回「我」），返回 [OrgMemberImport.Updated]。
     */
    fun add(member: OrgMember, epochMs: Long = 0L): OrgMemberImport? {
        if (member.name.isBlank()) return null
        val incoming = member.copy(importedAtEpochMs = epochMs)
        val existing = _data.value.friends.firstOrNull { it.samePersonAs(incoming) }
        return if (existing != null) {
            val updated = incoming.copy(id = existing.id)
            update { data -> data.copy(friends = data.friends.map { if (it.id == existing.id) updated else it }) }
            OrgMemberImport.Updated(updated)
        } else {
            update { data -> data.copy(friends = data.friends + incoming) }
            OrgMemberImport.Added(incoming)
        }
    }

    /** 删掉一位好友：从数组里移除后整份重写，JSON 里不留他的任何内容。 */
    fun remove(id: String) = update { data -> data.copy(friends = data.friends.filterNot { it.id == id }) }
}

/**
 * 「我」的分享快照：二维码里带上周次、开学日期、作息起止和总周数，
 * 对方才能按真实日期把你的课排进他的周次里。
 */
fun shareMemberOf(
    name: String,
    className: String,
    semester: Semester,
    courses: List<Course>,
): OrgMember {
    val max = semester.periods.maxOfOrNull { it.period } ?: 0
    val ends = (1..max).map { period -> semester.periods.firstOrNull { it.period == period }?.end.orEmpty() }
    return OrgMember(
        name = name,
        className = className,
        periodStarts = OrgAvailability.periodStarts(semester.periods),
        courses = courses,
        semesterStart = semester.startMonday?.toIsoString().orEmpty(),
        totalWeeks = semester.totalWeeks,
        periodEnds = if (ends.any { it.isNotBlank() }) ends else emptyList(),
    )
}

/** 课表页「看好友」的纯计算：拼出好友那份课表、对齐周次、给出更新时间文案。 */
object FriendTimetable {

    /**
     * 好友的学期：开学日期 / 总周数 / 作息用**他自己的**（二维码里带了的话），
     * 「显示周末 / 晚课」这类观感偏好沿用我的，网格看起来和平时一样。
     */
    fun semesterOf(friend: OrgMember, mine: Semester): Semester = mine.copy(
        name = friend.name + "的课表",
        startDate = friend.semesterStart.takeIf { it.toLocalDateOrNull() != null } ?: mine.startDate,
        totalWeeks = friend.totalWeeks.takeIf { it > 0 } ?: mine.totalWeeks,
        periods = periodsOf(friend, mine.periods),
    )

    /** 好友的作息。没带作息（老数据）就用我的；只带了上课时间就只显示上课时间。 */
    fun periodsOf(friend: OrgMember, mine: List<PeriodTime>): List<PeriodTime> {
        if (friend.periodStarts.none { it.isNotBlank() }) return mine
        return friend.periodStarts.mapIndexed { index, start ->
            PeriodTime(period = index + 1, start = start, end = friend.periodEnds.getOrNull(index).orEmpty())
        }
    }

    /** 课表页要画的整份数据：好友的学期 + 好友的课 + 我的显示设置（背景图、格子大小等）。 */
    fun view(friend: OrgMember, mine: TimetableData): TimetableData = mine.copy(
        semester = semesterOf(friend, mine.semester),
        courses = friend.courses,
        timeUnconfirmed = friend.timeUnconfirmed,
        // 我的调课只属于我的课表，看好友时不能套到他的课上
        adjustments = emptyList(),
    )

    /**
     * 从 [from] 的第 [week] 周切到 [to] 时应该停在第几周：按**同一个周一**对齐。
     * 任意一边没有开学日期就保持同样的周数；超出 [to] 的学期范围时夹到首/末周。
     */
    fun alignedWeek(from: Semester, week: Int, to: Semester): Int {
        val last = to.totalWeeks.coerceAtLeast(1)
        val monday = from.mondayOfWeek(week)
        val start = to.startMonday
        if (monday == null || start == null) return week.coerceIn(1, last)
        val aligned = floor(start.daysUntil(monday) / 7.0).toInt() + 1
        return aligned.coerceIn(1, last)
    }

    /** 「刚刚更新」/「5 小时前更新」/「3 天前更新」；不知道时间（0）返回空串。按经过的时长算，不按日历日。 */
    fun updatedLabel(importedAtEpochMs: Long, nowEpochMs: Long): String {
        if (importedAtEpochMs <= 0L) return ""
        val elapsed = (nowEpochMs - importedAtEpochMs).coerceAtLeast(0L)
        return when {
            elapsed < HOUR_MS -> "刚刚更新"
            elapsed < DAY_MS -> (elapsed / HOUR_MS).toString() + " 小时前更新"
            else -> (elapsed / DAY_MS).toString() + " 天前更新"
        }
    }

    private const val HOUR_MS = 60L * 60 * 1000
    private const val DAY_MS = 24 * HOUR_MS
}
