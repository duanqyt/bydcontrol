package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import com.dphonor.roadbook.core.runtime.presence.SceneGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [GuardActionGate] 六链拦截矩阵单测（阶段 3）。
 * 覆盖：场景守卫 / 运动门 / 云端安全 / 熄火门 各条拦截链的放行与拦截。
 */
class GuardActionGateTest {

    private val now = 1_764_000_000_000L
    private val guard = SceneGuard()

    private fun vehicle(
        locked: Boolean = true,
        poweredOn: Boolean = false,
        speed: Int? = 0,
        gear: Gear? = Gear.P,
        doorOpen: Boolean = false,
        trunkOpen: Boolean = false,
        charging: Boolean = false,
        serverSample: Long = now,
    ): VehicleSnapshot {
        val doors = Door.entries.associateWith { Field(doorOpen, Source.CLOUD, now) }
        val windows = Window.entries.associateWith { Field(false, Source.CLOUD, now) }
        return VehicleSnapshot(
            power = Field(
                if (poweredOn) PowerState.ON else PowerState.OFF,
                Source.CLOUD, serverSample,
            ),
            speedKph = Field(speed, Source.CLOUD, serverSample),
            gear = Field(gear, Source.CLOUD, serverSample),
            locked = Field(locked, Source.CLOUD, serverSample),
            doorsOpen = doors,
            windowsOpen = windows,
            trunkOpen = Field(trunkOpen, Source.CLOUD, serverSample),
            charging = Field(charging, Source.CLOUD, serverSample),
            observedAt = serverSample,
        )
    }

    @Test
    fun cleanVehicle_approachUnlock_allowed() {
        val v = vehicle()
        val r = GuardActionGate.check(
            GuardActionGate.Chain.APPROACH_UNLOCK, v, now, guard,
        )
        assertTrue(r.allow)
    }

    @Test
    fun driving_blocksLeaveLock() {
        val v = vehicle(speed = 30, gear = Gear.D)
        val r = GuardActionGate.check(
            GuardActionGate.Chain.LEAVE_LOCK, v, now, guard,
        )
        assertFalse(r.allow)
        assertEquals("DRIVING", r.reason)
    }

    @Test
    fun openDoor_blocksLeaveLock() {
        val v = vehicle(doorOpen = true)
        val r = GuardActionGate.check(
            GuardActionGate.Chain.LEAVE_LOCK, v, now, guard,
        )
        assertFalse(r.allow)
    }

    @Test
    fun cloudFallback_staleVehicle_blocked() {
        // 车况样本超过 120s：拦截链任一层（SceneGuard 车况未知 / CloudControlSafety）拦下。
        val v = vehicle(serverSample = now - 200_000)
        val r = GuardActionGate.check(
            GuardActionGate.Chain.CLOUD_FALLBACK_LOCK, v, now, guard,
            cloudFallback = true,
        )
        assertFalse(r.allow)
    }

    @Test
    fun cloudFallback_openDoor_blocked() {
        val v = vehicle(doorOpen = true)
        val r = GuardActionGate.check(
            GuardActionGate.Chain.CLOUD_FALLBACK_LOCK, v, now, guard,
            cloudFallback = true,
        )
        assertFalse(r.allow)
    }

    @Test
    fun flameout_notLocked_blocked() {
        // 未锁车：IgnitionGate 拦熄火。
        val v = vehicle(locked = false)
        val r = GuardActionGate.check(
            GuardActionGate.Chain.LOCK_FLAMEOUT, v, now, guard,
        )
        assertFalse(r.allow)
        assertEquals("IGNITION_GATE", r.reason)
    }

    @Test
    fun flameout_alreadyOff_skipped() {
        // 已下电且样本新鲜：IgnitionGate 判 ALREADY_OFF，跳过 0x09。
        val v = vehicle(locked = true, poweredOn = false)
        val r = GuardActionGate.check(
            GuardActionGate.Chain.LOCK_FLAMEOUT, v, now, guard,
        )
        assertFalse(r.allow)
        assertEquals("IGNITION_GATE", r.reason)
    }

    @Test
    fun flameout_freshPPlusZero_allowed() {
        // 锁车已确认 + 服务端新鲜 P+0 → 允许熄火（电源 ACC 但未熄火场景）。
        val v = vehicle(locked = true, poweredOn = true, speed = 0, gear = Gear.P)
        val r = GuardActionGate.check(
            GuardActionGate.Chain.LOCK_FLAMEOUT, v, now, guard,
        )
        assertTrue("新鲜 P+0 应允许熄火", r.allow)
    }

    @Test
    fun lockCloseWindows_windowOpen_allowedForLockThenClose() {
        // 关窗链必须先锁车再关窗；窗开着恰恰是它要处理的场景，不能在这里拦截。
        val v = vehicle().copy(
            windowsOpen = Window.entries.associateWith { Field(true, Source.CLOUD, now) },
        )
        val r = GuardActionGate.check(
            GuardActionGate.Chain.LOCK_CLOSE_WINDOWS, v, now, guard,
        )
        assertTrue("关窗链且窗开时应放行（执行器先锁车再关窗）", r.allow)
    }

    @Test
    fun tempPaused_blocksAllChains() {
        val v = vehicle()
        val r = GuardActionGate.check(
            GuardActionGate.Chain.APPROACH_UNLOCK, v, now, guard, tempPaused = true,
        )
        assertFalse(r.allow)
    }
}
