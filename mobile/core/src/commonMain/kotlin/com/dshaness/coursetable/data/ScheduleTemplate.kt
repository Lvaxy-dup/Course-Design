package com.dshaness.coursetable.data

import kotlinx.datetime.LocalTime
import kotlinx.serialization.Serializable

/**
 * 作息时间的「生成参数」。
 *
 * 大部分学校的作息是同一个骨架：上午几节 + 下午几节 + 晚上几节，
 * 每节固定时长，节与节之间小课间，中间某两节之间插一个大课间。
 * 与其让用户一节一节填开始 / 结束时间，不如只问这几个参数，
 * 由 [buildSections] 把整张作息表算出来。
 *
 * 每次大课间的位置是「本段内的第几节之后」，上午 / 下午 / 晚上各自算，
 * 所以设在第 2 节之后，三段都会在自己的第 2 节之后插一次。
 */
@Serializable
data class ScheduleTemplate(
    /** 每节课时长（分钟） */
    val periodMinutes: Int = 45,
    /** 相邻两节之间的小课间（分钟） */
    val shortBreakMinutes: Int = 10,
    /** 大课间放在本段的第几节之后；0 表示不设大课间 */
    val longBreakAfterPeriod: Int = 2,
    /** 大课间时长（分钟） */
    val longBreakMinutes: Int = 20,
    val morningStart: String = "08:00",
    val morningCount: Int = 4,
    val afternoonStart: String = "14:00",
    val afternoonCount: Int = 4,
    /** 晚上第一节开始时间；[eveningCount] 为 0 时忽略 */
    val eveningStart: String = "19:00",
    val eveningCount: Int = 4,
) {

    val totalPeriods: Int get() = morningCount + afternoonCount + eveningCount

    /** 生成的作息表，按上午 / 下午 / 晚上分段。 */
    fun buildSections(): List<GeneratedSection> {
        val sections = mutableListOf<GeneratedSection>()
        var index = 0

        fun section(title: String, start: LocalTime?, count: Int) {
            val from = start ?: return
            if (count <= 0) return
            val periods = mutableListOf<PeriodTime>()
            var cursor = from
            for (i in 1..count) {
                val end = cursor.plusMinutes(periodMinutes)
                index += 1
                periods += PeriodTime(index, cursor.toHHmm(), end.toHHmm())
                cursor = end
                // 最后一节后面不需要课间
                if (i < count) {
                    val gap = if (i == longBreakAfterPeriod) longBreakMinutes else shortBreakMinutes
                    cursor = cursor.plusMinutes(gap)
                }
            }
            sections += GeneratedSection(title, periods)
        }

        section("上午", morningStart.toLocalTimeOrNull(), morningCount)
        section("下午", afternoonStart.toLocalTimeOrNull(), afternoonCount)
        section("晚上", eveningStart.toLocalTimeOrNull(), eveningCount)
        return sections
    }

    fun buildPeriods(): List<PeriodTime> = buildSections().flatMap { it.periods }

    /** 参数不合法的地方，返回空列表表示可以生成。 */
    fun problems(): List<String> {
        val issues = mutableListOf<String>()
        if (periodMinutes !in MIN_PERIOD_MINUTES..MAX_PERIOD_MINUTES) {
            issues += "每节课时长需要在 $MIN_PERIOD_MINUTES~$MAX_PERIOD_MINUTES 分钟之间"
        }
        if (shortBreakMinutes !in 0..MAX_BREAK_MINUTES) {
            issues += "课间需要在 0~$MAX_BREAK_MINUTES 分钟之间"
        }
        if (longBreakAfterPeriod < 0) {
            issues += "大课间的位置不能是负数"
        }
        if (longBreakAfterPeriod > 0 && longBreakMinutes !in 1..MAX_BREAK_MINUTES) {
            issues += "大课间需要在 1~$MAX_BREAK_MINUTES 分钟之间"
        }
        if (morningCount !in 1..MAX_SECTION_PERIODS) {
            issues += "上午节数需要在 1~$MAX_SECTION_PERIODS 之间"
        }
        if (afternoonCount !in 0..MAX_SECTION_PERIODS) {
            issues += "下午节数需要在 0~$MAX_SECTION_PERIODS 之间"
        }
        if (eveningCount !in 0..MAX_SECTION_PERIODS) {
            issues += "晚上节数需要在 0~$MAX_SECTION_PERIODS 之间"
        }
        if (totalPeriods > MAX_TOTAL_PERIODS) {
            issues += "一天最多 $MAX_TOTAL_PERIODS 节"
        }
        if (morningStart.toLocalTimeOrNull() == null) issues += "上午第一节的开始时间格式不对，应该像 08:00"
        if (afternoonCount > 0 && afternoonStart.toLocalTimeOrNull() == null) {
            issues += "下午第一节的开始时间格式不对，应该像 14:00"
        }
        if (eveningCount > 0 && eveningStart.toLocalTimeOrNull() == null) {
            issues += "晚课第一节的开始时间格式不对，应该像 19:00"
        }
        return issues
    }

    /**
     * 上午还没下课，下午第一节就开始了之类的时间冲突。
     * 不阻止生成（有的学校确实会这么排），但值得提醒一句。
     */
    fun warnings(): List<String> {
        val sections = buildSections()
        val messages = mutableListOf<String>()
        for (i in 0 until sections.size - 1) {
            val current = sections[i]
            val next = sections[i + 1]
            val currentEnd = current.periods.lastOrNull()?.endTime ?: continue
            val nextStart = next.periods.firstOrNull()?.startTime ?: continue
            if (nextStart < currentEnd) {
                messages += "${current.title}最后一节 ${currentEnd.toHHmm()} 下课，但${next.title}第一节 " +
                    "${nextStart.toHHmm()} 就开始了"
            }
        }
        return messages
    }

    companion object {
        const val MIN_PERIOD_MINUTES = 20
        const val MAX_PERIOD_MINUTES = 120
        const val MAX_BREAK_MINUTES = 60
        const val MAX_SECTION_PERIODS = 8
        const val MAX_TOTAL_PERIODS = 16

        /**
         * 从现有作息里反推一组参数。
         *
         * 给「这个功能上线之前就已经手动排过作息」的人用，免得打开时看到一堆默认值。
         * 分段靠的是时间间隔：两节之间空 45 分钟以上，基本就是午休或者晚饭，
         * 据此把整天的课切成上午 / 下午 / 晚上。
         */
        fun guessFrom(periods: List<PeriodTime>): ScheduleTemplate {
            val sorted = periods.sortedBy { it.period }
            if (sorted.isEmpty()) return ScheduleTemplate()

            fun gapMinutes(a: PeriodTime, b: PeriodTime): Int? {
                val endA = a.endTime ?: return null
                val startB = b.startTime ?: return null
                return endA.minutesUntil(startB)
            }

            val gaps = sorted.zipWithNext().map { (a, b) -> gapMinutes(a, b) }
            val durations = sorted.mapNotNull { p ->
                val start = p.startTime ?: return@mapNotNull null
                val end = p.endTime ?: return@mapNotNull null
                start.minutesUntil(end).takeIf { it > 0 }
            }

            // 大间隔切段
            val groups = mutableListOf<MutableList<PeriodTime>>()
            groups.add(mutableListOf(sorted.first()))
            gaps.forEachIndexed { index, gap ->
                if (gap != null && gap >= SESSION_SPLIT_MINUTES) groups.add(mutableListOf())
                groups.last().add(sorted[index + 1])
            }
            // 逗号切出来的空段（连续两个大间隔）丢掉
            val sessions = groups.filter { it.isNotEmpty() }

            // 段内的小间隔取众数当课间，最大的那个当大课间
            val innerGaps = sessions.flatMap { session ->
                session.zipWithNext().mapNotNull { (a, b) -> gapMinutes(a, b) }
            }
            val shortBreak = innerGaps
                .filter { it <= MAX_SHORT_BREAK_GUESS }
                .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
            val longBreak = innerGaps.filter { it > MAX_SHORT_BREAK_GUESS }.maxOrNull()

            fun start(index: Int): String = sessions.getOrNull(index)?.first()?.start ?: ""
            fun count(index: Int): Int = sessions.getOrNull(index)?.size ?: 0

            return ScheduleTemplate(
                periodMinutes = durations.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: 45,
                shortBreakMinutes = shortBreak ?: 10,
                longBreakAfterPeriod = if (longBreak != null) 2 else 0,
                longBreakMinutes = longBreak ?: 20,
                morningStart = start(0).ifBlank { "08:00" },
                morningCount = count(0).coerceAtLeast(1),
                afternoonStart = start(1).ifBlank { "14:00" },
                afternoonCount = if (sessions.size >= 2) count(1).coerceAtLeast(1) else 0,
                eveningStart = start(2).ifBlank { "19:00" },
                eveningCount = if (sessions.size >= 3) count(2) else 0,
            )
        }

        /** 间隔超过这个分钟数就当成午休 / 晚饭，用来切上午 / 下午 / 晚上。 */
        private const val SESSION_SPLIT_MINUTES = 45

        /**
         * 段内间隔不超过这个值算小课间，超过就算大课间。
         * 定在 15 是因为大课间常见就是 20 分钟，而小课间一般不超过 15。
         */
        private const val MAX_SHORT_BREAK_GUESS = 15
    }
}

/** 生成结果里的一段（上午 / 下午 / 晚上）。 */
data class GeneratedSection(val title: String, val periods: List<PeriodTime>)
