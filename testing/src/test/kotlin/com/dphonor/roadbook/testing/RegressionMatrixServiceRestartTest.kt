package com.dphonor.roadbook.testing

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import com.dphonor.roadbook.core.runtime.GuardEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * F9 自动化回归矩阵 · 场景 4：服务重启（BLUEPRINT M4）。
 *
 * 复现口径：服务被 watchdog 拉起（进程未死/或服务级重建）时，quietUntil 窗口由
 * BydControlService 按 startedAt 计算（RESTART_QUIET_MS）。窗口内：
 *  - 决策 NONE（暂停层 PAUSED 仍优先，用户主动暂停不受静默期影响）；
 *  - 窗口过后判定恢复正常（解锁/锁车链可触发）。
 *
 * 对应主源码：GuardEngine.tick 的 `now < env.quietUntil` 分支 + GuardEngineTest
 * 已覆盖的 restartQuietPeriod——本类按「服务重启」回归口径重写，含窗口边界。
 */
class RegressionMatrixServiceRestartTest {

    private val t0 = FakeClock.DEFAULT_START_AT_MILLIS

    @Before
    fun resetSingletons() {
        PresenceFusionTestSupport.reset()
    }

    private fun vehicle(locked: Boolean, at: Long = t0): VehicleSnapshot {
        return VehicleSnapshot(
            power = Field(PowerState.OFF, Source.CLOUD, at),
            speedKph = Field(0, Source.CLOUD, at),
            gear = Field(Gear.P, Source.CLOUD, at),
            locked = Field(locked, Source.CLOUD, at),
            doorsOpen = Door.entries.associateWith { Field(false, Source.CLOUD, at) },
            windowsOpen = Window.entries.associateWith { Field(false, Source.CLOUD, at) },
            trunkOpen = Field(false, Source.CLOUD, at),
            observedAt = at,
        )
    }

    @Test
    fun quietUntil_insideWindow_neverUnlocks_evenWithStrongSignal() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        val quiet = GuardEngine.Env(quietUntil = t0 + 10_000L)
        val snap = vehicle(locked = true)

        // 窗口内（t0..t0+10s）连续判定：信号再强也不解锁。
        val ticks = guard.runTicks(16, rssi = -50, snapshot = snap, env = quiet)
        ticks.forEach { tick ->
            assertTrue("静默期内出现 ${tick.decision}", tick.decision == GuardEngine.Decision.NONE)
            assertEquals("服务重启静默期", tick.judgment)
        }
        // 窗口边界内最后一拍仍安静。
        assertEquals(GuardEngine.Decision.NONE, ticks.last().decision)
    }

    @Test
    fun quietUntil_afterWindow_unlockResumes() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        val quiet = GuardEngine.Env(quietUntil = t0 + 10_000L)
        val snap = vehicle(locked = true)

        guard.runTicks(16, rssi = -50, snapshot = snap, env = quiet)
        // 窗口过后：滞回重新累计，靠近解锁恢复。
        val after = guard.runTicks(4, rssi = -50, snapshot = snap, env = quiet)
        assertTrue(
            "静默期结束应恢复自动解锁：${after.map { it.decision }}",
            after.any { it.decision == GuardEngine.Decision.UNLOCK },
        )
    }

    @Test
    fun quietUntil_insideWindow_lockDirection_staysQuiet() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        // quietUntil 窗口延伸到衰减+hold 全程结束之后：静默期覆盖整个判定过程。
        val quietUntil = guard.now + 40_000L
        val quiet = GuardEngine.Env(quietUntil = quietUntil, motionEvent = true)
        val snap = vehicle(locked = false)

        // 离场证据走满（衰减 + hold），窗口内仍不允许锁车族动作。
        var value = -55
        val ticks = ArrayList<GuardEngine.Tick>()
        while (value > -88) {
            value = (value - 4).coerceAtLeast(-88)
            ticks += guard.runTicks(1, value, snap, quiet)
        }
        ticks += guard.runTicks(14, value, snap, quiet)
        ticks.forEach { tick ->
            assertTrue(
                "静默期内出现锁车族决策 ${tick.decision}",
                tick.decision == GuardEngine.Decision.NONE,
            )
        }
    }

    @Test
    fun quietUntil_afterWindow_lockResumes() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        // 静默窗口 30s：衰减+hold（≈13.5s）期间跨过窗口边界，窗口过后正常锁车。
        val quiet = GuardEngine.Env(quietUntil = guard.now + 30_000L, motionEvent = true)

        val baseUnlocked = vehicle(locked = false)
        // 建立「靠近」状态（净化链 near=true），否则 -55 起步无法触发 farConfirm 离开翻转。
        guard.runTicks(2, -50, baseUnlocked.copy(observedAt = guard.now), quiet)
        var value = -55
        while (value > -88) {
            value = (value - 4).coerceAtLeast(-88)
            guard.runTicks(1, value, baseUnlocked.copy(observedAt = guard.now), quiet)
        }
        guard.runTicks(20, value, baseUnlocked.copy(observedAt = guard.now), quiet)
        // 2 拍靠近 + 9 拍衰减 + 20 拍 hold = 31 拍 × 500ms = 15.5s；窗口 30s 还没过。
        // 静默期内应全程安静；补跑到窗口过期（再跑 30 拍 = +15s，共 45.5s > 30s）。
        val inWindow = guard.runTicks(30, value, baseUnlocked.copy(observedAt = guard.now), quiet)
        assertTrue("窗口应已过期", guard.now >= quiet.quietUntil)
        // 窗口过期的那一拍之前必须全程安静（第 29 拍仍在窗口内、第 30 拍已过期恢复）。
        // 断言方式：找到第一个非 NONE 拍，其时刻必须 ≥ quietUntil。
        val firstAction = inWindow.firstOrNull { it.decision != GuardEngine.Decision.NONE }
        if (firstAction != null) {
            assertTrue("首个非 NONE 决策必须发生在窗口过期后：at=${firstAction.at}",
                firstAction.at >= quiet.quietUntil)
        }

        // 窗口过后：同一段离场证据 + 新鲜车况（observedAt 与现在同步，
        // 否则 SceneGuard 按过期车况 fail-closed）→ 恢复锁车族决策。
        // （锁车复核/普通锁车同属锁车族；只要恢复非 NONE 即证明静默期已解除。）
        val at = guard.now + GuardEngine.AUTO_LOCK_MIN_GAP_MS
        val fresh = vehicle(locked = false, at = at)
        val after = guard.engine.tick(at, value, fresh, quiet)
        assertTrue(
            "静默期结束应恢复锁车族决策（LOCK/LOCK_RECHECK）：${after.decision}",
            after.decision == GuardEngine.Decision.LOCK ||
                after.decision == GuardEngine.Decision.LOCK_RECHECK,
        )
    }

    @Test
    fun quietUntil_doesNotOverrideUserPaused() {
        val guard = ClockGuardEngine()
        val quiet = GuardEngine.Env(quietUntil = t0 + 10_000L, tempPaused = true)
        val tick = guard.engine.tick(t0 + 100, -50, vehicle(locked = true), quiet)
        assertEquals("用户主动暂停优先于重启静默期", GuardEngine.Decision.PAUSED, tick.decision)
    }

    @Test
    fun quietUntil_zeroEnv_noQuietWindow() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        // quietUntil=0（服务未带 startedAt）等价无静默窗口。
        val env = GuardEngine.Env(quietUntil = 0L)
        val snap = vehicle(locked = true)
        val after = guard.runTicks(4, rssi = -50, snapshot = snap, env = env)
        assertTrue(
            "无静默窗口时靠近解锁应正常：${after.map { it.decision }}",
            after.any { it.decision == GuardEngine.Decision.UNLOCK },
        )
    }
}
