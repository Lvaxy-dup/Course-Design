package com.dshaness.coursetable.data

import com.dshaness.coursetable.ui.theme.IconTone
import com.dshaness.coursetable.ui.theme.ProfileIconGeometry
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * 「我的」首页两端共用的配置：四格快捷入口、「教务系统」三行的图标和副标题、名片的同步时间。
 * 界面各自画，内容和顺序以这里为准（2026-10-31 重设计，见 HANDOFF 第 106 节）。
 */
enum class ProfileShortcut(val label: String, private val catalogId: String) {
    Exams("考试安排", "y-ks"),
    Calendar("校历", "y-xl"),
    TimetableQr("课表二维码", ""),
    Organizations("我的组织", "");

    val iconPath: String
        get() = when (this) {
            Exams -> ProfileIconGeometry.EXAM
            Calendar -> ProfileIconGeometry.CALENDAR
            TimetableQr -> ProfileIconGeometry.QR_CODE
            Organizations -> ProfileIconGeometry.GROUP
        }

    val tone: IconTone
        get() = when (this) {
            Exams -> IconTone.Clay
            Calendar -> IconTone.Sage
            TimetableQr -> IconTone.Slate
            Organizations -> IconTone.Ochre
        }

    /**
     * 考试 / 校历原本藏在「学业」下一级：点快捷入口和从列表点进去是同一个目录项、同一页。
     * 二维码和组织是 App 自己的页，返回 null。
     */
    val catalogItem: JwNavItem?
        get() = if (catalogId.isEmpty()) null else JwMenuCatalog.academics.firstOrNull { it.id == catalogId }
}

/** 副标题写「里面有什么」，不写「几组几项」——用户关心能办什么事。 */
val JwNavSection.profileSummary: String
    get() = when (id) {
        "personal" -> "学籍、联系方式、家庭成员"
        "academic" -> "成绩、考试、学业预警、校历"
        "service" -> "信息查询、选课、评教、报名申请"
        else -> items.size.toString() + " 项"
    }

val JwNavSection.profileIconPath: String
    get() = when (id) {
        "personal" -> ProfileIconGeometry.ID_CARD
        "academic" -> ProfileIconGeometry.ACADEMIC
        else -> ProfileIconGeometry.OFFICE
    }

val JwNavSection.profileTone: IconTone
    get() = when (id) {
        "personal" -> IconTone.Sage
        "academic" -> IconTone.Clay
        else -> IconTone.Slate
    }

/** 名片底行的同步时间：「今天 08:20」「昨天 21:05」「10月12日 08:20」；跨年才写完整日期。 */
fun syncedAtLabel(epochMs: Long, nowEpochMs: Long): String =
    syncedAtLabel(epochMs, nowEpochMs, TimeZone.currentSystemDefault())

internal fun syncedAtLabel(epochMs: Long, nowEpochMs: Long, zone: TimeZone): String {
    if (epochMs <= 0L) return ""
    val at = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(zone)
    val today = Instant.fromEpochMilliseconds(nowEpochMs).toLocalDateTime(zone).date
    val time = at.hour.toString().padStart(2, '0') + ":" + at.minute.toString().padStart(2, '0')
    return when {
        at.date == today -> "今天 $time"
        at.date == today.plusDays(-1) -> "昨天 $time"
        at.year == today.year -> "${at.monthNumber}月${at.dayOfMonth}日 $time"
        else -> at.year.toString() + "-" + at.monthNumber.toString().padStart(2, '0') + "-" +
            at.dayOfMonth.toString().padStart(2, '0') + " " + time
    }
}
