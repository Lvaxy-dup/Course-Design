package com.dshaness.coursetable.assistant

enum class AssistantShortcut(val label: String) {
    Timetable("查看课表"), Grades("查看成绩页"), Rooms("打开空闲教室"),
    Evaluation("去完成评教"), Selection("打开选课助手"), Charging("查看充电桩"),
}

fun List<ChatStep>.assistantShortcuts(): List<AssistantShortcut> =
    filter { it.type == "tool_end" && it.ok == true }.mapNotNull {
        when (it.name) {
            "get_my_courses", "adjust_course_schedule" -> AssistantShortcut.Timetable
            "get_grades", "get_exams", "get_academic_ranking" -> AssistantShortcut.Grades
            "find_free_rooms" -> AssistantShortcut.Rooms
            "get_teaching_evaluations" -> AssistantShortcut.Evaluation
            "query_course_selection" -> AssistantShortcut.Selection
            "get_charging_status" -> AssistantShortcut.Charging
            else -> null
        }
    }.distinct()
