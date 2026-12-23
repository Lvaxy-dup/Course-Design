package com.dshaness.coursetable.data

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** JVM / 安卓实现：JDK 自带的 gzip（不引第三方库，也不进 APK 体积）。 */
internal actual object GzipCodec {

    actual fun compress(bytes: ByteArray): ByteArray {
        if (bytes.isEmpty()) return ByteArray(0)
        val out = ByteArrayOutputStream(bytes.size / 2 + 32)
        GZIPOutputStream(out).use { it.write(bytes) }
        return out.toByteArray()
    }

    actual fun decompress(bytes: ByteArray, maxBytes: Int): ByteArray {
        if (bytes.isEmpty()) return ByteArray(0)
        return GZIPInputStream(ByteArrayInputStream(bytes)).use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                if (out.size() + read > maxBytes) error("解压后的内容过大")
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
    }
}
