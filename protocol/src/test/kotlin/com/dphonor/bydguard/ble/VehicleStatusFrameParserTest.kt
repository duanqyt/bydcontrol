package com.dphonor.bydguard.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0x3D 车况帧解析器单测（A 组）。
 * 当前阶段：无已标定载荷偏移资料，验证帧身份识别 + 全字段 null + rawHex/plianHex 留存。
 */
class VehicleStatusFrameParserTest {

    private fun build3dFrame(payload: ByteArray, seqNo: Int = 0x1234): ByteArray {
        val frame = ByteArray(20)
        frame[0] = 0x5A.toByte()
        frame[1] = 0xA5.toByte()
        frame[2] = VehicleStatusFrameParser.TYPE_VEHICLE_STATUS.toByte()
        System.arraycopy(payload, 0, frame, 3, 14)
        frame[4] = ((seqNo shr 8) and 0xFF).toByte()
        frame[5] = (seqNo and 0xFF).toByte()
        frame[17] = BydFrameCodec.crc8(frame, 0, 16)
        frame[18] = 0xF5.toByte()
        frame[19] = 0xFA.toByte()
        return frame
    }

    @Test
    fun parsesValidFixed3dFrame_identityOnly() {
        val payload = ByteArray(14) { it.toByte() }
        val frame = build3dFrame(payload)
        val status = VehicleStatusFrameParser.parseFixedFrame(frame)

        assertNotNull(status)
        status!!
        // 帧身份：rawHex 原样留存
        assertEquals(VehicleStatusFrameParser.TYPE_VEHICLE_STATUS, frame[2].toInt() and 0xFF)
        assertEquals("5AA53D" +
            frame.copyOfRange(3, 17).joinToString("") { String.format("%02X", it) } +
            String.format("%02X", frame[17]) + "F5FA",
            status.rawHex)
        // 明文载荷 = frame[3..17]（14B）
        assertEquals(frame.copyOfRange(3, 17).joinToString("") { String.format("%02X", it) },
            status.plainHex)
        // 无标定偏移：业务字段全部 null，绝不猜测填充
        assertNull(status.doorFlOpen)
        assertNull(status.doorFrOpen)
        assertNull(status.doorRlOpen)
        assertNull(status.doorRrOpen)
        assertNull(status.hoodOpen)
        assertNull(status.trunkOpen)
        assertNull(status.locked)
        assertNull(status.windowFlOpen)
        assertNull(status.windowFrOpen)
        assertNull(status.windowRlOpen)
        assertNull(status.windowRrOpen)
        assertNull(status.skylightOpen)
        assertNull(status.batteryPercent)
        assertNull(status.evRangeKm)
        assertNull(status.totalMileageKm)
        assertNull(status.charging)
        assertNull(status.chargePowerKw)
        assertNull(status.chargeRemainMin)
        assertNull(status.tireFlKpa)
        assertNull(status.tireFrKpa)
        assertNull(status.tireRlKpa)
        assertNull(status.tireRrKpa)
        assertNull(status.insideTempC)
        assertNull(status.outsideTempC)
        assertNull(status.acOn)
        assertNull(status.acTargetTempC)
        assertNull(status.powerState)
        assertNull(status.speedKph)
        assertNull(status.gear)
    }

    @Test
    fun rejectsCorruptedCrc() {
        val frame = build3dFrame(ByteArray(14))
        frame[17] = (frame[17].toInt() + 1).toByte()  // 破坏 CRC
        val status = VehicleStatusFrameParser.parseFixedFrame(frame)
        assertNull(status)
    }

    @Test
    fun rejectsShortFrame() {
        // 19B < FIXED_FRAME_LEN=20
        val frame = build3dFrame(ByteArray(14)).copyOfRange(0, 19)
        assertNull(VehicleStatusFrameParser.parseFixedFrame(frame))
        assertNull(VehicleStatusFrameParser.parseFixedFrame(ByteArray(7)))
        assertNull(VehicleStatusFrameParser.parseFixedFrame(null))
    }

    @Test
    fun rejectsWrongTail() {
        val frame = build3dFrame(ByteArray(14))
        frame[19] = 0x00  // tail 应为 F5FA
        assertNull(VehicleStatusFrameParser.parseFixedFrame(frame))
    }

    @Test
    fun rejectsWrongMagic() {
        val frame = build3dFrame(ByteArray(14))
        frame[0] = 0x12  // 非已知 magic
        frame[1] = 0x34
        assertNull(VehicleStatusFrameParser.parseFixedFrame(frame))
    }

    @Test
    fun rejectsNon3dType() {
        val frame = build3dFrame(ByteArray(14))
        frame[2] = 0x24.toByte()  // TYPE_CTRL_RESP
        assertNull(VehicleStatusFrameParser.parseFixedFrame(frame))
    }

    @Test
    fun parsesEncrypted5bb5Data12_identityOnly() {
        val raw = ByteArray(20)
        raw[0] = 0x5B.toByte()
        raw[1] = 0xB5.toByte()
        raw[18] = 0xF5.toByte()
        raw[19] = 0xFA.toByte()
        val data12 = byteArrayOf(0x3D, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A, 0x0B)
        val status = VehicleStatusFrameParser.parseEncrypted5bb5(raw, data12)

        assertNotNull(status)
        status!!
        assertEquals("5BB5" +
            raw.copyOfRange(2, 18).joinToString("") { String.format("%02X", it) } + "F5FA",
            status.rawHex)
        // 明文载荷 = data12 去掉首字节 0x3D 后的 11B
        assertEquals(data12.copyOfRange(1, 12).joinToString("") { String.format("%02X", it) },
            status.plainHex)
        assertNull(status.batteryPercent)
        assertNull(status.locked)
        assertNull(status.gear)
    }

    @Test
    fun rejectsEncrypted5bb5WrongFirstByteOrShort() {
        val raw = ByteArray(20)
        raw[0] = 0x5B.toByte(); raw[1] = 0xB5.toByte()
        // 首字节非 0x3D
        val notStatus = byteArrayOf(0x24, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08, 0x09, 0x0A, 0x0B)
        assertNull(VehicleStatusFrameParser.parseEncrypted5bb5(raw, notStatus))
        // data12 过短
        assertNull(VehicleStatusFrameParser.parseEncrypted5bb5(raw, byteArrayOf(0x3D)))
        assertNull(VehicleStatusFrameParser.parseEncrypted5bb5(raw, null))
        assertNull(VehicleStatusFrameParser.parseEncrypted5bb5(null, byteArrayOf(0x3D, 0x01)))
    }

    @Test
    fun vehicleStatusImplementsCoreContract() {
        val status = VehicleStatusFrameParser.VehicleStatus()
        // 契约 map 始终给出全部槽位，值全 null = 未确认
        assertEquals(6, status.doorOpenMap.size)
        assertTrue(status.doorOpenMap.values.all { it == null })
        assertEquals(5, status.windowOpenMap.size)
        assertTrue(status.windowOpenMap.values.all { it == null })
        assertEquals(4, status.tireKpaList.size)
        assertTrue(status.tireKpaList.all { it == null })
        assertNull(status.locked)
        assertNull(status.batteryPercent)
    }

    @Test
    fun tailAndMagicConstants() {
        assertEquals(0x3D, VehicleStatusFrameParser.TYPE_VEHICLE_STATUS)
        assertEquals(2, VehicleStatusFrameParser.MIN_STATUS_DATA12_LEN)
        assertEquals(0xF5FA, BydFrameCodec.TAIL_MAGIC)
    }
}
