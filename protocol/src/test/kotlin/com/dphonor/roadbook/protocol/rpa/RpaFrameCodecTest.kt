package com.dphonor.roadbook.protocol.rpa

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * RPA 10 字节位域帧测试。
 *
 * 位序约定（Intel/DBC 小端，bit0 = 字节0最低位）用 7 个信号的实际
 * startBit/bitLength 做三重验证：信号间互不重叠、全部落在 80 bit 内、
 * 全信号 round-trip 一致。来源：byd_ble_commands.json `rpa_frame_10b`
 * （证据等级 A）+ 02 文档 §6。
 */
class RpaFrameCodecTest {

    // 全 7 组信号的最大合法取值（heartbeat=0 无心跳，其余按 S.json values 表取最大键）
    private val maxFrame = RpaFrameCodec.RpaFrame(
        heartbeat = 0,
        authnCfm = 3,
        policyReq = 5,
        dirSel = 8,
        driveReq = 9,
        powerReq = 4,
        lockReq = 2,
    )

    @Test
    fun signalsFitInTenBytes_withoutOverlap() {
        // 每个信号的位区间必须整体落在 [0, 80) 内
        for (spec in RpaSignals.ALL) {
            org.junit.Assert.assertTrue(
                "${spec.alias} bits [${spec.startBit}, ${spec.startBit + spec.bitLength}) exceeds 80",
                spec.startBit >= 0 && spec.startBit + spec.bitLength <= RpaSignals.FRAME_BITS,
            )
        }
        // 两两区间不重叠（含 driveReq 45-48 与 dirSel 41-44 相邻不重叠的边界）
        val ranges = RpaSignals.ALL.map { it.startBit until it.startBit + it.bitLength }
        for (i in ranges.indices) {
            for (j in i + 1 until ranges.size) {
                val a = ranges[i]
                val b = ranges[j]
                org.junit.Assert.assertTrue(
                    "${RpaSignals.ALL[i].alias}(${a}) overlaps ${RpaSignals.ALL[j].alias}(${b})",
                    a.last < b.first || b.last < a.first,
                )
            }
        }
    }

    @Test
    fun encode_maxValues_roundTrip() {
        val bytes = RpaFrameCodec.encode(maxFrame)
        assertEquals(10, bytes.size)
        val parsed = RpaFrameCodec.parseFrame(bytes)
        assertEquals(maxFrame, parsed)
    }

    @Test
    fun encode_allLegalValues_roundTrip() {
        // 每个枚举信号取 values 表中全部合法键逐一 round-trip
        val cases: List<Map<String, Int>> = listOf(
            RpaSignals.AUTHN_CFM.values.keys.associate { "authnCfm" to it },
            RpaSignals.POLICY_REQ.values.keys.associate { "policyReq" to it },
            RpaSignals.DIR_SEL.values.keys.associate { "dirSel" to it },
            RpaSignals.DRIVE_REQ.values.keys.associate { "driveReq" to it },
            RpaSignals.POWER_REQ.values.keys.associate { "powerReq" to it },
            RpaSignals.LOCK_REQ.values.keys.associate { "lockReq" to it },
        )
        // 组合展开为单变量变化，其余取最大合法值
        for (case in cases) {
            for ((field, value) in case) {
                val f = maxFrame.copy(
                    authnCfm = value.takeIf { field == "authnCfm" } ?: maxFrame.authnCfm,
                    policyReq = value.takeIf { field == "policyReq" } ?: maxFrame.policyReq,
                    dirSel = value.takeIf { field == "dirSel" } ?: maxFrame.dirSel,
                    driveReq = value.takeIf { field == "driveReq" } ?: maxFrame.driveReq,
                    powerReq = value.takeIf { field == "powerReq" } ?: maxFrame.powerReq,
                    lockReq = value.takeIf { field == "lockReq" } ?: maxFrame.lockReq,
                )
                assertEquals(field + "=" + value, f, RpaFrameCodec.parseFrame(RpaFrameCodec.encode(f)))
            }
        }
        // heartbeat 0-255 全范围 round-trip（1-255 滚动计数，0 无心跳）
        for (hb in 0..255) {
            val f = maxFrame.copy(heartbeat = hb)
            assertEquals(hb, RpaFrameCodec.parseFrame(RpaFrameCodec.encode(f))!!.heartbeat)
        }
    }

    @Test
    fun encode_undefinedBitsStayZero() {
        val bytes = RpaFrameCodec.encode(maxFrame)
        // 逐位检查：只有 7 个信号的位区间可置 1
        val definedBits = buildSet {
            for (spec in RpaSignals.ALL) {
                for (b in spec.startBit until spec.startBit + spec.bitLength) add(b)
            }
        }
        for (bitIndex in 0 until 80) {
            val bit = (bytes[bitIndex ushr 3].toInt() ushr (bitIndex and 7)) and 1
            if (bitIndex !in definedBits) {
                org.junit.Assert.assertEquals("bit $bitIndex should be 0", 0, bit)
            }
        }
    }

    @Test
    fun encode_crossByteSignal_driveReq45to48() {
        // 用全零底帧隔离 driveReq：startBit=45 len=4 → bits 45-48，跨字节 5/6
        val f = RpaFrameCodec.RpaFrame(
            heartbeat = 0, authnCfm = 1, policyReq = 1, dirSel = 1,
            driveReq = 0b1001, // bit0=1, bit3=1 → frame bits 45 与 48 置 1
            powerReq = 1, lockReq = 1,
        )
        val bytes = RpaFrameCodec.encode(f)
        // dirSel=1 落在 bit41（字节5 bit1）；driveReq=0b1001 的 bit0-2 落在字节5 bit5-7（仅 bit5 置 1），bit3 落在字节6 bit0
        assertEquals(0b00000010 or 0b00100000, bytes[5].toInt() and 0xFF)
        assertEquals(0x01, bytes[6].toInt() and 0xFF)
        assertEquals(0b1001, RpaFrameCodec.parseFrame(bytes)!!.driveReq)
    }

    @Test
    fun encode_rejectsOutOfRangeValues() {
        // values 表之外的业务取值不存在——越界必须 IllegalArgumentException
        val rejects = listOf(
            "authnCfm" to 4, // S.json values: 1/2/3
            "authnCfm" to 0,
            "policyReq" to 6, // values: 1-5
            "policyReq" to 0,
            "dirSel" to 9, // values: 1-8
            "driveReq" to 10, // values: 1-9
            "powerReq" to 5, // values: 1-4
            "powerReq" to 7, // bitLength=3 原始可表达但 values 表外
            "lockReq" to 3, // values: 1/2
            "heartbeat" to 256,
            "heartbeat" to -1,
        )
        for ((field, value) in rejects) {
            try {
                val f = maxFrame.copy(
                    heartbeat = value.takeIf { field == "heartbeat" } ?: maxFrame.heartbeat,
                    authnCfm = value.takeIf { field == "authnCfm" } ?: maxFrame.authnCfm,
                    policyReq = value.takeIf { field == "policyReq" } ?: maxFrame.policyReq,
                    dirSel = value.takeIf { field == "dirSel" } ?: maxFrame.dirSel,
                    driveReq = value.takeIf { field == "driveReq" } ?: maxFrame.driveReq,
                    powerReq = value.takeIf { field == "powerReq" } ?: maxFrame.powerReq,
                    lockReq = value.takeIf { field == "lockReq" } ?: maxFrame.lockReq,
                )
                RpaFrameCodec.encode(f)
                org.junit.Assert.fail("expected IllegalArgumentException for $field=$value")
            } catch (expected: IllegalArgumentException) {
                // 预期路径
            }
        }
    }

    @Test
    fun parseFrame_rejectsWrongLengthAndNull() {
        assertNull(RpaFrameCodec.parseFrame(null))
        assertNull(RpaFrameCodec.parseFrame(ByteArray(9)))
        assertNull(RpaFrameCodec.parseFrame(ByteArray(11)))
    }

    @Test
    fun parseFrame_rejectsUnknownCodeInValuesTable() {
        // authnCfm 的 values 表只有 1/2/3；原始位域可表达 0，但表外一律拒绝
        val bytes = RpaFrameCodec.encode(maxFrame)
        // 清掉 frame bit 23、bit 24（authnCfm 的原始位域）→ 原始值 0，表外
        clearBit(bytes, 23)
        clearBit(bytes, 24)
        assertNull(RpaFrameCodec.parseFrame(bytes))
    }

    @Test
    fun encode_isDeterministicAndPure() {
        val a = RpaFrameCodec.encode(maxFrame)
        val b = RpaFrameCodec.encode(maxFrame)
        assertArrayEquals(a, b)
        // encode 不复用输入数组，两次调用互不影响
        a[0] = 0x55
        assertArrayEquals(b, RpaFrameCodec.encode(maxFrame))
    }

    private fun clearBit(bytes: ByteArray, bitIndex: Int) {
        val mask = (1 shl (bitIndex and 7)).inv()
        bytes[bitIndex ushr 3] = (bytes[bitIndex ushr 3].toInt() and mask).toByte()
    }
}
