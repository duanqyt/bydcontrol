package com.dphonor.roadbook.testing

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import com.dphonor.roadbook.core.runtime.GuardEngine
import com.dphonor.roadbook.core.runtime.presence.MotionGate
import com.dphonor.roadbook.core.runtime.presence.SceneGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * F9 自动化回归矩阵 · 场景 1：行车零自动（BLUEPRINT 故障矩阵 M1）。
 *
 * 安全铁律：speed>5 或 gear D/R 时，UNLOCK/LOCK 决策全 NONE——
 * 用 [MotionGate]（层 1）、[SceneGuard]（层 2）、[GuardEngine]（层 3，端到端编排）
 * 三层独立断言，任何一层放行都视为回归失败。
 *
 * 判定链口径（照 2026-12-05 主源码，非臆测）：
 *  - MotionGate：speed>0 或 gear 非 P → allow=false（State=DRIVING/NOT_PARK）；
 *  - SceneGuard.decide：input.driving → BlockReason.DRIVING（relaxed 模式也拦）；
 *  - GuardEngine.tick：MotionGate !allow → 拦截链记录 blockReason，决策 NONE。
 */
class RegressionMatrixDrivingTest {

    private val t0 = FakeClock.DEFAULT_START_AT_MILLIS

    @Before
    fun resetSingletons() {
        PresenceFusionTestSupport.reset()
    }

    /** speed>5、P 档其余正常的车况（真实行车最常见形态）。 */
    private fun drivingSnapshot(speed: Int = 6, gear: Gear = Gear.P) = vehicleSnapshot(
        speed = speed,
        gear = gear,
        powerOn = true,
    )

    /** gear=D/R、车速 0 的车况（等红灯/倒车挪车）。 */
    private fun gearNotP(gear: Gear) = vehicleSnapshot(speed = 0, gear = gear)

    @Test
    fun motionGate_speedOverLimit_blocksUnlockAndLock() {
        val snap = drivingSnapshot()
        val unlock = MotionGate.check(snap)
        assertFalse("行车中运动门必须拦截解锁链", unlock.allow)
        assertTrue(unlock.driving)
        assertEquals(MotionGate.State.DRIVING, unlock.state)

        val lock = MotionGate.check(snap)
        assertFalse("运动门是纯判定，锁车链同被拦", lock.allow)
    }

    @Test
    fun motionGate_gearD_or_R_blocksEvenAtZeroSpeed() {
        val d = MotionGate.check(gearNotP(Gear.D))
        assertFalse("D 档（车速 0）不是停放证明", d.allow)
        assertEquals(MotionGate.State.NOT_PARK, d.state)

        val r = MotionGate.check(gearNotP(Gear.R))
        assertFalse("R 档（车速 0）不是停放证明", r.allow)
        assertEquals(MotionGate.State.NOT_PARK, r.state)
    }

    @Test
    fun motionGate_boundary_speedExactly5_isStillBlocked() {
        // 边界复核：speed=5 与 >5 同为「行车」（整型口径 >0.5km/h 即行车），
        // 不存在「5 不拦、6 拦」的放行缝隙。
        val snap = drivingSnapshot(speed = 5)
        assertFalse(MotionGate.check(snap).allow)
        val snap6 = drivingSnapshot(speed = 6)
        assertFalse(MotionGate.check(snap6).allow)
    }

    @Test
    fun sceneGuard_drivingBlocksBothDirections_evenRelaxed() {
        val sg = SceneGuard()
        val unlock = sg.decide(
            action = true,
            input = sceneInput(snap = drivingSnapshot(), near = true),
        )
        assertFalse("SceneGuard 层 2：行车拦截解锁", unlock.allow)
        assertEquals(SceneGuard.BlockReason.DRIVING, unlock.reason)

        val lock = sg.decide(
            action = false,
            input = sceneInput(snap = drivingSnapshot(), near = false),
        )
        assertFalse("SceneGuard 层 2：行车拦截锁车", lock.allow)
        assertEquals(SceneGuard.BlockReason.DRIVING, lock.reason)
    }

    @Test
    fun sceneGuard_gearR_blocksBothDirections_evenRelaxed() {
        val sg = SceneGuard()
        val snap = gearNotP(Gear.R)
        val unlock = sg.decide(true, sceneInput(snap, near = true))
        assertFalse(unlock.allow)
        assertEquals(SceneGuard.BlockReason.DRIVING, unlock.reason)
        val lock = sg.decide(false, sceneInput(snap, near = false))
        assertFalse(lock.allow)
        assertEquals(SceneGuard.BlockReason.DRIVING, lock.reason)
    }

    @Test
    fun guardEngine_drivingSpeed_neverProducesUnlockOrLock() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)

        // 强信号靠近（诱导解锁）+ 行车车况：整段判定循环不许出现任何自动动作。
        val ticks = guard.runTicks(ticks = 8, rssi = -50, snapshot = drivingSnapshot())
        assertTrue("应至少跑 4s 判定", ticks.size == 8)
        ticks.forEach { tick ->
            assertTrue(
                "行车中第 ${tick.at}ms 出现了 ${tick.decision}，违反行车零自动",
                tick.decision == GuardEngine.Decision.NONE || tick.decision == GuardEngine.Decision.PAUSED,
            )
        }
        // 强信号被运动门挡下时，blockReason 应可解释（不为空或为运动门原因）。
        val last = ticks.last()
        assertTrue(
            "行车拦截应留下可诊断原因：${last.blockReason}",
            last.blockReason.isNotEmpty(),
        )
    }

    @Test
    fun guardEngine_leavingEvidence_withGearD_neverProducesLockFamily() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)

        // 离场证据走满（信号衰减 + hold），但车况 gear=D：锁车族决策必须全程为 NONE。
        val snap = vehicleSnapshot(speed = 0, gear = Gear.D, locked = false)
        val ticks = descentToOutside(guard, snap)
        ticks.forEach { tick ->
            assertTrue(
                "D 档行车中出现锁车族决策 ${tick.decision}",
                tick.decision != GuardEngine.Decision.LOCK &&
                    tick.decision != GuardEngine.Decision.LOCK_RECHECK &&
                    tick.decision != GuardEngine.Decision.CLOUD_LOCK &&
                    tick.decision != GuardEngine.Decision.LOCK_CLOSE_WINDOWS &&
                    tick.decision != GuardEngine.Decision.LOCK_FLAMEOUT,
            )
        }
    }

    // ---- 共享工具 ----

    /** 模拟信号由 -55 逐拍衰减到 -88 并保持（与主测试 same 500ms 节拍）。 */
    private fun descentToOutside(
        guard: ClockGuardEngine,
        snap: com.dphonor.roadbook.core.model.VehicleSnapshot,
    ): List<GuardEngine.Tick> {
        val ticks = ArrayList<GuardEngine.Tick>()
        var value = -55
        var fed = 0
        while (value > -88) {
            value = (value - 4).coerceAtLeast(-88)
            ticks += guard.runTicks(1, value, snap, GuardEngine.Env(motionEvent = true))
            fed++
        }
        repeat(14) { ticks += guard.runTicks(1, value, snap, GuardEngine.Env(motionEvent = true)) }
        return ticks
    }

    private fun sceneInput(
        snap: com.dphonor.roadbook.core.model.VehicleSnapshot,
        near: Boolean,
    ) = SceneGuard.Input(
        charging = false,
        tempPaused = false,
        vehicle = snap,
        lastRssi = -80,
        connected = true,
        near = near,
        leavingGraceActive = false,
        powerValid = snap.power.value != null,
        vehicleFresh = true,
        relaxed = true,
        windowBlockEnabled = false,
        blockLockWhenPowered = false,
        pauseWhenCharging = false,
        tempPark = false,
    )

    /** 行车/倒车之外全正常的快照基底（power=ON 保留行车证据）。 */
    private fun vehicleSnapshot(
        speed: Int,
        gear: Gear,
        locked: Boolean = true,
        powerOn: Boolean = true,
    ): VehicleSnapshot {
        val at = t0
        return VehicleSnapshot(
            power = Field(
                if (powerOn) PowerState.ON else PowerState.OFF,
                Source.CLOUD, at,
            ),
            speedKph = Field(speed, Source.CLOUD, at),
            gear = Field(gear, Source.CLOUD, at),
            locked = Field(locked, Source.CLOUD, at),
            doorsOpen = Door.entries.associateWith { Field(false, Source.CLOUD, at) },
            windowsOpen = Window.entries.associateWith { Field(false, Source.CLOUD, at) },
            trunkOpen = Field(false, Source.CLOUD, at),
            observedAt = at,
        )
    }
}
