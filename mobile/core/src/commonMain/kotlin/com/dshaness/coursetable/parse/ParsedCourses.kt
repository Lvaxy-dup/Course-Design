package com.dshaness.coursetable.parse

import com.dshaness.coursetable.data.Course

/** 一次解析的产物：课程 + 过程中攒下的提示。 */
data class ParsedCourses(
    val courses: List<Course>,
    val warnings: List<String> = emptyList(),
    val pageCount: Int = 0,
) {
    val isEmpty: Boolean get() = courses.isEmpty()
}

/** 解析结果。PDF 和教务系统两条路都产出这个，后面走同一套预览 / 导入流程。 */
typealias PdfParseResult = ParsedCourses

/**
 * 把用户粘贴的整段课表文字解析成和 PDF 一样的结果形状
 * （[ParsedCourses]），这样两条导入路径能共用同一套预览 / 追加 / 覆盖流程——
 * 界面那边不用为「文本导入」再写一遍。
 */
fun parsePastedText(text: String): ParsedCourses {
    val courses = CourseParser.parseFreeText(text)
    val warnings = if (courses.isEmpty()) {
        listOf("这段文字里没认出课程，确认一下是从课表页面上整段复制的（要有「星期一」这类字样）")
    } else {
        emptyList()
    }
    return ParsedCourses(courses = courses, warnings = warnings, pageCount = 0)
}
