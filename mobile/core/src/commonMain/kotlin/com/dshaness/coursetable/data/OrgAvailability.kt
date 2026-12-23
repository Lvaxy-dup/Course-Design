package com.dshaness.coursetable.data

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.daysUntil
import kotlin.math.floor

/** 一天里被切成两段：上午（12:00 前）和下午（12:00 起，含 18:00 后的晚课）。 */
enum class DayPart(val label: String) {
    Morning("上午"),
    Afternoon("下午"),
}

/**
 * 一个「星期几 + 上午/下午」格子里谁有课。
 *
 * [memberNames] 已经去重、保持传入顺序；为空时界面显示「无人有课」。
 */
data class AvailabilityCell(
    val weekday: Int,
    val part: DayPart,
    val memberNames: List<String>,
) {
    val busy: Boolean get() = memberNames.isNotEmpty()

    /** 草图上的写法：「张三、李四有课」/「无人有课」。 */
    val text: String
        get() = if (memberNames.isEmpty()) "无人有课" else memberNames.joinToString("、") + "有课"
}

/** 可用性表的一行：周一…周日，各带上午/下午两个格子。 */
data class AvailabilityRow(
    val weekday: Int,
    val label: String,
    val morning: AvailabilityCell,
    val afternoon: AvailabilityCell,
)

/** 参与可用性聚合的人：我，或扫进来的成员。课程模型复用 [Course]。 */
data class AvailabilityMember(
    val name: String,
    val courses: List<Course>,
    /** 该成员作息里每节的开始时间（下标 0 = 第 1 节）；空表示不知道，走兜底。 */
    val periodStarts: List<String> = emptyList(),
)

/**
 * 「一周可用性」聚合（两端共用，纯逻辑）。
 *
 * 规则（用户 2026-10 给的草图）：
 * - 7 行 = 周一…周日；2 列 = 上午 / 下午；
 * - 每格列出**这个时间段有课的成员**：多人写「张三、李四有课」，没人写「无人有课」；
 * - 上午 / 下午按 [PeriodTime] 的**开始时间**切：12:00 前算上午，12:00 及以后算下午；
 *   **18:00 后的晚课也先归入下午**（用户明确说先这样，以后要加「晚上」列再改）；
 * - 一门课跨过 12:00 时按**开始时间**归类（例如 11:15 开始的第 5 节算上午），
 *   不把同一门课同时算进两列——这样和课表格子的观感一致；
 * - 表格是「任意一周」的通用可用性，所以不按 [Course.weeks] 过滤（所有课都算有课）。
 */
object OrgAvailability {

    fun currentWeek(semester: Semester, epochMs: Long): Int = semester.weekOf(
        Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.of("Asia/Shanghai")).date,
    )?.coerceIn(1, semester.totalWeeks.coerceAtLeast(1)) ?: 1

    /** 以我的所选周的真实日期对齐各成员；学期外不夹到首末周，避免虚构有课。 */
    fun tableForWeek(org: Organization, mine: TimetableData, myName: String, week: Int): List<AvailabilityRow> {
        val monday = mine.semester.mondayOfWeek(week)
        val members = listOf(AvailabilityMember(myName, mine.courses.forWeek(week, mine.adjustments), periodStarts(mine.semester.periods))) +
            org.members.map { member ->
                val start = member.semesterStart.toLocalDateOrNull()
                val aligned = if (monday != null && start != null) floor(start.daysUntil(monday) / 7.0).toInt() + 1 else week
                val last = member.totalWeeks.takeIf { it > 0 } ?: mine.semester.totalWeeks
                AvailabilityMember(member.name, member.courses.filter { aligned in 1..last && it.inWeek(aligned) }, member.periodStarts)
            }
        return table(members, mine.semester.periods)
    }

    val WEEKDAY_LABELS: List<String> = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

    /** 12:00 起算下午（分钟数）。 */
    const val MORNING_END_MINUTES = 12 * 60

    /**
     * 单看一个开始时间属于上午还是下午。
     *
     * 解析不出来时按上午处理（宁可多算「有课」，也不要漏人）。
     * 18:00 及以后同样返回 [DayPart.Afternoon]。
     */
    fun dayPartOf(startTime: String?): DayPart {
        val minutes = parseHHmm(startTime) ?: return DayPart.Morning
        return if (minutes < MORNING_END_MINUTES) DayPart.Morning else DayPart.Afternoon
    }

    /**
     * 一门课属于哪一格。
     *
     * 取成员自己作息里该节的开始时间；成员没带作息时用 [fallbackPeriods]（对方/本机的）；
     * 两者都没有时按节次兜底：1–5 节上午、6 节起下午（常见作息的分界，仅在数据缺失时使用）。
     */
    fun dayPartOfCourse(
        course: Course,
        periodStarts: List<String>,
        fallbackPeriods: List<PeriodTime> = emptyList(),
    ): DayPart {
        val fromMember = periodStarts.getOrNull(course.startPeriod - 1).orEmpty()
        if (fromMember.isNotBlank()) return dayPartOf(fromMember)
        val fromFallback = fallbackPeriods.firstOrNull { it.period == course.startPeriod }?.start.orEmpty()
        if (fromFallback.isNotBlank()) return dayPartOf(fromFallback)
        // 兜底：没有作息时间可用时，按常见作息把 1–5 节当上午。
        return if (course.startPeriod <= 5) DayPart.Morning else DayPart.Afternoon
    }

    /** 把一份作息表摊成「下标 = 第几节 - 1」的开始时间数组。 */
    fun periodStarts(periods: List<PeriodTime>): List<String> {
        val max = periods.maxOfOrNull { it.period } ?: 0
        if (max <= 0) return emptyList()
        return (1..max).map { period ->
            periods.firstOrNull { it.period == period }?.start.orEmpty()
        }
    }

    /**
     * 聚合整张表：7 行 × 2 列。
     *
     * [members] 的先后顺序就是每格名字的顺序（「我」放在最前面）。
     */
    fun table(
        members: List<AvailabilityMember>,
        fallbackPeriods: List<PeriodTime> = emptyList(),
    ): List<AvailabilityRow> = (1..7).map { weekday ->
        val morning = mutableListOf<String>()
        val afternoon = mutableListOf<String>()
        members.forEach { member ->
            val name = member.name.trim()
            if (name.isEmpty()) return@forEach
            // 同一个人同一格只出现一次（一周有两门课都排在上午时别写两遍名字）
            val parts = member.courses
                .filter { it.weekday == weekday }
                .map { dayPartOfCourse(it, member.periodStarts, fallbackPeriods) }
                .toSet()
            if (DayPart.Morning in parts && name !in morning) morning += name
            if (DayPart.Afternoon in parts && name !in afternoon) afternoon += name
        }
        AvailabilityRow(
            weekday = weekday,
            label = WEEKDAY_LABELS[weekday - 1],
            morning = AvailabilityCell(weekday, DayPart.Morning, morning),
            afternoon = AvailabilityCell(weekday, DayPart.Afternoon, afternoon),
        )
    }

    private fun parseHHmm(raw: String?): Int? {
        val text = raw?.trim().orEmpty()
        if (text.length < 4) return null
        val colon = text.indexOf(':')
        if (colon <= 0) return null
        val hour = text.substring(0, colon).toIntOrNull() ?: return null
        val minute = text.substring(colon + 1, minOf(colon + 3, text.length)).toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour * 60 + minute
    }
}
