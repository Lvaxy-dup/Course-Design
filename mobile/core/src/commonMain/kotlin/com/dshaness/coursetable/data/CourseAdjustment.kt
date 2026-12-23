package com.dshaness.coursetable.data

import kotlinx.serialization.Serializable

/**
 * 只改某一周的临时调课 / 停课。
 *
 * 2026-11-11 用户：老师把周三的课调到周五，同学在课表上拖一下就行；**只改这一周**，
 * 自动同步也不能把它覆盖掉。
 *
 * 所以不动 [Course] 本身（学校课表每次同步都会整份换掉），调课单独存在 [TimetableData.adjustments]，
 * 显示 / 提醒 / 小部件取某一周的课时再套上去（[weekLayout]）。
 *
 * 认「原来那节课」用 课程名 + 原星期 + 原起始节 + 第几周——同步后课程 id 会变，
 * 这和导入时保留课程提醒用的是同一把钥匙（[TimetableStore.importCourses]）。
 * 学校后来自己也把这节课改了（那周原位置已经没这节课）→ 这条自动不生效，不会出现两节。
 */
@Serializable
data class CourseAdjustment(
    val week: Int,
    /** 调到哪一周；默认就是原周（旧数据没有这个字段时按原周处理） */
    val toWeek: Int = week,
    val name: String,
    /** 原来的星期（1 = 周一）与起始节 */
    val weekday: Int,
    val startPeriod: Int,
    /** 这一周改到星期几、第几节开始；节数和原来一样。停课时等于原位置 */
    val toWeekday: Int,
    val toStartPeriod: Int,
    /** true = 这一周停课（不显示、不提醒） */
    val cancelled: Boolean = false,
) {
    /** 是不是 [course] 这一节（不看周次）。 */
    fun isFor(course: Course): Boolean =
        name == course.name.trim() && weekday == course.weekday && startPeriod == course.startPeriod

    companion object {
        fun moved(
            source: Course,
            week: Int,
            toWeekday: Int,
            toStartPeriod: Int,
            toWeek: Int = week,
        ) = CourseAdjustment(
            week = week,
            toWeek = toWeek,
            name = source.name.trim(),
            weekday = source.weekday,
            startPeriod = source.startPeriod,
            toWeekday = toWeekday,
            toStartPeriod = toStartPeriod,
        )

        fun cancelled(source: Course, week: Int) = CourseAdjustment(
            week = week,
            toWeek = week,
            name = source.name.trim(),
            weekday = source.weekday,
            startPeriod = source.startPeriod,
            toWeekday = source.weekday,
            toStartPeriod = source.startPeriod,
            cancelled = true,
        )
    }
}

/**
 * 第 [week] 周网格上的一节课。
 *
 * @property course 这一周实际的样子（调过课就是新位置）。
 * @property source 学校课表里原来那节：点开编辑、再拖一次、恢复，认的都是它。
 * @property adjustment 这一周的调课 / 停课；null = 照常上。
 */
data class WeekCourse(
    val course: Course,
    val source: Course,
    val adjustment: CourseAdjustment?,
) {
    val moved: Boolean get() = adjustment != null && !adjustment.cancelled
    val cancelled: Boolean get() = adjustment?.cancelled == true
}

/**
 * @property courses 这一周要画、要提醒的课（调过的已经在新位置；停课的不在里面）。
 * @property vacated 调走 / 停课后空出来的原位置（[WeekCourse.course] 就是原来那节），界面画成虚线框。
 */
data class WeekLayout(
    val courses: List<WeekCourse>,
    val vacated: List<WeekCourse>,
)

/** 学校课表 + 第 [week] 周的调课。 */
fun weekLayout(courses: List<Course>, adjustments: List<CourseAdjustment>, week: Int): WeekLayout {
    val thisWeek = courses.filter { it.inWeek(week) }
    // 从这一周调走的：原位置留虚线；调去同一周的照常画在新位置。
    val leaving = adjustments.filter { it.week == week }.toMutableList()
    // 从别的周调进来的：即使这周原本没有这节课，也要补在新位置。
    val incoming = adjustments.filter { it.toWeek == week && it.week != week }
    if (leaving.isEmpty() && incoming.isEmpty()) {
        return WeekLayout(thisWeek.map { WeekCourse(it, it, null) }, emptyList())
    }
    val shown = ArrayList<WeekCourse>(thisWeek.size + incoming.size)
    val vacated = ArrayList<WeekCourse>()
    for (course in thisWeek) {
        // 一条调课只套在一节课上（同名同时段重复导入两次时，第二节照常显示）
        val index = leaving.indexOfFirst { it.isFor(course) }
        if (index < 0) {
            shown += WeekCourse(course, course, null)
            continue
        }
        val adjustment = leaving.removeAt(index)
        vacated += WeekCourse(course, course, adjustment)
        if (!adjustment.cancelled && adjustment.toWeek == week) {
            shown += WeekCourse(course.atAdjustment(adjustment), course, adjustment)
        }
    }
    for (adjustment in incoming) {
        if (adjustment.cancelled) continue
        val source = courses.firstOrNull { adjustment.isFor(it) } ?: continue
        if (!source.inWeek(adjustment.week)) continue
        shown += WeekCourse(source.atAdjustment(adjustment), source, adjustment)
    }
    return WeekLayout(shown, vacated)
}

private fun Course.atAdjustment(adjustment: CourseAdjustment): Course = copy(
    weekday = adjustment.toWeekday,
    startPeriod = adjustment.toStartPeriod,
    endPeriod = adjustment.toStartPeriod + span - 1,
)

/** 第 [week] 周实际上的课（调课已套用、停课已去掉）。提醒、小部件、今天的课都走这个。 */
fun List<Course>.forWeek(week: Int, adjustments: List<CourseAdjustment>): List<Course> =
    if (adjustments.none { it.week == week || it.toWeek == week }) filter { it.inWeek(week) }
    else weekLayout(this, adjustments, week).courses.map { it.course }

fun TimetableData.weekLayout(week: Int): WeekLayout = weekLayout(courses, adjustments, week)

/** [source] 在第 [week] 周的调课 / 停课；没有返回 null。 */
fun TimetableData.adjustmentFor(source: Course, week: Int): CourseAdjustment? =
    adjustments.firstOrNull { it.isFor(source) && (it.week == week || it.toWeek == week) }

/**
 * 把 [source] 第 [week] 周拖到「星期 [toWeekday] 第 [toStartPeriod] 节开始」会和哪节课撞上；
 * 不撞返回 null。只比这一周真实在上的课（调走的原位置是空的，可以放）。
 */
fun TimetableData.moveBlocker(
    source: Course,
    week: Int,
    toWeekday: Int,
    toStartPeriod: Int,
    toWeek: Int = week,
): Course? {
    val toEnd = toStartPeriod + source.span - 1
    return weekLayout(toWeek).courses.firstOrNull { other ->
        // 同周检查时排除自己原来那节；跨周时目标周里同名的正常课也算占用。
        (toWeek != week || other.source.id != source.id) &&
            other.course.weekday == toWeekday &&
            other.course.startPeriod <= toEnd &&
            other.course.endPeriod >= toStartPeriod
    }?.course
}

object CourseAdjustmentText {
    private val WEEKDAYS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

    /** 「周五 3–4节」 */
    fun slot(weekday: Int, startPeriod: Int, endPeriod: Int): String {
        val day = WEEKDAYS.getOrNull(weekday - 1) ?: "周?"
        return if (endPeriod <= startPeriod) day + " " + startPeriod + "节"
        else day + " " + startPeriod + "–" + endPeriod + "节"
    }

    /** 调课后的位置，「周五 3–4节」 */
    fun target(source: Course, adjustment: CourseAdjustment): String =
        slot(adjustment.toWeekday, adjustment.toStartPeriod, adjustment.toStartPeriod + source.span - 1)

    /** 原来的位置 */
    fun origin(source: Course): String = slot(source.weekday, source.startPeriod, source.endPeriod)

    /** 「周三 1–2节 → 周五 3–4节」；停课是「周三 1–2节 停课」 */
    fun summary(source: Course, adjustment: CourseAdjustment): String = when {
        adjustment.cancelled -> origin(source) + " 停课"
        adjustment.week == adjustment.toWeek -> origin(source) + " → " + target(source, adjustment)
        else -> "第" + adjustment.week + "周 " + origin(source) + " → 第" +
            adjustment.toWeek + "周 " + target(source, adjustment)
    }
}

/** 两节课在调课眼里是不是「同一节」：课程名 + 星期 + 起始节相同。 */
internal fun Course.sameSlotAs(other: Course): Boolean =
    name.trim() == other.name.trim() && weekday == other.weekday && startPeriod == other.startPeriod

internal fun TimetableData.withWeekAdjustment(
    source: Course, week: Int, adjustment: CourseAdjustment?, alsoRestoreTargetWeek: Boolean = false,
): TimetableData {
    val rest = adjustments.filterNot {
        it.isFor(source) && (it.week == week || (adjustment == null && alsoRestoreTargetWeek && it.toWeek == week))
    }
    return copy(adjustments = if (adjustment == null) rest else rest + adjustment)
}
