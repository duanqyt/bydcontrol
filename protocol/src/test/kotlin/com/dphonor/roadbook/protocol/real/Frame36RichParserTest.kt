package com.dphonor.roadbook.protocol.real

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 0x36 富车况位域解析单测（qinl decode36 / NTAutoTcpStates 位域表）。
 */
class Frame36RichParserTest {

    /** 构造一帧 0x36：payload[0]=0x36，后续按位域表塞值。 */
    private fun frame36(
        b1: Int = 0,
        b2: Int = 0,
        b3: Int = 0,
        b4: Int = 0,
        b5: Int = 0,
        b6: Int = 0,
        b7: Int = 0,
        b8: Int = 0,
        b9: Int = 0,
        b10: Int = 0,
        b11: Int = 0,
        b12: Int = 0,
        extra: IntArray = intArrayOf(),
    ): ByteArray {
        val payload = byteArrayOf(
            0x36.toByte(), b1.toByte(), b2.toByte(), b3.toByte(), b4.toByte(),
            b5.toByte(), b6.toByte(), b7.toByte(), b8.toByte(), b9.toByte(),
            b10.toByte(), b11.toByte(), b12.toByte(),
        ) + extra.map { it.toByte() }.toByteArray()
        return payload
    }

    @Test
    fun parse_readsQinlBitfields() {
        // b1=0b0001_0100: start=2(ON) powerRaw=4；b2=0x14: gear=4(D) key=1；b12=0x04: door=1(尾门开)
        val f = Frame36RichParser.parse(
            frame36(b1 = 0x14, b2 = 0x14, b12 = 0x04),
        )!!
        assertEquals(4, f.powerRaw)
        assertEquals(Frame36RichParser.Power36.ON, f.powerState)
        assertEquals("D", f.gearName)
        assertEquals(1, f.doorCode)
        assertEquals(true, f.trunkOpen)
        assertEquals(true, f.anyDoorOpen)
    }

    @Test
    fun parse_powerStates_allFourValues() {
        // start=0 INIT
        assertEquals(
            Frame36RichParser.Power36.INIT,
            Frame36RichParser.parse(frame36(b1 = 0x00))!!.powerState,
        )
        // start=1 OFF
        assertEquals(
            Frame36RichParser.Power36.OFF,
            Frame36RichParser.parse(frame36(b1 = 0x08))!!.powerState,
        )
        // start=2 ON
        assertEquals(
            Frame36RichParser.Power36.ON,
            Frame36RichParser.parse(frame36(b1 = 0x10))!!.powerState,
        )
        // start=3 DISABLE
        assertEquals(
            Frame36RichParser.Power36.DISABLE,
            Frame36RichParser.parse(frame36(b1 = 0x18))!!.powerState,
        )
    }

    @Test
    fun parse_gearBoundary_unknownNotGuessed() {
        assertEquals("P", Frame36RichParser.parse(frame36(b2 = 0x01))!!.gearName)
        assertEquals("R", Frame36RichParser.parse(frame36(b2 = 0x02))!!.gearName)
        assertEquals("N", Frame36RichParser.parse(frame36(b2 = 0x03))!!.gearName)
        assertEquals("D", Frame36RichParser.parse(frame36(b2 = 0x04))!!.gearName)
        // 0 / 5..15：qinl 只映射 1..4，其余不猜 → null
        assertNull(Frame36RichParser.parse(frame36(b2 = 0x00))!!.gearName)
        assertNull(Frame36RichParser.parse(frame36(b2 = 0x05))!!.gearName)
        assertNull(Frame36RichParser.parse(frame36(b2 = 0x0F))!!.gearName)
    }

    @Test
    fun parse_doorCodes_mapTrunkAndAnyOpen() {
        // 0=全关
        val closed = Frame36RichParser.parse(frame36(b12 = 0x00))!!
        assertEquals(0, closed.doorCode)
        assertEquals(false, closed.trunkOpen)
        assertEquals(false, closed.anyDoorOpen)
        // 1=尾门开
        val trunk = Frame36RichParser.parse(frame36(b12 = 0x04))!!
        assertEquals(1, trunk.doorCode)
        assertEquals(true, trunk.trunkOpen)
        assertEquals(true, trunk.anyDoorOpen)
        // 2=其他门开
        val door = Frame36RichParser.parse(frame36(b12 = 0x08))!!
        assertEquals(2, door.doorCode)
        assertEquals(false, door.trunkOpen)
        assertEquals(true, door.anyDoorOpen)
        // 3=qinl 未定义 → 不猜
        val unknown = Frame36RichParser.parse(frame36(b12 = 0x0C))!!
        assertEquals(3, unknown.doorCode)
        assertNull(unknown.trunkOpen)
        assertNull(unknown.anyDoorOpen)
    }

    @Test
    fun parse_parkingTcpFields_andRemainBoundary() {
        // b8=0xFF(255cm 低 8 位)、b9=0x03（高 3 位=3 → 255+768=1023cm）；b5=0x07 tcpState=7
        val f = Frame36RichParser.parse(
            frame36(b8 = 0xFF, b9 = 0x03, b5 = 0x07, b4 = 0x10, b6 = 0x3F, b11 = 0xE0),
        )!!
        assertEquals(1023, f.tcpRemainCm)
        assertEquals(7, f.tcpStateRaw)
        assertEquals(0, f.tcpModeRaw) // (0x10>>2)&3 = 0
        assertEquals(1, f.tcpPauseRaw) // (0x10>>4)&15 = 1
        assertEquals(63, f.tcpTermRaw)
        // 11 位边界：b9 高位只取低 2 位（&0x03），更高位不溢出
        val max = Frame36RichParser.parse(frame36(b8 = 0xFF, b9 = 0x03))!!
        assertEquals(1023, max.tcpRemainCm)
        val zero = Frame36RichParser.parse(frame36(b8 = 0x00, b9 = 0x00))!!
        assertEquals(0, zero.tcpRemainCm)
    }

    @Test
    fun parse_shortFrame_returnsNull() {
        assertNull(Frame36RichParser.parse(null))
        assertNull(Frame36RichParser.parse(byteArrayOf()))
        assertNull(Frame36RichParser.parse(byteArrayOf(0x36.toByte())))
        assertNull(Frame36RichParser.parse(frame36(extra = intArrayOf()).copyOfRange(0, 12)))
    }

    @Test
    fun parse_wrongType_returnsNull() {
        val payload = frame36()
        payload[0] = 0x32
        assertNull(Frame36RichParser.parse(payload))
    }

    @Test
    fun parse_unknownFields_neverCrash_andChargingAlwaysNull() {
        // 全 0xFF 边界：所有位域拉满也不崩；0x36 无充电位域 → charging 恒 null
        val f = Frame36RichParser.parse(
            frame36(
                b1 = 0xFF, b2 = 0xFF, b3 = 0xFF, b4 = 0xFF, b5 = 0xFF, b6 = 0xFF,
                b8 = 0xFF, b9 = 0xFF, b10 = 0xFF, b11 = 0xFF, b12 = 0xFF,
            ),
        )!!
        assertNull(f.charging)
        assertNull(f.gearName)
        assertNull(f.trunkOpen)
        assertNull(f.anyDoorOpen)
        assertEquals(7, f.powerRaw)
        assertEquals(15, f.keyPosRaw)
        assertEquals(63, f.hintCodeRaw)
    }

    @Test
    fun parse_extraBytesAfter13_areIgnored() {
        // 位域表 13 字节；多余字节（车机版本差异扩展）不影响已知位域解析
        val f = Frame36RichParser.parse(
            frame36(b2 = 0x01, extra = intArrayOf(0xAA, 0xBB, 0xCC)),
        )!!
        assertEquals("P", f.gearName)
    }
}
