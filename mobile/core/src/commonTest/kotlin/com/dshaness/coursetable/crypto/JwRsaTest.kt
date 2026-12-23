package com.dshaness.coursetable.crypto

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * 1024 位测试公钥（只用于本地测试，私钥未入库）。
 * 向量由 Python 的 pow(m, 65537, n) 生成，和 JVM BigInteger / 浏览器 doPublic 的语义一致。
 */
class JwRsaTest {

    private val modulus = "hlKHwuZoeyBoHUqrLKAfziEAIGP58bLq90DmalJ+8NYIafVrvpkZnBV3FEkNteMtwZqpx/qH5noKeeCQmtgJvISv+bcYIjP1nOkM+CE96pK+6pEdzHzrxFS0LBdZzSDcUJh+GYxVqLl3yh4p8hkNtZ+EDM7I0zuMkvctJQ4PF/0="
    private val exponent = "AQAB"

    @Test
    fun matchesKnownVectorsForShortMessages() {
        assertEquals(
            "74f910ee606f6b635494bfdd1f272b281ae42f6d9ca2fb52a649cb1707cb89c69a9164cc429af995d132c1f248a101070c2268592d703af587ad846e19d816f01400fa5fb935b57e54fcaf7dca26acba387b34cff08b261052fe489599cb7ec6a2abf56b262dcfd943451f9302c3d88da42edc2b655ced323b4b088796dfc9a0",
            JwRsa.modExpHex("a", modulus, exponent),
        )
        assertEquals(
            "39e8af9fdd041e4977ee3c103e0a239ae1d4cdc9f6f16d3c4cac7848a52f3d33afa7cd845347ff0425d20296b0f6d0f7a14c1bb81ed59a330ea55f29786af2acaf77ad4fa94433d619cb599945f51dd1020fa04b7ae0af17254b43e377edea61fbbc29e7c502c34fa620add258c3ec0880d509819ada4adb3baa9ace11f7a7e0",
            JwRsa.modExpHex("abc", modulus, exponent),
        )
    }

    @Test
    fun emptyMessageEncryptsToZero() {
        assertEquals(0, JwRsa.modExpBytes(ByteArray(0), Base64Codec.decode(modulus), Base64Codec.decode(exponent)).size)
        assertEquals("00", JwRsa.modExpHex("", modulus, exponent))
    }

    @Test
    fun leadingZeroBytesDoNotChangeTheInteger() {
        val n = Base64Codec.decode(modulus)
        val e = Base64Codec.decode(exponent)
        val plain = byteArrayOf(1)
        val padded = byteArrayOf(0, 0, 0, 1)
        assertEquals(
            JwRsa.modExpBytes(plain, n, e).toList(),
            JwRsa.modExpBytes(padded, n, e).toList(),
        )
    }

    @Test
    fun longMessagesAreReducedModuloN() {
        val n = Base64Codec.decode(modulus)
        val e = Base64Codec.decode(exponent)
        val long = ByteArray(200) { (it + 1).toByte() }
        val result = JwRsa.modExpBytes(long, n, e)
        assertEquals(
            "2873e18d2c9fc5da72be26d789f5d374af2424ec72675b710f7bc423f7b1f83fee6927a50165c82678f348d55a558524bbcb735a13bf999164c152155f1687b806980fe6f953f206a5dea9a4cc75a61b49225f22a35004d44ded7bf22705a264c0c8e793c6b2abe710791c2273f6f6d07a52d273508b07c4415826f8b2aa9767",
            result.toHex(),
        )
    }

    @Test
    fun pkcs1RejectsTooLongPassword() {
        assertFailsWith<IllegalArgumentException> {
            JwRsa.encryptPasswordPkcs1("x".repeat(118), modulus, exponent)
        }
    }

    private fun ByteArray.toHex(): String = joinToString("") { byte ->
        val value = byte.toInt() and 0xff
        "0123456789abcdef"[value ushr 4].toString() + "0123456789abcdef"[value and 0x0f].toString()
    }

    @Test
    fun base64RoundTripsArbitraryBytes() {
        val bytes = ByteArray(257) { (it * 37).toByte() }
        assertEquals(bytes.toList(), Base64Codec.decode(Base64Codec.encode(bytes)).toList())
    }
}
