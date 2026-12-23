package com.dshaness.coursetable.crypto

/**
 * 正方登录页的 RSA 公钥加密（纯 Kotlin，JVM / Android / iOS 共用）。
 *
 * 实查真实登录页（2026-10-18，只读 GET 公网登录页与 login.js / rsa.js）：
 * - login.js 用 b64tohex 解出 n / e，调用 RSAKey.encrypt；
 * - rsa.js 的 RSAEncrypt 先做 PKCS#1 v1.5 的 pkcs1pad2，再裸模幂，最后 hex2b64。
 * 所以协议登录必须输出 Base64(PKCS#1 填充后的密文)，只做裸模幂会被学校判密码错误。
 *
 * 这里同时提供：
 * - [modExpHex] / [modExpBytes]：裸模幂（与浏览器里 doPublic 的结果逐字节一致），
 *   单测用 JVM BigInteger 对照；
 * - [encryptPasswordPkcs1]：协议登录实际用的 PKCS#1 v1.5 + Base64。
 */
object JwRsa {

    /** 裸模幂，返回最短大端字节（前导零不补）。 */
    fun modExpBytes(message: ByteArray, modulus: ByteArray, exponent: ByteArray): ByteArray {
        val n = Nat.fromBytes(modulus)
        if (n.isZero) throw IllegalArgumentException("RSA 模数不能为 0")
        val e = Nat.fromBytes(exponent)
        val base = Nat.fromBytes(message).mod(n)
        val result = if (n.isOne) Nat.zero else base.modExp(e, n)
        return result.toMinimalBytes()
    }

    /**
     * 浏览器 RSAKey.encrypt 的 hex 输出（偶数位、小写；与 hex2b64 之前的中间值一致）。
     * 明文按 UTF-8 当成大整数，不做 PKCS#1 填充。
     */
    fun modExpHex(message: String, modulusBase64: String, exponentBase64: String): String {
        val bytes = modExpBytes(
            message.encodeToByteArray(),
            Base64Codec.decode(modulusBase64),
            Base64Codec.decode(exponentBase64),
        )
        return toEvenHex(bytes)
    }

    /**
     * 协议登录实际提交的密码：PKCS#1 v1.5 填充 + 模幂 + Base64。
     *
     * 明文上限是模长 - 11 字节（1024 位模 = 117 字节）；超过就直接报错，不提交半截密码。
     */
    fun encryptPasswordPkcs1(password: String, modulusBase64: String, exponentBase64: String): String {
        val modulus = Base64Codec.decode(modulusBase64)
        val exponent = Base64Codec.decode(exponentBase64)
        val n = Nat.fromBytes(modulus)
        if (n.isZero) throw IllegalArgumentException("RSA 模数不能为 0")
        val message = password.encodeToByteArray()
        // 学校给的 Base64 有时带一个前导 0（BigInteger.toByteArray 的符号位），
        // 模长必须按实际有效位算，否则 PKCS#1 块会多 1 字节、服务端解不开。
        val keyLength = (n.bitLength() + 7) / 8
        require(keyLength >= 11) { "RSA 公钥长度不足" }
        require(message.size <= keyLength - 11) { "教务密码过长，无法用当前公钥加密" }
        val block = ByteArray(keyLength)
        block[0] = 0
        block[1] = 2
        val paddingLength = keyLength - message.size - 3
        val random = jwSecureRandomBytes(paddingLength)
        for (i in 0 until paddingLength) {
            block[2 + i] = if (random[i] == 0.toByte()) 1 else random[i]
        }
        block[2 + paddingLength] = 0
        message.copyInto(block, destinationOffset = 3 + paddingLength)
        val encrypted = Nat.fromBytes(block).modExp(Nat.fromBytes(exponent), n).toFixedBytes(keyLength)
        return Base64Codec.encode(encrypted)
    }

    /** 兼容旧调用点的名字；语义就是 PKCS#1 v1.5 + Base64。 */
    fun encryptPassword(password: String, modulusBase64: String, exponentBase64: String): String =
        encryptPasswordPkcs1(password, modulusBase64, exponentBase64)

    private fun toEvenHex(bytes: ByteArray): String {
        if (bytes.isEmpty()) return "00"
        val builder = StringBuilder(bytes.size * 2)
        for (byte in bytes) {
            val value = byte.toInt() and 0xff
            builder.append(HEX[value ushr 4])
            builder.append(HEX[value and 0x0f])
        }
        if (builder.length % 2 == 1) builder.insert(0, '0')
        return builder.toString()
    }

    private const val HEX = "0123456789abcdef"
}

/** 手写 Base64（不依赖 java.util.Base64 / NSData，两个平台同一份实现）。 */
internal object Base64Codec {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private val REVERSE = IntArray(128) { -1 }.also { table ->
        ALPHABET.forEachIndexed { index, c -> table[c.code] = index }
    }

    fun encode(bytes: ByteArray): String {
        val out = StringBuilder((bytes.size + 2) / 3 * 4)
        var i = 0
        while (i < bytes.size) {
            val b0 = bytes[i].toInt() and 0xff
            val b1 = if (i + 1 < bytes.size) bytes[i + 1].toInt() and 0xff else 0
            val b2 = if (i + 2 < bytes.size) bytes[i + 2].toInt() and 0xff else 0
            out.append(ALPHABET[b0 ushr 2])
            out.append(ALPHABET[((b0 and 0x03) shl 4) or (b1 ushr 4)])
            out.append(if (i + 1 < bytes.size) ALPHABET[((b1 and 0x0f) shl 2) or (b2 ushr 6)] else '=')
            out.append(if (i + 2 < bytes.size) ALPHABET[b2 and 0x3f] else '=')
            i += 3
        }
        return out.toString()
    }

    fun decode(text: String): ByteArray {
        val clean = text.filterNot { it.isWhitespace() }
        require(clean.length % 4 == 0) { "Base64 长度不合法" }
        val out = ByteArray(clean.length / 4 * 3)
        var outIndex = 0
        var i = 0
        while (i < clean.length) {
            val c0 = value(clean[i])
            val c1 = value(clean[i + 1])
            val c2 = if (clean[i + 2] == '=') 0 else value(clean[i + 2])
            val c3 = if (clean[i + 3] == '=') 0 else value(clean[i + 3])
            val triple = (c0 shl 18) or (c1 shl 12) or (c2 shl 6) or c3
            out[outIndex++] = (triple ushr 16).toByte()
            if (clean[i + 2] != '=') out[outIndex++] = (triple ushr 8).toByte()
            if (clean[i + 3] != '=') out[outIndex++] = triple.toByte()
            i += 4
        }
        return out.copyOf(outIndex)
    }

    private fun value(c: Char): Int {
        require(c.code < REVERSE.size && REVERSE[c.code] >= 0) { "Base64 字符不合法" }
        return REVERSE[c.code]
    }
}

/**
 * 任意精度无符号整数，只实现 RSA 需要的运算。
 *
 * 表示：小端 IntArray，每个 Int 存一个 32 位 limb（按无符号解释）。
 * 模幂用平方-乘 + 逐位长除法；1024 位模、65537 指数在手机上也是毫秒级。
 */
internal class Nat private constructor(private val limbs: IntArray) {

    val isZero: Boolean get() = limbs.isEmpty()

    val isOne: Boolean get() = limbs.size == 1 && limbs[0] == 1

    fun bitLength(): Int {
        if (limbs.isEmpty()) return 0
        val top = limbs.last()
        return (limbs.size - 1) * 32 + (32 - top.countLeadingZeroBits())
    }

    fun bit(index: Int): Boolean {
        val limb = index / 32
        if (limb >= limbs.size) return false
        return (limbs[limb] ushr (index % 32)) and 1 == 1
    }

    fun compare(other: Nat): Int {
        if (limbs.size != other.limbs.size) return limbs.size.compareTo(other.limbs.size)
        for (i in limbs.indices.reversed()) {
            val left = limbs[i].toLong() and 0xffffffffL
            val right = other.limbs[i].toLong() and 0xffffffffL
            if (left != right) return left.compareTo(right)
        }
        return 0
    }

    fun shl1(): Nat {
        if (limbs.isEmpty()) return this
        val out = IntArray(limbs.size + 1)
        var carry = 0
        for (i in limbs.indices) {
            val value = limbs[i]
            out[i] = (value shl 1) or carry
            carry = value ushr 31
        }
        out[limbs.size] = carry
        return Nat(trim(out))
    }

    fun plusOne(): Nat {
        val out = limbs.copyOf()
        var i = 0
        while (i < out.size) {
            if (out[i] != -1) {
                out[i] += 1
                return Nat(trim(out))
            }
            out[i] = 0
            i++
        }
        return Nat(trim(out + 1))
    }

    fun subtract(other: Nat): Nat {
        require(compare(other) >= 0)
        val out = IntArray(limbs.size)
        var borrow = 0L
        for (i in limbs.indices) {
            val left = (limbs[i].toLong() and 0xffffffffL) - borrow
            val right = if (i < other.limbs.size) other.limbs[i].toLong() and 0xffffffffL else 0L
            var result = left - right
            if (result < 0) {
                result += 0x100000000L
                borrow = 1
            } else {
                borrow = 0
            }
            out[i] = result.toInt()
        }
        return Nat(trim(out))
    }

    fun multiply(other: Nat): Nat {
        if (isZero || other.isZero) return zero
        val out = IntArray(limbs.size + other.limbs.size + 1)
        for (i in limbs.indices) {
            var carry = 0L
            val left = limbs[i].toLong() and 0xffffffffL
            for (j in other.limbs.indices) {
                val index = i + j
                val current = (out[index].toLong() and 0xffffffffL) + left * (other.limbs[j].toLong() and 0xffffffffL) + carry
                out[index] = current.toInt()
                carry = current ushr 32
            }
            var index = i + other.limbs.size
            while (carry != 0L) {
                val current = (out[index].toLong() and 0xffffffffL) + carry
                out[index] = current.toInt()
                carry = current ushr 32
                index++
            }
        }
        return Nat(trim(out))
    }

    fun mod(modulus: Nat): Nat {
        if (modulus.isZero) throw IllegalArgumentException("模数不能为 0")
        if (modulus.isOne) return zero
        if (compare(modulus) < 0) return this
        var remainder = zero
        for (i in bitLength() - 1 downTo 0) {
            remainder = remainder.shl1()
            if (bit(i)) remainder = remainder.plusOne()
            if (remainder.compare(modulus) >= 0) remainder = remainder.subtract(modulus)
        }
        return remainder
    }

    fun modExp(exponent: Nat, modulus: Nat): Nat {
        if (modulus.isOne) return zero
        var result = one.mod(modulus)
        for (i in exponent.bitLength() - 1 downTo 0) {
            result = result.multiply(result).mod(modulus)
            if (exponent.bit(i)) result = result.multiply(this).mod(modulus)
        }
        return result
    }

    fun toMinimalBytes(): ByteArray {
        if (isZero) return ByteArray(0)
        val size = (bitLength() + 7) / 8
        val out = ByteArray(size)
        for (byteIndex in 0 until size) {
            val limb = byteIndex / 4
            val shift = (byteIndex % 4) * 8
            out[size - 1 - byteIndex] = ((limbs[limb] ushr shift) and 0xff).toByte()
        }
        return out
    }

    fun toFixedBytes(size: Int): ByteArray {
        val minimal = toMinimalBytes()
        require(minimal.size <= size) { "RSA 结果超过模长" }
        if (minimal.size == size) return minimal
        return ByteArray(size - minimal.size) + minimal
    }

    companion object {
        val zero: Nat = Nat(IntArray(0))
        val one: Nat = Nat(intArrayOf(1))

        fun fromBytes(bytes: ByteArray): Nat {
            var start = 0
            while (start < bytes.size && bytes[start] == 0.toByte()) start++
            if (start >= bytes.size) return zero
            val remaining = bytes.size - start
            val limbs = IntArray((remaining + 3) / 4)
            for (i in 0 until remaining) {
                val byteValue = bytes[bytes.size - 1 - i].toInt() and 0xff
                limbs[i / 4] = limbs[i / 4] or (byteValue shl ((i % 4) * 8))
            }
            return Nat(trim(limbs))
        }

        private fun trim(value: IntArray): IntArray {
            var end = value.size
            while (end > 0 && value[end - 1] == 0) end--
            return if (end == value.size) value else value.copyOf(end)
        }
    }
}

expect fun jwSecureRandomBytes(count: Int): ByteArray
