package com.dshaness.coursetable.ui.theme

import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * 配色生成用的颜色换算：sRGB ↔ 线性 RGB ↔ XYZ(D65) ↔ CIELAB。
 *
 * 为什么自己写而不是用 androidx 的 `ColorUtils`：那里面凡是收 `@ColorInt` 的函数
 * 内部都会调 `android.graphics.Color.red()` 之类，在 JVM 单测里这些方法统统返回 0
 * （见 `AndroidManifest` 里开的 `unitTests.returnDefaultValues`），
 * 于是整条链路算出来都是黑色——配色就完全没法测了。这里的实现是纯 Kotlin，两边一致。
 *
 * LAB 的 L\* 和 Material 的 tone 是同一个刻度（0=黑、100=白），所以色调表
 * 直接拿 L\* 当 tone 用。
 */

private const val WHITE_X = 0.95047
private const val WHITE_Y = 1.0
private const val WHITE_Z = 1.08883

private const val EPSILON = 216.0 / 24389.0
private const val KAPPA = 24389.0 / 27.0

/** 取出 ARGB 里的三个通道（0..255）。 */
fun redOf(argb: Int): Int = (argb shr 16) and 0xFF
fun greenOf(argb: Int): Int = (argb shr 8) and 0xFF
fun blueOf(argb: Int): Int = argb and 0xFF

fun argbOf(red: Int, green: Int, blue: Int, alpha: Int = 0xFF): Int =
    (alpha shl 24) or (red.coerceIn(0, 255) shl 16) or (green.coerceIn(0, 255) shl 8) or
        blue.coerceIn(0, 255)

/** sRGB 整数 → LAB，返回 [L, a, b]。 */
fun labOf(argb: Int): DoubleArray =
    labOf(redOf(argb), greenOf(argb), blueOf(argb))

fun labOf(red: Int, green: Int, blue: Int): DoubleArray {
    val r = linearize(red / 255.0)
    val g = linearize(green / 255.0)
    val b = linearize(blue / 255.0)

    val x = 0.4124564 * r + 0.3575761 * g + 0.1804375 * b
    val y = 0.2126729 * r + 0.7151522 * g + 0.0721750 * b
    val z = 0.0193339 * r + 0.1191920 * g + 0.9503041 * b

    val fx = labCurve(x / WHITE_X)
    val fy = labCurve(y / WHITE_Y)
    val fz = labCurve(z / WHITE_Z)
    return doubleArrayOf(116.0 * fy - 16.0, 500.0 * (fx - fy), 200.0 * (fy - fz))
}

/** LAB → sRGB 整数。超出色域的部分会被夹回来（等同 Material 的色域映射的粗略版）。 */
fun argbOfLab(l: Double, a: Double, b: Double): Int {
    val fy = (l + 16.0) / 116.0
    val fx = fy + a / 500.0
    val fz = fy - b / 200.0

    fun inverse(t: Double): Double {
        val t3 = t * t * t
        return if (t3 > EPSILON) t3 else (116.0 * t - 16.0) / KAPPA
    }

    val x = inverse(fx) * WHITE_X
    val y = if (l > 8.0) ((l + 16.0) / 116.0).pow(3) else l / KAPPA
    val z = inverse(fz) * WHITE_Z

    val r = 3.2404542 * x - 1.5371385 * y - 0.4985314 * z
    val g = -0.9692660 * x + 1.8760108 * y + 0.0415560 * z
    val bb = 0.0556434 * x - 0.2040259 * y + 1.0572252 * z

    return argbOf(
        red = (delinearize(r) * 255.0).toInt(),
        green = (delinearize(g) * 255.0).toInt(),
        blue = (delinearize(bb) * 255.0).toInt(),
    )
}

/** LAB 的彩度（a、b 组成的向量长度） */
fun chromaOf(lab: DoubleArray): Double =
    kotlin.math.hypot(lab[1], lab[2])

/** LAB 的色相角，单位度，0..360 */
fun hueOf(lab: DoubleArray): Double {
    val deg = kotlin.math.atan2(lab[2], lab[1]) * 180.0 / kotlin.math.PI
    return (deg + 360.0) % 360.0
}

/** 保持 L\* 和色相，只改彩度，用来生成 secondary / tertiary。 */
fun withChromaScale(chromaScale: Double, hueShiftDegrees: Double, lab: DoubleArray): Int {
    val chroma = chromaOf(lab) * chromaScale
    val hue = (hueOf(lab) + hueShiftDegrees) * kotlin.math.PI / 180.0
    return argbOfLab(lab[0], chroma * kotlin.math.cos(hue), chroma * kotlin.math.sin(hue))
}

private fun linearize(channel: Double): Double =
    if (channel <= 0.04045) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)

private fun delinearize(channel: Double): Double {
    val clamped = min(max(channel, 0.0), 1.0)
    return if (clamped <= 0.0031308) clamped * 12.92 else 1.055 * clamped.pow(1.0 / 2.4) - 0.055
}

private fun labCurve(t: Double): Double =
    if (t > EPSILON) cbrt(t) else (KAPPA * t + 16.0) / 116.0
