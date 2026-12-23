package com.dshaness.coursetable.ui.theme

import com.dshaness.coursetable.data.JwMenuGlyph
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/** 图标底块的色调；两端各自映射成主题色（安卓走 Material 配色，iOS 走 [DesignTokens] 的 TONE_*）。 */
enum class IconTone { Clay, Sage, Slate, Ochre, Neutral, Danger }

/**
 * 「我的」页线稿图标的几何，两端共用一份（和 [AppIconGeometry] 同一个约定）。
 *
 * 24×24 网格、描边 [STROKE]、圆头圆角。输出只用绝对 `M` / `L` / `C` / `Z`，
 * 命令和数字之间留空格：安卓 `addPathNodes` 直接解析，iOS 的 `AppIconShape` 只需认这四个。
 * 圆、圆角、齿轮、刷新的弧在这里先换成三次贝塞尔，两端不用各自实现弧线
 * （SwiftUI 的 clockwise 在 y 向下坐标里是反的，容易画反）。
 */
object ProfileIconGeometry {
    const val STROKE = 1.8f

    val EXAM: String = icon {
        moveTo(8f, 4f); lineTo(6.5f, 4f); curveTo(5.1f, 4f, 4.5f, 4.6f, 4.5f, 6f)
        lineTo(4.5f, 19.5f); curveTo(4.5f, 20.9f, 5.1f, 21.5f, 6.5f, 21.5f)
        lineTo(17.5f, 21.5f); curveTo(18.9f, 21.5f, 19.5f, 20.9f, 19.5f, 19.5f)
        lineTo(19.5f, 6f); curveTo(19.5f, 4.6f, 18.9f, 4f, 17.5f, 4f); lineTo(16f, 4f)
        roundRect(8.5f, 2.5f, 15.5f, 6f, 1f)
        moveTo(8.5f, 13.5f); lineTo(11f, 16f); lineTo(15.5f, 11f)
    }
    val CALENDAR: String = icon {
        roundRect(3.5f, 5f, 20.5f, 21f, 2.5f)
        moveTo(8f, 3f); lineTo(8f, 7f); moveTo(16f, 3f); lineTo(16f, 7f)
        moveTo(3.5f, 10f); lineTo(20.5f, 10f)
        roundRect(13f, 13.5f, 17f, 17.5f, 0.8f)
    }
    val QR_CODE: String = icon {
        roundRect(3.5f, 3.5f, 10f, 10f, 1.5f); dot(6.75f, 6.75f)
        roundRect(14f, 3.5f, 20.5f, 10f, 1.5f); dot(17.25f, 6.75f)
        roundRect(3.5f, 14f, 10f, 20.5f, 1.5f); dot(6.75f, 17.25f)
        moveTo(14f, 14f); lineTo(14f, 16.8f)
        moveTo(17.3f, 14f); lineTo(20.5f, 14f)
        dot(17.3f, 17.4f)
        moveTo(14f, 20.5f); lineTo(16.8f, 20.5f)
        moveTo(20.5f, 17.4f); lineTo(20.5f, 20.5f)
    }
    val GROUP: String = icon {
        circle(9f, 8f, 3.3f)
        moveTo(3f, 20f); curveTo(3f, 16.3f, 5.6f, 14f, 9f, 14f)
        curveTo(12.4f, 14f, 15f, 16.3f, 15f, 20f)
        moveTo(15.2f, 5.2f); curveTo(17f, 5f, 18.8f, 6.3f, 18.8f, 8.3f)
        curveTo(18.8f, 10.2f, 17.3f, 11.5f, 15.6f, 11.4f)
        moveTo(17.5f, 14.4f); curveTo(19.6f, 15.1f, 21f, 16.9f, 21f, 19.5f)
    }
    val ACADEMIC: String = icon {
        moveTo(12f, 4f); lineTo(22f, 9f); lineTo(12f, 14f); lineTo(2f, 9f); close()
        moveTo(6f, 11f); lineTo(6f, 16f); curveTo(7.6f, 18f, 9.6f, 19f, 12f, 19f)
        curveTo(14.4f, 19f, 16.4f, 18f, 18f, 16f); lineTo(18f, 11f)
        moveTo(22f, 9f); lineTo(22f, 14.5f)
    }
    val OFFICE: String = icon {
        moveTo(3f, 9.5f); lineTo(12f, 4f); lineTo(21f, 9.5f); close()
        moveTo(6.5f, 12.5f); lineTo(6.5f, 17.5f)
        moveTo(12f, 12.5f); lineTo(12f, 17.5f)
        moveTo(17.5f, 12.5f); lineTo(17.5f, 17.5f)
        moveTo(3.5f, 20.5f); lineTo(20.5f, 20.5f)
    }
    val ID_CARD: String = icon {
        roundRect(2.5f, 5f, 21.5f, 19f, 2.5f)
        circle(8.5f, 10.3f, 2f)
        moveTo(5.6f, 15.8f); curveTo(6f, 14.3f, 7.1f, 13.5f, 8.5f, 13.5f)
        curveTo(9.9f, 13.5f, 11f, 14.3f, 11.4f, 15.8f)
        moveTo(14.5f, 10f); lineTo(18.5f, 10f)
        moveTo(14.5f, 14f); lineTo(17f, 14f)
    }
    val SETTINGS: String = icon {
        val teeth = 8
        val outer = 9.4f
        val inner = 7.1f
        for (i in 0 until teeth) {
            val a = i * 2 * PI / teeth
            listOf(a - 0.24 to inner, a - 0.15 to outer, a + 0.15 to outer, a + 0.24 to inner)
                .forEachIndexed { k, (angle, r) ->
                    val x = 12f + r * cos(angle).toFloat()
                    val y = 12f + r * sin(angle).toFloat()
                    if (i == 0 && k == 0) moveTo(x, y) else lineTo(x, y)
                }
            arc(12f, 12f, inner, a + 0.24, 2 * PI / teeth - 0.48)
        }
        close()
        circle(12f, 12f, 3f)
    }
    val REFRESH: String = icon {
        // 从三点钟方向顺时针绕到右上角，箭头折角顺着走向
        moveTo(20f, 12f)
        arc(12f, 12f, 8f, 0.0, 1.75 * PI)
        moveTo(17.66f, 2.6f); lineTo(17.66f, 6.34f); lineTo(13.9f, 6.34f)
    }
    val TRASH: String = icon {
        moveTo(4f, 6.5f); lineTo(20f, 6.5f)
        moveTo(9f, 6.5f); lineTo(9f, 4f); lineTo(15f, 4f); lineTo(15f, 6.5f)
        moveTo(6f, 6.5f); lineTo(7f, 19.8f); curveTo(7.1f, 20.9f, 7.7f, 21.5f, 8.8f, 21.5f)
        lineTo(15.2f, 21.5f); curveTo(16.3f, 21.5f, 16.9f, 20.9f, 17f, 19.8f); lineTo(18f, 6.5f)
        moveTo(10f, 10.5f); lineTo(10f, 17.5f); moveTo(14f, 10.5f); lineTo(14f, 17.5f)
    }
    val LOGOUT: String = icon {
        moveTo(10f, 4f); lineTo(6.5f, 4f); curveTo(5.1f, 4f, 4.5f, 4.6f, 4.5f, 6f)
        lineTo(4.5f, 18f); curveTo(4.5f, 19.4f, 5.1f, 20f, 6.5f, 20f); lineTo(10f, 20f)
        moveTo(10.5f, 12f); lineTo(20f, 12f)
        moveTo(16f, 8f); lineTo(20f, 12f); lineTo(16f, 16f)
    }

    /** 行尾「在教务网页里打开」的标记，代替箭头。 */
    val EXTERNAL: String = icon {
        moveTo(13.5f, 4f); lineTo(20f, 4f); lineTo(20f, 10.5f)
        moveTo(20f, 4f); lineTo(11f, 13f)
        moveTo(17f, 14f); lineTo(17f, 18f); curveTo(17f, 19.4f, 16.4f, 20f, 15f, 20f)
        lineTo(6f, 20f); curveTo(4.6f, 20f, 4f, 19.4f, 4f, 18f)
        lineTo(4f, 9f); curveTo(4f, 7.6f, 4.6f, 7f, 6f, 7f); lineTo(10f, 7f)
    }

    // ---- 二级菜单条目（按 JwMenuGlyph 取） ----

    /** 和底栏「成绩」同形（安卓 PrimaryTabIcons.Grades / iOS PrimaryTabIcon .grades）。 */
    val GRADES: String = icon {
        moveTo(4f, 4f); lineTo(4f, 18f); curveTo(4f, 19.3f, 4.7f, 20f, 6f, 20f); lineTo(21f, 20f)
        moveTo(8f, 15f); lineTo(8f, 11f); moveTo(13f, 15f); lineTo(13f, 7f)
        moveTo(18f, 15f); lineTo(18f, 3f)
    }

    /** 和底栏「课表」同形。 */
    val TIMETABLE: String = icon {
        moveTo(6f, 4f); lineTo(18f, 4f); curveTo(20f, 4f, 21f, 5f, 21f, 7f)
        lineTo(21f, 18f); curveTo(21f, 20f, 20f, 21f, 18f, 21f)
        lineTo(6f, 21f); curveTo(4f, 21f, 3f, 20f, 3f, 18f); lineTo(3f, 7f)
        curveTo(3f, 5f, 4f, 4f, 6f, 4f); close()
        moveTo(7f, 2.5f); lineTo(7f, 6f); moveTo(17f, 2.5f); lineTo(17f, 6f)
        moveTo(3f, 9f); lineTo(21f, 9f)
        moveTo(7f, 13f); lineTo(10f, 13f); moveTo(14f, 13f); lineTo(17f, 13f)
        moveTo(7f, 17f); lineTo(10f, 17f); moveTo(14f, 17f); lineTo(17f, 17f)
    }
    val WARNING: String = icon {
        moveTo(12f, 3.8f); lineTo(21.2f, 19.8f); lineTo(2.8f, 19.8f); close()
        moveTo(12f, 9.5f); lineTo(12f, 13.8f); dot(12f, 16.8f)
    }
    val TREND: String = icon {
        moveTo(3.5f, 4f); lineTo(3.5f, 18.5f); curveTo(3.5f, 19.7f, 4.3f, 20.5f, 5.5f, 20.5f); lineTo(20.5f, 20.5f)
        moveTo(7f, 15.5f); lineTo(11f, 11.5f); lineTo(14f, 14f); lineTo(19.5f, 8f)
        moveTo(16f, 8f); lineTo(19.5f, 8f); lineTo(19.5f, 11.5f)
    }
    val SWAP: String = icon {
        moveTo(4f, 8f); lineTo(19.5f, 8f); moveTo(16f, 4.5f); lineTo(19.5f, 8f); lineTo(16f, 11.5f)
        moveTo(20f, 16f); lineTo(4.5f, 16f); moveTo(8f, 12.5f); lineTo(4.5f, 16f); lineTo(8f, 19.5f)
    }
    val ROOM: String = icon {
        moveTo(5.5f, 20.5f); lineTo(5.5f, 5f); curveTo(5.5f, 3.9f, 6.2f, 3.2f, 7.3f, 3.2f)
        lineTo(16.7f, 3.2f); curveTo(17.8f, 3.2f, 18.5f, 3.9f, 18.5f, 5f); lineTo(18.5f, 20.5f)
        moveTo(3f, 20.5f); lineTo(21f, 20.5f)
        dot(15f, 12.5f)
    }
    val BOOK: String = icon {
        moveTo(12f, 6.5f); curveTo(10f, 5f, 7.5f, 4.5f, 3f, 4.5f); lineTo(3f, 18.5f)
        curveTo(7.5f, 18.5f, 10f, 19f, 12f, 20.5f); curveTo(14f, 19f, 16.5f, 18.5f, 21f, 18.5f)
        lineTo(21f, 4.5f); curveTo(16.5f, 4.5f, 14f, 5f, 12f, 6.5f); close()
        moveTo(12f, 6.5f); lineTo(12f, 20.5f)
    }
    val CHECKLIST: String = icon {
        moveTo(3.5f, 6f); lineTo(5f, 7.5f); lineTo(7.5f, 4.8f); moveTo(11f, 6.3f); lineTo(20.5f, 6.3f)
        moveTo(3.5f, 12f); lineTo(5f, 13.5f); lineTo(7.5f, 10.8f); moveTo(11f, 12.3f); lineTo(20.5f, 12.3f)
        dot(5.3f, 18.3f); moveTo(11f, 18.3f); lineTo(20.5f, 18.3f)
    }
    val AWARD: String = icon {
        circle(12f, 9f, 5.5f)
        moveTo(8.6f, 13.3f); lineTo(7.2f, 21f); lineTo(12f, 18.6f); lineTo(16.8f, 21f); lineTo(15.4f, 13.3f)
    }
    val BELL: String = icon {
        moveTo(6f, 16.5f); lineTo(6f, 10.5f); curveTo(6f, 7.2f, 8.7f, 4.5f, 12f, 4.5f)
        curveTo(15.3f, 4.5f, 18f, 7.2f, 18f, 10.5f); lineTo(18f, 16.5f); lineTo(19.5f, 18f)
        lineTo(4.5f, 18f); close()
        moveTo(10f, 20.5f); curveTo(10.5f, 21.3f, 11.2f, 21.7f, 12f, 21.7f); curveTo(12.8f, 21.7f, 13.5f, 21.3f, 14f, 20.5f)
        moveTo(12f, 2.5f); lineTo(12f, 4.5f)
    }
    val STAR: String = icon {
        for (k in 0 until 10) {
            val angle = -PI / 2 + k * PI / 5
            val r = if (k % 2 == 0) 9.5f else 4.2f
            val x = 12f + r * cos(angle).toFloat()
            val y = 12.8f + r * sin(angle).toFloat()
            if (k == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
    val PHOTO: String = icon {
        roundRect(3f, 5f, 21f, 19f, 2.5f)
        circle(8.5f, 9.8f, 1.6f)
        moveTo(3.5f, 17f); lineTo(9f, 12f); lineTo(13f, 15.5f); lineTo(16f, 13f); lineTo(20.5f, 17f)
    }
    val PHONE: String = icon {
        roundRect(6.5f, 2.5f, 17.5f, 21.5f, 2.5f)
        moveTo(10.5f, 18.5f); lineTo(13.5f, 18.5f)
    }
    val ROUTE: String = icon {
        circle(6f, 5.5f, 2.2f)
        moveTo(8.2f, 5.5f); lineTo(15f, 5.5f); curveTo(17.2f, 5.5f, 18.5f, 6.8f, 18.5f, 8.8f)
        curveTo(18.5f, 10.8f, 17.2f, 12f, 15f, 12f); lineTo(9f, 12f)
        curveTo(6.8f, 12f, 5.5f, 13.2f, 5.5f, 15.2f); curveTo(5.5f, 17.2f, 6.8f, 18.5f, 9f, 18.5f); lineTo(15.8f, 18.5f)
        circle(18f, 18.5f, 2.2f)
    }
    val EDIT: String = icon {
        moveTo(4f, 20f); lineTo(4.6f, 16.2f); lineTo(15.8f, 5f); curveTo(16.6f, 4.2f, 17.9f, 4.2f, 18.7f, 5f)
        lineTo(19f, 5.3f); curveTo(19.8f, 6.1f, 19.8f, 7.4f, 19f, 8.2f); lineTo(7.8f, 19.4f); close()
        moveTo(14f, 6.8f); lineTo(17.2f, 10f)
        moveTo(13f, 20f); lineTo(20f, 20f)
    }
    val FORM: String = icon {
        document()
        moveTo(12f, 11.5f); lineTo(12f, 17.5f); moveTo(9f, 14.5f); lineTo(15f, 14.5f)
    }
    val DOCUMENT: String = icon {
        document()
        moveTo(8.5f, 13f); lineTo(15.5f, 13f); moveTo(8.5f, 16.5f); lineTo(13f, 16.5f)
    }
    val SEARCH: String = icon {
        circle(10.5f, 10.5f, 6.5f)
        moveTo(15.3f, 15.3f); lineTo(20.5f, 20.5f)
    }
    val MORE: String = icon {
        circle(12f, 12f, 9f)
        dot(8f, 12f); dot(12f, 12f); dot(16f, 12f)
    }

    // ---- 新手引导（OnboardingContent 用） ----

    /** 和小工具「校园充电」同形（安卓 PrimaryTabIcons.Charging）。 */
    val CHARGE: String = icon {
        moveTo(13f, 2.5f); lineTo(5f, 13.5f); lineTo(11.5f, 13.5f)
        lineTo(10.5f, 21.5f); lineTo(19f, 10.5f); lineTo(12.5f, 10.5f); close()
    }

    /** 和小工具「分贝仪」同形（安卓 PrimaryTabIcons.Mic）。 */
    val MIC: String = icon {
        moveTo(12f, 3f); curveTo(10.3f, 3f, 9f, 4.3f, 9f, 6f)
        lineTo(9f, 12f); curveTo(9f, 13.7f, 10.3f, 15f, 12f, 15f)
        curveTo(13.7f, 15f, 15f, 13.7f, 15f, 12f); lineTo(15f, 6f)
        curveTo(15f, 4.3f, 13.7f, 3f, 12f, 3f); close()
        moveTo(5f, 11f); curveTo(5f, 15f, 8f, 18f, 12f, 18f)
        curveTo(16f, 18f, 19f, 15f, 19f, 11f)
        moveTo(12f, 18f); lineTo(12f, 22f); moveTo(9f, 22f); lineTo(15f, 22f)
    }

    /** 和底栏「助手」同形：对话气泡 + 小星光。 */
    val CHAT: String = icon {
        moveTo(20f, 13.5f); curveTo(20f, 17.5f, 16.8f, 20f, 12f, 20f)
        lineTo(8f, 20f); lineTo(3f, 22f); lineTo(4.2f, 17f)
        curveTo(2.8f, 15.5f, 2f, 13.7f, 2f, 11.5f)
        curveTo(2f, 6.8f, 6f, 3f, 11f, 3f); lineTo(12.5f, 3f)
        moveTo(17.5f, 2f); lineTo(18.7f, 5.3f); lineTo(22f, 6.5f)
        lineTo(18.7f, 7.7f); lineTo(17.5f, 11f); lineTo(16.3f, 7.7f)
        lineTo(13f, 6.5f); lineTo(16.3f, 5.3f); close()
        moveTo(7f, 12f); lineTo(12f, 12f); moveTo(7f, 16f); lineTo(15f, 16f)
    }

    val LOCK: String = icon {
        roundRect(4.5f, 10.5f, 19.5f, 21f, 2.5f)
        moveTo(8f, 10.5f); lineTo(8f, 7.5f); curveTo(8f, 5.2f, 9.8f, 3.5f, 12f, 3.5f)
        curveTo(14.2f, 3.5f, 16f, 5.2f, 16f, 7.5f); lineTo(16f, 10.5f)
        moveTo(12f, 14.5f); lineTo(12f, 17f)
    }

    /** 「从顶部往下拉」：上沿一道线 + 向下的箭头。 */
    val PULL_DOWN: String = icon {
        moveTo(4f, 3.5f); lineTo(20f, 3.5f)
        moveTo(12f, 8f); lineTo(12f, 20f)
        moveTo(7.5f, 15.5f); lineTo(12f, 20f); lineTo(16.5f, 15.5f)
    }

    fun pathFor(glyph: JwMenuGlyph): String = when (glyph) {
        JwMenuGlyph.Grades -> GRADES
        JwMenuGlyph.Exam -> EXAM
        JwMenuGlyph.Timetable -> TIMETABLE
        JwMenuGlyph.Calendar -> CALENDAR
        JwMenuGlyph.Trend -> TREND
        JwMenuGlyph.Warning -> WARNING
        JwMenuGlyph.Swap -> SWAP
        JwMenuGlyph.Room -> ROOM
        JwMenuGlyph.Book -> BOOK
        JwMenuGlyph.Retake -> REFRESH
        JwMenuGlyph.Checklist -> CHECKLIST
        JwMenuGlyph.Award -> AWARD
        JwMenuGlyph.Bell -> BELL
        JwMenuGlyph.Star -> STAR
        JwMenuGlyph.Photo -> PHOTO
        JwMenuGlyph.Family -> GROUP
        JwMenuGlyph.Phone -> PHONE
        JwMenuGlyph.Route -> ROUTE
        JwMenuGlyph.IdCard -> ID_CARD
        JwMenuGlyph.Academic -> ACADEMIC
        JwMenuGlyph.Edit -> EDIT
        JwMenuGlyph.Form -> FORM
        JwMenuGlyph.Search -> SEARCH
        JwMenuGlyph.More -> MORE
        JwMenuGlyph.Document -> DOCUMENT
    }

    /** 同类功能同色：成绩考试陶土、课表查询雾蓝、校历教室灰绿、教材证书赭黄。 */
    fun toneFor(glyph: JwMenuGlyph): IconTone = when (glyph) {
        JwMenuGlyph.Grades, JwMenuGlyph.Exam, JwMenuGlyph.Retake, JwMenuGlyph.Bell,
        JwMenuGlyph.Academic, JwMenuGlyph.Form -> IconTone.Clay
        JwMenuGlyph.Calendar, JwMenuGlyph.Trend, JwMenuGlyph.Room, JwMenuGlyph.Phone,
        JwMenuGlyph.IdCard, JwMenuGlyph.Edit -> IconTone.Sage
        JwMenuGlyph.Timetable, JwMenuGlyph.Swap, JwMenuGlyph.Checklist, JwMenuGlyph.Photo,
        JwMenuGlyph.Route, JwMenuGlyph.Search -> IconTone.Slate
        JwMenuGlyph.Warning, JwMenuGlyph.Book, JwMenuGlyph.Award, JwMenuGlyph.Star,
        JwMenuGlyph.Family -> IconTone.Ochre
        JwMenuGlyph.More, JwMenuGlyph.Document -> IconTone.Neutral
    }

    private fun icon(draw: IconPath.() -> Unit): String = IconPath().apply(draw).toString()
}

/** 只产出绝对 M / L / C / Z 的小画笔；弧线一律拆成不超过 90° 的三次贝塞尔。 */
private class IconPath {
    private val out = StringBuilder()

    fun moveTo(x: Float, y: Float) = emit("M", x, y)
    fun lineTo(x: Float, y: Float) = emit("L", x, y)
    fun curveTo(x1: Float, y1: Float, x2: Float, y2: Float, x: Float, y: Float) = emit("C", x1, y1, x2, y2, x, y)
    fun close() = emit("Z")

    /** 从当前点（必须正好在弧的起点）沿圆心 ([cx],[cy]) 画 [sweep] 弧度；正数 = 角度增大 = 屏幕上顺时针。 */
    fun arc(cx: Float, cy: Float, r: Float, start: Double, sweep: Double) {
        val segments = (abs(sweep) / (PI / 2)).let { if (it % 1.0 == 0.0) it.toInt() else it.toInt() + 1 }.coerceAtLeast(1)
        val step = sweep / segments
        val k = 4.0 / 3.0 * tan(step / 4) * r
        var a0 = start
        repeat(segments) {
            val a1 = a0 + step
            val x0 = cx + r * cos(a0); val y0 = cy + r * sin(a0)
            val x3 = cx + r * cos(a1); val y3 = cy + r * sin(a1)
            curveTo(
                (x0 - k * sin(a0)).toFloat(), (y0 + k * cos(a0)).toFloat(),
                (x3 + k * sin(a1)).toFloat(), (y3 - k * cos(a1)).toFloat(),
                x3.toFloat(), y3.toFloat(),
            )
            a0 = a1
        }
    }

    fun circle(cx: Float, cy: Float, r: Float) {
        moveTo(cx + r, cy)
        arc(cx, cy, r, 0.0, 2 * PI)
        close()
    }

    fun roundRect(l: Float, t: Float, r: Float, b: Float, radius: Float) {
        moveTo(l + radius, t); lineTo(r - radius, t)
        arc(r - radius, t + radius, radius, -PI / 2, PI / 2); lineTo(r, b - radius)
        arc(r - radius, b - radius, radius, 0.0, PI / 2); lineTo(l + radius, b)
        arc(l + radius, b - radius, radius, PI / 2, PI / 2); lineTo(l, t + radius)
        arc(l + radius, t + radius, radius, PI, PI / 2)
        close()
    }

    /** 零长度线段 + 圆头 = 一个和描边一样粗的点（二维码的定位点）。 */
    fun dot(x: Float, y: Float) {
        moveTo(x, y); lineTo(x + 0.01f, y)
    }

    fun document() {
        moveTo(14f, 3f); lineTo(7f, 3f); curveTo(5.6f, 3f, 5f, 3.6f, 5f, 5f)
        lineTo(5f, 19f); curveTo(5f, 20.4f, 5.6f, 21f, 7f, 21f); lineTo(17f, 21f)
        curveTo(18.4f, 21f, 19f, 20.4f, 19f, 19f); lineTo(19f, 8f); close()
        moveTo(14f, 3f); lineTo(14f, 8f); lineTo(19f, 8f)
    }

    private fun emit(command: String, vararg values: Float) {
        if (out.isNotEmpty()) out.append(' ')
        out.append(command)
        values.forEach { out.append(' ').append(format(it)) }
    }

    override fun toString(): String = out.toString()

    /** 三位小数、不用科学计数法：两端的解析器都只认普通小数。 */
    private fun format(value: Float): String {
        val scaled = (value * 1000).roundToInt()
        val whole = abs(scaled) / 1000
        val frac = abs(scaled) % 1000
        val body = if (frac == 0) whole.toString() else whole.toString() + "." + frac.toString().padStart(3, '0').trimEnd('0')
        return if (scaled < 0) "-$body" else body
    }
}
