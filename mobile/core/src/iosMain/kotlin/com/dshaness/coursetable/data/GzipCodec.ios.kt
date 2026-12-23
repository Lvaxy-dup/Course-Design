package com.dshaness.coursetable.data

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.zlib.Z_BUF_ERROR
import platform.zlib.Z_DEFLATED
import platform.zlib.Z_DEFAULT_COMPRESSION
import platform.zlib.Z_DEFAULT_STRATEGY
import platform.zlib.Z_FINISH
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.compressBound
import platform.zlib.deflate
import platform.zlib.deflateEnd
import platform.zlib.deflateInit2_
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream
import platform.zlib.zlibVersion

/**
 * iOS 实现：Kotlin/Native 自带的 zlib。
 *
 * 用 `windowBits = 15 + 16`（gzip 容器）——和 JVM 的 GZIPOutputStream 是同一种格式，
 * 两端的二维码内容可以互相解。**不要**换成裸 deflate（15），否则 Java 的 GZIPInputStream
 * 会报「Not in GZIP format」。
 */
@OptIn(ExperimentalForeignApi::class)
internal actual object GzipCodec {

    private const val GZIP_WINDOW_BITS = 15 + 16

    actual fun compress(bytes: ByteArray): ByteArray {
        if (bytes.isEmpty()) return ByteArray(0)
        return memScoped {
            val strm = alloc<z_stream>()
            val bound = compressBound(bytes.size.toULong()).toInt() + 32
            val out = ByteArray(bound)
            val init = deflateInit2_(
                strm = strm.ptr,
                level = Z_DEFAULT_COMPRESSION,
                method = Z_DEFLATED,
                windowBits = GZIP_WINDOW_BITS,
                memLevel = 8,
                strategy = Z_DEFAULT_STRATEGY,
                version = zlibVersion()?.toKString(),
                stream_size = sizeOf<z_stream>().toInt(),
            )
            if (init != Z_OK) error("zlib deflateInit2 失败：$init")
            try {
                val produced = bytes.usePinned { input ->
                    out.usePinned { output ->
                        strm.next_in = input.addressOf(0).reinterpret()
                        strm.avail_in = bytes.size.toUInt()
                        strm.next_out = output.addressOf(0).reinterpret()
                        strm.avail_out = out.size.toUInt()
                        val ret = deflate(strm.ptr, Z_FINISH)
                        if (ret != Z_STREAM_END) error("zlib deflate 失败：$ret")
                        out.size - strm.avail_out.toInt()
                    }
                }
                out.copyOf(produced)
            } finally {
                deflateEnd(strm.ptr)
            }
        }
    }

    actual fun decompress(bytes: ByteArray, maxBytes: Int): ByteArray {
        if (bytes.isEmpty()) return ByteArray(0)
        return memScoped {
            val strm = alloc<z_stream>()
            val init = inflateInit2_(
                strm = strm.ptr,
                windowBits = GZIP_WINDOW_BITS,
                version = zlibVersion()?.toKString(),
                stream_size = sizeOf<z_stream>().toInt(),
            )
            if (init != Z_OK) error("zlib inflateInit2 失败：$init")
            try {
                val chunk = ByteArray(16 * 1024)
                val parts = mutableListOf<ByteArray>()
                var total = 0
                bytes.usePinned { input ->
                    strm.next_in = input.addressOf(0).reinterpret()
                    strm.avail_in = bytes.size.toUInt()
                    while (true) {
                        val ret = chunk.usePinned { output ->
                            strm.next_out = output.addressOf(0).reinterpret()
                            strm.avail_out = chunk.size.toUInt()
                            val r = inflate(strm.ptr, Z_NO_FLUSH)
                            if (r != Z_OK && r != Z_STREAM_END && r != Z_BUF_ERROR) {
                                error("zlib inflate 失败：$r")
                            }
                            r
                        }
                        val produced = chunk.size - strm.avail_out.toInt()
                        if (produced > 0) {
                            total += produced
                            if (total > maxBytes) error("解压后的内容过大")
                            parts += chunk.copyOf(produced)
                        }
                        if (ret == Z_STREAM_END) break
                        // 输入吃完了还没有结束：数据被截断。
                        if (strm.avail_in == 0u && produced == 0) error("二维码内容不完整")
                    }
                }
                val result = ByteArray(total)
                var offset = 0
                parts.forEach {
                    it.copyInto(result, offset)
                    offset += it.size
                }
                result
            } finally {
                inflateEnd(strm.ptr)
            }
        }
    }
}
