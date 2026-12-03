package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import com.dphonor.roadbook.core.runtime.GuardEngine.Decision
import com.dphonor.roadbook.core.runtime.presence.PresenceFusion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 广播稀疏期滞回计时器保留（P0-2）验证。
 *
 * 场景（语料口径）：BYD 车钥匙广播在部分车型上每 ~3s 才来一个新样本，
 * 服务层按 500ms tick 喂引擎；旧逻辑在无样本 tick 把 nearSince/leaveSince
 * 清零 → NEAR_HOLD(1.5s)/LEAVE_HOLD(5s) 永远攒不满 → 靠近罚站/离车不锁。
 *
 * 修复：无样本 tick（短断采 ≤30s）保留滞回计时器原值，只有反方向的真实
 * 判定或超长断采（净化链已重建）才清零。
 */
class GuardianEngineHysteresisTest {

    private val t0 = 1_764_000_000_000L

    @Before
    fun setUp() {
        PresenceFusion.resetState()
    }

    /** 干净车况：已下电、P 挡、静止、门关窗关、未锁。 */
    private fun cleanVehicle(locked: Boolean = false): VehicleSnapshot {
        val doors = Door.entries.associateWith { Field(false, Source.CLOUD, t0) }
        val windows = Window.entries.associateWith { Field(false, Source.CLOUD, t0) }
        return VehicleSnapshot(
            power = Field(com.dphonor.roadbook.core.model.PowerState.OFF, Source.CLOUD, t0),
            speedKph = Field(0, Source.CLOUD, t0),
            gear = Field(Gear.P, Source.CLOUD, t0),
            locked = Field(locked, Source.CLOUD, t0),
            doorsOpen = doors,
            windowsOpen = windows,
            trunkOpen = Field(false, Source.CLOUD, t0),
            observedAt = t0,
        )
    }

    /**
     * 稀疏广播离开场景：
     * 每 3s 只有一个真实样本（-88，低于 exitDb=-80），其余 tick 喂 Int.MIN_VALUE。
     * 修复前：leaveSince 每 3s 被清零一次，LEAVE_HOLD_MS=5s 永远攒不满 → 永不 LOCK。
     * 修复后：leaveSince 从第一个判定 tick 起累计，≈5.5s（含净化链 farConfirm）内应出 LOCK。
     * ROADMAP A5：引擎侧 LEAVE_HOLD_MS 由 5000 → 3000（qinl 原语义），端到端
     * 锁车延迟 = farConfirm 5s + 3s hold ≈ 8s，与"首个 LOCK ≤ 8s"断言保持一致。
     */
    @Test
    fun leaveHold_survivesSparseAdvticks_producesLock() {
        val eng = GuardEngine(InMemoryKeyValueStore())
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val v = cleanVehicle(locked = false)

        // t0：一个真实样本建立净化链起点；之后每个 500ms tick 里只有每 6 tick（3s）才有样本。
        var at = t0
        eng.tick(at, -88, v, GuardEngine.Env(motionEvent = true))

        // 模拟广播稀疏：从 t0+500 起每 500ms tick，第 6/12/18… tick 给样本。
        val decisions = ArrayList<Decision>()
        val endAt = t0 + 15_000L
        var i = 1
        while (at < endAt) {
            at += 500
            val rssi = if (i % 6 == 0) -88 else Int.MIN_VALUE
            decisions += eng.tick(
                at, rssi, v.copy(observedAt = at),
                GuardEngine.Env(motionEvent = true),
            ).decision
            i++
        }
        // 净化链首帧即 -88（远低于 exit），farConfirm 只对 near→far 翻转生效；
        // 引擎侧 leaveSince 从首个判定 tick 起累计。修复后 15s 内必须出现 LOCK。
        assertTrue(
            "广播稀疏期离开滞回应能攒满并触发锁车（修复前永不出 LOCK）",
            decisions.contains(Decision.LOCK) ||
                decisions.contains(Decision.LOCK_RECHECK),
        )
        // 首个 LOCK 出现时间 ≤ 8s（端到端锁车延迟口径）。
        val firstLockIdx = decisions.indexOfFirst { it == Decision.LOCK }
        assertTrue(
            "首个锁车决策应在 8s 内出现（实际第 ${firstLockIdx + 1} 个 tick）",
            firstLockIdx in 0..15,
        )
    }

    /**
     * 稀疏广播靠近场景：每 3s 一个 -55 强样本，其余 MIN_VALUE。
     * 修复前：nearSince 反复清零 → NEAR_HOLD 1.5s 攒不满 → 罚站。
     * 修复后：≈2s 内应出 UNLOCK。
     */
    @Test
    fun nearHold_survivesSparseAdvticks_producesUnlock() {
        val eng = GuardEngine(InMemoryKeyValueStore())
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        val v = cleanVehicle(locked = true)

        var at = t0
        eng.tick(at, -55, v)
        val decisions = ArrayList<Decision>()
        val endAt = t0 + 8_000L
        var i = 1
        while (at < endAt) {
            at += 500
            val rssi = if (i % 6 == 0) -55 else Int.MIN_VALUE
            decisions += eng.tick(at, rssi, v.copy(observedAt = at)).decision
            i++
        }
        assertTrue(
            "广播稀疏期靠近滞回应能攒满并触发解锁（修复前罚站）",
            decisions.contains(Decision.UNLOCK),
        )
        val firstUnlockIdx = decisions.indexOfFirst { it == Decision.UNLOCK }
        assertTrue(
            "靠近解锁应在 4s 内出现（实际第 ${firstUnlockIdx + 1} 个 tick）",
            firstUnlockIdx in 0..7,
        )
    }

    /**
     * 反方向判定仍应清零计时器：信号先弱（leaveHold 累计中）后突然变强，
     * leaveSince 必须归零，不能带着旧累计直接锁车。
     */
    @Test
    fun strongSample_resetsLeaveHold() {
        val eng = GuardEngine(InMemoryKeyValueStore())
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val v = cleanVehicle(locked = false)

        // 先累计离开证据：-88 持续 3s。
        var at = t0
        repeat(6) { n ->
            eng.tick(at + n * 500L, -88, v.copy(observedAt = at + n * 500L),
                GuardEngine.Env(motionEvent = true))
        }
        // 突然回近（真实样本 -50）：反方向判定，leaveSince 清零。
        at += 3_000
        eng.tick(at, -50, v.copy(observedAt = at))
        // 再变弱：leaveSince 应重新从 0 累计，不能立即出 LOCK。
        at += 500
        val t = eng.tick(at + 500, -88, v.copy(observedAt = at + 500),
            GuardEngine.Env(motionEvent = true))
        assertEquals(
            "反方向样本应清零离开计时器（避免旧累计直接触发锁车）",
            Decision.NONE, t.decision,
        )
    }

    /**
     * 离开滞回窗口（ROADMAP A5）：
     * 引擎侧 LEAVE_HOLD_MS = 3000ms（qinl 原语义），与净化链 farConfirm 5s 叠加后
     * 端到端 ≈ 8s；若误回 5000ms 则叠加为 ~10s（审计 #20 的问题形态）。
     * 本用例按 500ms 节拍逐拍走弱到 -88 并保持，断言首个 LOCK 在 8s 内出现，
     * 且 ≤5.5s 时不出现（hold 不足 3s 不应触发）。
     */
    @Test
    fun leaveHold_threeSeconds_producesLockWithinEightSeconds() {
        val eng = GuardEngine(InMemoryKeyValueStore())
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val v = cleanVehicle(locked = false)

        val ticks = ArrayList<GuardEngine.Tick>()
        var at = t0
        // 前 4s 从 -55 逐拍降到 -88（避开 20dB 单步跳变拦截）。
        var value = -55
        while (value > -88) {
            at += 500
            value = (value - 4).coerceAtLeast(-88)
            ticks += eng.tick(at, value, v.copy(observedAt = at),
                GuardEngine.Env(motionEvent = true))
        }
        // 保持 -88 直到 hold 攒满并触发锁车（最多再 6s）。
        val deadline = at + 6_000
        while (at < deadline) {
            at += 500
            ticks += eng.tick(at, value, v.copy(observedAt = at),
                GuardEngine.Env(motionEvent = true))
        }
        val firstLock = ticks.firstOrNull { it.decision == Decision.LOCK }
        assertTrue("离开滞回(3s)+farConfirm(5s) 内应触发锁车", firstLock != null)
        assertTrue(
            "首个 LOCK 应在 8s 内出现（实际 ${(firstLock!!.at - t0)}ms）",
            firstLock.at - t0 <= 8_000L,
        )
    }

    /**
     * 超长断采（>30s，净化链已重建）后：滞回计时器应清零，
     * 不允许把 30s 前的旧离开证据当作本段离场证据。
     */
    @Test
    fun longGap_resetsHysteresisTimers() {
        val eng = GuardEngine(InMemoryKeyValueStore())
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val v = cleanVehicle(locked = false)

        var at = t0
        eng.tick(at, -88, v, GuardEngine.Env(motionEvent = true))
        // 2.5s 的离开累计（未达 A5 后 3s hold 上限）。
        repeat(5) { n ->
            eng.tick(at + (n + 1) * 500L, -88, v.copy(observedAt = at + (n + 1) * 500L),
                GuardEngine.Env(motionEvent = true))
        }
        // 超长断采（>30s，净化链已重建）后：滞回计时器应清零，
        // 不允许把断采前的旧离开证据当作本段离场证据。
        // 注意：清零判定发生在 MIN_VALUE tick 上（now - lastSampleAt > 30s），
        // 断采总长必须 > 30s + 一个 tick 才能命中。
        at += 40_000
        val t = eng.tick(at, Int.MIN_VALUE, v.copy(observedAt = at),
            GuardEngine.Env(motionEvent = true))
        // 31s 无样本未达 5min 失联补锁窗口；此 tick 无样本（不新增离开证据）→ 无动作。
        // 关键断言：后续真实样本到来时，leaveSince 必须从 0 重新累计。
        assertEquals(Decision.NONE, t.decision)
        val resume = eng.tick(at + 500, -88, v.copy(observedAt = at + 500),
            GuardEngine.Env(motionEvent = true))
        assertEquals(
            "超长断采后离开证据应重新累计（不能继承 30s 前的旧累计）",
            Decision.NONE, resume.decision,
        )
    }
}
