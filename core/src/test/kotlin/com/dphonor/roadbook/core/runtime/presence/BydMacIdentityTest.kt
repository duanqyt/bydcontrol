package com.dphonor.roadbook.core.runtime.presence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [BydMacIdentity] 单测：覆盖逆向文档 06 §4.1 的“前 4 字节 payload +
 * companyId 低 2 字节小端”规则与边界条件。
 */
class BydMacIdentityTest {

    private fun bytes(vararg values: Int): ByteArray =
        ByteArray(values.size) { values[it].toByte() }

    @Test
    fun normalFourBytePayloadProducesMac() {
        // 0x3494 低字节 0x94 在前，高字节 0x34 在后
        val mac = BydMacIdentity.fromManufacturerData(bytes(0x12, 0x34, 0x56, 0x78))
        assertEquals("12:34:56:78:94:34", mac)
    }

    @Test
    fun longPayloadUsesOnlyFirstFourBytes() {
        val mac = BydMacIdentity.fromManufacturerData(
            bytes(0x12, 0x34, 0x56, 0x78, 0xAA, 0xBB, 0xCC, 0xDD),
        )
        assertEquals("12:34:56:78:94:34", mac)
    }

    @Test
    fun nullPayloadReturnsNull() {
        assertNull(BydMacIdentity.fromManufacturerData(null))
    }

    @Test
    fun emptyPayloadReturnsNull() {
        assertNull(BydMacIdentity.fromManufacturerData(ByteArray(0)))
    }

    @Test
    fun shortPayloadReturnsNull() {
        assertNull(BydMacIdentity.fromManufacturerData(bytes(0x12)))
        assertNull(BydMacIdentity.fromManufacturerData(bytes(0x12, 0x34)))
        assertNull(BydMacIdentity.fromManufacturerData(bytes(0x12, 0x34, 0x56)))
    }

    @Test
    fun companyIdLowTwoBytesAreLittleEndian() {
        // 自定义 companyId 0x1234：低字节 0x34 在前，高字节 0x12 在后
        val mac = BydMacIdentity.fromManufacturerData(
            bytes(0x12, 0x34, 0x56, 0x78),
            companyId = 0x1234,
        )
        assertEquals("12:34:56:78:34:12", mac)
    }

    @Test
    fun defaultCompanyIdIsByd() {
        assertEquals(13460, BydMacIdentity.COMPANY_ID)
        assertEquals(0x3494, BydMacIdentity.COMPANY_ID)
    }

    @Test
    fun outputIsUppercaseColonSeparated() {
        val mac = BydMacIdentity.fromManufacturerData(bytes(0xCA, 0xFE, 0xBA, 0xBE))!!
        // 有符号 byte 的 0xCA 等不能被格式化成负数
        assertEquals("CA:FE:BA:BE:94:34", mac)
        assertEquals(17, mac.length)
        assertEquals(5, mac.count { it == ':' })
        assertTrue(mac.matches(Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$")))
        assertEquals(mac, mac.uppercase())
        assertEquals("00:00:00:00:94:34", BydMacIdentity.fromManufacturerData(ByteArray(4)))
        assertEquals("0F:A0:FF:00:94:34", BydMacIdentity.fromManufacturerData(bytes(0x0F, 0xA0, 0xFF, 0x00)))
    }
}
