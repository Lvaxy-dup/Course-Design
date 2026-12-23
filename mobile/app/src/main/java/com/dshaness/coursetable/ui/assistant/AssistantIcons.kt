package com.dshaness.coursetable.ui.assistant

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import com.dshaness.coursetable.ui.theme.LucideIconGeometry as L

/**
 * 助手页统一用 Lucide 线稿（形状在 :core [L]，两端一份）。
 * 只打包用到的图标；描边默认按 Lucide 原设计 2，过程时间线这类小图标用细一点的 1.75。
 */
internal object AssistantIcons {
    private val cache = HashMap<String, ImageVector>()

    fun of(path: String, stroke: Float = L.STROKE): ImageVector = cache.getOrPut("$stroke|$path") {
        ImageVector.Builder("lucide", 24.dp, 24.dp, 24f, 24f).addPath(
            addPathNodes(path), fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = stroke,
            strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        ).build()
    }

    /** 实心版（停止键里的方块）。 */
    private fun filled(path: String): ImageVector = cache.getOrPut("fill|$path") {
        ImageVector.Builder("lucide-fill", 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()
    }

    val History get() = of(L.HISTORY)
    val NewChat get() = of(L.NEW_CHAT)
    val Capabilities get() = of(L.CAPABILITIES)
    val More get() = of(L.MORE)
    val Close get() = of(L.CLOSE)
    val Search get() = of(L.SEARCH)
    val Plus get() = of(L.PLUS)
    val Rename get() = of(L.RENAME)
    val Delete get() = of(L.DELETE)
    val Refresh get() = of(L.REFRESH)
    val Retry get() = of(L.RETRY)
    val ChevronDown get() = of(L.CHEVRON_DOWN)
    val ChevronUp get() = of(L.CHEVRON_UP)
    val ChevronRight get() = of(L.CHEVRON_RIGHT)
    val ArrowUpRight get() = of(L.ARROW_UP_RIGHT)
    val ArrowDown get() = of(L.ARROW_DOWN)
    val Send get() = of(L.SEND, 2.4f)
    val Stop get() = filled("M 7 5 L 17 5 C 18.105 5 19 5.895 19 7 L 19 17 C 19 18.105 18.105 19 17 19 L 7 19 C 5.895 19 5 18.105 5 17 L 5 7 C 5 5.895 5.895 5 7 5 Z")
    val Sparkles get() = of(L.SPARKLES, 1.75f)
    val Copy get() = of(L.COPY)
    val Check get() = of(L.CHECK)
    val ThumbUp get() = of(L.THUMB_UP)
    val ThumbDown get() = of(L.THUMB_DOWN)
    val StepDone get() = of(L.STEP_DONE, 1.75f)
    val StepFailed get() = of(L.STEP_FAILED, 1.75f)
    val Alert get() = of(L.ALERT)
    val Source get() = of(L.SOURCE, 1.75f)
    val Shield get() = of(L.SHIELD)
    val LogIn get() = of(L.LOG_IN)
    val Conversation get() = of(L.CONVERSATION)
    val Lock get() = of(L.LOCK)
    val Handbook get() = of(L.HANDBOOK)
    val Calendar get() = of(L.CALENDAR)
    val NextCourse get() = of(L.NEXT_COURSE)
    val Exam get() = of(L.EXAM)
    val Grades get() = of(L.GRADES)
    val Ranking get() = of(L.RANKING)
    val FreeRoom get() = of(L.FREE_ROOM)
    val Charging get() = of(L.CHARGING)
    val Shuttle get() = of(L.SHUTTLE)
    val Social get() = of(L.SOCIAL)

    /** 时间线里每类工具一个图标；后端新增工具没配图标时用扳手。 */
    fun tool(name: String): ImageVector = of(when (name) {
        "list_catalog" -> L.CATALOG
        "read_section" -> L.HANDBOOK
        "search_text" -> L.SEARCH
        "next_shuttle" -> L.SHUTTLE
        "get_my_courses" -> L.CALENDAR
        "get_next_course" -> L.NEXT_COURSE
        "get_exams" -> L.EXAM
        "get_grades" -> L.GRADES
        "get_academic_ranking" -> L.RANKING
        "find_free_rooms" -> L.FREE_ROOM
        "get_charging_status" -> L.CHARGING
        "get_teaching_evaluations" -> L.EVALUATION
        "query_course_selection" -> L.SELECTION
        "get_social_availability" -> L.SOCIAL
        "adjust_course_schedule" -> L.ADJUST
        "set_course_reminder" -> L.REMINDER
        else -> L.TOOL
    }, 1.75f)
}
