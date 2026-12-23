package com.dshaness.coursetable.ui.theme

import kotlin.math.abs

/**
 * Theme seed colours, picked out of image pixels.
 *
 * Pure Kotlin: the only platform-specific step of background theming is decoding an image into
 * ARGB pixels, which is what ImagePixelDecoder provides. Turning these seeds into a Compose
 * ColorScheme stays in the app module (SeedScheme.kt).
 */

/** 一套配色的种子色。secondary / tertiary 由主色偏出来。 */

data class ThemeSeeds(
    val primary: Int,
    val secondary: Int,
    val tertiary: Int,
)

/** 色相分桶数量。分粗一点，免得一张图里相近的两种颜色互相盖过。 */
private const val HUE_BUCKETS = 12

/**
 * 从像素里挑主色：跳过透明、过黑、过白和灰掉的像素——它们当强调色只会显得脏。
 * 桶里取「得分最高」的那个像素本身（而不是把一桶颜色平均），免得混出一坨灰。
 * 整张图都挑不出彩色（灰度照片）时返回 null，交给调用方回落到系统动态取色。
 */
fun seedsFromPixels(pixels: IntArray): ThemeSeeds? {
    val bucketWeight = FloatArray(HUE_BUCKETS)
    val bucketColor = IntArray(HUE_BUCKETS)
    val bucketScore = FloatArray(HUE_BUCKETS)

    for (pixel in pixels) {
        val alpha = (pixel ushr 24) and 0xFF
        if (alpha < 160) continue
        val lab = labOf(pixel)
        val chroma = chromaOf(lab)
        val tone = lab[0]
        // 灰的（彩度太低）、接近纯黑纯白的都不要
        if (chroma < 12.0 || tone < 14.0 || tone > 94.0) continue

        // 越鲜艳、越接近中等明度，越像「主题色」
        val score = (chroma * (1.0 - abs(tone - 50.0) / 60.0).coerceAtLeast(0.25)).toFloat()
        val bucket = ((hueOf(lab) / 360.0) * HUE_BUCKETS).toInt().coerceIn(0, HUE_BUCKETS - 1)
        bucketWeight[bucket] += score
        if (score > bucketScore[bucket]) {
            bucketScore[bucket] = score
            bucketColor[bucket] = pixel or (0xFF shl 24)
        }
    }

    val winner = bucketWeight.indices.maxByOrNull { bucketWeight[it] } ?: return null
    if (bucketWeight[winner] <= 0f) return null
    return seedsFromSeed(bucketColor[winner])
}

/**
 * 由主色偏出 secondary / tertiary：和 Material 的做法一样——降低 / 调整饱和度、
 * 色相挪一点，免得三套色撞在一起。
 */
fun seedsFromSeed(seed: Int): ThemeSeeds {
    val lab = labOf(seed)
    return ThemeSeeds(
        primary = seed,
        secondary = withChromaScale(0.55, -24.0, lab),
        tertiary = withChromaScale(0.8, 60.0, lab),
    )
}
