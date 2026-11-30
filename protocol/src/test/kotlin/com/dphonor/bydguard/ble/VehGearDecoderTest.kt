package com.dphonor.bydguard.ble

import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.runtime.presence.MotionGate
import com.dphonor.roadbook.core.runtime.presence.SceneGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * vehGear 解码单测 + 安全门对齐验证（块4）。
 *
 * 值域唯一来源：docs/reverse/05-测试用例与行车安全.md §F（0 保留/1 P/2 R/3 N/4 D）。
 * 安全门对齐：SceneGuard/MotionGate 输入契约——Gear UNKNOWN 或非 P 且车速>0 → 阻断，
 * 双未知 fail-closed；本组测试只验证 mapping，不修改 core 模块。
 */
class VehGearDecoderTest {

    // ---- vehGear 整数 → parser Gear ----

    @Test
    fun decode_documentedMapping() {
        assertEquals(VehicleStatusFrameParser.Gear.P, VehGearDecoder.decode(1))
        assertEquals(VehicleStatusFrameParser.Gear.R, VehGearDecoder.decode(2))
        assertEquals(VehicleStatusFrameParser.Gear.N, VehGearDecoder.decode(3))
        assertEquals(VehicleStatusFrameParser.Gear.D, VehGearDecoder.decode(4))
    }

    @Test
    fun decode_reservedZero_isUnknown() {
        assertEquals(VehicleStatusFrameParser.Gear.UNKNOWN, VehGearDecoder.decode(0))
    }

    @Test
    fun decode_outOfRange_isUnknown_failClosed() {
        // 0-4 之外的任何未记载值一律 UNKNOWN（含负数与高位），绝不猜语义
        for (v in intArrayOf(5, 6, -1, 255, 0x100, Int.MIN_VALUE, Int.MAX_VALUE)) {
            assertEquals("vehGear=$v 应为 UNKNOWN", VehicleStatusFrameParser.Gear.UNKNOWN,
                VehGearDecoder.decode(v))
        }
    }

    // ---- parser Gear → core Gear ----

    @Test
    fun toCoreGear_allMembers() {
        assertEquals(Gear.P, VehGearDecoder.toCoreGear(VehicleStatusFrameParser.Gear.P))
        assertEquals(Gear.R, VehGearDecoder.toCoreGear(VehicleStatusFrameParser.Gear.R))
        assertEquals(Gear.N, VehGearDecoder.toCoreGear(VehicleStatusFrameParser.Gear.N))
        assertEquals(Gear.D, VehGearDecoder.toCoreGear(VehicleStatusFrameParser.Gear.D))
        assertEquals(Gear.UNKNOWN, VehGearDecoder.toCoreGear(VehicleStatusFrameParser.Gear.UNKNOWN))
    }

    @Test
    fun toCoreGear_nullStaysNull() {
        // 字段未解析（无偏移）→ null，安全门按「挡位未知」fail-closed
        assertNull(VehGearDecoder.toCoreGear(null))
    }

    // ---- 可注入偏移入口：gear 字段解码路径 ----

    @Test
    fun parseStatusPayload_gearOffsetEnabled_decodesVehGear() {
        val payload = byteArrayOf(0x00, 0x01)  // offsets 假设：byte[1]=vehGear=1(P)
        val offsets = VehicleStatusFrameParser.FieldOffsets(gearOffset = 1)
        val status = VehicleStatusFrameParser.parseStatusPayload(payload, offsets)
        assertEquals(VehicleStatusFrameParser.Gear.P, status.gear)
        assertEquals("P", status.gearName)
    }

    @Test
    fun parseStatusPayload_gearOffsetBeyondPayload_staysNull() {
        // 载荷长度不足该偏移 → 该字段按未知处理，不猜
        val status = VehicleStatusFrameParser.parseStatusPayload(
            byteArrayOf(0x01),
            VehicleStatusFrameParser.FieldOffsets(gearOffset = 1),
        )
        assertNull(status.gear)
        assertNull(status.gearName)
    }

    @Test
    fun parseStatusPayload_defaultOffsets_null_semanticsUnchanged() {
        // 不带 offsets / offsets=null：业务字段全 null，与未标定状态完全一致
        val payload = byteArrayOf(0x01, 0x02, 0x03)
        val noOffsets = VehicleStatusFrameParser.parseStatusPayload(payload)
        assertNull(noOffsets.gear)
        assertNull(noOffsets.powerState)
        assertNull(noOffsets.tcdErrorKind)
        assertEquals("010203", noOffsets.plainHex)
        val nullOffsets = VehicleStatusFrameParser.parseStatusPayload(payload, null)
        assertNull(nullOffsets.gear)
        assertEquals("010203", nullOffsets.plainHex)
    }

    // ---- 安全门对齐（SceneGuard / MotionGate 输入契约）----

    /** 由 parser 的 VehicleStatus 构造 core VehicleSnapshot（对齐 mapping 的真实链路）。 */
    private fun snapshotFrom(status: VehicleStatusFrameParser.VehicleStatus, speedKph: Int?): VehicleSnapshot {
        return VehicleSnapshot(
            gear = Field(VehGearDecoder.toCoreGear(status.gear)),
            power = Field(status.powerStateName?.let { PowerState.valueOf(it) }),
            speedKph = Field(speedKph),
        )
    }

    @Test
    fun statusFieldNames_passThroughCoreContract() {
        // powerStateName/gearName 传递正确：parser 枚举名与 core 枚举名一一对应
        val status = VehicleStatusFrameParser.VehicleStatus(
            gear = VehGearDecoder.decode(1),
            powerState = VehicleStatusFrameParser.PowerState.READY,
        )
        assertEquals("P", status.gearName)
        assertEquals("READY", status.powerStateName)
        val snapshot = snapshotFrom(status, speedKph = 0)
        assertEquals(Gear.P, snapshot.gear.value)
        assertEquals(PowerState.READY, snapshot.power.value)
    }

    @Test
    fun safetyGate_gearUnknown_speedZero_blocked_failClosed() {
        // gear=UNKNOWN（如 vehGear=0 保留值）+ 车速 0：
        // MotionGate 对「车速 0、挡位未知」按 qinl 语义给 PARTIAL_ZERO（解锁不移动车辆），
        // 真正的 fail-closed 拦截在 SceneGuard 的锁车判定（STATE_UNKNOWN）。
        val status = VehicleStatusFrameParser.VehicleStatus(gear = VehGearDecoder.decode(0))
        val snapshot = snapshotFrom(status, speedKph = 0)
        val check = MotionGate.check(snapshot)
        assertFalse("挡位未知不得给完整停放证明", check.allow && check.state == MotionGate.State.PARKED)
        assertEquals(MotionGate.State.PARTIAL_ZERO, check.state)

        val guard = SceneGuard()
        val decision = guard.decide(
            action = false,
            input = SceneGuard.Input(vehicle = snapshot, vehicleFresh = true),
        )
        assertFalse("Gear UNKNOWN 自动锁车必须拦截", decision.allow)
        assertEquals(SceneGuard.BlockReason.STATE_UNKNOWN, decision.reason)
    }

    @Test
    fun safetyGear_nonP_withSpeed_blocked() {
        // 非 P（D）且车速>0 → 行车，双重阻断
        val status = VehicleStatusFrameParser.VehicleStatus(gear = VehGearDecoder.decode(4))
        val snapshot = snapshotFrom(status, speedKph = 60)
        val check = MotionGate.check(snapshot)
        assertFalse(check.allow)
        assertTrue(check.driving)

        val guard = SceneGuard()
        val decision = guard.decide(
            action = false,
            input = SceneGuard.Input(vehicle = snapshot, vehicleFresh = true),
        )
        assertFalse("行车中禁止任何自动控车", decision.allow)
        assertEquals(SceneGuard.BlockReason.DRIVING, decision.reason)
    }

    @Test
    fun safetyGate_gearUnknown_withSpeed_blocked() {
        // gear=UNKNOWN 且车速>0 → 阻断（车速判据独立于挡位生效）
        val status = VehicleStatusFrameParser.VehicleStatus(gear = VehGearDecoder.decode(0))
        val snapshot = snapshotFrom(status, speedKph = 12)
        val check = MotionGate.check(snapshot)
        assertFalse("车速>0 必须阻断", check.allow)
        assertTrue(check.driving)
    }

    @Test
    fun safetyGate_gearP_speedZero_allowed() {
        // 对齐正向用例：P 挡 + 车速 0 → MotionGate 放行（停放证明成立）
        val status = VehicleStatusFrameParser.VehicleStatus(gear = VehGearDecoder.decode(1))
        val snapshot = snapshotFrom(status, speedKph = 0)
        val check = MotionGate.check(snapshot)
        assertTrue("P+0 应给停放证明", check.allow)
        assertEquals(MotionGate.State.PARKED, check.state)
    }
}
