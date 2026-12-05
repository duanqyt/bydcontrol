package com.dphonor.roadbook.testing

import com.dphonor.roadbook.core.runtime.GuardEngine
import com.dphonor.roadbook.core.runtime.presence.PresenceFusion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F9 fake 自检：[ClockGuardEngine] 的时钟推进 / 实例重建 / 节拍确定性。
 */
class ClockGuardEngineTest {

    @Test
    fun ticks_advance500ms_each() {
        val guard = ClockGuardEngine(startAtMillis = FakeClock.DEFAULT_START_AT_MILLIS)
        val before = guard.now
        val ticks = guard.runTicks(3, rssi = -60, snapshot = null)
        assertEquals(before + 3 * ClockGuardEngine.TICK_MS, guard.now)
        assertEquals(3, ticks.size)
        assertEquals(before + ClockGuardEngine.TICK_MS, ticks.first().at)
    }

    @Test
    fun recreate_newInstance_sameStore_persistsSwitches() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        val oldEngine = guard.engine
        guard.recreate()
        assertFalse("recreate 应替换为新实例", guard.engine === oldEngine)
        assertTrue(
            "开关应从同一 store 读回",
            guard.engine.switches().autoUnlock,
        )
    }

    @Test
    fun advanceTime_movesClockWithoutTicking() {
        val guard = ClockGuardEngine()
        val before = guard.now
        guard.advanceTime(60_000)
        assertEquals(before + 60_000, guard.now)
    }

    @Test
    fun init_resetsPresenceFusionSingleton() {
        // 连续构造两次驱动：全局单例不应串扰（reset 在构造期自动跑）。
        val first = ClockGuardEngine()
        first.runTicks(2, rssi = -50, snapshot = null)
        val second = ClockGuardEngine()
        // 不抛异常且引擎可正常判定即视为复位成功（深度断言在 core 单测里）。
        val tick = second.engine.tick(second.now + 500, -50, null)
        assertEquals(GuardEngine.Decision.NONE, tick.decision)
    }
}
