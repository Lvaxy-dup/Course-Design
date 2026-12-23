package com.dshaness.coursetable.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** 自绘线性图标，统一 24dp 画布和笔画；不依赖 Telegram 的资源或渲染引擎。 */
internal object PrimaryTabIcons {
    val Timetable = outline("课表") {
        moveTo(6f, 4f); lineTo(18f, 4f); curveTo(20f, 4f, 21f, 5f, 21f, 7f)
        lineTo(21f, 18f); curveTo(21f, 20f, 20f, 21f, 18f, 21f)
        lineTo(6f, 21f); curveTo(4f, 21f, 3f, 20f, 3f, 18f); lineTo(3f, 7f)
        curveTo(3f, 5f, 4f, 4f, 6f, 4f); close()
        moveTo(7f, 2.5f); lineTo(7f, 6f); moveTo(17f, 2.5f); lineTo(17f, 6f)
        moveTo(3f, 9f); lineTo(21f, 9f)
        moveTo(7f, 13f); lineTo(10f, 13f); moveTo(14f, 13f); lineTo(17f, 13f)
        moveTo(7f, 17f); lineTo(10f, 17f); moveTo(14f, 17f); lineTo(17f, 17f)
    }
    val Assistant = outline("助手") {
        moveTo(20f, 13.5f); curveTo(20f, 17.5f, 16.8f, 20f, 12f, 20f)
        lineTo(8f, 20f); lineTo(3f, 22f); lineTo(4.2f, 17f)
        curveTo(2.8f, 15.5f, 2f, 13.7f, 2f, 11.5f)
        curveTo(2f, 6.8f, 6f, 3f, 11f, 3f); lineTo(12.5f, 3f)
        moveTo(17.5f, 2f); lineTo(18.7f, 5.3f); lineTo(22f, 6.5f)
        lineTo(18.7f, 7.7f); lineTo(17.5f, 11f); lineTo(16.3f, 7.7f)
        lineTo(13f, 6.5f); lineTo(16.3f, 5.3f); close()
        moveTo(7f, 12f); lineTo(12f, 12f); moveTo(7f, 16f); lineTo(15f, 16f)
    }
    val Grades = outline("成绩") {
        moveTo(4f, 4f); lineTo(4f, 18f); curveTo(4f, 19.3f, 4.7f, 20f, 6f, 20f); lineTo(21f, 20f)
        moveTo(8f, 15f); lineTo(8f, 11f); moveTo(13f, 15f); lineTo(13f, 7f)
        moveTo(18f, 15f); lineTo(18f, 3f)
    }
    val Tools = outline("小工具") {
        moveTo(4f, 4f); lineTo(10f, 4f); lineTo(10f, 10f); lineTo(4f, 10f); close()
        moveTo(14f, 4f); lineTo(20f, 4f); lineTo(20f, 10f); lineTo(14f, 10f); close()
        moveTo(4f, 14f); lineTo(10f, 14f); lineTo(10f, 20f); lineTo(4f, 20f); close()
        moveTo(14f, 14f); lineTo(20f, 14f); lineTo(20f, 20f); lineTo(14f, 20f); close()
    }
    val Mic = outline("麦克风") {
        moveTo(12f, 3f); curveTo(10.3f, 3f, 9f, 4.3f, 9f, 6f)
        lineTo(9f, 12f); curveTo(9f, 13.7f, 10.3f, 15f, 12f, 15f)
        curveTo(13.7f, 15f, 15f, 13.7f, 15f, 12f); lineTo(15f, 6f)
        curveTo(15f, 4.3f, 13.7f, 3f, 12f, 3f); close()
        moveTo(5f, 11f); curveTo(5f, 15f, 8f, 18f, 12f, 18f)
        curveTo(16f, 18f, 19f, 15f, 19f, 11f)
        moveTo(12f, 18f); lineTo(12f, 22f); moveTo(9f, 22f); lineTo(15f, 22f)
    }
    val Charging = outline("充电") {
        moveTo(13f, 2.5f); lineTo(5f, 13.5f); lineTo(11.5f, 13.5f)
        lineTo(10.5f, 21.5f); lineTo(19f, 10.5f); lineTo(12.5f, 10.5f); close()
    }
    val Profile = outline("我的") {
        moveTo(16f, 7f); arcTo(4f, 4f, 0f, true, true, 8f, 7f); arcTo(4f, 4f, 0f, true, true, 16f, 7f)
        moveTo(4f, 21f); lineTo(4f, 19f); curveTo(4f, 15.7f, 7f, 14f, 12f, 14f)
        curveTo(17f, 14f, 20f, 15.7f, 20f, 19f); lineTo(20f, 21f)
    }

    private fun outline(name: String, draw: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(fill = null, stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
                pathFillType = PathFillType.NonZero, pathBuilder = draw)
        }.build()
}
