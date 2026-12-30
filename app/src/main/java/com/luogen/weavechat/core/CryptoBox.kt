package com.luogen.weavechat.core

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 用 Android Keystore 里的 AES-GCM 密钥加密落盘的 token / 密码。
 * 设备没有可用 Keystore 时会退回应用私有目录明文（调用方必须在界面上说明）。
 * 解密失败返回空串；AccountStore 保存时会保留旧凭证，避免一次失败把账号清空。
 */
object CryptoBox {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val ALIAS = "weavechat_secret_v1"
    private const val PREFIX = "enc1:"
    private var secretKey: SecretKey? = null

    @Synchronized
    private fun key(): SecretKey? {
        secretKey?.let { return it }
        try {
            val ks = KeyStore.getInstance(ANDROID_KEYSTORE)
            ks.load(null)
            if (ks.containsAlias(ALIAS)) {
                val k = ks.getKey(ALIAS, null) as? SecretKey
                if (k != null) {
                    secretKey = k
                    return k
                }
            }
            val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            kg.init(
                KeyGenParameterSpec.Builder(
                    ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            secretKey = kg.generateKey()
        } catch (_: Exception) {
            secretKey = null
        }
        return secretKey
    }

    /** 当前设备是否能真正用 Keystore 加密；不能时登录页不能再宣称“已加密”。 */
    @JvmStatic
    fun available(): Boolean = key() != null

    @JvmStatic
    fun enc(plain: String?): String {
        if (plain.isNullOrEmpty()) return ""
        val k = key() ?: return plain
        return try {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, k)
            val iv = c.iv
            val ct = c.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
            val out = ByteArray(1 + iv.size + ct.size)
            out[0] = iv.size.toByte()
            System.arraycopy(iv, 0, out, 1, iv.size)
            System.arraycopy(ct, 0, out, 1 + iv.size, ct.size)
            PREFIX + Base64.encodeToString(out, Base64.NO_WRAP)
        } catch (_: Exception) {
            plain
        }
    }

    @JvmStatic
    fun dec(stored: String?): String {
        if (stored.isNullOrEmpty()) return ""
        if (!stored.startsWith(PREFIX)) return stored
        val k = key() ?: return ""
        return try {
            val all = Base64.decode(stored.substring(PREFIX.length), Base64.NO_WRAP)
            val ivLen = all[0].toInt() and 0xff
            val iv = ByteArray(ivLen)
            val ct = ByteArray(all.size - 1 - ivLen)
            System.arraycopy(all, 1, iv, 0, ivLen)
            System.arraycopy(all, 1 + ivLen, ct, 0, ct.size)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, k, GCMParameterSpec(128, iv))
            String(c.doFinal(ct), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            ""
        }
    }
}
