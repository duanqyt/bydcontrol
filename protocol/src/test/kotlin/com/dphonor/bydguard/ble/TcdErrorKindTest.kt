package com.dphonor.bydguard.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TCD 故障分类单测（块4）。
 *
 * 枚举成员唯一来源：docs/reverse/data/bt_jni_exports.txt isTcdErrorHappen* 8 种命名。
 * 位偏移仓库内无确认资料：解码入口要求调用方注入 bit→kind 映射表，
 * 空表/未覆盖一律 UNKNOWN（fail-closed），绝不硬编码猜测偏移。
 */
class TcdErrorKindTest {

    @Test
    fun enumMembers_matchJniExports() {
        // 8 种官方命名 + UNKNOWN，共 9 个成员
        val expected = listOf(
            "AutoFault", "AutoLowPower", "AutoNotPGear", "ManMadeOperation",
            "PowerSystemException", "SlopeTooMuch", "SpeedTooFast", "TerrainPatternError",
        )
        val actual = TcdErrorKind.entries.filter { it != TcdErrorKind.UNKNOWN }.map { it.name }
        assertEquals(expected, actual)
        assertEquals("UNKNOWN", TcdErrorKind.UNKNOWN.jniName)
        // 每个 jniName 与官方导出名一致
        assertEquals("isTcdErrorHappenAutoFault", TcdErrorKind.AutoFault.jniName)
        assertEquals("isTcdErrorHappenAutoLowPower", TcdErrorKind.AutoLowPower.jniName)
        assertEquals("isTcdErrorHappenAutoNotPGear", TcdErrorKind.AutoNotPGear.jniName)
        assertEquals("isTcdErrorHappenManMadeOperation", TcdErrorKind.ManMadeOperation.jniName)
        assertEquals("isTcdErrorHappenPowerSystemException", TcdErrorKind.PowerSystemException.jniName)
        assertEquals("isTcdErrorHappenSlopeTooMuch", TcdErrorKind.SlopeTooMuch.jniName)
        assertEquals("isTcdErrorHappenSpeedTooFast", TcdErrorKind.SpeedTooFast.jniName)
        assertEquals("isTcdErrorHappenTerrainPatternError", TcdErrorKind.TerrainPatternError.jniName)
    }

    @Test
    fun isBlockingAutomation_failClosed_allKinds() {
        // SpeedTooFast/AutoNotPGear/UNKNOWN/PowerSystemException 必须阻断；
        // 其余成员 conservative 默认也返回 true（收窄只能由调用方回调实现）
        for (kind in TcdErrorKind.entries) {
            assertTrue("$kind 必须阻断自动化（fail-closed 默认）", kind.isBlockingAutomation())
        }
    }

    @Test
    fun fromErrorByte_emptyMap_anySetBit_isUnknown() {
        // 映射表为空：任何置位 → UNKNOWN，绝不猜偏移
        for (bit in 0 until 8) {
            val byte = 1 shl bit
            assertEquals("bit=$bit 空映射表应 UNKNOWN", TcdErrorKind.UNKNOWN,
                TcdErrorKind.fromErrorByte(byte, emptyMap()))
        }
        assertEquals(TcdErrorKind.UNKNOWN, TcdErrorKind.fromErrorByte(0xFF, emptyMap()))
    }

    @Test
    fun fromErrorByte_injectedMap_decodesMappedBits() {
        // 调用方注入映射表（位偏移本身仍是待真车抓帧标定的合成示例，仅验证解码机制）
        val map = mapOf(3 to TcdErrorKind.SpeedTooFast, 1 to TcdErrorKind.AutoNotPGear)
        assertEquals(TcdErrorKind.SpeedTooFast, TcdErrorKind.fromErrorByte(0b0000_1000, map))
        assertEquals(TcdErrorKind.AutoNotPGear, TcdErrorKind.fromErrorByte(0b0000_0010, map))
        assertEquals(TcdErrorKind.AutoNotPGear, TcdErrorKind.fromErrorByte(0b0000_1010, map)) // 低位先命中
    }

    @Test
    fun fromErrorByte_unmappedSetBit_isUnknown_evenWithMap() {
        // 命中位未在映射表中 → UNKNOWN（fail-closed）
        val map = mapOf(3 to TcdErrorKind.SpeedTooFast)
        assertEquals(TcdErrorKind.UNKNOWN, TcdErrorKind.fromErrorByte(0b0000_0100, map))
    }

    @Test
    fun fromErrorByte_noSetBit_returnsNull() {
        // 全 0 = 无故障位置位（是否采信由调用方结合帧新鲜度决定）
        assertNull(TcdErrorKind.fromErrorByte(0x00, emptyMap()))
    }

    @Test
    fun parseStatusPayload_tcdOffsetEnabled_decodesViaInjectedMap() {
        val payload = byteArrayOf(0x00, 0x08)  // 假设 byte[1]=TCD 故障字节，bit3 置位
        val offsets = VehicleStatusFrameParser.FieldOffsets(
            tcdErrorByteOffset = 1,
            tcdBitToKindMap = mapOf(3 to TcdErrorKind.SpeedTooFast),
        )
        val status = VehicleStatusFrameParser.parseStatusPayload(payload, offsets)
        assertEquals(TcdErrorKind.SpeedTooFast, status.tcdErrorKind)
    }

    @Test
    fun parseStatusPayload_tcdOffsetWithoutMap_unknown_failClosed() {
        // 有偏移但无映射表 → UNKNOWN（fail-closed），不阻塞其余字段解析
        val status = VehicleStatusFrameParser.parseStatusPayload(
            byteArrayOf(0x00, 0x08),
            VehicleStatusFrameParser.FieldOffsets(tcdErrorByteOffset = 1),
        )
        assertEquals(TcdErrorKind.UNKNOWN, status.tcdErrorKind)
    }
}
