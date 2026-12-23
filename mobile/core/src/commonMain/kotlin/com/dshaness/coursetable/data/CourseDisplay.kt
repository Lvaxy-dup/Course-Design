package com.dshaness.coursetable.data

/**
 * 课程详情 / 编辑弹层的显示兜底（安卓 + iOS 共用）。
 *
 * 用户反馈过「有的课点开是空白页」：导入或旧数据里课程名/教师/教室/周次可能为空。
 * 界面不能因为这些字段为空就整块空白；统一用「未命名课程」「未填写」「每周」补上，
 * 并且整页永远挂一个只读摘要，保证点开一定有内容。
 */
object CourseDisplay {

    const val UNFILLED = "未填写"
    const val UNNAMED = "未命名课程"

    private val WEEKDAYS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

    /** 课程名兜底：空课程名也要有一个可读标题。 */
    fun title(course: Course): String = course.name.trim().ifBlank { UNNAMED }

    /** 任意字段兜底。 */
    fun value(text: String): String = text.trim().ifBlank { UNFILLED }

    /** 星期几；非法值给「未填写」。 */
    fun weekday(course: Course): String = WEEKDAYS.getOrNull(course.weekday - 1) ?: UNFILLED

    /** 节次；起止不合法时至少显示一个可读值。 */
    fun periods(course: Course): String {
        val start = course.startPeriod.coerceAtLeast(1)
        val end = course.endPeriod.coerceAtLeast(start)
        return if (start == end) "第" + start + "节" else "第" + start + "-" + end + "节"
    }

    /** 周次：空集合 = 每周；原文为空也能显示。 */
    fun weeks(course: Course): String =
        if (course.weeks.isEmpty() && course.weeksText.isBlank()) "每周" else course.weeksLabel

    /** 一行摘要：星期 + 节次。 */
    fun whenLabel(course: Course): String = weekday(course) + " " + periods(course)
}
