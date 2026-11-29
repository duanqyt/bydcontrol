package com.dphonor.roadbook.core.runtime.presence

import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [MotionGate] 单测（移植自 qinl GuardService.motionGate()，判定链逐条对齐）。
 * 适配：本项目 speedKph 为整型 km/h，qinl 的 0.5km/h 边界在整型下等价于 0 / 1。
 */
class MotionGateTest {

    private val at = 1_000L

    private fun snapshot(
        speed: Int? = null,
        gear: Gear? = null,
    ): VehicleSnapshot = VehicleSnapshot(
        speedKph = Field(speed, Source.CLOUD, at),
        gear = Field(gear, Source.CLOUD, at),
        observedAt = at,
    )

    @Test
    fun nullSnapshotIsUnknown() {
        val r = MotionGate.check(null)
        assertFalse(r.allow)
        assertFalse(r.driving)
        assertEquals(MotionGate.State.MOTION_UNKNOWN, r.state)
    }

    @Test
    fun parkedPAndZeroSpeedAllows() {
        val r = MotionGate.check(snapshot(speed = 0, gear = Gear.P))
        assertTrue(r.allow)
        assertEquals(MotionGate.State.PARKED, r.state)
    }

    @Test
    fun drivingSpeedBlocks() {
        val r = MotionGate.check(snapshot(speed = 1, gear = Gear.P))
        assertFalse(r.allow)
        assertTrue(r.driving)
        assertEquals(MotionGate.State.DRIVING, r.state)
    }

    @Test
    fun nonParkGearBlocks() {
        val r = MotionGate.check(snapshot(speed = 0, gear = Gear.D))
        assertFalse(r.allow)
        assertTrue(r.driving)
        assertEquals(MotionGate.State.NOT_PARK, r.state)
    }

    @Test
    fun partialPAllows() {
        val r = MotionGate.check(snapshot(speed = null, gear = Gear.P))
        assertTrue(r.allow)
        assertEquals(MotionGate.State.PARTIAL_P, r.state)
    }

    @Test
    fun partialZeroSpeedAllows() {
        val r = MotionGate.check(snapshot(speed = 0, gear = null))
        assertTrue(r.allow)
        assertEquals(MotionGate.State.PARTIAL_ZERO, r.state)
    }

    @Test
    fun bothUnknownBlocks() {
        val r = MotionGate.check(snapshot(speed = null, gear = null))
        assertFalse(r.allow)
        assertEquals(MotionGate.State.MOTION_UNKNOWN, r.state)
    }

    @Test
    fun unknownGearEnumDoesNotCountAsP() {
        val r = MotionGate.check(snapshot(speed = 0, gear = Gear.UNKNOWN))
        // 挡位未知时不能算 P，落到“车速 0，挡位未知”放行分支。
        assertTrue(r.allow)
        assertEquals(MotionGate.State.PARTIAL_ZERO, r.state)
    }

    @Test
    fun detailAndReasonArePopulated() {
        val r = MotionGate.check(snapshot(speed = 1, gear = Gear.P))
        assertTrue(r.reason == "DRIVING")
        assertTrue(r.detail.contains("车速"))
    }

    @Test
    fun reverseGearBlocksAsNotPark() {
        val r = MotionGate.check(snapshot(speed = 0, gear = Gear.R))
        assertFalse(r.allow)
        assertEquals(MotionGate.State.NOT_PARK, r.state)
    }
}
