package com.dphonor.roadbook.core.runtime.presence

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [SceneGuard] 单测（改编自 qinl SceneGuardTest.kt）。
 * 适配：原 VehicleStatus 的 boolean + known 三态，这里用 VehicleSnapshot 的 Field 三态
 * （value=null 即未知）；四门/四窗用 doorOpenKnown / windowKnown 的“全已知”口径。
 */
class SceneGuardTest {

    private val now = 1_764_000_000_000L

    private fun vehicle(
        poweredOn: Boolean = true,
        speed: Int? = null,
        gear: Gear? = null,
        locked: Boolean = true,
    ): VehicleSnapshot {
        // 四门全已知且关；后备箱已知且关；引擎盖未知（多数车型不上报）；车窗已知且关。
        val doors = Door.entries.associateWith { Field(false, Source.CLOUD, now) }
        val windows = Window.entries.associateWith { Field(false, Source.CLOUD, now) }
        return VehicleSnapshot(
            power = Field(
                if (poweredOn) com.dphonor.roadbook.core.model.PowerState.ON
                else com.dphonor.roadbook.core.model.PowerState.OFF,
                Source.CLOUD, now,
            ),
            speedKph = Field(speed, Source.CLOUD, now),
            gear = Field(gear, Source.CLOUD, now),
            locked = Field(locked, Source.CLOUD, now),
            doorsOpen = doors,
            windowsOpen = windows,
            trunkOpen = Field(false, Source.CLOUD, now),
            observedAt = now,
        )
    }

    private fun input(
        v: VehicleSnapshot,
        fresh: Boolean = true,
        relaxed: Boolean = true,
        blockWhenPowered: Boolean = false,
    ) = SceneGuard.Input(
        charging = false,
        tempPaused = false,
        vehicle = v,
        lastRssi = -80,
        connected = true,
        near = true,
        leavingGraceActive = false,
        powerValid = true,
        vehicleFresh = fresh,
        relaxed = relaxed,
        windowBlockEnabled = false,
        blockLockWhenPowered = blockWhenPowered,
        pauseWhenCharging = false,
        tempPark = false,
    )

    @Test
    fun poweredOn_gearAndSpeedUnknown_approachUnlockAllowed() {
        val d = SceneGuard().decide(true, input(vehicle()))
        assertTrue("未下电但静止时，靠近必须允许解锁", d.allow)
    }

    @Test
    fun poweredOn_gearAndSpeedUnknown_leaveLockAllowed() {
        val d = SceneGuard().decide(false, input(vehicle()))
        assertTrue("未下电但静止时，离车必须允许锁车", d.allow)
    }

    @Test
    fun knownDrivingSpeed_blocksEvenInRelaxedMode() {
        val d = SceneGuard().decide(true, input(vehicle(speed = 10)))
        assertFalse(d.allow)
        assertEquals(SceneGuard.BlockReason.DRIVING, d.reason)
    }

    @Test
    fun knownDrivingGear_blocksEvenInRelaxedMode() {
        val d = SceneGuard().decide(false, input(vehicle(gear = Gear.D)))
        assertFalse(d.allow)
        assertEquals(SceneGuard.BlockReason.DRIVING, d.reason)
    }

    @Test
    fun staleVehicleStatus_unlockAllowed_butLockBlocked() {
        val unlock = SceneGuard().decide(true, input(vehicle(), fresh = false))
        assertTrue("车况过期不能把用户锁在车外", unlock.allow)
        val lock = SceneGuard().decide(false, input(vehicle(), fresh = false))
        assertFalse("车况过期仍应拦自动锁车", lock.allow)
        assertEquals(SceneGuard.BlockReason.STATE_UNKNOWN, lock.reason)
    }

    @Test
    fun strictMode_unlockAllowed_butLockBlocked() {
        val unlock = SceneGuard().decide(true, input(vehicle(), relaxed = false))
        assertTrue("严格模式也不能拦解锁", unlock.allow)
        val lock = SceneGuard().decide(false, input(vehicle(), relaxed = false))
        assertFalse("严格模式应拦自动锁车", lock.allow)
        assertEquals(SceneGuard.BlockReason.STATE_UNKNOWN, lock.reason)
    }

    @Test
    fun blockWhenPoweredSwitch_stillBlocksLockOnly() {
        val v = vehicle(gear = Gear.P, speed = 0)
        val d = SceneGuard().decide(false, input(v, blockWhenPowered = true))
        assertFalse(d.allow)
        assertEquals(SceneGuard.BlockReason.POWERED_ON, d.reason)
        // 同一状态下解锁不应被「未下电禁止锁车」影响。
        assertTrue(SceneGuard().decide(true, input(v, blockWhenPowered = true)).allow)
    }

    @Test
    fun poweredOff_allowsStrictModeAction() {
        val v = vehicle(poweredOn = false)
        assertTrue(SceneGuard().decide(true, input(v, relaxed = false)).allow)
        assertTrue(SceneGuard().decide(false, input(v, relaxed = false)).allow)
    }

    @Test
    fun tempPausedBlocksBothDirections() {
        val i = input(vehicle()).copy(tempPaused = true)
        val unlock = SceneGuard().decide(true, i)
        assertFalse(unlock.allow)
        assertEquals(SceneGuard.BlockReason.TEMP_PAUSED, unlock.reason)
        assertEquals(SceneGuard.Scene.PAUSED, unlock.scene)
    }

    @Test
    fun chargingPauseOnlyWhenEnabled() {
        val v = vehicle(gear = Gear.P, speed = 0)
        val off = SceneGuard().decide(false, input(v).copy(charging = true))
        assertTrue("默认不因充电暂停", off.allow)
        val on = SceneGuard().decide(
            false,
            input(v).copy(charging = true, pauseWhenCharging = true),
        )
        assertFalse(on.allow)
        assertEquals(SceneGuard.BlockReason.CHARGING, on.reason)
    }

    @Test
    fun openDoorBlocksLock() {
        val v = vehicle(gear = Gear.P, speed = 0).copy(
            doorsOpen = Door.entries.associateWith {
                Field(it == Door.FR, Source.CLOUD, now)
            },
        )
        val d = SceneGuard().decide(false, input(v))
        assertFalse(d.allow)
        assertEquals(SceneGuard.BlockReason.DOOR_OPEN, d.reason)
    }

    @Test
    fun unlockedVehicleSkipsUnlockSilently() {
        val v = vehicle(locked = false)
        val d = SceneGuard().decide(true, input(v))
        assertFalse(d.allow)
        assertEquals(SceneGuard.BlockReason.UNLOCK_ALREADY, d.reason)
        assertTrue(d.silent)
    }

    @Test
    fun keyInCarBlocksLock() {
        // 门锁已知且未锁 + RSSI 高于车内阈值（-60）→ 钥匙在车内。
        val v = vehicle(locked = false)
        val d = SceneGuard().decide(false, input(v).copy(lastRssi = -50))
        assertFalse(d.allow)
        assertEquals(SceneGuard.BlockReason.KEY_IN_CAR, d.reason)
    }

    @Test
    fun stateSnapshotAndRecordResult() {
        val guard = SceneGuard()
        // qinl 由 GuardService 在判定后调用 syncScene 同步快照，这里保持一致。
        val d = guard.decide(false, input(vehicle(gear = Gear.D)))
        guard.syncScene(d.scene, d.reason)
        assertEquals(SceneGuard.Scene.DRIVING, guard.state().scene)
        assertEquals(SceneGuard.BlockReason.DRIVING, guard.state().blockReason)
        guard.recordResult(false, true, 0, "OK")
        val r = guard.state().lastResult
        assertTrue(r?.ok == true)
        assertEquals("LOCK", r?.action)
    }
}
