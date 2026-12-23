package com.dshaness.coursetable.ui.theme

/**
 * 两端共用的自绘图标几何（24×24 网格）。
 *
 * 用户真机反馈：安卓顶栏的「导入」原来用的是 material-icons-core 里的
 * `Icons.Filled.Refresh`（一圈箭头），想要 **iOS 那种「箭头向下 + 托盘」的下载图标**。
 * core 图标集里没有这一类，所以自己画；为了**两端形状完全一致**，
 * 路径只在这里定义一份：
 * - 安卓：Compose 的 [androidx.compose.ui.graphics.vector.addPathNodes] 解析同一串 path data，
 *   描边渲染成 ImageVector（见 app 的 `ui/theme/AppIcons.kt`）；
 * - iOS：用同一串 path data 画成 SwiftUI Path（见 `HomeShellView.swift` 的 DownloadIconShape）。
 *
 * 约定：只用 `M` / `L` 两个**绝对**命令（线稿风），端点/拐角都画圆。
 */
object AppIconGeometry {
    /** 24×24 网格；两端都按这个 viewBox 缩放到实际显示尺寸。 */
    const val VIEWPORT = 24f

    /** 描边宽度（viewport 单位）。缩到 19dp 时约 1.43，和 Material 图标的视觉粗细接近。 */
    const val DOWNLOAD_STROKE = 1.8f

    /**
     * 「导入」的下载图标：一根落进托盘的向下箭头。
     * - 箭杆：`M12 3 L12 13.5`
     * - 箭头两撇：`M7.5 9 L12 13.5 L16.5 9`
     * - 上开口的托盘：左边 / 底边 / 右边
     */
    // 命令和坐标之间刻意留一个空格：两端的极简解析器都把「命令」「x」「y」当成三个 token，
    // 写成 M12 会让解析器把 `M12` 当成一个未知命令。
    const val DOWNLOAD_PATH =
        "M 12 3 L 12 13.5 M 7.5 9 L 12 13.5 L 16.5 9 M 4.5 14.5 L 4.5 20 L 19.5 20 L 19.5 14.5"
}
