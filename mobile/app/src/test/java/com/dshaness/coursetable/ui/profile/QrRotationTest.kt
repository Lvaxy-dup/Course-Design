package com.dshaness.coursetable.ui.profile

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 相机帧的「转正」逻辑（Y 平面旋转）单测。
 *
 * 模拟器没有真实相机画面，扫码页的相机链路没法在设备上端到端验；
 * 但旋转是纯数组计算，可以在这里用 ZXing 画一张码、把灰度图按
 * 0/90/180/270 转一遍再解回来——旋转公式写反会立刻红。
 */
class QrRotationTest {

    private val text = "XZ1.rotation-test"

    @Test
    fun `四个方向的旋转都能解回同一段内容`() {
        val matrix = QRCodeWriter().encode(
            text,
            BarcodeFormat.QR_CODE,
            400,
            400,
            mapOf(
                EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                EncodeHintType.MARGIN to 4,
            ),
        )
        val width = matrix.width
        val height = matrix.height
        val upright = ByteArray(width * height) { index ->
            if (matrix.get(index % width, index / width)) 0 else 255.toByte()
        }

        for (degrees in listOf(0, 90, 180, 270)) {
            val (rotated, outWidth, outHeight) = QrCodeAndroid.rotateLuminance(upright, width, height, degrees)
            assertEquals("旋转 $degrees 度后的像素数应保持不变", width * height, rotated.size)
            if (degrees == 90 || degrees == 270) {
                assertEquals(height, outWidth)
                assertEquals(width, outHeight)
            } else {
                assertEquals(width, outWidth)
                assertEquals(height, outHeight)
            }

            val source = PlanarYUVLuminanceSource(rotated, outWidth, outHeight, 0, 0, outWidth, outHeight, false)
            val bitmap = BinaryBitmap(HybridBinarizer(source))
            val decoded = MultiFormatReader().decode(
                bitmap,
                mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)),
            )
            assertEquals("旋转 $degrees 度后解不回原内容", text, decoded.text)
        }
    }

    @Test
    fun `顺转 90 再逆转 90 能还原原图`() {
        val width = 7
        val height = 5
        val original = ByteArray(width * height) { (it * 37 % 256).toByte() }
        val (rotated, rotatedWidth, rotatedHeight) = QrCodeAndroid.rotateLuminance(original, width, height, 90)
        val (restored, restoredWidth, restoredHeight) = QrCodeAndroid.rotateLuminance(
            rotated,
            rotatedWidth,
            rotatedHeight,
            270,
        )
        assertEquals(width, restoredWidth)
        assertEquals(height, restoredHeight)
        assertTrue("转一圈后内容不一致", original.contentEquals(restored))
    }
}
