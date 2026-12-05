package com.dphonor.roadbook.testing

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import com.dphonor.roadbook.core.runtime.GuardEngine
import com.dphonor.roadbook.core.runtime.presence.SceneGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * F9 自动化回归矩阵 · 场景 6：充电中锁车放行（samplingEnabled 不禁锁车语义）。
 *
 * BLUEPRINT §8.3 铁律：**抑制/停采只作用于解锁（采样），绝不禁锁车。**
 * 代码事实：
 *  - SamplingPolicy 的 PAUSED 只调用 controller.setSamplingEnabled(false)（停 BLE 扫描），
 *    不触碰 GuardEngine 开关（BydControlService.updateSampling，主源码 419-434 行）；
 *  - GuardEngine 锁车链的判定依据是 sw.autoLock + MotionGate + SceneGuard，
 *    从不读 samplingEnabled；
 *  - SceneGuard.charging 拦截只在 pauseWhenCharging=true 时生效，且它拦的是
 *    「自动控车暂停层」，锁车链的判定入口在暂停层之后。
 *
 * 本类用纯 JVM fake 验证三层一致性：
 *  1) SamplingPolicy 充电停采 → PAUSED 只影响采样，不影响引擎锁车判定；
 *  2) pauseWhenCharging=false 时车辆充电中，锁车链照常放行；
 *  3) pauseWhenCharging=true 时（用户显式要求），充电暂停层拦截一切自动动作（含锁车）。
 */
class RegressionMatrixChargingLockTest {

    private val t0 = FakeClock.DEFAULT_START_AT_MILLIS

    @Before
    fun resetSingletons() {
        PresenceFusionTestSupport.reset()
    }

    /** 车辆充电中、其余正常（P 档 + 0 速 + 门关窗关 + 已解锁）。 */
    private fun chargingCar(locked: Boolean = false): VehicleSnapshot {
        val at = t0
        return VehicleSnapshot(
            power = Field(PowerState.OFF, Source.CLOUD, at),
            speedKph = Field(0, Source.CLOUD, at),
            gear = Field(Gear.P, Source.CLOUD, at),
            locked = Field(locked, Source.CLOUD, at),
            charging = Field(true, Source.CLOUD, at),
            doorsOpen = Door.entries.associateWith { Field(false, Source.CLOUD, at) },
            windowsOpen = Window.entries.associateWith { Field(false, Source.CLOUD, at) },
            trunkOpen = Field(false, Source.CLOUD, at),
            observedAt = at,
        )
    }

    @Test
    fun samplingPauseCharging_paused_onlyStopsSampling_notLockChain() {
        // SamplingPolicy 判定 PAUSED（充电停采）→ service 只 setSamplingEnabled(false)；
        // GuardEngine 的锁车判定不读 samplingEnabled（代码事实），锁车链语义独立。
        val d = com.dphonor.roadbook.core.runtime.SamplingPolicy.decide(
            com.dphonor.roadbook.core.runtime.SamplingInput(
                tempAway = false,
                manualPaused = false,
                charging = true,
                chargingPause = true,
                screenOn = true,
                connected = false,
            ),
        )
        assertEquals(
            "充电停采：SamplingPolicy 应判 PAUSED（只停采样）",
            com.dphonor.roadbook.core.runtime.SamplingMode.PAUSED,
            d.mode,
        )
        // 同一车况喂给引擎：自动锁车开关开 → 锁车链判定与充电停采完全解耦。
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val ticks = descent(guard, chargingCar(locked = false))
        assertTrue(
            "充电停采只停采样，不影响锁车链：${ticks.map { it.decision }}",
            ticks.any { it.decision == GuardEngine.Decision.LOCK },
        )
    }

    @Test
    fun chargingVehicle_pauseWhenChargingOff_lockChainAllowed() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        guard.engine.setSwitch(GuardEngine.SwitchKeys.PAUSE_WHEN_CHARGING, false)

        val ticks = descent(guard, chargingCar(locked = false))
        assertTrue(
            "车辆充电中（用户未开充电暂停）：离车锁车应照常放行：${ticks.map { it.decision }}",
            ticks.any { it.decision == GuardEngine.Decision.LOCK },
        )
        // 全程无 PAUSED（用户没开充电暂停）。
        assertEquals(
            0,
            ticks.count { it.decision == GuardEngine.Decision.PAUSED },
        )
    }

    @Test
    fun chargingVehicle_pauseWhenChargingOn_pausesAllAutoActions() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        guard.engine.setSwitch(GuardEngine.SwitchKeys.PAUSE_WHEN_CHARGING, true)
        // 注意 env.charging 是「手机充电」口径：手机也充电时暂停层优先。
        val tick = guard.engine.tick(
            t0, -88, chargingCar(locked = false),
            GuardEngine.Env(charging = true, motionEvent = true),
        )
        assertEquals("手机充电 + 用户开充电暂停：暂停层优先于锁车链",
            GuardEngine.Decision.PAUSED, tick.decision)
        assertEquals(SceneGuard.BlockReason.CHARGING.label, tick.blockReason)
    }

    @Test
    fun sceneGuard_chargingCar_lockAllowedWhenPauseSwitchOff() {
        // SceneGuard 层直查：车辆充电但 pauseWhenCharging=false → 锁车链放行。
        val sg = SceneGuard()
        val d = sg.decide(
            action = false,
            input = SceneGuard.Input(
                charging = false, // 手机未充电（车内无线充电常见）
                tempPaused = false,
                vehicle = chargingCar(),
                lastRssi = -88,
                connected = true,
                near = false,
                leavingGraceActive = false,
                powerValid = true,
                vehicleFresh = true,
                relaxed = true,
                windowBlockEnabled = false,
                blockLockWhenPowered = false,
                pauseWhenCharging = false,
                tempPark = false,
            ),
        )
        assertTrue("车辆充电中不应阻断自动锁车（除非用户开充电暂停）", d.allow)
    }

    // ---- 工具 ----

    /** 离场证据走满（衰减 + hold），返回全部 tick。 */
    private fun descent(
        guard: ClockGuardEngine,
        snap: VehicleSnapshot,
    ): List<GuardEngine.Tick> {
        val ticks = ArrayList<GuardEngine.Tick>()
        var value = -55
        while (value > -88) {
            value = (value - 4).coerceAtLeast(-88)
            ticks += guard.runTicks(1, value, snap, GuardEngine.Env(motionEvent = true))
        }
        ticks += guard.runTicks(14, value, snap, GuardEngine.Env(motionEvent = true))
        return ticks
    }
}
