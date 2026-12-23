package com.dshaness.coursetable.data

import kotlinx.serialization.Serializable

/**
 * 「我的」页从教务系统读到的数据（**只读快照**，缓存在本机）。
 *
 * 红线：这里存的是**用户真实个人信息**，所以
 * 1. 只落在设备本地（安卓 filesDir / iOS Documents），**绝不入库、绝不进日志、绝不上报**；
 * 2. 单测/fixture 里的值一律是占位符（张三 / 2023000000 / 示例学院）。
 *
 * 字段名全部来自 `docs/JW-PORTAL-MAP.md`（2026-10-16 在真实系统上实测）。
 */

/** 个人信息页里的一个「标签 - 值」。 */
@Serializable
data class JwField(
    val label: String = "",
    val value: String = "",
)

/** 个人信息页的一个标签页（基本信息 / 学籍信息 / …）下的字段。 */
@Serializable
data class JwGroup(
    val title: String = "",
    val fields: List<JwField> = emptyList(),
)

/**
 * 个人信息页的快照。
 *
 * [name] / [studentId] / [college] / [major] / [className] 是从各分组里按**已知标签**
 * 提取出来的名片字段（标签取自 JW-PORTAL-MAP 第 2 节的字段清单）；
 * [photoPath] 是照片接口的**相对路径**（含 encodeXhid 与 zplx 两个参数），
 * 空串表示页面上没找到照片入口。
 */
@Serializable
data class JwProfile(
    val name: String = "",
    val studentId: String = "",
    val college: String = "",
    val major: String = "",
    val className: String = "",
    val groups: List<JwGroup> = emptyList(),
    val photoPath: String = "",
) {
    /**
     * 解析结果是否真的有内容。
     *
     * 教务坏掉/改版时个人信息页会回一张 HTML 错误页，[com.dshaness.coursetable.parse.JwProfileParser.parse]
     * 不抛异常、返回空对象。**不能拿这种空对象覆盖已经缓存的名片**，否则「我的」页会突然变成「未获取」。
     */
    val hasContent: Boolean
        get() = name.isNotBlank() || studentId.isNotBlank() ||
            groups.any { group -> group.fields.any { it.value.isNotBlank() } }
}

/**
 * 成绩 / 考试这类**表格型**页面的通用快照。
 *
 * 为什么不建「成绩」专用模型：JW-PORTAL-MAP 只记录了页面路径，没有记录成绩表/考试表的
 * 列名；按列名建模就等于**猜字段名**（红线）。这里保留表头 + 行的原样结构，
 * 界面按表头渲染，教务系统改了列也不会解析不出来。
 */
@Serializable
data class JwTable(
    val title: String = "",
    val headers: List<String> = emptyList(),
    val rows: List<List<String>> = emptyList(),
)

/** 「我的」页缓存。离线可看，刷新时整体替换。 */
@Serializable
data class JwCache(
    val profile: JwProfile? = null,
    val grades: List<JwTable> = emptyList(),
    val exams: List<JwTable> = emptyList(),
    /** 头像的 base64（不含 data: 前缀）。同样只存本机。 */
    val photoBase64: String = "",
    /** 从教务系统首页 DOM 里读到的菜单名：path -> name（见 JwMenuParser）。 */
    val menuTitles: Map<String, String> = emptyMap(),
    /** 上次成功取数的时间（epoch 毫秒，由平台侧传入；:core 不碰系统时钟）。 */
    val updatedAtEpochMs: Long = 0L,
    /** 上次失败的说明。空串表示上次是成功的。 */
    val lastError: String = "",
    /**
     * 上次刷新是不是因为**教务会话过期**而失败。
     *
     * 界面据此多给一个「去登录」按钮（自动重登没凭据 / 失败时，用户总要有个明确出口）。
     */
    val sessionExpired: Boolean = false,
    val academicYears: List<Int> = emptyList(),
    val currentAcademicTerm: JwAcademicTerm? = null,
    val selectedAcademicTerm: JwAcademicTerm? = null,
    val academicResults: List<JwAcademicResult> = emptyList(),
    /** 新出、还没在成绩页看过的成绩 / 考试安排（见 [JwAcademicWatch]）。看过就清。 */
    val academicFresh: List<JwAcademicChange> = emptyList(),
    /** 上次**尝试**检查成绩/考试更新的时间（成功失败都记）。 */
    val academicCheckAttemptAt: Long = 0L,
    /** 上次**成功**检查的时间；清晨检查节流看它。 */
    val academicCheckSuccessAt: Long = 0L,
    /**
     * 用已保存的密码登录时，学校**明确拒绝**过（密码不对 / 要验证码）。后台检查见到它就不再登录，
     * 等用户自己重新登录；任何一次成功取数都会清掉。和 [sessionExpired] 分开：
     * 会话过期、重登时断网这类情况不该让每天的检查从此停掉。
     */
    val loginRejected: Boolean = false,
) {
    /** 有没有任何可取的数据（决定「我的」页显示空态还是内容）。 */
    val isEmpty: Boolean
        get() = profile == null && grades.isEmpty() && exams.isEmpty()

    /**
     * 成绩页右上角要不要露出登录入口。
     *
     * 用户实测要求：**已经登录（读到过数据）时只保留「刷新」**，不要让「登录」一直占着位置；
     * 只有会话被判过期（[sessionExpired]），或者本机还没有任何成功读取的记录
     * （全新安装 / 刚退出登录）时才显示——刷新失败会走到 [sessionExpired]，那时才提示重新登录。
     *
     * 判定复用现成的 [sessionExpired]（见 HANDOFF 45.1），不另起一套过期判断。
     */
    val showsLoginEntry: Boolean
        get() = sessionExpired || (updatedAtEpochMs == 0L && isEmpty)

    /**
     * 登录入口的文案（两端共用，别各写各的）：
     * - 会话过期 → 「重新登录」；
     * - 从没成功读过数据（全新安装 / 刚退出登录）→ 「登录教务」。
     *
     * 只有 [showsLoginEntry] 为真时才有意义。
     */
    val loginEntryLabel: String
        get() = if (sessionExpired) "重新登录" else "登录教务"
}
