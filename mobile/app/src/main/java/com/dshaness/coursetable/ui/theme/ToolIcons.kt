package com.dshaness.coursetable.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 「小工具」各工具自己的图标（2026-11-27）。和 [PrimaryTabIcons] 同一套 24 网格、1.8 笔画、圆头圆角。
 *
 * 以前选课助手和教学评价都借了「成绩」的柱状图，空闲教室借了底栏「小工具」本身的四方格——
 * 用户反馈重复、分不清。每个工具一个说清楚用途的图形：
 * 选课 = 勾选清单，评教 = 带星的问卷，空闲教室 = 半开的门（有空房，进来吧）。
 */
internal object ToolIcons {
    /** 选课助手：两行打勾、一行空框。 */
    val Selection = outline("选课助手") {
        moveTo(3.5f, 6.2f); lineTo(5.2f, 7.9f); lineTo(8.5f, 4.6f)
        moveTo(11.5f, 6.3f); lineTo(20.5f, 6.3f)
        moveTo(3.5f, 12.2f); lineTo(5.2f, 13.9f); lineTo(8.5f, 10.6f)
        moveTo(11.5f, 12.3f); lineTo(20.5f, 12.3f)
        moveTo(4.8f, 15.9f); lineTo(7.4f, 15.9f); curveTo(8.2f, 15.9f, 8.6f, 16.3f, 8.6f, 17.1f)
        lineTo(8.6f, 19.7f); curveTo(8.6f, 20.5f, 8.2f, 20.9f, 7.4f, 20.9f)
        lineTo(4.8f, 20.9f); curveTo(4f, 20.9f, 3.6f, 20.5f, 3.6f, 19.7f)
        lineTo(3.6f, 17.1f); curveTo(3.6f, 16.3f, 4f, 15.9f, 4.8f, 15.9f); close()
        moveTo(11.5f, 18.4f); lineTo(17f, 18.4f)
    }

    /** 教学评价：一张问卷，上面一颗星、下面两行字。 */
    val Evaluation = outline("教学评价") {
        moveTo(7f, 2.5f); lineTo(17f, 2.5f); curveTo(18.7f, 2.5f, 19.5f, 3.3f, 19.5f, 5f)
        lineTo(19.5f, 19f); curveTo(19.5f, 20.7f, 18.7f, 21.5f, 17f, 21.5f)
        lineTo(7f, 21.5f); curveTo(5.3f, 21.5f, 4.5f, 20.7f, 4.5f, 19f)
        lineTo(4.5f, 5f); curveTo(4.5f, 3.3f, 5.3f, 2.5f, 7f, 2.5f); close()
        // 五角星：外半径 4.5、内半径 1.9，中心 (12, 9.5)。再小的话笔画会把中间糊成实心
        moveTo(12f, 5f); lineTo(13.12f, 7.96f); lineTo(16.28f, 8.11f); lineTo(13.81f, 10.09f)
        lineTo(14.65f, 13.14f); lineTo(12f, 11.4f); lineTo(9.35f, 13.14f); lineTo(10.19f, 10.09f)
        lineTo(7.72f, 8.11f); lineTo(10.88f, 7.96f); close()
        moveTo(8f, 16.6f); lineTo(16f, 16.6f)
        moveTo(8f, 19f); lineTo(13f, 19f)
    }

    /** 空闲教室：半开的门，门框在右、地面两段、门把一点。 */
    val Rooms = outline("空闲教室") {
        moveTo(13.5f, 4f); lineTo(16.5f, 4f); curveTo(17.9f, 4f, 18.5f, 4.6f, 18.5f, 6f); lineTo(18.5f, 20.5f)
        moveTo(2.5f, 20.5f); lineTo(5.5f, 20.5f)
        moveTo(13.5f, 20.5f); lineTo(21.5f, 20.5f)
        moveTo(5.5f, 6f); curveTo(5.5f, 5.2f, 5.9f, 4.7f, 6.7f, 4.5f); lineTo(12f, 3.1f)
        curveTo(12.9f, 2.9f, 13.5f, 3.4f, 13.5f, 4.3f); lineTo(13.5f, 20.9f)
        curveTo(13.5f, 21.8f, 12.9f, 22.2f, 12f, 22f); lineTo(5.5f, 20.5f); close()
        moveTo(10.4f, 12.4f); lineTo(10.4f, 12.5f)
    }

    private fun outline(name: String, draw: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
                pathFillType = PathFillType.NonZero, pathBuilder = draw)
        }.build()
}
