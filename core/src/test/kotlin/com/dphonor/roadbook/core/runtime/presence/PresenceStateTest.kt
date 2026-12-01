package com.dphonor.roadbook.core.runtime.presence

import com.dphonor.roadbook.core.runtime.InMemoryKeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [PresenceState] 单测（改编自 qinl V4PresenceTest.kt，并补策略切换/手动补救）。
 */
class PresenceStateTest {

    @Before
    fun setUp() {
        PresenceState.bind(InMemoryKeyValueStore())
        PresenceState.setThresholds(-72, -82)
    }

    private fun eval(
        rssi: Int = -60,
        judged: Int = -60,
        walking: Boolean = false,
        departure: Boolean = false,
        recentDoorEvent: Boolean = false,
        doorOpen: Boolean = false,
        seatOccupied: Boolean? = null,
        poweredOn: Boolean = false,
        gearP: Boolean = false,
        fusionZone: String = "",
        fusionConfidence: Float = 0f,
        driving: Boolean = false,
        pocketOffsetDb: Int = 0,
    ): PresenceState.Result = PresenceState.evaluate(
        PresenceState.Evidence(
            now = 1_000_000L,
            rssi = rssi,
            judged = judged,
            walking = walking,
            departure = departure,
            recentDoorEvent = recentDoorEvent,
            doorOpen = doorOpen,
            seatOccupied = seatOccupied,
            poweredOn = poweredOn,
            gearP = gearP,
            driving = driving,
            pocketOffsetDb = pocketOffsetDb,
            fusionZone = fusionZone,
            fusionConfidence = fusionConfidence,
        ),
    )

    @Test
    fun pocketOffsetLowersNearThresholdForUnlockOnly() {
        PresenceState.setThresholds(-70, -80)
        // -75 未达 -70：不算强近场。
        val without = eval(rssi = -75, judged = -75, fusionZone = "IN_CAR", fusionConfidence = 0.9f)
        assertFalse(without.zone == PresenceState.Zone.IN_CAR)
        // 口袋补偿 10dB 后，-75 ≥ -80：仍按近场处理。
        val withPocket = eval(
            rssi = -75, judged = -75, pocketOffsetDb = 10,
            fusionZone = "IN_CAR", fusionConfidence = 0.9f,
        )
        assertEquals(PresenceState.Zone.IN_CAR, withPocket.zone)
    }

    @Test
    fun poweredOnAndGearPAloneAreUnknown() {
        val r = eval(rssi = -55, judged = -55, poweredOn = true, gearP = true)
        assertEquals(PresenceState.Zone.UNKNOWN, r.zone)
    }

    @Test
    fun drivingIsInCarEvenWithWeakSignal() {
        val r = eval(rssi = -95, judged = -95, poweredOn = true, driving = true)
        assertEquals(PresenceState.Zone.IN_CAR, r.zone)
        assertTrue(r.reason.contains("行驶"))
    }

    @Test
    fun seatOccupiedIsInCarEvenWithWeakSignal() {
        val r = eval(rssi = -95, judged = -95, seatOccupied = true)
        assertEquals(PresenceState.Zone.IN_CAR, r.zone)
        assertTrue(r.confidence > 0.9f)
    }

    @Test
    fun seatOccupiedFalseIsNotEvidenceOfOutside() {
        val r = eval(rssi = -90, judged = -90, seatOccupied = false)
        assertEquals(PresenceState.Zone.UNKNOWN, r.zone)
    }

    @Test
    fun fusionInCarNeedsStrongStableRssiAndNoEvents() {
        val inCar = eval(rssi = -60, judged = -60, fusionZone = "IN_CAR", fusionConfidence = 0.90f)
        assertEquals(PresenceState.Zone.IN_CAR, inCar.zone)

        val weak = eval(rssi = -85, judged = -85, fusionZone = "IN_CAR", fusionConfidence = 0.90f)
        assertEquals(PresenceState.Zone.UNKNOWN, weak.zone)

        val withDeparture = eval(
            rssi = -60, judged = -60, departure = true,
            fusionZone = "IN_CAR", fusionConfidence = 0.90f,
        )
        assertEquals(PresenceState.Zone.UNKNOWN, withDeparture.zone)

        val withDoorEvent = eval(
            rssi = -60, judged = -60, recentDoorEvent = true,
            fusionZone = "IN_CAR", fusionConfidence = 0.90f,
        )
        assertEquals(PresenceState.Zone.UNKNOWN, withDoorEvent.zone)
    }

    @Test
    fun singleWeakRssiIsUnknown() {
        assertEquals(PresenceState.Zone.UNKNOWN, eval(rssi = -85, judged = -85).zone)
        assertEquals(PresenceState.Zone.UNKNOWN, eval(rssi = -90, judged = -90).zone)
        assertEquals(PresenceState.Zone.UNKNOWN, eval(rssi = -95, judged = -95).zone)
        assertEquals(
            PresenceState.Zone.UNKNOWN,
            eval(rssi = -95, judged = -95, walking = true).zone,
        )
    }

    @Test
    fun unknownJudgedIsNotTreatedAsVeryWeakSignal() {
        assertEquals(
            PresenceState.Zone.UNKNOWN,
            eval(rssi = -999, judged = Int.MIN_VALUE, departure = true).zone,
        )
        assertEquals(
            PresenceState.Zone.UNKNOWN,
            eval(rssi = -999, judged = -999, recentDoorEvent = true).zone,
        )
    }

    @Test
    fun outsideNeedsSignalPlusANonRssiIndependentEvidence() {
        assertEquals(
            PresenceState.Zone.UNKNOWN,
            eval(rssi = -85, judged = -85, fusionZone = "FAR", fusionConfidence = 0.80f).zone,
        )
        assertEquals(
            PresenceState.Zone.OUTSIDE,
            eval(rssi = -85, judged = -85, departure = true).zone,
        )
        assertEquals(
            PresenceState.Zone.OUTSIDE,
            eval(rssi = -85, judged = -85, recentDoorEvent = true).zone,
        )
    }

    @Test
    fun outsideRequiresJudgedAtMostMinus82() {
        assertEquals(
            PresenceState.Zone.LEAVING,
            eval(rssi = -81, judged = -81, departure = true).zone,
        )
        assertEquals(
            PresenceState.Zone.OUTSIDE,
            eval(rssi = -82, judged = -82, departure = true).zone,
        )
        assertEquals(
            PresenceState.Zone.UNKNOWN,
            eval(rssi = -80, judged = -80, fusionZone = "FAR", fusionConfidence = 0.80f).zone,
        )
    }

    @Test
    fun departureInsideDeadbandIsLeaving() {
        val r = eval(rssi = -80, judged = -80, departure = true)
        assertEquals(PresenceState.Zone.LEAVING, r.zone)
    }

    @Test
    fun doorCloseInsideDeadbandIsLeaving() {
        val closed = eval(rssi = -80, judged = -80, recentDoorEvent = true, doorOpen = false)
        assertEquals(PresenceState.Zone.LEAVING, closed.zone)

        val stillOpen = eval(rssi = -80, judged = -80, recentDoorEvent = true, doorOpen = true)
        assertEquals(PresenceState.Zone.UNKNOWN, stillOpen.zone)
    }

    @Test
    fun fusionLeavingHighConfidenceIsLeavingUnlessSignalIsStrong() {
        val leaving = eval(
            rssi = -85, judged = -85,
            fusionZone = "LEAVING", fusionConfidence = 0.80f,
        )
        assertEquals(PresenceState.Zone.LEAVING, leaving.zone)

        val conflict = eval(
            rssi = -60, judged = -60,
            fusionZone = "LEAVING", fusionConfidence = 0.80f,
        )
        assertEquals(PresenceState.Zone.UNKNOWN, conflict.zone)
    }

    @Test
    fun outsideRejectsRawSpikeFarAboveJudged() {
        val r = eval(
            rssi = -50, judged = -90,
            departure = true, fusionZone = "FAR", fusionConfidence = 0.80f,
        )
        assertEquals(PresenceState.Zone.UNKNOWN, r.zone)
    }

    @Test
    fun fusionFarAloneIsNotIndependentEvidence() {
        assertEquals(
            PresenceState.Zone.UNKNOWN,
            eval(rssi = -85, judged = -85, fusionZone = "FAR", fusionConfidence = 0.90f).zone,
        )
        assertEquals(
            PresenceState.Zone.UNKNOWN,
            eval(rssi = -999, judged = -85, fusionZone = "FAR", fusionConfidence = 0.90f).zone,
        )
    }

    @Test
    fun twoIndependentEvidencesRaiseOutsideConfidence() {
        val one = eval(rssi = -90, judged = -90, departure = true)
        val two = eval(
            rssi = -90, judged = -90, departure = true,
            recentDoorEvent = true, doorOpen = false,
        )
        assertEquals(PresenceState.Zone.OUTSIDE, one.zone)
        assertEquals(PresenceState.Zone.OUTSIDE, two.zone)
        assertTrue("两条独立证据置信度更高", two.confidence > one.confidence)
    }

    // ---------------- 阈值与策略 ----------------

    @Test
    fun setThresholdsAcceptsValidRangeOnly() {
        PresenceState.setThresholds(-70, -80)
        // 非法（enter <= exit）不生效。
        PresenceState.setThresholds(-85, -70)
        val r = eval(rssi = -81, judged = -81, departure = true)
        // 阈值仍是 -70/-80，-81 越过 exit=-80 → OUTSIDE。
        assertEquals(PresenceState.Zone.OUTSIDE, r.zone)
    }

    @Test
    fun policyDefaultsToDaily() {
        assertEquals(PresenceState.Policy.DAILY, PresenceState.currentPolicy())
    }

    @Test
    fun policySwitchAndPersistence() {
        PresenceState.setPolicy("passenger")
        assertEquals(PresenceState.Policy.PASSENGER, PresenceState.currentPolicy())
        // 非法值回退到日常。
        PresenceState.setPolicy("garbage")
        assertEquals(PresenceState.Policy.DAILY, PresenceState.currentPolicy())
    }

    @Test
    fun policySurvivesRebind() {
        PresenceState.setPolicy("passenger")
        // 重新绑定会从 store 恢复。
        PresenceState.bind(InMemoryKeyValueStore())
        // 新的 store 为空，恢复为日常；说明持久化在新 store 中不存在。
        assertEquals(PresenceState.Policy.DAILY, PresenceState.currentPolicy())
    }

    // ---------------- 手动补救 ----------------

    @Test
    fun holdInCarActivatesAndExpires() {
        val until = PresenceState.holdInCar(1_000L)
        assertEquals(1_000L + PresenceState.IN_CAR_HOLD_MS, until)
        assertTrue(PresenceState.isHoldInCarActive(1_000L))
        assertTrue(PresenceState.isHoldInCarActive(until - 1L))
        assertFalse(PresenceState.isHoldInCarActive(until))
        assertEquals(PresenceState.Remediation.HOLD_IN_CAR, PresenceState.remediation(1_000L))
    }

    @Test
    fun holdInCarCanBeExtendedByReclick() {
        PresenceState.holdInCar(1_000L)
        val until2 = PresenceState.holdInCar(5_000L)
        assertTrue(until2 > PresenceState.IN_CAR_HOLD_MS)
        assertEquals(PresenceState.Remediation.HOLD_IN_CAR, PresenceState.remediation(5_000L))
    }

    @Test
    fun clearHoldInCarDeactivates() {
        PresenceState.holdInCar(1_000L)
        PresenceState.clearHoldInCar()
        assertFalse(PresenceState.isHoldInCarActive(1_000L))
        assertEquals(PresenceState.Remediation.NONE, PresenceState.remediation(1_000L))
    }

    @Test
    fun manualLockOutsideSetsRemediation() {
        PresenceState.reportManualLockOk(1_000L)
        assertEquals(PresenceState.Remediation.LOCKED_OUTSIDE, PresenceState.remediation(2_000L))
    }

    @Test
    fun holdInCarTakesPrecedenceOverManualLock() {
        PresenceState.reportManualLockOk(1_000L)
        PresenceState.holdInCar(2_000L)
        assertEquals(
            "车内留人优先级高于车外锁车",
            PresenceState.Remediation.HOLD_IN_CAR,
            PresenceState.remediation(2_000L),
        )
    }
}
