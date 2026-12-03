package com.dphonor.roadbook.data.security

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * DK 落盘兼容解析纯函数单测（KeyStore 部分不真跑，只测版本头判定与兼容分支）。
 */
class DkPrefCompatTest {

    /** 判定是否为带版本头的新密文。 */
    private fun versioned(stored: String): Boolean = when (val p = DkPrefCompat.parseStored(stored)) {
        is DkPrefCompat.Parsed.CipherText -> true
        else -> false
    }

    @Test
    fun `版本头 0x02 识别为新密文`() {
        // 组一个真实 Base64：首字节 0x02，后面随便填 12B IV + 8B 假密文。
        val bytes = byteArrayOf(0x02) + ByteArray(12) { 0x11 } + ByteArray(8) { 0x22 }
        val stored = java.util.Base64.getEncoder().encodeToString(bytes)
        assertTrue(versioned(stored), "带 0x02 头应判为密文")
    }    @Test
    fun `旧明文 DK hex 不带版本头 判为待迁移`() {
        val legacy = "DB49FB12ABCD9078"
        val p = DkPrefCompat.parseStored(legacy)
        assertTrue(p is DkPrefCompat.Parsed.LegacyPlain, "纯 hex 明文应判为旧明文")
        assertEquals(legacy, DkPrefCompat.legacyPlainToMigrate(legacy))
    }

    @Test
    fun `非 Base64 垃圾串按旧明文处理 不抛异常`() {
        val junk = "!!not-base64!!"
        assertTrue(DkPrefCompat.parseStored(junk) is DkPrefCompat.Parsed.LegacyPlain)
    }

    @Test
    fun `Base64 但首字节非 0x02 判为旧明文`() {
        // 首字节 0x01（预留的旧版本）或 0xFF 都不算新密文。
        val bytesV1 = byteArrayOf(0x01) + ByteArray(12)
        val storedV1 = java.util.Base64.getEncoder().encodeToString(bytesV1)
        assertTrue(DkPrefCompat.parseStored(storedV1) is DkPrefCompat.Parsed.LegacyPlain)
        val bytesFF = byteArrayOf(0xFF.toByte()) + ByteArray(12)
        val storedFF = java.util.Base64.getEncoder().encodeToString(bytesFF)
        assertTrue(DkPrefCompat.parseStored(storedFF) is DkPrefCompat.Parsed.LegacyPlain)
    }

    @Test
    fun `空串与 null 返回 Empty 不迁移`() {
        assertEquals(DkPrefCompat.Parsed.Empty, DkPrefCompat.parseStored(""))
        assertEquals(DkPrefCompat.Parsed.Empty, DkPrefCompat.parseStored(null))
        assertEquals(null, DkPrefCompat.legacyPlainToMigrate(null))
        assertEquals(null, DkPrefCompat.legacyPlainToMigrate(""))
    }

    @Test
    fun `版本头判定与 SecretStore hasVersionHeader 语义一致`() {
        val bytes = byteArrayOf(0x02.toByte()) + ByteArray(12)
        val stored = java.util.Base64.getEncoder().encodeToString(bytes)
        assertTrue(DkPrefCompat.parseStored(stored) is DkPrefCompat.Parsed.CipherText)
        // SecretStore.hasVersionHeader 是 Android 环境下的判定，此处不调用（KeyStore 依赖），
        // 仅通过字节判据对齐语义：首字节 0x02 = 新密文。
        assertTrue(SecretStore.VERSION_BYTE == 0x02)
    }

    @Test
    fun `legacyPlainToMigrate 对新密文返回 null`() {
        val bytes = byteArrayOf(0x02) + ByteArray(12)
        val stored = java.util.Base64.getEncoder().encodeToString(bytes)
        assertEquals(null, DkPrefCompat.legacyPlainToMigrate(stored))
    }

    @Test
    fun `布尔占位测试覆盖 assertFalse 引用`() {
        // 保持 kotlin.test 的 assertFalse 引入（防 lint 警告），同时覆盖占位语义。
        assertFalse(DkPrefCompat.legacyPlainToMigrate("not-base64-junk") == null)
    }
}
