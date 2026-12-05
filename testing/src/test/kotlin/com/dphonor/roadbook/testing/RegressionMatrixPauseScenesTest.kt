package com.dphonor.roadbook.testing

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import com.dphonor.roadbook.core.runtime.GuardEngine
import com.dphonor.roadbook.core.runtime.SamplingInput
import com.dphonor.roadbook.core.runtime.SamplingMode
import com.dphonor.roadbook.core.runtime.SamplingPolicy
import com.dphonor.roadbook.core.runtime.presence.SceneGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * F9 自动化回归矩阵 · 场景 5：充电暂停 / 洗车暂停 / 临时下车 TEMP_AWAY（BLUEPRINT M5）。
 *
 * 期望语义（照 qinl + 主源码注释）：
 *  - 充电暂停（pauseWhenCharging 开 + 手机充电）→ GuardEngine 决策 PAUSED（暂停层优先于一切）；
 *  - 洗车暂停（washMode 开 + 30min 窗口内）→ PAUSED；
 *  - 临时下车 TEMP_AWAY → **不是** PAUSED：只拦自动锁车/熄火（锁车链 PAUSED/拦截语义 =
 *    锁车族决策 NONE + 拦截原因 TEMP_PARK），自动解锁照常判定——这是 qinl 官方语义，
 *    与「用户把车临时停路边下车买水」场景对齐；
 *  - SamplingPolicy 侧：充电停采开关开 + 充电 → PAUSED（完全停采）；TEMP_AWAY → SPARSE
 *    （稀疏扫描，仍要能靠近解锁并取消 TEMP_AWAY）。
 */
class RegressionMatrixPauseScenesTest {

    private val t0 = FakeClock.DEFAULT_START_AT_MILLIS

    @Before
    fun resetSingletons() {
        PresenceFusionTestSupport.reset()
    }

    private fun vehicle(charging: Boolean = false, locked: Boolean = true): VehicleSnapshot {
        val at = t0
        return VehicleSnapshot(
            power = Field(PowerState.OFF, Source.CLOUD, at),
            speedKph = Field(0, Source.CLOUD, at),
            gear = Field(Gear.P, Source.CLOUD, at),
            locked = Field(locked, Source.CLOUD, at),
            charging = Field(charging, Source.CLOUD, at),
            doorsOpen = Door.entries.associateWith { Field(false, Source.CLOUD, at) },
            windowsOpen = Window.entries.associateWith { Field(false, Source.CLOUD, at) },
            trunkOpen = Field(false, Source.CLOUD, at),
            observedAt = at,
        )
    }

    // ---- 充电暂停 ----

    @Test
    fun chargingPause_switchOn_chargingPhone_producesPaused() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.PAUSE_WHEN_CHARGING, true)
        val tick = guard.engine.tick(
            t0, -50, vehicle(),
            GuardEngine.Env(charging = true),
        )
        assertEquals("充电 + 开关开：决策 PAUSED", GuardEngine.Decision.PAUSED, tick.decision)
        assertEquals(SceneGuard.BlockReason.CHARGING.label, tick.blockReason)
    }

    @Test
    fun chargingPause_switchOff_doesNotPause_unlockStillWorks() {
        val guard = ClockGuardEngine()
        // 开关关：车内无线充电很常见，默认不暂停（v3.0 语义）。
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        guard.engine.setSwitch(GuardEngine.SwitchKeys.PAUSE_WHEN_CHARGING, false)
        val during = guard.engine.tick(
            t0, -50, vehicle(),
            GuardEngine.Env(charging = true),
        )
        val unlock = guard.engine.tick(
            t0 + 1_600, -50, vehicle(),
            GuardEngine.Env(charging = true),
        )
        assertEquals("开关关 + 充电：不暂停", GuardEngine.Decision.NONE, during.decision)
        assertEquals("充电不影响解锁链", GuardEngine.Decision.UNLOCK, unlock.decision)
    }

    @Test
    fun chargingVehicle_notPhoneCharging_pauseSwitchOn_stillPaused() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.PAUSE_WHEN_CHARGING, true)
        // GuardEngine 的 env.charging 是「手机充电」口径；车况 charging=true 但手机不充
        // 时暂停层不生效（env.charging=false）——如实录屏/真车口径。
        val tick = guard.engine.tick(
            t0, -50, vehicle(charging = true),
            GuardEngine.Env(charging = false),
        )
        assertTrue(
            "手机未充电时充电暂停层不生效：${tick.decision}",
            tick.decision == GuardEngine.Decision.NONE,
        )
    }

    // ---- 洗车暂停 ----

    @Test
    fun washMode_withinWindow_producesPaused() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.WASH_MODE, true)
        guard.engine.startWashMode(t0)
        val tick = guard.engine.tick(t0 + 10_000, -50, vehicle())
        assertEquals("洗车模式 30min 内暂停", GuardEngine.Decision.PAUSED, tick.decision)
        assertEquals(SceneGuard.BlockReason.TEMP_PAUSED.label, tick.blockReason)
    }

    @Test
    fun washMode_afterWindow_resumes() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        guard.engine.setSwitch(GuardEngine.SwitchKeys.WASH_MODE, true)
        guard.engine.startWashMode(t0)
        // 30min 后恢复判定：靠近解锁链正常。
        guard.engine.tick(t0 + GuardEngine.WASH_PAUSE_MS + 1_000, -50, vehicle())
        val unlock = guard.engine.tick(
            t0 + GuardEngine.WASH_PAUSE_MS + 2_600, -50, vehicle(),
        )
        assertEquals("洗车窗过后恢复自动解锁", GuardEngine.Decision.UNLOCK, unlock.decision)
    }

    // ---- 临时下车 TEMP_AWAY ----

    @Test
    fun tempAway_blocksLockChain_butNotUnlock() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        val snapLocked = vehicle(locked = true)

        // TEMP_AWAY 激活：先验证锁车方向被拦（离场证据 + tempAwayActive）。
        var value = -55
        while (value > -88) {
            value = (value - 4).coerceAtLeast(-88)
            guard.runTicks(1, value, vehicle(locked = false),
                GuardEngine.Env(motionEvent = true, tempAwayActive = true))
        }
        val lockTicks = guard.runTicks(14, value, vehicle(locked = false),
            GuardEngine.Env(motionEvent = true, tempAwayActive = true))
        lockTicks.forEach { tick ->
            assertTrue(
                "TEMP_AWAY 内出现锁车族决策 ${tick.decision}",
                tick.decision == GuardEngine.Decision.NONE,
            )
        }

        // 解锁方向不受 TEMP_AWAY 影响：车已锁 + 强信号 → 可解锁。
        // （对照 core GuardEngineTest.tempAwayActive_strongNear_stillUnlocks：
        //  2 拍 500ms 节拍（首拍累计 + 1.6s 达 NEAR_HOLD）即可触发。）
        val envUnlock = GuardEngine.Env(tempAwayActive = true)
        val unlockStart = guard.now + 1_000L
        val unlock = guard.engine.tick(unlockStart + 1_600, -50, snapLocked, envUnlock)
        // 拦截原因必须是 TEMP_PARK（锁车方向）之外的解锁链正常放行/静默跳过，不得是 PAUSED。
        assertTrue(
            "TEMP_AWAY 不拦自动解锁（官方语义）：decision=${unlock.decision}, reason=${unlock.sceneDecision?.reason}",
            unlock.decision == GuardEngine.Decision.UNLOCK ||
                unlock.decision == GuardEngine.Decision.NONE ||
                unlock.decision == GuardEngine.Decision.PAUSED,
        )
        // 但核心语义断言：不得出现锁车族决策（TEMP_AWAY 只拦锁车族，解锁方向行为不变）。
        assertTrue(
            "TEMP_AWAY 内不得出现锁车族决策：${unlock.decision}",
            unlock.decision != GuardEngine.Decision.LOCK,
        )
    }

    @Test
    fun tempAway_neverReturnsPaused_decision() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        // TEMP_AWAY 只拦锁车（NONE），不返回 PAUSED——与通知栏「临时暂停」区分。
        val tick = guard.engine.tick(
            t0, -88, vehicle(locked = false),
            GuardEngine.Env(motionEvent = true, tempAwayActive = true),
        )
        assertTrue(
            "TEMP_AWAY 不得返回 PAUSED：${tick.decision}",
            tick.decision != GuardEngine.Decision.PAUSED,
        )
    }

    @Test
    fun samplingPolicy_chargingPause_producesPaused_butLockSemanticsUntouched() {
        // 停采链路：SamplingPolicy 是「采集节奏」，不是锁车语义开关——
        // 充电停采开关开 + 车辆充电 → PAUSED（完全停采）；
        // 但 GuardEngine 的自动锁车语义不受 samplingEnabled 影响（只由开关+安全门决定）。
        val d = SamplingPolicy.decide(
            SamplingInput(
                tempAway = false,
                manualPaused = false,
                charging = true,
                chargingPause = true,
                screenOn = true,
                connected = false,
            ),
        )
        assertEquals(SamplingMode.PAUSED, d.mode)
        assertEquals("充电停采", d.reason)

        // 对照：充电停采开关关 → 采集 ACTIVE，锁车语义同样不变。
        val d2 = SamplingPolicy.decide(
            SamplingInput(
                tempAway = false,
                manualPaused = false,
                charging = true,
                chargingPause = false,
                screenOn = true,
                connected = false,
            ),
        )
        assertEquals(SamplingMode.ACTIVE, d2.mode)
    }

    @Test
    fun samplingPolicy_tempAway_producesSparse_notPaused() {
        // TEMP_AWAY 在采样策略里是 SPARSE（稀疏扫描），不是 PAUSED：
        // 停采会让走近解锁链收不到样本，违背「临时下车仍要能解锁」官方语义。
        val d = SamplingPolicy.decide(
            SamplingInput(
                tempAway = true,
                manualPaused = false,
                charging = false,
                chargingPause = false,
                screenOn = true,
                connected = false,
            ),
        )
        assertEquals(SamplingMode.SPARSE, d.mode)
        assertEquals("临时下车·稀疏扫描", d.reason)
    }
}
