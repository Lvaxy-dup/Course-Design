package com.dshaness.coursetable.ui.theme

import android.graphics.BitmapFactory

/**
 * Android implementation of [ImagePixelDecoder], backed by BitmapFactory.
 *
 * Decoding runs in two passes: the first reads only the bounds so a power-of-two downsample
 * factor can be chosen, the second decodes at that size. Seed picking does not need full
 * resolution, and a 4000px photo would otherwise allocate tens of megabytes for nothing.
 */
object AndroidImageDecoder : ImagePixelDecoder {

    override fun decodeArgb(path: String, targetLongestSide: Int): IntArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        val longest = maxOf(bounds.outWidth, bounds.outHeight)
        if (longest <= 0) return null

        var sampleSize = 1
        while (longest / (sampleSize * 2) >= targetLongestSide) sampleSize *= 2

        val bitmap = BitmapFactory.decodeFile(
            path,
            BitmapFactory.Options().apply { inSampleSize = sampleSize },
        ) ?: return null

        return try {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            pixels
        } finally {
            bitmap.recycle()
        }
    }
}
