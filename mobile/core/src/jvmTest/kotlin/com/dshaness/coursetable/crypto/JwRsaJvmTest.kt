package com.dshaness.coursetable.crypto

import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPrivateKeySpec
import java.util.Base64
import javax.crypto.Cipher
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals

/** 用 JVM 的 BigInteger / JCE 当对照，逐字节验证纯 Kotlin 的大整数与 PKCS#1。 */
class JwRsaJvmTest {

    private val modulusB64 = "hlKHwuZoeyBoHUqrLKAfziEAIGP58bLq90DmalJ+8NYIafVrvpkZnBV3FEkNteMtwZqpx/qH5noKeeCQmtgJvISv+bcYIjP1nOkM+CE96pK+6pEdzHzrxFS0LBdZzSDcUJh+GYxVqLl3yh4p8hkNtZ+EDM7I0zuMkvctJQ4PF/0="
    private val exponentB64 = "AQAB"
    private val privateExponentB64 = "AvC1tpM5wxo4P+M6yyuyeTNj5TxIWXKtGIj5POdojnKM9W7RHeIMO2Gv590v2Y+rGH4UzIMZgaF3Gb22mfZz2L39ZnDq2sUgXof2UJ43aw9Vl61dZV5r50KpJScGnBNzYgHA4sH043ki1YUV62E1QwYZHbBeJ5vA5w4Zzl2Ey/E="

    private val modulus: BigInteger = BigInteger(1, b64(modulusB64))
    private val exponent: BigInteger = BigInteger(1, b64(exponentB64))

    @Test
    fun pureKotlinModExpMatchesBigIntegerForEdgeCases() {
        val messages = listOf(
            ByteArray(0),
            byteArrayOf(0),
            byteArrayOf(1),
            byteArrayOf(0, 0, 1),
            byteArrayOf(0x7f, 0x00, 0x00, 0x01),
            "fakepass123".encodeToByteArray(),
            ByteArray(117) { (it * 7 + 3).toByte() },
            ByteArray(200) { (it * 11 + 1).toByte() },
        )
        for (message in messages) {
            val expected = BigInteger(1, message).modPow(exponent, modulus)
            val actual = JwRsa.modExpBytes(message, b64(modulusB64), b64(exponentB64))
            assertContentEquals(fromUnsigned(expected), actual, "message size = " + message.size)
        }
    }

    @Test
    fun pureKotlinModExpMatchesBigIntegerForRandomMessages() {
        val random = Random(20261018)
        repeat(20) {
            val size = random.nextInt(0, 260)
            val message = random.nextBytes(size)
            val expected = BigInteger(1, message).modPow(exponent, modulus)
            val actual = JwRsa.modExpBytes(message, b64(modulusB64), b64(exponentB64))
            assertContentEquals(fromUnsigned(expected), actual, "random message size = " + size)
        }
    }

    @Test
    fun pkcs1CiphertextDecryptsWithJce() {
        val privateKey = privateKey(modulus, BigInteger(1, b64(privateExponentB64)))
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.DECRYPT_MODE, privateKey) }
        for (password in listOf("a", "fakepass123", "密码Test123", "x".repeat(117))) {
            val encrypted = JwRsa.encryptPasswordPkcs1(password, modulusB64, exponentB64)
            val decrypted = String(cipher.doFinal(Base64.getDecoder().decode(encrypted)), Charsets.UTF_8)
            assertEquals(password, decrypted)
        }
    }

    @Test
    fun pkcs1AcceptsModulusWithLeadingSignByte() {
        // 旧测试用 BigInteger.toByteArray() 编码公钥，最高位为 1 时自带一个前导 0。
        val raw = b64(modulusB64)
        val withSignByte = byteArrayOf(0) + raw
        val modulusWithZero = Base64.getEncoder().encodeToString(withSignByte)
        val privateKey = privateKey(modulus, BigInteger(1, b64(privateExponentB64)))
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.DECRYPT_MODE, privateKey) }
        val encrypted = JwRsa.encryptPasswordPkcs1("fakepass123", modulusWithZero, exponentB64)
        assertEquals("fakepass123", String(cipher.doFinal(Base64.getDecoder().decode(encrypted)), Charsets.UTF_8))
    }

    @Test
    fun pkcs1UsesFreshRandomPadding() {
        val first = JwRsa.encryptPasswordPkcs1("fakepass123", modulusB64, exponentB64)
        val second = JwRsa.encryptPasswordPkcs1("fakepass123", modulusB64, exponentB64)
        assertNotEquals(first, second)
    }

    @Test
    fun worksWith2048BitFakeServerKey() {
        val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val public = pair.public as RSAPublicKey
        val private = pair.private as RSAPrivateKey
        val n = unsignedBase64(public.modulus)
        val e = unsignedBase64(public.publicExponent)
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.DECRYPT_MODE, private) }
        val encrypted = JwRsa.encryptPasswordPkcs1("fakepass123", n, e)
        assertEquals("fakepass123", String(cipher.doFinal(Base64.getDecoder().decode(encrypted)), Charsets.UTF_8))
        assertFailsWith<IllegalArgumentException> {
            JwRsa.encryptPasswordPkcs1("x".repeat(246), n, e)
        }
    }

    @Test
    fun base64MatchesJavaDecoderForRandomBytes() {
        repeat(20) {
            val bytes = Random(it).nextBytes(it * 13)
            val kotlinEncoded = Base64Codec.encode(bytes)
            assertEquals(Base64.getEncoder().encodeToString(bytes), kotlinEncoded)
            assertContentEquals(bytes, Base64Codec.decode(kotlinEncoded))
        }
    }

    private fun privateKey(n: BigInteger, d: BigInteger) =
        KeyFactory.getInstance("RSA").generatePrivate(RSAPrivateKeySpec(n, d))

    private fun b64(value: String): ByteArray = Base64.getDecoder().decode(value)

    private fun unsignedBase64(value: BigInteger): String {
        val bytes = value.toByteArray()
        val trimmed = if (bytes.isNotEmpty() && bytes[0] == 0.toByte()) bytes.copyOfRange(1, bytes.size) else bytes
        return Base64.getEncoder().encodeToString(trimmed)
    }

    private fun fromUnsigned(value: BigInteger): ByteArray {
        if (value.signum() == 0) return ByteArray(0)
        val bytes = value.toByteArray()
        return if (bytes.isNotEmpty() && bytes[0] == 0.toByte()) bytes.copyOfRange(1, bytes.size) else bytes
    }
}
