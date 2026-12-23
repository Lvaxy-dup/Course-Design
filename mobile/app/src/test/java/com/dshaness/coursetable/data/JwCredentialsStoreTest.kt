package com.dshaness.coursetable.data

import java.io.File
import java.nio.file.Files
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 账号密码存储层。**全部用假值**（"测试同学" / "不是真密码"），
 * 绝不拿真账号密码跑任何测试，也不会碰真实登录接口。
 *
 * 这里能把「存 → 读 → 清除」和「文件里没有明文」都测到，靠的是
 * [JwCredentialsStore] 的加解密是纯 JVM 代码、密钥由测试自己给（真机上是 Keystore 提供）。
 */
class JwCredentialsStoreTest {

    private val username = "测试同学"
    private val password = "假密码-不要外传-1234"
    private val baseUrl = "http://127.0.0.1:8765"

    private fun tempFile(): File =
        File(Files.createTempDirectory("jw-credentials").toFile(), "jw_credentials.bin")

    private fun newKey(): SecretKey =
        KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun storeOn(file: File, key: SecretKey) = JwCredentialsStore(file) { key }

    @Test
    fun `存了能原样读回`() {
        val file = tempFile()
        val key = newKey()
        val store = storeOn(file, key)

        store.save(username, password, baseUrl)

        val loaded = store.load()
        assertEquals(username, loaded?.username)
        assertEquals(password, loaded?.password)
        assertEquals("地址要一起存，换学校时才不会串", baseUrl, loaded?.baseUrl)
        assertTrue("密文文件应该真的写出来了", file.exists())
    }

    @Test
    fun `清除之后读不到，文件也没了`() {
        val file = tempFile()
        val store = storeOn(file, newKey())
        store.save(username, password, baseUrl)
        assertTrue(file.exists())

        store.clear()

        assertNull(store.load())
        assertFalse("清除应该把密文文件删掉", file.exists())
    }

    /** 安全底线：磁盘上任何地方都不能出现明文账号或密码。 */
    @Test
    fun `密文文件里找不到明文账号和密码`() {
        val file = tempFile()
        storeOn(file, newKey()).save(username, password, baseUrl)

        val raw = file.readBytes().toString(Charsets.ISO_8859_1)
        val utf8 = file.readBytes().toString(Charsets.UTF_8)
        assertFalse("文件里出现了明文账号", raw.contains(username) || utf8.contains(username))
        assertFalse("文件里出现了明文密码", raw.contains(password) || utf8.contains(password))
        assertFalse("文件里不该是 JSON 明文", raw.contains("username") || raw.contains("password"))
    }

    @Test
    fun `没存过时读出来是 null，不崩`() {
        assertNull(storeOn(tempFile(), newKey()).load())
    }

    @Test
    fun `换一把密钥（比如 Keystore 密钥丢了）读不出来，也不崩`() {
        val file = tempFile()
        storeOn(file, newKey()).save(username, password, baseUrl)

        val other = storeOn(file, newKey())

        assertNull(other.load())
    }

    @Test
    fun `密文被改一个字节就读不出来（GCM 会校验）`() {
        val file = tempFile()
        val store = storeOn(file, newKey())
        store.save(username, password, baseUrl)

        val bytes = file.readBytes()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 0x01).toByte()
        file.writeBytes(bytes)

        assertNull("被篡改的密文不该被解回来", store.load())
    }

    @Test
    fun `覆盖保存用新 IV：两次的密文不一样`() {
        val file = tempFile()
        val key = newKey()
        val store = storeOn(file, key)

        store.save(username, password, baseUrl)
        val first = file.readBytes()
        store.save(username, password, baseUrl)
        val second = file.readBytes()

        // 同样的明文、同样的密钥，密文必须不同（IV 每次随机）
        assertFalse("两次密文相同说明 IV 被复用了", first.contentEquals(second))
        assertEquals(username, store.load()?.username)
    }
}
