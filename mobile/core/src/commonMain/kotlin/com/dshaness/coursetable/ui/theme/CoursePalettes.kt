package com.dshaness.coursetable.ui.theme

import com.dshaness.coursetable.data.COURSE_SATURATION_DEFAULT
import kotlin.math.roundToInt

// ⚠️ 文件名别改回 CourseColors.kt：Kotlin 的顶层声明会生成一个「按文件名命名」的类
// （CourseColors.kt → CourseColorsKt），而安卓 app 模块里也有一个同包同名的
// CourseColors.kt（那是一层 Compose 包装）。两个模块撞同一个类名时，dex 合并会互相
// 覆盖——实测症状是运行时 NoSuchMethodError: paletteFor，App 一启动就崩。
// 同理，**任何** core 与 app 同包同名的文件都要避开。

/**
 * 课程方块的配色表。
 *
 * 放在 :core 是为了**两个平台用同一套颜色**——原来这份表在安卓 app 模块里，
 * iOS 只能自己挑系统色，于是同一个「高等数学」在两边颜色完全不同。
 *
 * 表里存的是**设计稿原色**（低饱和灰调）；用户可以在设置里调「课程色饱和度」，
 * [courseColorsFor] 会把那个增量（HSL 饱和度百分点）套上去，所以两端看到的是同一份结果。
 *
 * 颜色用 ARGB 的 Long（0xAARRGGBB）表示，这样 core 不用依赖任何平台的 Color 类型。
 *
 * 刻意**不用**主题的 primary / secondary / tertiary——那几支颜色在同一个主题里
 * 对比度太接近，格子挨在一起会糊成一片。
 */
data class CourseColors(val container: Long, val content: Long)

private val LIGHT_COLORS = listOf(
    CourseColors(0xFFDDE5ED, 0xFF3F5568), // 雾蓝 blue
    CourseColors(0xFFDEE6DF, 0xFF435A4B), // 苔绿 sage
    CourseColors(0xFFEBE2DA, 0xFF6B5545), // 陶土 clay
    CourseColors(0xFFE4DFEA, 0xFF564A67), // 藕紫 lilac
    CourseColors(0xFFD8E5E5, 0xFF3C5A5A), // 青灰 teal
    CourseColors(0xFFE9E1CE, 0xFF665B3F), // 沙色 sand
)

private val DARK_COLORS = listOf(
    CourseColors(0xFF2F3A45, 0xFFCBD8E3), // 雾蓝 blue
    CourseColors(0xFF2F3A33, 0xFFCDDAD2), // 苔绿 sage
    CourseColors(0xFF3C342D, 0xFFE1D5C8), // 陶土 clay
    CourseColors(0xFF37313E, 0xFFD8D1E1), // 藕紫 lilac
    CourseColors(0xFF2B3A3A, 0xFFCADBDB), // 青灰 teal
    CourseColors(0xFF3A3529, 0xFFDDD3BC), // 沙色 sand
)

/** 一共有几支配色（编辑页给用户挑的就是前 6 支）。 */
val paletteCount: Int get() = LIGHT_COLORS.size

/** 名称 → 稳定下标。用累加哈希，避免 String.hashCode 在某些位模式下偏差过大。 */
fun autoPaletteIndex(name: String, size: Int = paletteCount): Int {
    if (name.isEmpty()) return 0
    var hash = 7
    for (ch in name) hash = (hash * 31 + ch.code) and 0x7FFFFFFF
    return hash % size
}

/**
 * 取课程配色。
 *
 * @param colorIndex 用户在编辑页手动选定的序号；-1 表示**按课程名自动分配**——
 *   这样「高等数学」每次都是同一个颜色，导入多次也不会跳。
 * @param dark 深色模式用另一套（底色深、文字浅）。
 * @param saturationBoost 课程色饱和度调节量（HSL 百分点，0 = 设计稿原色）。
 *   用户可在设置里调（AppSettings.courseSaturation）。注意 Kotlin 的默认参数
 *   不会生成 Swift 重载，Swift 侧要显式传这个参数。
 */
fun courseColorsFor(
    courseName: String,
    colorIndex: Int = -1,
    dark: Boolean = false,
    saturationBoost: Int = COURSE_SATURATION_DEFAULT,
): CourseColors {
    val colors = if (dark) DARK_COLORS else LIGHT_COLORS
    val index = if (colorIndex in colors.indices) colorIndex else autoPaletteIndex(courseName, colors.size)
    val base = colors[index]
    if (saturationBoost == 0) return base
    return CourseColors(
        container = base.container.withSaturationBoost(saturationBoost),
        content = base.content.withSaturationBoost(saturationBoost),
    )
}

/**
 * 把 ARGB 颜色按 HSL 加/减饱和度（百分点），**明度和色相不变**。
 *
 * 纯 Kotlin 实现：安卓和 iOS 跑同一份，免得两端调出来的色差一点。
 */
fun Long.withSaturationBoost(deltaPoints: Int): Long {
    if (deltaPoints == 0) return this
    val alpha = ((this ushr 24) and 0xFF).toInt()
    val r = ((this shr 16) and 0xFF).toDouble() / 255.0
    val g = ((this shr 8) and 0xFF).toDouble() / 255.0
    val b = (this and 0xFF).toDouble() / 255.0

    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val lightness = (max + min) / 2.0
    val delta = max - min
    var hue = 0.0
    var saturation = 0.0
    if (delta > 0.00001) {
        saturation = if (lightness > 0.5) delta / (2.0 - max - min) else delta / (max + min)
        hue = when (max) {
            r -> ((g - b) / delta + if (g < b) 6.0 else 0.0)
            g -> ((b - r) / delta + 2.0)
            else -> ((r - g) / delta + 4.0)
        } / 6.0
    }
    val boosted = (saturation + deltaPoints / 100.0).coerceIn(0.0, 1.0)
    val nr = hslChannel(hue + 1.0 / 3.0, lightness, boosted)
    val ng = hslChannel(hue, lightness, boosted)
    val nb = hslChannel(hue - 1.0 / 3.0, lightness, boosted)
    // hslChannel 返回的是 0..1 的比例，要乘 255 才是通道值
    return (alpha.toLong() shl 24) or
        ((nr * 255.0).roundToInt().toLong() shl 16) or
        ((ng * 255.0).roundToInt().toLong() shl 8) or
        (nb * 255.0).roundToInt().toLong()
}

private fun hslChannel(t0: Double, l: Double, s: Double): Double {
    if (s <= 0.0) return l
    val q = if (l < 0.5) l * (1.0 + s) else l + s - l * s
    val p = 2.0 * l - q
    var t = t0
    if (t < 0.0) t += 1.0
    if (t > 1.0) t -= 1.0
    return when {
        t < 1.0 / 6.0 -> p + (q - p) * 6.0 * t
        t < 1.0 / 2.0 -> q
        t < 2.0 / 3.0 -> p + (q - p) * (2.0 / 3.0 - t) * 6.0
        else -> p
    }
}
