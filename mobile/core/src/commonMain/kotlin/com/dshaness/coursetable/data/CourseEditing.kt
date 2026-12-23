package com.dshaness.coursetable.data

import com.dshaness.coursetable.parse.CourseParser

/**
 * 编辑课程要用的两个小助手。
 *
 * 为什么单独一个文件：它们要用 [CourseParser]（把「1-16周(单)」这种文本解析成周次集合），
 * 所以是 data → parse 的引用；而 `Course` 本身在 Model.kt 里、不应该被塞进这层依赖。
 *
 * 为什么需要它们：Swift 用不了 Kotlin 的**默认参数**（会变成必须全传的 `doCopy`），
 * 所以「新建一节课」「按界面字段拼一节课」这两件事得由 core 出接口，
 * 否则 iOS 那边要把 `Course` 的 11 个字段全列一遍。
 */

/**
 * 新建一节课，id 在这里生成。
 *
 * 名字别叫 `newCourse`：ObjC 里 `new` 前缀是保留的，Kotlin/Native 会把它导成
 * `doNewCourse(...)`，Swift 侧看着莫名其妙。
 */
fun blankCourse(weekday: Int, startPeriod: Int): Course =
    blankCourse(weekday = weekday, startPeriod = startPeriod, endPeriod = startPeriod)

/** 新建一节课（指定起止节次）。Swift 用不了默认参数，所以给两个重载。 */
fun blankCourse(weekday: Int, startPeriod: Int, endPeriod: Int): Course = Course(
    id = randomUuid(),
    name = "",
    weekday = weekday,
    startPeriod = startPeriod,
    endPeriod = endPeriod.coerceAtLeast(startPeriod),
)

/**
 * 用编辑弹窗里的字段拼出要保存的课程。
 *
 * 周次文本在这里解析成周次集合（[CourseParser.parseWeeks]），
 * 省得 Swift 那边去接 `List<Int>`。id / note / 其他没传的字段保持不变。
 */
fun Course.withEdits(
    name: String,
    teacher: String,
    location: String,
    weekday: Int,
    startPeriod: Int,
    endPeriod: Int,
    weeksText: String,
    colorIndex: Int,
    reminderMinutes: Int = -1,
    reminderNote: String = "",
): Course {
    val trimmedWeeks = weeksText.trim()
    return copy(
        name = name.trim(),
        teacher = teacher.trim(),
        location = location.trim(),
        weekday = weekday,
        startPeriod = startPeriod,
        endPeriod = endPeriod.coerceAtLeast(startPeriod),
        weeks = CourseParser.parseWeeks(trimmedWeeks),
        weeksText = trimmedWeeks,
        colorIndex = colorIndex,
        reminderMinutes = reminderMinutes.coerceIn(-1, 120),
        reminderNote = reminderNote.trim().take(80),
    )
}
