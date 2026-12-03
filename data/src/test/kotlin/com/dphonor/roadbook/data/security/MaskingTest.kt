package com.dphonor.roadbook.data.security

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** Masking 脱敏工具单测（纯 JVM）。 */
class MaskingTest {

    @Test
    fun `maskHex 保留前后4位`() {
        assertEquals("DB49…9078", Masking.maskHex("DB49FB12ABCD9078"))
        // 小写也按原样展示（只去首尾空白，不做大小写归一，避免改写原文）。
        assertEquals("db49…9078", Masking.maskHex("db49fb12abcd9078"))
    }

    @Test
    fun `maskHex 过短串只给占位`() {
        assertEquals("********", Masking.maskHex("DB49"))
        assertEquals("********", Masking.maskHex("DB49FB1"))
    }

    @Test
    fun `maskHex 空串给占位`() {
        assertEquals("********", Masking.maskHex(""))
        assertEquals("********", Masking.maskHex("   "))
    }

    @Test
    fun `maskToken 保留前后3位`() {
        assertEquals("abc…xyz", Masking.maskToken("abcdefghijklmnopqrstuvwxyz"))
    }

    @Test
    fun `maskToken 过短串给占位`() {
        assertEquals("********", Masking.maskToken("ab"))
        assertEquals("********", Masking.maskToken("abcde"))
    }

    @Test
    fun `maskAuthDetail 空串返回连字符`() {
        assertEquals("-", Masking.maskAuthDetail(""))
    }

    @Test
    fun `maskAuthDetail 无长hex段时原样返回`() {
        assertEquals("认证失败（0x61）", Masking.maskAuthDetail("认证失败（0x61）"))
    }

    @Test
    fun `maskAuthDetail 含长hex派生串时脱敏`() {
        val detail = "auth ok dk=DB49FB12ABCD9078E7"
        val masked = Masking.maskAuthDetail(detail)
        assertNotEquals(detail, masked, "含长 hex 段应被脱敏")
        assertTrue(!masked.contains("DB49FB12ABCD9078"), "不应保留完整 hex")
        assertTrue(masked.contains("DB49…"), "应保留前缀掩码形式")
    }

    @Test
    fun `maskAuthDetail 超长串截断到上限`() {
        val long = "x".repeat(200)
        val out = Masking.maskAuthDetail(long, maxLen = 64)
        assertTrue(out.length < 200, "应被截断")
        assertTrue(out.endsWith("…"), "截断应带省略号")
    }
}
