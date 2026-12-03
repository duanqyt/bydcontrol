package com.dphonor.roadbook.data.security

import java.util.Base64

/**
 * DK 落盘读取兼容层（审计 #18/#7-1 配套）：把旧明文与新密文的读取/迁移判断
 * 抽成纯 JVM 函数（不依赖 Android KeyStore/Context），便于单测覆盖三种分支。
 *
 * 存储格式约定（与 [SecretStore] 一致）：
 * - 新格式：Base64(`0x02 ‖ 12B IV ‖ AES/GCM 密文`)，首个解码字节为 0x02；
 * - 旧格式：任意非 0x02 开头的明文（历史 DK hex 串 / tokens 等）。
 */
object DkPrefCompat {

    /** 读取结果分类：密文可解 / 旧明文需迁移 / 空值。 */
    sealed class Parsed {
        /** 已带版本头的密文，可交给 SecretStore.decrypt 解出明文。 */
        data class CipherText(val stored: String) : Parsed()

        /** 旧明文，需调用方读出后立即用 SecretStore.encrypt 重写覆写（一次性迁移）。 */
        data class LegacyPlain(val plain: String) : Parsed()

        /** 存储为空，无需处理。 */
        object Empty : Parsed()
    }

    /**
     * 判断落盘字符串属于哪种格式（纯函数，无 Android 依赖）。
     * 判据：Base64 解码后首字节是否为 0x02；解码失败一律按旧明文处理，
     * 避免异常路径把 DK 泄到日志。
     */
    fun parseStored(stored: String?): Parsed {
        if (stored.isNullOrEmpty()) return Parsed.Empty
        val decoded = runCatching { Base64.getDecoder().decode(stored) }.getOrNull()
            ?: return Parsed.LegacyPlain(stored)
        if (decoded.isEmpty() || (decoded[0].toInt() and 0xFF) != SecretStore.VERSION_BYTE) {
            return Parsed.LegacyPlain(stored)
        }
        return Parsed.CipherText(stored)
    }

    /**
     * 一次性迁移判断：旧明文读出后应立即用 SecretStore.encrypt 重加密覆写。
     * 返回 null 表示无需迁移（新密文或空值）；返回原串表示需要迁移。
     */
    @JvmStatic
    fun legacyPlainToMigrate(stored: String?): String? {
        return when (val p = parseStored(stored)) {
            is Parsed.LegacyPlain -> p.plain
            else -> null
        }
    }
}
