package com.dshaness.coursetable.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.dshaness.coursetable.data.COURSE_SATURATION_DEFAULT

/** 当前是不是深色——跟的是 **App 的设置**，不是系统（系统可能被「跟随系统」之外的值覆盖）。 */
val LocalIsDark = staticCompositionLocalOf { false }

/** 课程色饱和度（HSL 百分点）。由 [CourseTableTheme] 从设置里注入，配色表据此调色。 */
val LocalCourseSaturation = staticCompositionLocalOf { COURSE_SATURATION_DEFAULT }

/** 纸面组件圆角：20 / 14 / 10。 */
val DesignShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(DesignTokens.RADIUS_SM.dp),
    medium = RoundedCornerShape(DesignTokens.RADIUS_MD.dp),
    large = RoundedCornerShape(DesignTokens.RADIUS_LG.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private fun Long.designColor() = Color(toInt())

/** 纸面边缘；保留旧函数名兼容原组件。 */
@Composable
@ReadOnlyComposable
fun glassLine(): Color = if (LocalIsDark.current) {
    DesignTokens.DARK_GLASS_LINE.designColor()
} else {
    DesignTokens.GLASS_LINE.designColor()
}

/** 页面纸底，浮层和内容卡使用独立的不透明面板色。 */
@Composable
@ReadOnlyComposable
fun glassFill(): Color = if (LocalIsDark.current) {
    DesignTokens.DARK_GLASS_2.designColor()
} else {
    DesignTokens.GLASS_2.designColor()
}

/** 浮层必须实心，避免下层课程与文字透出。 */
@Composable
@ReadOnlyComposable
fun overlayContainer(): Color = if (LocalIsDark.current) {
    DesignTokens.DARK_PANEL.designColor()
} else {
    DesignTokens.PANEL.designColor()
}

/** 与 iOS CT.contentSolid 共用相同的实心纸面令牌。 */
@Composable
@ReadOnlyComposable
fun contentCardFill(): Color = if (LocalIsDark.current) {
    DesignTokens.DARK_PANEL.designColor()
} else {
    DesignTokens.PANEL.designColor()
}

/** 细暖灰边缘区分画布与内容。 */
@Composable
@ReadOnlyComposable
fun contentCardStroke(): Color = if (LocalIsDark.current) {
    DesignTokens.DARK_GLASS_LINE.designColor()
} else {
    DesignTokens.GLASS_LINE.designColor()
}

/** 充电桩「空闲」的灰绿；充电中用主题强调色，未知用次要文字色。 */
@Composable
@ReadOnlyComposable
fun chargeIdleColor(): Color = if (LocalIsDark.current) {
    DesignTokens.DARK_CHARGE_IDLE.designColor()
} else {
    DesignTokens.CHARGE_IDLE.designColor()
}

/**
 * 课表背景图上的压层。
 *
 * **规则：图片只是「底」，压在它上面的文字用的是主题文字色——压层必须用主题的
 * `background`（不透明色），并且按「图片离主题底色有多远」决定压多厚，
 * 保证压层上的文字**始终**有对比度。**
 *
 * @param imageLuminance 背景图的平均明度（LAB L\* / 100，0=黑、1=白）。null = 没图或算不出，
 *   按主题底色处理（最轻的压层）。
 */
@Composable
@ReadOnlyComposable
fun imageScrim(imageLuminance: Double? = null): Color {
    val background = MaterialTheme.colorScheme.background
    val backgroundLuminance = labOf(background.toArgb())[0] / 100.0
    val distance = kotlin.math.abs((imageLuminance ?: backgroundLuminance) - backgroundLuminance)
    // 图离主题底色越远，压得越厚：0.45（图本来就和底色接近）→ 0.85（纯白图配深色主题，
    // 压完仍保证压在它上面的文字有 ≈5:1 的对比度）。
    val alpha = (0.45 + 0.55 * distance).coerceIn(0.45, 0.85).toFloat()
    return background.copy(alpha = alpha)
}

/** 主页纸面外的静态底色，让顶部圆角和下拉时的外轮廓可见。 */
@Composable
fun TableBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val backdrop = if (LocalIsDark.current) DesignTokens.DARK_PAGE_BACKDROP else DesignTokens.PAGE_BACKDROP
    Box(modifier.fillMaxSize().background(backdrop.designColor()), content = content)
}
