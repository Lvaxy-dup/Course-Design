package com.dshaness.coursetable.data

import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
internal data class JwCredentialsPayload(
    val username: String,
    val password: String,
    val baseUrl: String = "",
)

/** 提供加密用的 AES 密钥。安卓上来自 Keystore；单元测试里用内存里现生成的密钥。 */
fun interface JwSecretKeyProvider {
    fun secretKey(): SecretKey
}

/**
 * 教务系统账号密码的本地存储。
 *
 * **选型：自己用 Keystore 里的 AES 密钥 + AES/GCM 加密文件**（而不是
 * EncryptedSharedPreferences），依据有三条：
 * 1. `androidx.security:security-crypto` 的 `EncryptedSharedPreferences` 已被 AndroidX
 *    标记为 deprecated，官方建议新代码改用平台 Keystore / 自管密钥，不适合再往新功能上引；
 * 2. 自管方案把「密钥在 Keystore、密文在文件」分得很干净，加解密是纯 JVM 代码，
 *    可以直接在 `:app:testDebugUnitTest` 里跑（EncryptedSharedPreferences 依赖 Android
 *    运行时，不加 Robolectric 根本测不了）；本类因此能在 CI / JVM 上验证「存→读→清除」
 *    与「密文里不含明文」；
 * 3. 文件放在 **noBackupFilesDir**：Keystore 密钥本来就不参与备份，备份一份解不开的
 *    密文没有意义，还平白多一处可能被云备份带走的敏感文件。
 *
 * 格式是 `[12 字节随机 IV][GCM 密文 + tag]`，每次写都用新 IV（GCM 下 IV 复用是致命的）。
 * 密钥不落盘、不出 Keystore；账号密码只在「填进学校自己的登录页」时解密一次，
 * 绝不写日志、绝不上报、绝不发给任何第三方。
 */
class JwCredentialsStore(
    private val file: File,
    private val keyProvider: JwSecretKeyProvider,
) {

    private val random = SecureRandom()

    fun save(username: String, password: String, baseUrl: String) {
        val payload = Json.encodeToString(
            JwCredentialsPayload.serializer(),
            JwCredentialsPayload(username = username, password = password, baseUrl = baseUrl),
        )
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider.secretKey(), GCMParameterSpec(TAG_BITS, iv))
        val body = cipher.doFinal(payload.toByteArray(Charsets.UTF_8))
        file.parentFile?.mkdirs()
        file.writeBytes(iv + body)
    }

    fun load(): JwCredentials? {
        if (!file.exists()) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (bytes.size <= IV_BYTES) return null
        return runCatching {
            val iv = bytes.copyOfRange(0, IV_BYTES)
            val body = bytes.copyOfRange(IV_BYTES, bytes.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, keyProvider.secretKey(), GCMParameterSpec(TAG_BITS, iv))
            val payload = Json.decodeFromString(
                JwCredentialsPayload.serializer(),
                String(cipher.doFinal(body), Charsets.UTF_8),
            )
            JwCredentials(payload.username, payload.password, payload.baseUrl)
                .takeIf { it.username.isNotEmpty() && it.password.isNotEmpty() }
        }.getOrNull()
    }

    fun clear() {
        runCatching { file.delete() }
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
    }
}
