package com.dshaness.coursetable.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.pow
import kotlin.math.roundToInt
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「从背景图取色做主题」的取色与配色生成。
 *
 * 这两块都是纯计算，而且配色算错就是「文字和底色一个色」这种只能肉眼发现的 bug，
 * 所以顺便把对比度写进断言。
 *
 * 注意：对比度、亮度是自己按 WCAG 公式算的，没用 `ColorUtils.calculateContrast`——
 * 那个实现内部会调 `android.graphics.Color.red()`，在 JVM 单测里这些方法返回 0，
 * 于是所有颜色都算成纯黑，测试就白写了。
 */
class SeedSchemeTest {

    @Test
    fun `从彩色像素里挑出彩色当种子`() {
        // 大片灰 + 一小块亮蓝：种子要跟着蓝色走，而不是被灰色拖走
        val pixels = IntArray(400) { argb(150, 150, 150) }
        for (i in 0 until 20) pixels[i] = argb(30, 90, 220)

        val seeds = seedsFromPixels(pixels)
        assertNotNull(seeds)
        val hue = hueOf(labOf(seeds!!.primary))
        // 蓝色在 LAB 色相环上落在 260~340 之间（LAB 的 0° 是洋红、90° 是黄）
        assertTrue("种子色相应该偏蓝，实际 $hue", hue > 260.0 && hue < 340.0)
    }

    @Test
    fun `灰度图挑不出种子`() {
        assertNull(seedsFromPixels(IntArray(400) { argb(128, 128, 128) }))
    }

    @Test
    fun `几乎全黑全白的图挑不出种子`() {
        val dark = IntArray(200) { argb(8, 8, 9) }
        val bright = IntArray(200) { argb(250, 250, 249) }
        assertNull(seedsFromPixels(dark + bright))
    }

    @Test
    fun `透明像素不参与取色`() {
        assertNull(seedsFromPixels(IntArray(200) { argb(20, 200, 60, alpha = 0x10) }))
    }

    @Test
    fun `由主色偏出的三个色不撞在一起`() {
        val seeds = seedsFromSeed(argb(30, 90, 220))
        assertTrue(seeds.primary != seeds.secondary)
        assertTrue(seeds.primary != seeds.tertiary)
    }

    @Test
    fun `浅色下文字和底色的对比度都够`() {
        val scheme = colorSchemeFromSeeds(seedsFromSeed(argb(30, 90, 220)), dark = false)
        assertContrast(scheme.onSurface.toArgb(), scheme.surface.toArgb(), "onSurface / surface")
        assertContrast(scheme.onPrimary.toArgb(), scheme.primary.toArgb(), "onPrimary / primary")
        assertContrast(
            scheme.onPrimaryContainer.toArgb(),
            scheme.primaryContainer.toArgb(),
            "onPrimaryContainer / primaryContainer",
        )
        assertContrast(scheme.onSurfaceVariant.toArgb(), scheme.surface.toArgb(), "onSurfaceVariant / surface")
    }

    @Test
    fun `深色下顶栏那两条最容易踩的对比度也够`() {
        val scheme = colorSchemeFromSeeds(seedsFromSeed(argb(30, 90, 220)), dark = true)
        assertContrast(scheme.onSurface.toArgb(), scheme.surface.toArgb(), "onSurface / surface")
        assertContrast(scheme.onPrimary.toArgb(), scheme.primary.toArgb(), "onPrimary / primary")
        // 顶部问候语就是 surfaceContainerLow 底 + onSurface 字
        assertContrast(
            scheme.onSurface.toArgb(),
            scheme.surfaceContainerLow.toArgb(),
            "onSurface / surfaceContainerLow",
        )
        assertContrast(
            scheme.onSurfaceVariant.toArgb(),
            scheme.surfaceContainerLow.toArgb(),
            "onSurfaceVariant / surfaceContainerLow",
        )
    }

    @Test
    fun `深色配色确实是深底浅字`() {
        val scheme = colorSchemeFromSeeds(seedsFromSeed(argb(230, 90, 120)), dark = true)
        assertTrue(
            "dark 模式的 surface 应该比 onSurface 暗",
            luminance(scheme.surface.toArgb()) < luminance(scheme.onSurface.toArgb()),
        )
    }

    @Test
    fun `主色接近灰的图也能生成能用的配色`() {
        val scheme = colorSchemeFromSeeds(seedsFromSeed(argb(120, 120, 120)), dark = false)
        assertContrast(scheme.onSurface.toArgb(), scheme.surface.toArgb(), "onSurface / surface")
        assertContrast(scheme.onPrimary.toArgb(), scheme.primary.toArgb(), "onPrimary / primary")
    }

    private fun assertContrast(foreground: Int, background: Int, what: String) {
        val ratio = contrast(foreground, background)
        assertTrue("$what 对比度太低：$ratio", ratio >= 4.5)
    }

    private fun argb(red: Int, green: Int, blue: Int, alpha: Int = 0xFF): Int =
        (alpha shl 24) or (red shl 16) or (green shl 8) or blue

    private fun Color.toArgb(): Int =
        ((alpha * 255f).roundToInt() shl 24) or
            ((red * 255f).roundToInt() shl 16) or
            ((green * 255f).roundToInt() shl 8) or
            (blue * 255f).roundToInt()

    private fun contrast(a: Int, b: Int): Double {
        val la = luminance(a)
        val lb = luminance(b)
        return (maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)
    }

    private fun luminance(color: Int): Double {
        fun channel(value: Int): Double {
            val v = value / 255.0
            return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel((color shr 16) and 0xFF) +
            0.7152 * channel((color shr 8) and 0xFF) +
            0.0722 * channel(color and 0xFF)
    }
}
