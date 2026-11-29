package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v4.0-R 0x09 独立门单测（改编自 qinl IgnitionGateTest.kt）。
 * 适配：原 VehicleStatus 三态字段，这里用 VehicleSnapshot Field；
 * speedKph 为整型 km/h，0.5km/h 边界在本项目模型中即 0（≤0.5）/ 1（>0.5）。
 */
class IgnitionGateTest {

    private val now = 1_764_000_000_000L

    private fun parked(sampleAgeMs: Long = 1_000L): VehicleSnapshot {
        val at = now - sampleAgeMs
        return VehicleSnapshot(
            power = Field(PowerState.ON, Source.CLOUD, at),
            gear = Field(Gear.P, Source.CLOUD, at),
            speedKph = Field(0, Source.CLOUD, at),
            observedAt = at,
        )
    }

    @Test
    fun poweredOffSkipsEvenWhenLockIsUnconfirmed() {
        val v = parked().copy(power = Field(PowerState.OFF, Source.CLOUD, now - 1_000L))
        val r = IgnitionGate.evaluate(v, lockConfirmed = false, now = now)
        assertFalse(r.allowSend)
        assertTrue(r.skip)
        assertEquals(IgnitionGate.Proof.ALREADY_OFF, r.proof)
    }

    @Test
    fun engineOffSkipsWhenPowerStateIsUnknown() {
        val v = VehicleSnapshot(
            engineOn = Field(false, Source.CLOUD, now - 1_000L),
            observedAt = now - 1_000L,
        )
        // v4.2：ALREADY_OFF 也要有 120s 内的服务端样本；这里给一个新鲜样本，
        // 仍然验证“engineOff + 电源态未知”本身可以跳过。
        val r = IgnitionGate.evaluate(v, lockConfirmed = false, now = now)
        assertFalse(r.allowSend)
        assertTrue(r.skip)
        assertEquals(IgnitionGate.Proof.ALREADY_OFF, r.proof)
    }

    @Test
    fun evEngineOffDoesNotHideKnownPoweredOnVehicle() {
        // DM-i 纯电行驶时云端 engineStatus 可能为 0；不能据此把“整车已下电”判成立。
        val v = parked().copy(engineOn = Field(false, Source.CLOUD, now - 1_000L))
        val r = IgnitionGate.evaluate(v, lockConfirmed = true, now = now)
        assertFalse(r.skip)
        assertTrue(r.allowSend)
        assertEquals(IgnitionGate.Proof.P_PLUS_ZERO_SERVER, r.proof)
    }

    @Test
    fun lockUnconfirmedBlocks() {
        val r = IgnitionGate.evaluate(parked(), lockConfirmed = false, now = now)
        assertFalse(r.allowSend)
        assertFalse(r.skip)
        assertEquals(IgnitionGate.Proof.NONE, r.proof)
    }

    @Test
    fun chargingBlocksEvenWithFreshPPlusZero() {
        val v = parked().copy(charging = Field(true, Source.CLOUD, now - 1_000L))
        val r = IgnitionGate.evaluate(v, lockConfirmed = true, now = now)
        assertFalse(r.allowSend)
        assertFalse(r.skip)
        assertEquals(IgnitionGate.Proof.NONE, r.proof)
    }

    @Test
    fun missingServerSampleBlocksEvenIfLocalParseTimeIsFresh() {
        val v = VehicleSnapshot(
            power = Field(PowerState.ON, Source.CLOUD, now),
            gear = Field(Gear.P, Source.CLOUD, now),
            speedKph = Field(0, Source.CLOUD, now),
            observedAt = 0L, // 没有服务端样本时间
        )
        val r = IgnitionGate.evaluate(v, lockConfirmed = true, now = now)
        assertFalse(r.allowSend)
        assertFalse(r.skip)
        assertEquals(IgnitionGate.Proof.NONE, r.proof)
    }

    @Test
    fun freshServerSampleAtFiveSecondsAllows() {
        val r = IgnitionGate.evaluate(parked(sampleAgeMs = 5_000L), lockConfirmed = true, now = now)
        assertTrue(r.allowSend)
        assertFalse(r.skip)
        assertEquals(IgnitionGate.Proof.P_PLUS_ZERO_SERVER, r.proof)
    }

    @Test
    fun staleServerSampleOverFiveSecondsBlocks() {
        val r = IgnitionGate.evaluate(parked(sampleAgeMs = 5_001L), lockConfirmed = true, now = now)
        assertFalse(r.allowSend)
        assertFalse(r.skip)
        assertEquals(IgnitionGate.Proof.NONE, r.proof)
    }

    @Test
    fun futureServerSampleBlocks() {
        val r = IgnitionGate.evaluate(parked(sampleAgeMs = -1L), lockConfirmed = true, now = now)
        assertFalse(r.allowSend)
        assertEquals(IgnitionGate.Proof.NONE, r.proof)
    }

    @Test
    fun nonParkGearBlocks() {
        val v = parked().copy(gear = Field(Gear.D, Source.CLOUD, now - 1_000L))
        val r = IgnitionGate.evaluate(v, lockConfirmed = true, now = now)
        assertFalse(r.allowSend)
        assertEquals(IgnitionGate.Proof.NONE, r.proof)
    }

    @Test
    fun speedAboveHalfKmhBlocks() {
        // 适配：本项目 speedKph 为整型 km/h，0.5km/h 边界 → 1km/h 即“>0.5”。
        val v = parked().copy(speedKph = Field(1, Source.CLOUD, now - 1_000L))
        val r = IgnitionGate.evaluate(v, lockConfirmed = true, now = now)
        assertFalse(r.allowSend)
        assertEquals(IgnitionGate.Proof.NONE, r.proof)
    }

    @Test
    fun speedAtHalfKmhAllows() {
        // 适配：0.5km/h 边界 → 整型 0，属于“≤0.5”静止。
        val r = IgnitionGate.evaluate(parked(), lockConfirmed = true, now = now)
        assertTrue(r.allowSend)
        assertEquals(IgnitionGate.Proof.P_PLUS_ZERO_SERVER, r.proof)
    }

    @Test
    fun unknownGearOrSpeedBlocks() {
        val unknownGear = parked().copy(gear = Field())
        assertFalse(IgnitionGate.evaluate(unknownGear, true, now).allowSend)

        val unknownSpeed = parked().copy(speedKph = Field())
        assertFalse(IgnitionGate.evaluate(unknownSpeed, true, now).allowSend)
    }

    @Test
    fun nullVehicleBlocks() {
        val r = IgnitionGate.evaluate(null, lockConfirmed = true, now = now)
        assertFalse(r.allowSend)
        assertFalse(r.skip)
        assertEquals(IgnitionGate.Proof.NONE, r.proof)
    }

    @Test
    fun outsidePresenceWithUnknownGearAndFreshSampleAllows() {
        // v4.0.1：挡位未知 + 车外 + 120s 内 + 车速 0 → 等价证明。
        val v = parked(sampleAgeMs = 20_000L).copy(gear = Field())
        val r = IgnitionGate.evaluate(v, lockConfirmed = true, now = now, outsidePresence = true)
        assertTrue(r.allowSend)
        assertEquals(IgnitionGate.Proof.OUTSIDE_SPEED_ZERO_SERVER, r.proof)
    }

    @Test
    fun outsidePresenceNonPBlocks() {
        val v = parked(sampleAgeMs = 20_000L).copy(gear = Field(Gear.D, Source.CLOUD, now - 20_000L))
        val r = IgnitionGate.evaluate(v, lockConfirmed = true, now = now, outsidePresence = true)
        assertFalse(r.allowSend)
        assertEquals(IgnitionGate.Proof.NONE, r.proof)
    }

    @Test
    fun outsidePresenceStaleSampleBlocks() {
        val v = parked(sampleAgeMs = 130_000L)
        val r = IgnitionGate.evaluate(v, lockConfirmed = true, now = now, outsidePresence = true)
        assertFalse(r.allowSend)
        assertEquals(IgnitionGate.Proof.NONE, r.proof)
    }
}
