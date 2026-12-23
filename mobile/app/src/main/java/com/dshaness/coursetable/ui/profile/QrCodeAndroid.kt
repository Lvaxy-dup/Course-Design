package com.dshaness.coursetable.ui.profile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.camera.core.ImageProxy
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * 二维码的生成与识别（安卓）。
 *
 * 只依赖 `com.google.zxing:core`：编码器（QRCodeWriter）和解码器（MultiFormatReader）
 * 都在 core 里，**没有**引 android-core（那套是给旧 Camera API / CaptureActivity 用的，
 * 会额外带一批界面与 Intent 集成，APK 白胖一圈）。
 *
 * 相机预览用 CameraX；帧数据是 YUV_420_888，这里只取 Y 平面当灰度图，不转 Bitmap，
 * 保证每帧解码足够快。相册里的图片走另一条路（RGBLuminanceSource）。
 */
internal object QrCodeAndroid {

    private val decodeHints: Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.TRY_HARDER to true,
        // 二维码是黑底白码反着印也能扫（截图反色 / 深色主题下的截图）
        DecodeHintType.ALSO_INVERTED to true,
    )

    /** 画一张二维码。纠错级别 M（容量优先，和 iOS CoreImage 的 `M` 一致）。 */
    fun encode(content: String, sizePx: Int): Bitmap? = runCatching {
        val matrix = QRCodeWriter().encode(
            content,
            BarcodeFormat.QR_CODE,
            sizePx,
            sizePx,
            mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.CHARACTER_SET to "UTF-8",
                // 二维码四周必须留白，否则相机/相册识别会不稳。
                EncodeHintType.MARGIN to 2,
            ),
        )
        val width = matrix.width
        val height = matrix.height
        val pixels = IntArray(width * height) { index ->
            if (matrix.get(index % width, index / width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }.getOrNull()

    /** 从相册图片里识别。系统解码器会按 EXIF 转正，长边缩到 1600 以内再解，够快也够准。 */
    fun decodeUri(context: Context, uri: Uri): String? = runCatching {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val longest = maxOf(info.size.width, info.size.height)
            if (longest > 1600) {
                decoder.setTargetSampleSize((longest + 1599) / 1600)
            }
            // 软件位图：硬件 Bitmap 上 getPixels 会抛异常
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        decodeBitmap(bitmap)
    }.getOrNull()

    fun decodeBitmap(bitmap: Bitmap): String? {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return null
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        return decodeSource(RGBLuminanceSource(width, height, pixels))
    }

    /** 解一帧相机画面。 */
    fun decodeImage(image: ImageProxy): String? = runCatching {
        val plane = image.planes.firstOrNull() ?: return null
        val width = image.width
        val height = image.height
        if (width <= 0 || height <= 0) return null
        val buffer = plane.buffer
        buffer.rewind()
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val luminance = ByteArray(width * height)
        if (pixelStride == 1) {
            for (y in 0 until height) {
                buffer.position(y * rowStride)
                buffer.get(luminance, y * width, width)
            }
        } else {
            for (y in 0 until height) {
                val row = y * rowStride
                for (x in 0 until width) {
                    luminance[y * width + x] = buffer.get(row + x * pixelStride)
                }
            }
        }
        val degrees = image.imageInfo.rotationDegrees
        val (rotated, outWidth, outHeight) = rotateLuminance(luminance, width, height, degrees)
        decodeSource(PlanarYUVLuminanceSource(rotated, outWidth, outHeight, 0, 0, outWidth, outHeight, false))
    }.getOrNull()

    private fun decodeSource(source: LuminanceSource): String? {
        val reader = MultiFormatReader()
        reader.setHints(decodeHints)
        return try {
            reader.decodeWithState(BinaryBitmap(HybridBinarizer(source)))?.text
        } catch (_: Throwable) {
            // ALSO_INVERTED 已经覆盖反色；这里只在真扫不到时返回 null，让下一帧继续。
            null
        } finally {
            reader.reset()
        }
    }

    /**
     * 把 Y 平面转正。相机给的是「传感器方向」，rotationDegrees 是顺时针要转的角度。
     *
     * internal 是为了让 JVM 单测能直接把一张二维码按 0/90/180/270 转一圈再解码
     * （见 `QrRotationTest`）：相机的真实画面在模拟器里验不了，这段纯数组逻辑可以先锁住。
     */
    internal fun rotateLuminance(
        data: ByteArray,
        width: Int,
        height: Int,
        degrees: Int,
    ): Triple<ByteArray, Int, Int> {
        return when (degrees) {
            90 -> {
                val out = ByteArray(width * height)
                val outWidth = height
                for (y in 0 until width) {
                    for (x in 0 until height) {
                        out[y * outWidth + x] = data[(height - 1 - x) * width + y]
                    }
                }
                Triple(out, outWidth, width)
            }
            180 -> {
                val out = ByteArray(width * height) { data[data.size - 1 - it] }
                Triple(out, width, height)
            }
            270 -> {
                val out = ByteArray(width * height)
                val outWidth = height
                for (y in 0 until width) {
                    for (x in 0 until height) {
                        out[y * outWidth + x] = data[x * width + (width - 1 - y)]
                    }
                }
                Triple(out, outWidth, width)
            }
            else -> Triple(data, width, height)
        }
    }
}
