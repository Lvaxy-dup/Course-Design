package com.dshaness.coursetable.data

import kotlin.math.floor
import kotlin.random.Random
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable

/**
 * 课表里的一个方块：某门课在「星期几、第几节到第几节、哪些周」上课。
 *
 * 同一门课如果一周上两次，就是两个 [Course]（共享 [name]），
 * 这样点击、编辑、删除都以「时段」为单位，跟用户在课表上看到的格子一一对应。
 */
@Serializable
data class Course(
    val id: String = randomUuid(),
    val name: String,
    val teacher: String = "",
    val location: String = "",
    /** 1 = 周一 … 7 = 周日 */
    val weekday: Int = 1,
    /** 起始节次，从 1 开始 */
    val startPeriod: Int = 1,
    /** 结束节次（含） */
    val endPeriod: Int = 1,
    /** 上课周次集合，空集合表示「每周都上」 */
    val weeks: List<Int> = emptyList(),
    /** 原始周次文本，如 "1-3周,6-9周"，用于原样回显 */
    val weeksText: String = "",
    /** 手动指定的配色序号，-1 表示按课程名自动分配 */
    val colorIndex: Int = -1,
    val note: String = "",
    /** 这门课的提醒覆盖：-1 = 用全局设置，0 = 这门课不提醒，>0 = 单独提前分钟数 */
    val reminderMinutes: Int = -1,
    /** 提醒正文里追加的自定义信息，比如「带实验报告」 */
    val reminderNote: String = "",
) {
    val span: Int get() = (endPeriod - startPeriod + 1).coerceAtLeast(1)

    fun inWeek(week: Int): Boolean = weeks.isEmpty() || week in weeks

    val periodText: String
        get() = if (startPeriod == endPeriod) "第${startPeriod}节" else "第$startPeriod-${endPeriod}节"

    val weeksLabel: String
        get() = weeksText.ifBlank { if (weeks.isEmpty()) "每周" else formatWeeks(weeks) }

    companion object {
        /** 把 [1,2,3,6,7] 压缩成 "1-3,6-7周" */
        fun formatWeeks(weeks: List<Int>): String {
            if (weeks.isEmpty()) return "每周"
            val sorted = weeks.distinct().sorted()
            val sb = StringBuilder()
            var start = sorted.first()
            var prev = start
            for (w in sorted.drop(1)) {
                if (w == prev + 1) {
                    prev = w
                } else {
                    if (sb.isNotEmpty()) sb.append(',')
                    sb.append(if (start == prev) "$start" else "$start-$prev")
                    start = w
                    prev = w
                }
            }
            if (sb.isNotEmpty()) sb.append(',')
            sb.append(if (start == prev) "$start" else "$start-$prev")
            return "${sb}周"
        }
    }
}

/**
 * 只有周次、没有固定星期/节次的安排（集中实践、军训、认知实习等）。
 *
 * 这类课不能为了塞进网格而编成「每周固定课」，也不能直接丢掉；保留课程名、
 * 教师和准确周次，由界面单独提示「时间待确认」。
 */
@Serializable
data class WeekOnlyCourse(
    val name: String,
    val teacher: String = "",
    val location: String = "",
    /** 准确周次；空集合表示学校没有给出可解析周次，不等于「每周」 */
    val weeks: List<Int> = emptyList(),
    val weeksText: String = "",
    /** 学校给的课程性质/备注，例如「集中实践」 */
    val note: String = "",
) {
    val weeksLabel: String
        get() = weeksText.ifBlank {
            if (weeks.isEmpty()) "周次待确认" else Course.formatWeeks(weeks)
        }
}

/**
 * 网格最多排到第几节。防的是一份解析歪了的课表（比如 endPeriod 被读成 999）
 * 把网格撑到几百行。正常教务系统的课表不会超过这个数。
 */
const val MAX_GRID_PERIOD = 20

/** 某一节课的上下课时间，形如 "08:00" / "08:45"。 */
@Serializable
data class PeriodTime(
    val period: Int,
    val start: String,
    val end: String,
) {
    val startTime: LocalTime? get() = start.toLocalTimeOrNull()
    val endTime: LocalTime? get() = end.toLocalTimeOrNull()
}

private const val DEFAULT_SEMESTER_START = "2026-09-07"

@Serializable
data class Semester(
    val name: String = "本学期",
    /** 第一周周一的日期，ISO 格式 yyyy-MM-dd；空串表示未设置 */
    val startDate: String = DEFAULT_SEMESTER_START,
    val totalWeeks: Int = 20,
    val periods: List<PeriodTime> = DEFAULT_PERIODS,
    val showWeekend: Boolean = true,
    /** 课表里是否显示晚间节次 */
    val showEvening: Boolean = true,
    /** 旧版本未记录来源，已有的非默认日期按手动设置保留。 */
    val startDateManuallySet: Boolean = startDate.isNotBlank() && startDate != DEFAULT_SEMESTER_START,
) {
    val startMonday: LocalDate? get() = startDate.toLocalDateOrNull()

    val validPeriods: List<PeriodTime> get() = periods.sortedBy { it.period }

    val maxPeriod: Int get() = validPeriods.maxOfOrNull { it.period } ?: 12

    /**
     * 晚课从第几节开始。当天第一节在 18:00 之后开始的，就当成晚课。
     * 用时间反推而不是存一个下标，是因为手动改过作息的人也应该是这个规则。
     */
    val firstEveningPeriod: Int?
        get() = validPeriods
            .firstOrNull { (it.startTime?.hour ?: 0) >= EVENING_START_HOUR }
            ?.period

    /** 课表当前实际显示出来的节次。 */
    val visiblePeriods: List<PeriodTime>
        get() {
            if (showEvening) return validPeriods
            val boundary = firstEveningPeriod ?: return validPeriods
            return validPeriods.filter { it.period < boundary }
        }

    /**
     * 课表网格实际要排的节次：作息表里该显示的节次（[visiblePeriods]），
     * **再加上被课程占到的、更靠后的节次**。
     *
     * 为什么需要这一步：导入进来的课表可能排到作息表之外——样本里作息只定义到第 8 节，
     * 而教务系统的课排到 8-10 节。只按作息排的话，这块课会画到网格背景外面去
     * （第 8 节以下是一片空白，课程方块悬在那儿）。
     *
     * 补出来的节次只有序号、没有上下课时间（界面上就是「9」后面不跟时间）。
     *
     * 传**全部**课程而不是本周的课程：网格高度要在一周周翻的时候保持稳定，
     * 否则翻一周行高就跳一次。
     */
    fun gridPeriods(courses: List<Course>): List<PeriodTime> {
        val base = visiblePeriods
        val last = base.lastOrNull()?.period ?: 0
        val needed = (courses.maxOfOrNull { it.endPeriod } ?: 0).coerceAtMost(MAX_GRID_PERIOD)
        if (needed <= last) return base
        return base + (last + 1..needed).map { PeriodTime(period = it, start = "", end = "") }
    }

    /** 今天属于第几周；未设置开学日期或超出总周数时返回 null。 */
    fun weekOf(date: LocalDate): Int? {
        val monday = startMonday ?: return null
        val days = monday.daysUntil(date)
        val week = floor(days / 7.0).toInt() + 1
        return week.takeIf { it in 1..totalWeeks }
    }

    /** 第 [week] 周的周一日期。 */
    fun mondayOfWeek(week: Int): LocalDate? =
        startMonday?.plus(DatePeriod(days = (week - 1) * 7))

    companion object {
        /** 18:00 之后开始的节次算晚课 */
        const val EVENING_START_HOUR = 18

        /**
         * 默认作息：**用户学校现行的 12 节作息**（2026-10-15 由用户提供并替换，
         * 原来是"常见国内高校作息"的占位值）。用户仍可在导入页/设置里改。
         *
         * 注意：改这里只影响**没有自定义过作息的设备**（新装、或恢复默认之后）；
         * 已经导入并保存过作息的老设备不会被改动。
         */
        val DEFAULT_PERIODS: List<PeriodTime> = listOf(
            PeriodTime(1, "08:00", "08:40"),
            PeriodTime(2, "08:45", "09:25"),
            PeriodTime(3, "09:45", "10:25"),
            PeriodTime(4, "10:30", "11:10"),
            PeriodTime(5, "11:15", "11:55"),
            PeriodTime(6, "14:00", "14:40"),
            PeriodTime(7, "14:45", "15:25"),
            PeriodTime(8, "15:45", "16:25"),
            PeriodTime(9, "16:30", "17:10"),
            PeriodTime(10, "17:15", "17:55"),
            PeriodTime(11, "19:00", "19:40"),
            PeriodTime(12, "19:45", "20:25"),
        )
    }
}

/**
 * 深浅色偏好。
 *
 * 存储里是 `Boolean?`（null = 跟随系统），但**可空布尔到 Swift 很别扭**
 * （会变成装箱的 `KotlinBoolean?`），所以给界面一个枚举入口，见
 * `TimetableStore.setThemeMode`。
 */
enum class ThemeMode { System, Light, Dark }

/** 课程色饱和度（HSL 百分点）的取值边界。0 = 设计稿原色，越大越「有色」。 */
const val COURSE_SATURATION_MIN = 0
const val COURSE_SATURATION_MAX = 40
const val COURSE_SATURATION_DEFAULT = 16

@Serializable
data class AppSettings(
    /** Material You 动态取色（Android 12+ 才有） */
    val dynamicColor: Boolean = true,
    /** null = 跟随系统 */
    val darkMode: Boolean? = null,
    /** 上课前多少分钟提醒，0 表示不提醒；默认半小时 */
    val reminderMinutes: Int = 30,
    /**
     * 连续课程不提醒：上一门课的结束节次 + 1 正好是下一门的开始节次时，跳过下一门
     * （例如 6-7 后紧接着 8-10）。
     */
    val skipBackToBackReminders: Boolean = false,
    /** 老数据只迁移一次「默认 10 → 30」；用户后来自己选的 10 不会被反复改 */
    val reminderDefaultMigrated: Boolean = false,
    val widgetShowTeacher: Boolean = true,
    val widgetShowLocation: Boolean = true,
    /** 「快速生成作息时间」上次用的参数，下次打开直接带出来 */
    val scheduleTemplate: ScheduleTemplate = ScheduleTemplate(),
    /** 课表每格的行高（dp）。0 = 自动撑满：按当前显示的节数把一屏排满 */
    val gridRowHeight: Int = 0,
    /** 课表每列的列宽（dp）。0 = 自动等分：按屏幕宽度平分给 7 天 */
    val gridColumnWidth: Int = 0,
    /**
     * 课程色饱和度的调节量（HSL 饱和度百分点）。0 = 设计稿原色，默认 16。
     * CoursePalettes.courseColorsFor 会把这个增量套到那 6 组课程色上（两端共用）。
     */
    val courseSaturation: Int = COURSE_SATURATION_DEFAULT,
    /**
     * 课表背景图的文件名（存放在 filesDir 下）。空串表示没设置。
     * 选图时会把图片复制进应用目录，这样不依赖相册的临时授权。
     */
    val backgroundImage: String = "",
    /** 背景模糊半径（dp），0 = 不模糊 */
    val backgroundBlur: Int = 0,
    /** 顶栏问候语，用户可以自己改 */
    val greeting: String = "你好",
    /**
     * 教务系统地址。各校域名不同，所以做成可配置的；
     * 默认填的是「正方教务系统」常见形态，用户按自己学校改。
     */
    val jwBaseUrl: String = "http://jw.example.invalid",
    /**
     * 「记住账号密码，自动登录」。**默认关闭**，用户勾了才存。
     *
     * 这里只存这个开关本身；账号密码走平台的安全存储（安卓是 Keystore 密钥 +
     * AES/GCM 加密文件，iOS 是 Keychain），**绝不进这份 JSON**。
     */
    val jwAutoLogin: Boolean = false,
    /**
     * 教务导入上次用的落地方式："append" / "replace"。
     * 空串 = 还没选过（第一次导入时要问用户选追加还是覆盖）。
     * 用字符串而不是 `Boolean?` 是为了到 Swift 的桥接简单，取值见 [JwImportMode]。
     */
    val jwLastImportMode: String = "",
    /**
     * 「登录一次之后课表自动同步」的总开关，**默认开**。
     *
     * 只表示用户允许自动同步；真正会不会跑还要同时满足
     * 「勾过记住账号密码」+「成功导入过至少一次」+「本机有对应地址的凭据」，
     * 见 [JwAutoSync.isEligible]。任一条不满足就绝不自动登录。
     */
    val jwAutoSync: Boolean = true,
    /**
     * 上次**成功**自动同步课表的时间（epoch 毫秒），0 = 从没成功过。
     * 设置页显示「上次自动同步时间」用它，节流**不**看它。
     */
    val jwLastAutoSyncAt: Long = 0L,
    /**
     * 上次**尝试**自动同步的时间（epoch 毫秒，成功失败都记）。节流只看这个：
     * 失败之后要等过了间隔 / 跨天才再试，避免每次进前台都去登录（正方会锁账号）。
     */
    val jwLastAutoSyncAttemptAt: Long = 0L,
    /**
     * 「成绩/考试更新通知」，**默认开**：每天清晨后台查一次，有新出的考试安排或成绩就发一条静音通知。
     *
     * 和 [jwAutoSync] 一样只是用户许可：没勾「记住账号密码」、没有凭据、上次登录已失败时
     * 一概不在后台登录（见 [JwAcademicWatch.isEligible]）。
     */
    val jwAcademicNotify: Boolean = true,
    /**
     * 按班级导入好友/成员课表时，上次用的筛选（学年/学期/院系/年级/专业/校区）。
     * 存的是 [com.dshaness.coursetable.jw.JwClassQuery.encoded]，空串 = 还没导入过。
     * 只为下次打开导入页自动带出上次的选择、少点几下；不影响任何同步逻辑。
     */
    val jwLastClassQuery: String = "",
    /**
     * 首次打开的新手引导看过没有。新装默认 false；老版本升级上来的数据没有这个字段，
     * [TimetableStore] 读取时直接记成看过，不打扰已经在用的人。设置里可以「再看一遍」。
     */
    val onboardingDone: Boolean = false,
) {
    /**
     * 深浅色的枚举视图。存储里是 [darkMode]（`Boolean?`，null = 跟随系统），
     * 但**可空布尔到 Swift 很别扭**（装箱的 `KotlinBoolean?`），所以给界面留一个枚举出口。
     * 写在类体里而不是构造参数里 → 不参与序列化，JSON 里不会多出字段。
     */
    val themeMode: ThemeMode
        get() = when (darkMode) {
            null -> ThemeMode.System
            true -> ThemeMode.Dark
            false -> ThemeMode.Light
        }
}

@Serializable
data class TimetableData(
    val semester: Semester = Semester(),
    val courses: List<Course> = emptyList(),
    val settings: AppSettings = AppSettings(),
    /** 看班级/好友课表时，只有周次、没有固定时段的安排；不进网格。 */
    val timeUnconfirmed: List<WeekOnlyCourse> = emptyList(),
    /** 只改某一周的调课 / 停课（见 CourseAdjustment.kt）。和学校课表分开存，同步不覆盖。 */
    val adjustments: List<CourseAdjustment> = emptyList(),
)


fun String.toLocalDateOrNull(): LocalDate? =
    runCatching { LocalDate.parse(this) }.getOrNull()

fun String.toLocalTimeOrNull(): LocalTime? =
    runCatching { LocalTime.parse(this) }.getOrNull()

fun LocalDate.toIsoString(): String = toString()

/** 1=周一 … 7=周日 */
fun LocalDate.weekdayIndex(): Int = dayOfWeek.isoDayNumber

fun LocalTime.toHHmm(): String =
    hour.toString().padStart(2, '0') + ":" + minute.toString().padStart(2, '0')

/**
 * A well-formed random (v4) UUID string.
 *
 * Hand-written instead of `java.util.UUID` (JVM-only) or `kotlin.uuid.Uuid` (still experimental),
 * so this file stays free of platform APIs and needs no opt-in. The output shape is identical to
 * `UUID.randomUUID().toString()`, which matters because these ids are persisted in timetable.json.
 */
/** 生成课程 id。改成 internal 是因为新建课程的助手在另一个文件里（CourseEditing.kt）。 */
internal fun randomUuid(): String {
    val bytes = ByteArray(16)
    Random.nextBytes(bytes)
    // Version 4 (random) and the RFC 4122 variant, so the string is a valid UUID.
    bytes[6] = ((bytes[6].toInt() and 0x0F) or 0x40).toByte()
    bytes[8] = ((bytes[8].toInt() and 0x3F) or 0x80).toByte()
    val hex = "0123456789abcdef"
    val sb = StringBuilder(36)
    for (i in bytes.indices) {
        if (i == 4 || i == 6 || i == 8 || i == 10) sb.append('-')
        val value = bytes[i].toInt() and 0xFF
        sb.append(hex[value shr 4]).append(hex[value and 0x0F])
    }
    return sb.toString()
}
