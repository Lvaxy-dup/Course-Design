package com.dshaness.coursetable.data

/**
 * gzip 压缩/解压的平台缝。
 *
 * 二维码内容要尽量短，所以 [MemberQrCode] 把紧凑 JSON 压一遍再 Base64URL。
 * 压缩本身不是业务逻辑（也不该在 :core 里手写 deflate），两端各用系统的 zlib：
 * JVM / 安卓是 java.util.zip，iOS 是 Kotlin/Native 自带的 `platform.zlib`。
 *
 * 放在 expect/actual 里而不是让界面各压一次，是为了让「编码 → 解码」整条链路都能在
 * :core 的单测里跑（JVM 与 iOS 各跑一遍同一批 commonTest）。
 */
internal expect object GzipCodec {
    fun compress(bytes: ByteArray): ByteArray

    /**
     * 解压，并限制输出上限。
     *
     * [maxBytes] 是防 gzip bomb 的硬闸：二维码原文只有 1.8 KB，正常内容不可能解出 1 MB。
     */
    fun decompress(bytes: ByteArray, maxBytes: Int): ByteArray
}
