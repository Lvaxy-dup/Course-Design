package com.dshaness.coursetable.data

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * 安卓 Keystore 里的 AES 密钥（**不可导出**），给 [JwCredentialsStore] 加密账号密码用。
 *
 * 首次使用时生成，之后一直取同一把；密钥只在 Keystore 内部参与加解密，
 * 应用进程拿不到明文密钥，也不参与云备份。
 *
 * `setRandomizedEncryptionRequired(false)` 的原因：我们自己每次随机生成 12 字节 IV
 * 传给 GCM（见 [JwCredentialsStore]），而 AndroidKeyStore 默认**拒绝调用方自带 IV**
 * （会抛 "Caller-provided IV not permitted"）。这里明确关掉该限制，并保证 IV 每次
 * 都由 SecureRandom 重新生成——GCM 下绝不复用 IV。
 */
object AndroidKeystoreSecretKey : JwSecretKeyProvider {

    private const val PROVIDER = "AndroidKeyStore"
    private const val ALIAS = "coursetable.jw.credentials.v1"

    override fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (keyStore.getKey(ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .setRandomizedEncryptionRequired(false)
                .build(),
        )
        return generator.generateKey()
    }
}
