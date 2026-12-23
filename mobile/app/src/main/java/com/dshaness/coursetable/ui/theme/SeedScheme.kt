package com.dshaness.coursetable.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import kotlin.math.abs

/**
 * 从一张图里取色做主题。
 *
 * 「Material You 动态取色」原本取的是手机壁纸；用户自己设了课表背景图之后，
 * 取色应该跟着这张图走（判断在 [CourseTableTheme] 里）。这里负责两件事：
 *
 * 1. [seedsFromPixels]：从图片像素里挑一个「有彩色、够鲜艳」的主色当种子；
 * 2. [colorSchemeFromSeeds]：用种子色生成一整套配色。
 *
 * 两个都是纯函数、不碰 Android API，可以直接单测（`SeedSchemeTest`）。
 * 色调生成走 LAB（见 [ColorMath]）：明度直接换成目标 tone，彩度按每套调色板的上限截，
 * 和 Material 的做法是一个思路，又不用拖 material-components 进来。
 */


/**
 * 生成一整套配色。tone 用的是 Material 默认那套（浅色模式主色 tone 40、容器 90、
 * 正文 10……），每套调色板按各自的饱和度上限截一下，所以界面底色永远是接近中性的，
 * 不会整屏跟着背景图变成彩色。
 */
fun colorSchemeFromSeeds(seeds: ThemeSeeds, dark: Boolean): ColorScheme {
    val primary = TonalPalette(seeds.primary, maxChroma = 48f)
    val secondary = TonalPalette(seeds.secondary, maxChroma = 20f)
    val tertiary = TonalPalette(seeds.tertiary, maxChroma = 28f)
    val neutral = TonalPalette(seeds.primary, maxChroma = 4f)
    val neutralVariant = TonalPalette(seeds.primary, maxChroma = 8f)

    return (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = primary.tone(if (dark) 80.0 else 40.0),
        onPrimary = primary.tone(if (dark) 20.0 else 100.0),
        primaryContainer = primary.tone(if (dark) 30.0 else 90.0),
        onPrimaryContainer = primary.tone(if (dark) 90.0 else 10.0),
        inversePrimary = primary.tone(if (dark) 40.0 else 80.0),

        secondary = secondary.tone(if (dark) 80.0 else 40.0),
        onSecondary = secondary.tone(if (dark) 20.0 else 100.0),
        secondaryContainer = secondary.tone(if (dark) 30.0 else 90.0),
        onSecondaryContainer = secondary.tone(if (dark) 90.0 else 10.0),

        tertiary = tertiary.tone(if (dark) 80.0 else 40.0),
        onTertiary = tertiary.tone(if (dark) 20.0 else 100.0),
        tertiaryContainer = tertiary.tone(if (dark) 30.0 else 90.0),
        onTertiaryContainer = tertiary.tone(if (dark) 90.0 else 10.0),

        background = neutral.tone(if (dark) 10.0 else 99.0),
        onBackground = neutral.tone(if (dark) 90.0 else 10.0),
        surface = neutral.tone(if (dark) 10.0 else 99.0),
        onSurface = neutral.tone(if (dark) 90.0 else 10.0),
        surfaceVariant = neutralVariant.tone(if (dark) 30.0 else 90.0),
        onSurfaceVariant = neutralVariant.tone(if (dark) 80.0 else 30.0),
        surfaceTint = primary.tone(if (dark) 80.0 else 40.0),

        surfaceContainerLowest = neutral.tone(if (dark) 4.0 else 100.0),
        surfaceContainerLow = neutral.tone(if (dark) 10.0 else 96.0),
        surfaceContainer = neutral.tone(if (dark) 12.0 else 94.0),
        surfaceContainerHigh = neutral.tone(if (dark) 17.0 else 92.0),
        surfaceContainerHighest = neutral.tone(if (dark) 22.0 else 90.0),

        outline = neutralVariant.tone(if (dark) 60.0 else 50.0),
        outlineVariant = neutralVariant.tone(if (dark) 30.0 else 80.0),

        inverseSurface = neutral.tone(if (dark) 90.0 else 20.0),
        inverseOnSurface = neutral.tone(if (dark) 20.0 else 95.0),
    )
}

/** 一条色调带：色相 / 饱和度固定，按 tone 取色。 */
private class TonalPalette(source: Int, maxChroma: Float) {
    private val lab = labOf(source)
    private val chroma = minOf(chromaOf(lab), maxChroma.toDouble())
    private val hue = Math.toRadians(hueOf(lab))

    fun tone(tone: Double): Color = Color(
        argbOfLab(tone, chroma * kotlin.math.cos(hue), chroma * kotlin.math.sin(hue)),
    )
}
