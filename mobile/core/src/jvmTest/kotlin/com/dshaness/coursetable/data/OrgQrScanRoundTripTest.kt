package com.dshaness.coursetable.data

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 真正画一张二维码再扫回来。
 *
 * 这一条在 JVM 上用 ZXing 生成/解码（**只在测试里**引 ZXing；:core 的主源码依旧纯 Kotlin），
 * 验的是「编码内容 + 纠错级别 M + 1800 字节上限」这套组合在二维码符号层面真的成立，
 * 而不是只有字符串能来回转。
 *
 * 设备上的实测见 HANDOFF：安卓 app 里生成 → 截图 → 从相册扫码 → 成员进表。
 */
class OrgQrScanRoundTripTest {

    @Test
    fun `满载课表的二维码画出来能扫回同一段内容`() {
        val encoded = assertIs<MemberQrEncode.Encoded>(MemberQrCode.encode(OrgFixtures.member()))
        val text = encoded.text

        val hints = mapOf(
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
            EncodeHintType.MARGIN to 4,
            EncodeHintType.CHARACTER_SET to "UTF-8",
        )
        // 显式给尺寸并留白边（quiet zone）：和 app 里画码的做法一致，也避免 0 尺寸退化。
        val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 1200, 1200, hints)
        assertTrue(matrix.width > 20, "二维码尺寸异常：" + matrix.width)

        val pixels = IntArray(matrix.width * matrix.height) { index ->
            if (matrix.get(index % matrix.width, index / matrix.width)) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(matrix.width, matrix.height, pixels)))
        val decoded = assertNotNull(
            MultiFormatReader().decode(
                bitmap,
                mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)),
            ),
            "二维码没能扫回来",
        )
        assertEquals(text, decoded.text)
        println("二维码内容 " + encoded.bytes + " 字节，已用 ZXing 画成 " + matrix.width + "×" + matrix.height + " 的码并扫回")

        // 扫回来的内容还能解回成员
        val member = assertIs<MemberQrDecode.Success>(MemberQrCode.decode(decoded.text)).member
        assertEquals("张三", member.name)
        assertEquals(23, member.courses.size)
    }
}
