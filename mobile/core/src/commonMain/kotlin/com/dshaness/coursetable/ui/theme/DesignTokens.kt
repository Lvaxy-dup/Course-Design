package com.dshaness.coursetable.ui.theme

/**
 * Claude 风格校园笔记的共享设计令牌。参考 anthropics/skills 的 brand-guidelines。
 *
 * 只放**数值**，不碰任何平台的颜色类型——安卓用 Compose 的 `Color(...)`、
 * iOS 用 `Color(red:green:blue:)` 各自转换，保证两端是同一组颜色。
 *
 * 方向：暖纸、墨黑、陶土橙。GLASS 旧名称保留兼容，当前表示纸面层级。
 * 颜色统一用 ARGB 的 `Long`（0xAARRGGBB），和 [CourseColors] 一个约定。
 */
object DesignTokens {

    // ---- ink 色阶：正文/次要/占位，越大的数字越深 ----
    const val INK_900 = 0xFF141413L
    const val INK_700 = 0xFF3D3D38L
    const val INK_600 = 0xFF66645EL
    const val INK_500 = 0xFF76736BL
    const val INK_400 = 0xFF928F85L
    const val INK_300 = 0xFFB0AEA5L

    // ---- 主色：陶土橙；文字/实心按钮加深以保证对比度 ----
    /** 低饱和主色（浅底/开关底） */
    const val ACCENT = 0xFFD97757L
    /** 可点击态 / 实心填充。选中、主按钮用它 */
    const val ACCENT_SOLID = 0xFFA84F32L
    /** 强调文字（比实心浅一点，给浅色底上的文字用） */
    const val ACCENT_TEXT = 0xFFA04B30L
    /** 危险/删除 */
    const val DANGER = 0xFFAB443BL
    const val SOFT = 0xFFF0EEE6L
    const val PANEL = 0xFFFFFEFAL
    const val DARK_SOFT = 0xFF34332EL
    const val DARK_PANEL = 0xFF2B2A26L
    const val DARK_ACCENT = 0xFFE8A083L

    // ---- 线与纸面（alpha 已合进 ARGB） ----
    /** 轻分割线 */
    const val LINE = 0x18141413L
    /** 较重分割线 */
    const val LINE_2 = 0x29141413L
    /** 页面纸底，旧名称兼容 */
    const val GLASS = 0xFFFAF9F5L
    /** 主要页面纸底，旧名称兼容 */
    const val GLASS_2 = 0xFFFAF9F5L
    /** 内容面板 */
    const val GLASS_3 = 0xFFFFFEFAL
    /** 暖灰描边 */
    const val GLASS_LINE = 0xFFDCD9CFL

    // ---- 圆角（dp / pt） ----
    const val RADIUS_LG = 20f
    const val RADIUS_MD = 14f
    const val RADIUS_SM = 10f

    // ---- 纯纸背景；旧渐变令牌保留为同色，兼容两端调用 ----
    /** 底色 */
    const val BG_BASE = 0xFFFAF9F5L
    /** 页面外的暖灰底，区分顶部圆角与纸面。 */
    const val PAGE_BACKDROP = 0xFFE6E2D8L
    const val BG_TOP_LEFT = BG_BASE
    const val BG_TOP_RIGHT = BG_BASE
    const val BG_BOTTOM = BG_BASE
    const val BG_BLOB_1 = BG_BASE
    const val BG_BLOB_2 = BG_BASE
    const val BG_BLOB_3 = BG_BASE
    const val BG_BLOB_4 = BG_BASE

    // ---- 深色模式：同一套语言，整体压暗 ----
    const val DARK_INK_900 = 0xFFF2F0E8L
    const val DARK_INK_600 = 0xFFBEBAB0L
    const val DARK_INK_400 = 0xFFA5A095L
    const val DARK_BG_BASE = 0xFF22211EL
    const val DARK_PAGE_BACKDROP = 0xFF141310L
    const val DARK_BG_BLOB_1 = DARK_BG_BASE
    const val DARK_BG_BLOB_2 = DARK_BG_BASE
    const val DARK_BG_BLOB_3 = DARK_BG_BASE
    const val DARK_BG_BLOB_4 = DARK_BG_BASE
    const val DARK_GLASS = DARK_BG_BASE
    const val DARK_GLASS_2 = DARK_BG_BASE
    const val DARK_GLASS_LINE = 0xFF4C4941L
    const val DARK_LINE = 0xFF4C4941L

    // ---- 「我的」页图标底块（IconTone）：图标色 + 底块色，和安卓 DesignScheme 的
    //      secondary / tertiary（及其 Container）同值；陶土跟强调色走，赭黄两端都用这里 ----
    const val TONE_SAGE = 0xFF596F49L
    const val TONE_SAGE_BG = 0xFFE7EBDDL
    const val TONE_SLATE = 0xFF4C7295L
    const val TONE_SLATE_BG = 0xFFE3EBF1L
    const val TONE_OCHRE = 0xFF87611BL
    const val TONE_OCHRE_BG = 0xFFF3E8D0L
    const val TONE_DANGER_BG = 0xFFF6E3DEL
    const val DARK_TONE_SAGE = 0xFFAFBF96L
    const val DARK_TONE_SAGE_BG = 0xFF394530L
    const val DARK_TONE_SLATE = 0xFFADC7DFL
    const val DARK_TONE_SLATE_BG = 0xFF344959L
    const val DARK_TONE_OCHRE = 0xFFE0C07EL
    const val DARK_TONE_OCHRE_BG = 0xFF4A3D22L
    const val DARK_TONE_DANGER = 0xFFF1A999L
    const val DARK_TONE_DANGER_BG = 0xFF603229L

    // ---- 充电桩插口状态：空闲用低饱和灰绿；充电中沿用陶土色，未知沿用墨灰 ----
    // 对纸面/深色纸面的文字对比度分别约 4.9:1 与 6.9:1。
    const val CHARGE_IDLE = 0xFF4E7A5AL
    const val DARK_CHARGE_IDLE = 0xFF8FBF9BL
}
