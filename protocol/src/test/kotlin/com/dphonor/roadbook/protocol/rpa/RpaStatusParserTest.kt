package com.dphonor.roadbook.protocol.rpa

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * R.json 状态回传解析测试。
 *
 * 来源：02 文档 §6 / BYD-reverse-analysis.md §3.7（Intel 小端，
 * PH = INT × resolution + offset）+ 05 文档（vehGear 0 保留/1 P/2 R/3 N/4 D）。
 * 除 vehGear 外无任何已标定信号，其余字段不存在，不编造。
 */
class RpaStatusParserTest {

    @Test
    fun defaultLayout_containsOnlyVehGear() {
        assertEquals(setOf(RpaStatusParser.GEAR_ALIAS), RpaStatusParser.DEFAULT_LAYOUT.keys)
    }

    @Test
    fun parse_nullOrWrongLength_returnsNull() {
        assertNull(RpaStatusParser.parse(null))
        assertNull(RpaStatusParser.parse(ByteArray(9)))
        assertNull(RpaStatusParser.parse(ByteArray(11)))
    }

    @Test
    fun parse_vehGearKnownCodes() {
        // 05 文档：0 保留/1 P/2 R/3 N/4 D；0 与未知码值 → gear = null（不猜语义）
        val expected = mapOf(
            0 to null,
            1 to RpaStatusParser.Gear.P,
            2 to RpaStatusParser.Gear.R,
            3 to RpaStatusParser.Gear.N,
            4 to RpaStatusParser.Gear.D,
        )
        for ((code, gear) in expected) {
            val bytes = ByteArray(10)
            bytes[0] = code.toByte() // 默认占位 layout：vehGear bit0-7
            val status = RpaStatusParser.parse(bytes)
            assertEquals("code=$code", gear, status!!.gear)
        }
    }

    @Test
    fun parse_vehGearUnknownCode_returnsNullGear() {
        // 原始位域可表达 5-255，但 vehGear 值映射只有 0-4；未知码值不猜语义
        val bytes = ByteArray(10)
        bytes[0] = 5
        val status = RpaStatusParser.parse(bytes)
        assertNull(status!!.gear)
        // 物理值表不含 gear（gear 走专用枚举通道）
        assertTrue(RpaStatusParser.GEAR_ALIAS !in status.physical)
    }

    @Test
    fun parse_parameterizedLayout_linearConversion() {
        // 用一个自定义信号验证 PH = INT × resolution + offset 的通用管线
        val layout = mapOf(
            "fakeProgress" to RpaStatusParser.SignalSpec(
                alias = "fakeProgress",
                startBit = 16,
                bitLength = 8,
                resolution = 0.5,
                offset = -10.0,
            ),
        )
        val bytes = ByteArray(10)
        bytes[2] = 100 // Intel 小端：bit16-23 = 字节2
        val status = RpaStatusParser.parse(bytes, layout)
        assertEquals(100 * 0.5 + (-10.0), status!!.physical["fakeProgress"]!!, 1e-9)
    }

    @Test
    fun parse_parameterizedLayout_outOfFrameSignal_returnsNull() {
        // layout 里信号越界（10 字节 80 bit）→ 解析失败返回 null，不静默截断
        val layout = mapOf(
            "bad" to RpaStatusParser.SignalSpec(alias = "bad", startBit = 76, bitLength = 8),
        )
        assertNull(RpaStatusParser.parse(ByteArray(10), layout))
    }

    @Test
    fun parse_parameterizedLayout_mapMiss_returnsNothingForThatSignal() {
        // 带值映射的信号：原始值未命中映射时，该信号不出现在结果中（不编造语义）
        val layout = mapOf(
            "mapped" to RpaStatusParser.SignalSpec(
                alias = "mapped",
                startBit = 0,
                bitLength = 8,
                map = mapOf(1 to "one"),
            ),
        )
        val bytes = ByteArray(10)
        bytes[0] = 2
        val status = RpaStatusParser.parse(bytes, layout)
        assertTrue(status!!.physical.isEmpty())
    }

    @Test
    fun gear_fromCode_unknownReturnsNull() {
        assertNull(RpaStatusParser.Gear.fromCode(5))
        assertNull(RpaStatusParser.Gear.fromCode(-1))
        assertEquals(RpaStatusParser.Gear.P, RpaStatusParser.Gear.fromCode(1))
    }
}
