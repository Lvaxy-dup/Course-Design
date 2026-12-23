package com.dshaness.coursetable.ui.theme

/**
 * Decoding an image file into ARGB pixels, downsampled.
 *
 * This is the only platform-specific step of background theming. Android implements it with
 * BitmapFactory; a future iOS build would implement it with CGImage. Everything downstream --
 * seed picking in ThemeSeeds.kt and palette generation in ColorMath.kt -- is shared pure Kotlin.
 */
fun interface ImagePixelDecoder {

    /**
     * Decodes the image at [path] into ARGB pixels, downsampling so that the longest side ends up
     * at least [targetLongestSide]. Returns null when the file cannot be decoded.
     */
    fun decodeArgb(path: String, targetLongestSide: Int): IntArray?
}
