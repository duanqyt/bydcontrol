package com.dphonor.roadbook.data.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * DK 等敏感字符串的安全落盘（审计 #18/#7-1 最小改造）。
 *
 * 方案：AndroidKeyStore 生成 AES-256 GCM 密钥（别名 [KEY_ALIAS]，不可导出），
 * encrypt() 产出 `0x02 版本头 ‖ 12 字节 IV ‖ 密文`，decrypt() 校验版本头后解出明文。
 * 旧明文（无版本头）不进 decrypt() 的合法格式，由调用方识别后走一次性迁移覆写
 * （判据见 [DkPrefCompat.parseStored]，覆写动作由调用方完成）。
 *
 * minSdk 26，AndroidKeyStore AES/GCM 从 API 23 起可用，无需兼容分支。
 * KeyStore 不可用时（极罕见）加密接口抛异常，由调用方决定降级策略，
 * 不做「加密失败退回明文」的静默降级。context 参数目前未直接使用，
 * 保留是为后续若迁移到 EncryptedSharedPreferences / DataStore 时接口不变。
 */
object SecretStore {

    /** 密文版本字节：0x02 = 版本头 + IV + AES/GCM 密文（v1 预留给旧的 base64 方案）。 */
    const val VERSION_BYTE: Int = 0x02

    /** KeyStore 内密钥别名。 */
    const val KEY_ALIAS = "byd_dk_key"

    private const val ANDROID_KEY_STORE = "AndroidKeyStore"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_LENGTH = 12
    private const val GCM_TAG_BITS = 128

    /**
     * 加密并组装带版本头的密文（版本头 ‖ IV ‖ cipher）。
     * 每次加密都生成新的随机 IV（Cipher 内部随机），同一明文多次加密产出不同密文。
     * 明文为空时返回空串（调用方语义：无 DK 不落盘）。
     */
    @JvmStatic
    fun encrypt(context: Context, plain: String): String {
        if (plain.isEmpty()) return ""
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, loadOrCreateKey())
        val iv = cipher.iv
        require(iv.size == GCM_IV_LENGTH) { "GCM IV 长度异常: ${iv.size}" }
        val body = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val out = ByteArray(1 + iv.size + body.size)
        out[0] = VERSION_BYTE.toByte()
        System.arraycopy(iv, 0, out, 1, iv.size)
        System.arraycopy(body, 0, out, 1 + iv.size, body.size)
        return java.util.Base64.getEncoder().encodeToString(out)
    }

    /** 解密带版本头的密文；明文直接传入抛 [IllegalArgumentException]（防误用）。 */
    @JvmStatic
    fun decrypt(context: Context, stored: String): String {
        if (stored.isEmpty()) return ""
        val all = java.util.Base64.getDecoder().decode(stored)
        require(all.isNotEmpty() && (all[0].toInt() and 0xFF) == VERSION_BYTE) {
            "密文缺少 0x02 版本头，可能是旧明文未迁移"
        }
        val iv = all.copyOfRange(1, 1 + GCM_IV_LENGTH)
        val body = all.copyOfRange(1 + GCM_IV_LENGTH, all.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, loadOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(body), Charsets.UTF_8)
    }

    /** 密文是否带版本头（供调用方判断是否为待迁移的旧明文）。 */
    @JvmStatic
    fun hasVersionHeader(stored: String): Boolean {
        if (stored.isEmpty()) return false
        val decoded = runCatching { java.util.Base64.getDecoder().decode(stored) }.getOrNull()
            ?: return false
        return decoded.isNotEmpty() && (decoded[0].toInt() and 0xFF) == VERSION_BYTE
    }

    /** 从 AndroidKeyStore 取密钥；不存在则生成（AES-256，GCM，不可导出）。 */
    private fun loadOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE,
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }
}
