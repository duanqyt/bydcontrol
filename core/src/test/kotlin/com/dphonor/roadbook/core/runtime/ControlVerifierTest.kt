package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ControlVerifier 单测（改编自 qinl ControlVerifierTest.kt）。
 * 适配：原 VehicleStatus 的 boolean+known 三态，这里用 VehicleSnapshot 的 Field（value=null 即未知）。
 */
class ControlVerifierTest {

    private val now = 1_700_000_000_000L

    private fun status(
        ageMs: Long = 1_000L,
        locked: Boolean = true,
        lockKnown: Boolean = true,
        windowsClosed: Boolean = true,
        windowKnown: Boolean = true,
        skylightOpen: Boolean = false,
        skylightKnown: Boolean = true,
        trunkOpen: Boolean = false,
        trunkKnown: Boolean = true,
        poweredOn: Boolean = false,
        poweredKnown: Boolean = true,
    ): VehicleSnapshot {
        val at = now - ageMs
        fun win(v: Boolean?) = if (v == null) Field<Boolean>() else Field(v, Source.CLOUD, at)
        val windows = Window.entries.associateWith { win(if (windowKnown) !windowsClosed else null) }
        return VehicleSnapshot(
            locked = if (lockKnown) Field(locked, Source.CLOUD, at) else Field(),
            skylightOpen = if (skylightKnown) Field(skylightOpen, Source.CLOUD, at) else Field(),
            trunkOpen = if (trunkKnown) Field(trunkOpen, Source.CLOUD, at) else Field(),
            power = if (poweredKnown) {
                Field(if (poweredOn) PowerState.ON else PowerState.OFF, Source.CLOUD, at)
            } else {
                Field()
            },
            windowsOpen = windows,
            observedAt = if (ageMs >= 0) at else 0L,
        )
    }

    @Test
    fun lock_freshLocked_isConfirmed() {
        val r = ControlVerifier.verify(ControlVerifier.Action.LOCK, status(locked = true), now)
        assertEquals(ControlVerifier.Verdict.CONFIRMED, r.verdict)
    }

    @Test
    fun lock_freshUnlocked_isContradicted() {
        val r = ControlVerifier.verify(ControlVerifier.Action.LOCK, status(locked = false), now)
        assertEquals(ControlVerifier.Verdict.CONTRADICTED, r.verdict)
    }

    @Test
    fun lock_unknownField_isUnconfirmed() {
        val r = ControlVerifier.verify(
            ControlVerifier.Action.LOCK,
            status(lockKnown = false),
            now,
        )
        assertEquals(ControlVerifier.Verdict.UNCONFIRMED, r.verdict)
    }

    @Test
    fun lock_staleSample_isUnconfirmed() {
        val r = ControlVerifier.verify(
            ControlVerifier.Action.LOCK,
            status(ageMs = 31_000L),
            now,
        )
        assertEquals(ControlVerifier.Verdict.UNCONFIRMED, r.verdict)
    }

    @Test
    fun noSnapshot_isUnconfirmed() {
        val r = ControlVerifier.verify(ControlVerifier.Action.LOCK, null, now)
        assertEquals(ControlVerifier.Verdict.UNCONFIRMED, r.verdict)
        assertTrue(r.unconfirmed)
    }

    @Test
    fun missingServerSample_isUnconfirmed() {
        val s = status().copy(observedAt = 0L)
        val r = ControlVerifier.verify(ControlVerifier.Action.LOCK, s, now)
        assertEquals(ControlVerifier.Verdict.UNCONFIRMED, r.verdict)
    }

    @Test
    fun futureSample_isUnconfirmed() {
        val r = ControlVerifier.verify(
            ControlVerifier.Action.LOCK,
            status(ageMs = -1_000L),
            now,
        )
        assertEquals(ControlVerifier.Verdict.UNCONFIRMED, r.verdict)
    }

    @Test
    fun windows_closedButSkylightOpen_isContradicted() {
        val r = ControlVerifier.verify(
            ControlVerifier.Action.WINDOWS_CLOSE,
            status(windowsClosed = true, skylightOpen = true),
            now,
        )
        assertEquals(ControlVerifier.Verdict.CONTRADICTED, r.verdict)
    }

    @Test
    fun windows_closedAndSkylightClosed_isConfirmed() {
        val r = ControlVerifier.verify(
            ControlVerifier.Action.WINDOWS_CLOSE,
            status(windowsClosed = true, skylightOpen = false),
            now,
        )
        assertEquals(ControlVerifier.Verdict.CONFIRMED, r.verdict)
    }

    @Test
    fun windows_anyWindowOpen_isContradicted() {
        val s = status(windowsClosed = false)
        val r = ControlVerifier.verify(ControlVerifier.Action.WINDOWS_CLOSE, s, now)
        assertEquals(ControlVerifier.Verdict.CONTRADICTED, r.verdict)
    }

    @Test
    fun trunk_openAndClosed_areDistinguished() {
        val open = ControlVerifier.verify(
            ControlVerifier.Action.TRUNK_OPEN,
            status(trunkOpen = true),
            now,
        )
        assertEquals(ControlVerifier.Verdict.CONFIRMED, open.verdict)
        val close = ControlVerifier.verify(
            ControlVerifier.Action.TRUNK_CLOSE,
            status(trunkOpen = false),
            now,
        )
        assertEquals(ControlVerifier.Verdict.CONFIRMED, close.verdict)
    }

    @Test
    fun powerOff_requiresKnownPower() {
        val unknown = ControlVerifier.verify(
            ControlVerifier.Action.POWER_OFF,
            status(poweredKnown = false),
            now,
        )
        assertEquals(ControlVerifier.Verdict.UNCONFIRMED, unknown.verdict)
        val off = ControlVerifier.verify(
            ControlVerifier.Action.POWER_OFF,
            status(poweredOn = false),
            now,
        )
        assertEquals(ControlVerifier.Verdict.CONFIRMED, off.verdict)
    }

    @Test
    fun start_confirmedWhenPoweredOn() {
        val on = ControlVerifier.verify(
            ControlVerifier.Action.START,
            status(poweredOn = true),
            now,
        )
        assertEquals(ControlVerifier.Verdict.CONFIRMED, on.verdict)
    }

    @Test
    fun ac_unknownOn_isUnconfirmed() {
        val s = status().copy(ac = Field())
        val r = ControlVerifier.verify(ControlVerifier.Action.AC_ON, s, now)
        assertEquals(ControlVerifier.Verdict.UNCONFIRMED, r.verdict)
    }

    @Test
    fun ac_knownOnMatchesTarget_isConfirmed() {
        val on = status().copy(
            ac = Field(
                com.dphonor.roadbook.core.model.AcState(on = true),
                Source.CLOUD,
                now - 1_000L,
            ),
        )
        assertEquals(
            ControlVerifier.Verdict.CONFIRMED,
            ControlVerifier.verify(ControlVerifier.Action.AC_ON, on, now).verdict,
        )
        val off = status().copy(
            ac = Field(
                com.dphonor.roadbook.core.model.AcState(on = false),
                Source.CLOUD,
                now - 1_000L,
            ),
        )
        assertEquals(
            ControlVerifier.Verdict.CONFIRMED,
            ControlVerifier.verify(ControlVerifier.Action.AC_OFF, off, now).verdict,
        )
    }
}
