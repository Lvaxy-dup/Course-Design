package com.dshaness.coursetable.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * 自己画的「导入」下载图标（箭头向下 + 上开口托盘）。
 *
 * 用户真机反馈：原来顶栏「导入」用的是 `Icons.Filled.Refresh`（一圈箭头，像刷新），
 * 想要 iOS 那种下载图标；core 图标集里没有这类线稿图标，所以按 24dp 网格手绘。
 *
 * **形状只有一份**：path data 来自 :core 的 [AppIconGeometry]，
 * iOS 的 `DownloadIconShape` 读同一串（两端必须一致）。
 * 用描边而不是填充：视觉粗细和 Material 的 Filled 图标接近，又更像 iOS 的下载符号。
 *
 * `Icon(imageVector, tint = …)` 的 tint 是 ColorFilter，会覆盖这里的黑色描边，
 * 所以深浅色 / 选中态仍然走主题令牌。
 */
val DownloadIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "Download",
        defaultWidth = AppIconGeometry.VIEWPORT.dp,
        defaultHeight = AppIconGeometry.VIEWPORT.dp,
        viewportWidth = AppIconGeometry.VIEWPORT,
        viewportHeight = AppIconGeometry.VIEWPORT,
    ).addPath(
        pathData = addPathNodes(AppIconGeometry.DOWNLOAD_PATH),
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = AppIconGeometry.DOWNLOAD_STROKE,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ).build()
}
