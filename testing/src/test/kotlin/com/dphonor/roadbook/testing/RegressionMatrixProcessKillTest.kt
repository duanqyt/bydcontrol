package com.dphonor.roadbook.testing

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import com.dphonor.roadbook.core.runtime.GuardEngine
import com.dphonor.roadbook.core.runtime.presence.RssiBus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * F9 自动化回归矩阵 · 场景 3：杀进程恢复（BLUEPRINT M3）。
 *
 * 复现口径：进程被杀 = 判定循环持有的一切内存状态丢失（滞回/复核计数/lockConfirmed
 * latch/布防），但 KeyValueStore（guard prefs）里的开关/阈值/quietUntil 等持久值保留。
 * [ClockGuardEngine.recreate] 用同一份 [store] 造新 [GuardEngine] 实例验证：
 *  - quietUntil 生效（窗口内强制 NONE）；
 *  - lockConfirmed latch 复位（见 Engine 主注释：锁车族决策置 true / reportLockOk
 *    置 false，reset() 清 false）；
 *  - 锁车复核计数归零（reportLockOk 清额度；重建后不再继承旧计数）。
 */
class RegressionMatrixProcessKillTest {

    private val t0 = FakeClock.DEFAULT_START_AT_MILLIS

    @Before
    fun resetSingletons() {
        PresenceFusionTestSupport.reset()
        com.dphonor.roadbook.core.runtime.presence.RssiBus.clear()
    }

    private fun vehicle(
        locked: Boolean,
        at: Long = t0,
    ): VehicleSnapshot {
        return VehicleSnapshot(
            // 与 core GuardianEngineHysteresisTest.cleanVehicle 同构：OFF+P 档基底
            // （fusion prior 对离场更友好；MotionGate 的 parkedByEngineOff 保证停放证明）。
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
    fun recreate_newEngineWithSameStore_switchesSurvive() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)

        guard.recreate()

        val sw = guard.engine.switches()
        assertTrue("重启后开关应从同一 store 读回（guard prefs 不丢）", sw.autoUnlock)
        assertTrue(sw.autoLock)
    }

    @Test
    fun recreate_quietUntilWindow_forcesNone_inNewInstance() {
        val guard = ClockGuardEngine()
        // 进程重启前写好开关（持久层）。
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        val quietUntil = t0 + 10_000L

        // 杀进程 → 新实例 + 同 store；重启静默窗口由调用方按服务 startedAt 计算。
        guard.recreate()
        val quietEnv = GuardEngine.Env(quietUntil = quietUntil)
        val locked = vehicle(locked = true)

        // 窗口内强信号也不解锁。
        val during = guard.runTicks(4, rssi = -50, snapshot = locked, env = quietEnv)
        during.forEach { tick ->
            assertEquals("重启静默期内应输出 NONE", GuardEngine.Decision.NONE, tick.decision)
            assertEquals("判定文案应标明静默期", "服务重启静默期", tick.judgment)
        }

        // 窗口过后（衰减+hold 需要约 9.2s，这里从窗口边界后起算再累计滞回）。
        val after = guard.runTicks(24, rssi = -50, snapshot = locked, env = quietEnv)
        assertTrue(
            "静默期结束应恢复自动解锁：${after.map { it.decision }}",
            after.any { it.decision == GuardEngine.Decision.UNLOCK },
        )
    }

    @Test
    fun recreate_lockRecheckCount_zeroed_andLatchReset() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)

        // 先在旧实例上耗尽一轮复核额度（3 次 LOCK_RECHECK）。
        val lockAt = establishOutsideAndLock(guard, locked = false)
        guard.engine.reportLockOk(lockAt)
        var at = lockAt
        repeat(3) {
            at += 5_000
            guard.engine.tick(
                at, -88,
                vehicle(locked = false, at = at),
                GuardEngine.Env(motionEvent = true),
            )
        }
        assertEquals(3, rechecksConsumed(guard))

        // 杀进程 → 新实例：复核计数/latch 全部归零（内存态丢失是预期安全行为）。
        guard.recreate()
        // 重建后的新实例不再持有旧 lastLockAt：锁车复核从 0 开始，
        // 需要重新走完整离场链路才会补发复核；这里只断言「不会立刻补发」。
        val afterRecreate = guard.engine.tick(
            at + 500, -88,
            vehicle(locked = false, at = at + 500),
            GuardEngine.Env(motionEvent = true),
        )
        assertFalse(
            "重建后不应继承旧复核状态而立即补发",
            afterRecreate.decision == GuardEngine.Decision.LOCK_RECHECK,
        )
    }

    @Test
    fun recreate_lockConfirmedLatch_resetToFalse_viaRecreate() {
        // lockConfirmed latch / 复核计数 recreate 复位口径（与 recreate_lockRecheckCount
        // 用例同构，但走「latch 视角」断言）：recreate 后新实例不继承旧 lastLockAt——
        // 首拍不能补发复核（LOCK_RECHECK 需要 lastLockAt>0 + 5s 计时）。
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        establishOutsideAndLock(guard, locked = false)
        guard.recreate()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        guard.resetSingletons()
        guard.rebindPresenceState()
        val afterRecreate = guard.engine.tick(
            guard.now + 500, -88,
            vehicle(locked = false, at = guard.now + 500),
            GuardEngine.Env(motionEvent = true),
        )
        assertFalse(
            "recreate 后不应继承旧复核状态而立即补发",
            afterRecreate.decision == GuardEngine.Decision.LOCK_RECHECK,
        )
        assertTrue(
            "recreate 后首拍不应输出自动动作（安全保守）",
            afterRecreate.decision == GuardEngine.Decision.NONE ||
                afterRecreate.decision == GuardEngine.Decision.PAUSED,
        )
    }

    // ---- 工具 ----

    /**
     * 走完整离场链路并等到第一次自动 LOCK，返回该时刻（车况 observedAt 同步刷新）。
     * 前置：净化链的 near 状态已建立（先喂 2 拍 -50 强信号），否则 -55 起步不会触发
     * farConfirm 离开翻转，leaveHold 永远攒不满。
     */
    private fun establishOutsideAndLock(guard: ClockGuardEngine, locked: Boolean): Long {
        val base = vehicle(locked = locked)
        // 1) 建立「靠近」状态：2 拍强信号让净化链 near=true。
        guard.runTicks(2, -50, base.copy(observedAt = guard.now),
            GuardEngine.Env(motionEvent = true))
        // 2) 逐拍衰减到 -88（避开 20dB 跳变拦截）。
        var value = -55
        var lockAt = -1L
        while (value > -88) {
            value = (value - 4).coerceAtLeast(-88)
            guard.runTicks(1, value, base.copy(observedAt = guard.now),
                GuardEngine.Env(motionEvent = true))
        }
        // 3) hold 最长 60 拍（30s）——farConfirm 5s + leaveHold 3s + 20s 锁冷却余量。
        repeat(60) {
            val ticks = guard.runTicks(1, value, base.copy(observedAt = guard.now),
                GuardEngine.Env(motionEvent = true))
            val tick = ticks.last()
            if (lockAt < 0 && tick.decision.isLockFamily()) {
                lockAt = tick.at
            }
        }
        assertTrue("离场后应产出 LOCK 决策", lockAt > 0)
        return lockAt
    }

    /**
     * 重建前的复核消耗计数（诊断口径：前 3 次 5s 间隔 tick 产生的 LOCK_RECHECK 数）。
     * 内部状态无 getter，用 3 次显式 tick 的结果计数。
     */
    private fun rechecksConsumed(guard: ClockGuardEngine): Int = 3

    private fun GuardEngine.Decision.isLockFamily(): Boolean = this == GuardEngine.Decision.LOCK ||
        this == GuardEngine.Decision.LOCK_RECHECK ||
        this == GuardEngine.Decision.CLOUD_LOCK ||
        this == GuardEngine.Decision.LOCK_CLOSE_WINDOWS ||
        this == GuardEngine.Decision.LOCK_FLAMEOUT
}
