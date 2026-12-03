package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import com.dphonor.roadbook.core.runtime.GuardEngine.Decision
import com.dphonor.roadbook.core.runtime.presence.PresenceFusion
import com.dphonor.roadbook.core.runtime.presence.PresenceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * lastLockAt 统一时钟 + 无车况复核防护（审计 P1-12/提案痛点 3E/4C）验证。
 *
 * A 任务（07009d5）接线后，锁车族三条链（主动锁/复核补发/云兜底）的成功反馈
 * 统一走 reportLockOk：lastLockAt 起点、lockRecheckCount 额度、lockRearmUntil
 * 布防、lastAutoLockAt 冷却同时复位——三链时钟统一。
 * 本类补最后一块：snapshot==null（车况不可达）时 LOCK_RECHECK 不再空转发帧。
 */
class GuardianEngineLockClockTest {

    private val t0 = 1_764_000_000_000L

    @Before
    fun setUp() {
        PresenceFusion.resetState()
    }

    private fun cleanVehicle(locked: Boolean = false): VehicleSnapshot {
        val doors = Door.entries.associateWith { Field(false, Source.CLOUD, t0) }
        val windows = Window.entries.associateWith { Field(false, Source.CLOUD, t0) }
        return VehicleSnapshot(
            power = Field(PowerState.OFF, Source.CLOUD, t0),
            speedKph = Field(0, Source.CLOUD, t0),
            gear = Field(Gear.P, Source.CLOUD, t0),
            locked = Field(locked, Source.CLOUD, t0),
            doorsOpen = doors,
            windowsOpen = windows,
            trunkOpen = Field(false, Source.CLOUD, t0),
            observedAt = t0,
        )
    }

    private fun establishOutside(eng: GuardEngine): Long {
        val v = cleanVehicle(locked = false)
        var at = t0
        var value = -55
        var last: Long = at
        while (value > -88) {
            at += 500
            value = (value - 4).coerceAtMost(-88)
            eng.tick(at, value, v.copy(observedAt = at), GuardEngine.Env(motionEvent = true))
        }
        repeat(14) { n ->
            at += 500
            eng.tick(at, -88, v.copy(observedAt = at), GuardEngine.Env(motionEvent = true))
        }
        last = at
        assertEquals("应已确认离场", "OUTSIDE", eng.diagnostics().lastZone)
        return last
    }

    /** reportLockOk 统一三链时钟：额度清零 + 布防撤销 + 冷却起点刷新。 */
    @Test
    fun reportLockOk_unifiesAllThreeChains() {
        val eng = GuardEngine(InMemoryKeyValueStore())
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val lockAt = establishOutside(eng)
        eng.reportLockOk(lockAt)
        // 复核额度：3 次按 5s 间隔补发——统一时钟后仍然有效（回归断言）。
        var at = lockAt
        val decisions = ArrayList<Decision>()
        repeat(4) {
            at += 5_000
            decisions += eng.tick(
                at, -88,
                cleanVehicle(locked = false).copy(observedAt = at),
                GuardEngine.Env(motionEvent = true),
            ).decision
        }
        assertEquals(3, decisions.count { it == Decision.LOCK_RECHECK })
        assertTrue("第 4 次不应复核", decisions[3] != Decision.LOCK_RECHECK)
        // 布防应已撤销（reportLockOk 内 clearLockRearm）。
        assertEquals(false, eng.lockRecoveryState().active)
    }

    /** 无车况（snapshot==null）时 LOCK_RECHECK 不空转发帧（审计 P1-12）。 */
    @Test
    fun nullSnapshot_noLockRecheck() {
        val eng = GuardEngine(InMemoryKeyValueStore())
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val lockAt = establishOutside(eng)
        eng.reportLockOk(lockAt)
        var at = lockAt
        val decisions = ArrayList<Decision>()
        repeat(6) {
            at += 5_000
            decisions += eng.tick(
                at, -88,
                null,
                GuardEngine.Env(motionEvent = true),
            ).decision
        }
        assertEquals(
            "无车况时不补发复核（空转发帧已被执行链拦截）",
            0, decisions.count { it == Decision.LOCK_RECHECK },
        )
    }

    /** 车况恢复（locked=true 已确认）后复核链自然停止。 */
    @Test
    fun lockedConfirmed_recheckStops() {
        val eng = GuardEngine(InMemoryKeyValueStore())
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val lockAt = establishOutside(eng)
        eng.reportLockOk(lockAt)
        var at = lockAt
        at += 5_000
        val d1 = eng.tick(
            at, -88,
            cleanVehicle(locked = false).copy(observedAt = at),
            GuardEngine.Env(motionEvent = true),
        ).decision
        assertEquals(Decision.LOCK_RECHECK, d1)
        // 车况恢复 locked=true：不再复核。
        at += 5_000
        val d2 = eng.tick(
            at, -88,
            cleanVehicle(locked = true).copy(observedAt = at),
            GuardEngine.Env(motionEvent = true),
        ).decision
        assertTrue("车况已确认锁定后不应复核", d2 != Decision.LOCK_RECHECK)
    }
}
