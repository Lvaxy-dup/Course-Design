package com.dshaness.coursetable.assistant

import com.dshaness.coursetable.data.AvailabilityCell
import com.dshaness.coursetable.data.FriendData
import com.dshaness.coursetable.data.FriendTimetable
import com.dshaness.coursetable.data.OrgAvailability
import com.dshaness.coursetable.data.OrgData
import com.dshaness.coursetable.data.OrgMember
import com.dshaness.coursetable.data.Organization
import com.dshaness.coursetable.data.TimetableData
import com.dshaness.coursetable.data.coursesOn
import com.dshaness.coursetable.data.plusDays
import com.dshaness.coursetable.data.timeRangeOf
import com.dshaness.coursetable.data.toLocalDateOrNull
import com.dshaness.coursetable.data.toLocalTimeOrNull
import com.dshaness.coursetable.jw.JwRoomPlanner
import kotlinx.datetime.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private data class SocialTarget(val name: String, val friend: OrgMember? = null, val organization: Organization? = null)

fun assistantSocialResult(
    request: ChatEvent, friends: FriendData, orgs: OrgData, mine: TimetableData, nowMs: Long,
): ClientToolResultItem {
    val mode = request.arguments.toolString("mode")
    require(mode == null || mode in setOf("list", "friend", "org"))
    val query = request.arguments.toolString("target_name").orEmpty()
    val entries = buildList {
        if (mode != "org") friends.friends.forEach { add(SocialTarget(it.name, friend = it)) }
        if (mode != "friend") orgs.organizations.forEach { add(SocialTarget(it.name, organization = it)) }
    }
    if (mode == "list" || (query.isBlank() && entries.size != 1)) return socialDirectory(request, friends, orgs)
    val candidates = if (query.isBlank()) entries else
        entries.filter { it.name.equals(query, true) }.ifEmpty { entries.filter { it.name.contains(query, true) } }
    if (candidates.size != 1) return socialDirectory(request, friends, orgs,
        if (candidates.isEmpty()) "未找到这个好友或组织，请核对本机保存的名称。" else "有多个同名或相近的对象，请指定好友或组织。")
    val selected = candidates.single()
    val date = request.arguments.toolString("date")?.let { requireNotNull(it.toLocalDateOrNull()) }
        ?: Instant.fromEpochMilliseconds(nowMs).toLocalDateTime(assistantTimeZone).date
    val week = request.arguments.toolInt("week")?.also { require(it in 1..30 && it <= mine.semester.totalWeeks) }
    val organization = selected.organization
    if (organization != null) {
        val selectedWeek = week ?: mine.semester.weekOf(date) ?: return request.toolError("invalid_week", "这个日期不在本机学期内，请指定校历周次。")
        // 自己一律写「我」：既不把本人姓名发出去，模型也能分清哪位是用户本人。
        val rows = OrgAvailability.tableForWeek(organization, mine, "我", selectedWeek)
        return request.toolResult("第 ${selectedWeek} 周组织空闲", buildJsonObject {
            put("org_name", organization.name.take(40))
            put("week", selectedWeek)
            put("days", JsonArray(rows.map { row ->
                buildJsonObject {
                    put("weekday", row.weekday)
                    put("day", row.label)
                    put("morning", availabilityCell(row.morning))
                    put("afternoon", availabilityCell(row.afternoon))
                }
            }))
            put("basis", "按本机保存的课表汇总，包含我的课表。下午含晚课，其他行程不在查询范围内。")
        })
    }
    val friend = requireNotNull(selected.friend)
    return if (week != null) friendWeek(request, mine, friend, week) else friendDay(request, mine, friend, date)
}

private fun socialDirectory(
    request: ChatEvent, friends: FriendData, orgs: OrgData, hint: String? = null,
): ClientToolResultItem = request.toolResult("好友和组织名单", buildJsonObject {
    put("friend_count", friends.friends.size)
    put("org_count", orgs.organizations.size)
    put("friends", assistantRows(friends.friends.asSequence().map { friend -> buildJsonObject {
        put("friend_name", friend.name.take(40))
        put("class_name", friend.className.take(50))
    } }, 25, 2_700))
    put("organizations", assistantRows(orgs.organizations.asSequence().map { org -> buildJsonObject {
        put("org_name", org.name.take(40))
        put("member_count", org.members.size + 1)
    } }, 25, 2_000))
    val message = if (friends.friends.isEmpty() && orgs.organizations.isEmpty()) {
        "还没有添加好友或组织，可在课表页或「我的 → 我的组织」扫码添加。"
    } else hint
    message?.let { put("message", it) }
})

private fun availabilityCell(cell: AvailabilityCell) = buildJsonObject {
    put("busy_members", JsonArray(cell.memberNames.take(5).map { JsonPrimitive(it.take(20)) }))
    put("busy_member_count", cell.memberNames.size)
    put("everyone_free", !cell.busy)
    put("summary", if (cell.busy) "${cell.memberNames.size} 人有课" else "已保存课表显示无人有课")
}

private fun friendWeek(request: ChatEvent, mine: TimetableData, friend: OrgMember, week: Int): ClientToolResultItem {
    // Stable local labels keep the two participants distinguishable, even if a friend is named「我」.
    val rows = OrgAvailability.tableForWeek(Organization(name = "", members = listOf(friend.copy(name = "好友"))), mine, "我", week)
    val target = FriendTimetable.view(friend, mine)
    val monday = mine.semester.mondayOfWeek(week)
    val sharedWeek = monday != null && (0..6).any { target.semester.weekOf(monday.plusDays(it)) != null }
    if (!sharedWeek) return request.toolError("no_timetable_coverage", "该周不在好友课表覆盖的日期范围内。")
    return request.toolResult("第 ${week} 周双人空闲", buildJsonObject {
        put("friend_name", friend.name.take(40))
        put("week", week)
        put("days", JsonArray(rows.map { row ->
            val covered = monday != null && target.semester.weekOf(monday.plusDays(row.weekday - 1)) != null
            buildJsonObject {
                put("weekday", row.weekday)
                put("day", row.label)
                put("morning", pairCell(row.morning, covered))
                put("afternoon", pairCell(row.afternoon, covered))
            }
        }))
        put("basis", "按双方保存的课表比较，下午含晚课。好友课表未覆盖的日期无法判断。")
    })
}

private fun pairCell(cell: AvailabilityCell, covered: Boolean) = buildJsonObject {
    put("my_busy", "我" in cell.memberNames)
    put("friend_busy", if (covered) JsonPrimitive("好友" in cell.memberNames) else JsonNull)
    put("both_free", if (covered) JsonPrimitive(!cell.busy) else JsonNull)
}

private fun friendDay(request: ChatEvent, mine: TimetableData, friend: OrgMember, date: LocalDate): ClientToolResultItem {
    val target = FriendTimetable.view(friend, mine)
    if (mine.semester.weekOf(date) == null || target.semester.weekOf(date) == null) {
        return request.toolError("no_timetable_coverage", "日期未同时落在双方课表范围内，无法判断共同空闲。")
    }
    val peer = target.coursesOn(date)
    val self = mine.coursesOn(date)
    val busySelf = self.flatMap { (it.startPeriod..it.endPeriod).toList() }.toSet()
    val busyPeer = peer.flatMap { (it.startPeriod..it.endPeriod).toList() }.distinct().sorted()
    val free = mine.semester.validPeriods.filter { period ->
        if (period.period in busySelf) return@filter false
        peer.none { course ->
            val range = target.timeRangeOf(course)
            val start = range?.first?.toLocalTimeOrNull()
            val end = range?.second?.toLocalTimeOrNull()
            val myStart = period.startTime
            val myEnd = period.endTime
            if (start != null && end != null && myStart != null && myEnd != null) start < myEnd && myStart < end
            else period.period in course.startPeriod..course.endPeriod
        }
    }.map { it.period }
    val freeRanges = free.fold(mutableListOf<IntRange>()) { ranges, number ->
        val tail = ranges.lastOrNull()
        if (tail != null && tail.last + 1 == number) ranges[ranges.lastIndex] = tail.first..number
        else ranges += number..number
        ranges
    }
    return request.toolResult("当日双人空闲", buildJsonObject {
        put("friend_name", friend.name.take(40))
        put("date", date.toString())
        put("friend_busy_periods", JsonArray(busyPeer.map(::JsonPrimitive)))
        put("shared_free_period_ranges", JsonArray(freeRanges.map { JsonPrimitive(JwRoomPlanner.periodLabel(it.toList())) }))
        put("basis", "按双方保存的课表比较。共同空闲使用我的节次；缺作息时间时以节次估算。")
    })
}
