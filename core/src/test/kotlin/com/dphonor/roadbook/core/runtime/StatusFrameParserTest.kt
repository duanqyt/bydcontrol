package com.dphonor.roadbook.core.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** qinl 0x32 / 0x36 位域解析契约单测。 */
class StatusFrameParserTest {

    @Test
    fun parse32_readsQinlOffsets() {
        val payload = ByteArray(12)
        payload[0] = 0x32
        payload[1] = 0x7F // 帧内保留字节，不参与解析
        payload[2] = 0x5A.toByte()
        payload[3] = 0x0F
        payload[4] = 0xF5.toByte() // 低 3 位 = 5
        payload[10] = 0x04

        val frame = parse32(payload)!!

        assertEquals(0x5A, frame.lockRaw)
        assertEquals(0x0F, frame.windowRaw)
        assertEquals(5, frame.powerRaw)
        assertEquals(4, frame.gearRaw)
    }

    @Test
    fun parse32_withoutGearByte_keepsGearNull() {
        val payload = ByteArray(10)
        payload[0] = 0x32
        payload[2] = 0x11
        payload[3] = 0x22
        payload[4] = 0x03

        val frame = parse32(payload)!!

        assertEquals(0x11, frame.lockRaw)
        assertEquals(0x22, frame.windowRaw)
        assertEquals(3, frame.powerRaw)
        assertNull(frame.gearRaw)
    }

    @Test
    fun parse32_shortOrWrongType_returnsNull() {
        val shortFrame = ByteArray(4)
        shortFrame[0] = 0x32
        shortFrame[2] = 0x01
        shortFrame[3] = 0x02
        assertNull(parse32(shortFrame))

        val wrongType = ByteArray(12)
        wrongType[0] = 0x36
        assertNull(parse32(wrongType))

        assertNull(parse32(ByteArray(0)))
    }

    @Test
    fun parse36_readsQinlOffsets() {
        val payload = ByteArray(13)
        payload[0] = 0x36
        // power=2, start=(0x12>>3)&3=2
        payload[1] = 0x12
        // gear=0x34&15=4, key=(0x34>>4)&15=3
        payload[2] = 0x34
        payload[12] = 0x08 // door=(0x08>>2)&3=2

        val frame = parse36(payload)!!

        assertEquals(2, frame.powerRaw)
        assertEquals(2, frame.startState)
        assertEquals(4, frame.gearState)
        assertEquals(3, frame.keyPos)
        assertEquals(2, frame.doorCode)
    }

    @Test
    fun parse36_masksHighBits() {
        val payload = ByteArray(13)
        payload[0] = 0x36
        payload[1] = 0xFF.toByte() // power=7, start=3
        payload[2] = 0xFF.toByte() // gear=15, key=15
        payload[12] = 0xFF.toByte() // door=3

        val frame = parse36(payload)!!

        assertEquals(7, frame.powerRaw)
        assertEquals(3, frame.startState)
        assertEquals(15, frame.gearState)
        assertEquals(15, frame.keyPos)
        assertEquals(3, frame.doorCode)
    }

    @Test
    fun parse36_shortFrame_returnsNull() {
        val payload = ByteArray(12)
        payload[0] = 0x36
        assertNull(parse36(payload))

        val wrongType = ByteArray(13)
        wrongType[0] = 0x32
        assertNull(parse36(wrongType))

        assertNull(parse36(ByteArray(0)))
    }

    @Test
    fun gearNameFrom36_mapsKnownStatesOnly() {
        assertEquals("P", gearNameFrom36(1))
        assertEquals("R", gearNameFrom36(2))
        assertEquals("N", gearNameFrom36(3))
        assertEquals("D", gearNameFrom36(4))
        assertNull(gearNameFrom36(0))
        assertNull(gearNameFrom36(5))
        assertNull(gearNameFrom36(15))
    }
}
