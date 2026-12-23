package com.dshaness.coursetable.data

import kotlinx.serialization.Serializable

/**
 * 「我的组织」里的一位成员。
 *
 * 我自己的那份**不落盘**：界面每次用当前课表实时拼出来，这样改了课表/作息，
 * 可用性表立刻跟着变。这里存的是别人扫进来的、以及扫进来的人。
 *
 * 课表直接复用 [Course]（见 [Model.kt]），不另造一套「成员课程」模型——
 * 可用性判定只用到「星期几 + 第几节」，而 [OrgMember.periodStarts] 提供该成员
 * 自己学校的作息起点，跨校也能按时间切上下午。
 */
@Serializable
data class OrgMember(
    val id: String = randomUuid(),
    val name: String,
    val className: String = "",
    /**
     * 该成员的作息开始时间：下标 0 = 第 1 节，下标 5 = 第 6 节。
     * 空串表示那一节没有时间（例如只补了序号）。扫二维码时随成员一起带过来。
     */
    val periodStarts: List<String> = emptyList(),
    val courses: List<Course> = emptyList(),
    /** 扫码加进来的时间（epoch 毫秒）。0 = 未知（老数据 / 测试）。 */
    val importedAtEpochMs: Long = 0L,
    /**
     * 对方的开学日期（第 1 周周一，ISO `yyyy-MM-dd`）。看好友课表时按**真实日期**对齐周次用；
     * 空串 = 旧版二维码没带，按「和我同一天开学」处理。
     */
    val semesterStart: String = "",
    /** 对方学期总周数；0 = 没带（旧版二维码），沿用我的。 */
    val totalWeeks: Int = 0,
    /** 和 [periodStarts] 一一对应的下课时间；旧版二维码没有，为空。 */
    val periodEnds: List<String> = emptyList(),
    /** class = 教务班级安排；空 = 原有个人分享。不能把班级安排冒充个人选课结果。 */
    val timetableSource: String = "",
    val sourceTerm: String = "",
    /** 班级课表里只有周次、没有固定星期/节次的安排；不参与网格和空闲判定。 */
    val timeUnconfirmed: List<WeekOnlyCourse> = emptyList(),
)

/** 一个本地组织：名字 + 成员。成员只存在组织里，删组织/删成员都从同一份 JSON 里抹掉。 */
@Serializable
data class Organization(
    val id: String = randomUuid(),
    val name: String,
    val createdAtEpochMs: Long = 0L,
    val members: List<OrgMember> = emptyList(),
)

/**
 * 组织数据的整份文件（安卓 noBackupFilesDir / iOS Documents 的 `orgs.json`）。
 *
 * [selfName] / [selfClassName] 是「我」在二维码里写的名字与班级：
 * 优先从教务名片同步，读不到时用户在二维码页手动填，本机保存、不联网。
 */
@Serializable
data class OrgData(
    val organizations: List<Organization> = emptyList(),
    val selfName: String = "",
    val selfClassName: String = "",
)

/** 组织名的长度上限（按字符算）。只是防手滑，不做业务限制。 */
const val MAX_ORG_NAME_LENGTH = 30

/** 去掉首尾空白并截断；空名由调用方拒绝。 */
fun normalizeOrgName(raw: String): String = raw.trim().take(MAX_ORG_NAME_LENGTH)

/**
 * 构造「我」的临时成员快照（二维码内容 / 可用性表用，**不写进组织**）。
 *
 * Kotlin 的默认参数不会生成 Swift 重载，所以给界面一个窄工厂，省得 Swift 那边
 * 把 OrgMember 的每个字段都列一遍（以后加字段会悄悄漏）。
 */
fun newOrgMember(
    name: String,
    className: String,
    periodStarts: List<String>,
    courses: List<Course>,
): OrgMember = OrgMember(
    name = name,
    className = className,
    periodStarts = periodStarts,
    courses = courses,
)

/** 同一个人：姓名 + 班级都一样（同班同名才算同一人，重名不同班各自保留）。 */
fun OrgMember.samePersonAs(other: OrgMember): Boolean =
    name.trim() == other.name.trim() && className.trim() == other.className.trim() && timetableSource == other.timetableSource

/** 同一个组织里扫进来一个人：可能是新成员，也可能是更新了同班同名的旧成员。 */
sealed interface OrgMemberImport {
    data class Added(val member: OrgMember) : OrgMemberImport
    data class Updated(val member: OrgMember) : OrgMemberImport
}
