package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import com.dphonor.roadbook.core.runtime.GuardEngine.Decision
import com.dphonor.roadbook.core.runtime.presence.MotionTracker
import com.dphonor.roadbook.core.runtime.presence.PresenceFusion
import com.dphonor.roadbook.core.runtime.presence.PresenceState
import com.dphonor.roadbook.core.runtime.presence.RssiBus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [GuardEngine] 判定矩阵单测（阶段 1）。
 *
 * 场景照 qinl guard.csv 实测与 GuardService 语义：车内不解锁、离开锁车、失联补锁时机、
 * 充电暂停、口袋静默、洗车暂停 30min、锁车复核、锁车伴随关窗/熄火、临时下车、行车拦截等。
 * 核心铁律：所有自动化开关默认 OFF 时，输出恒为 NONE/PAUSED。
 */
class GuardEngineTest {

    private val t0 = 1_764_000_000_000L

    @Before
    fun setUp() {
        // PresenceFusion/PresenceState 是全局单例，测试间复位状态，避免串扰。
        PresenceFusion.resetState()
    }

    private fun engine(): GuardEngine = GuardEngine(InMemoryKeyValueStore())

    /** 构造一份「已下电、P 挡、静止、门关窗关、已锁」的干净车况。 */
    private fun cleanVehicle(
        locked: Boolean = true,
        poweredOn: Boolean = false,
        speed: Int? = 0,
        gear: Gear? = Gear.P,
        windowsOpen: Boolean = false,
    ): VehicleSnapshot {
        val doors = Door.entries.associateWith { Field(false, Source.CLOUD, t0) }
        val windows = Window.entries.associateWith {
            Field(windowsOpen, Source.CLOUD, t0)
        }
        return VehicleSnapshot(
            power = Field(
                if (poweredOn) PowerState.ON else PowerState.OFF,
                Source.CLOUD, t0,
            ),
            speedKph = Field(speed, Source.CLOUD, t0),
            gear = Field(gear, Source.CLOUD, t0),
            locked = Field(locked, Source.CLOUD, t0),
            doorsOpen = doors,
            windowsOpen = windows,
            trunkOpen = Field(false, Source.CLOUD, t0),
            observedAt = t0,
        )
    }

    /** 连续 tick 直到靠近滞回保持满（首次累计 + NEAR_HOLD_MS）。 */
    private fun tickNearToUnlock(eng: GuardEngine, v: VehicleSnapshot, rssi: Int = -50): Decision {
        eng.tick(t0, rssi, v)
        return eng.tick(t0 + 1_600, rssi, v).decision
    }

    /**
     * 按 500ms 固定节拍把原始 RSSI 从 [from] 逐步走弱到 [to]（每步 4dB），
     * 到达后保持 [holdTicks] 个节拍，返回最后一次 tick。
     *
     * 净化链有 20dB 单步跳变拦截：真实扫描每 500ms 只会小幅变化，
     * 所以离开场景必须按节拍喂入，不能一步从 -55 跳到 -85（那样会被永久拦截）。
     */
    private fun tickDescent(
        eng: GuardEngine,
        v: VehicleSnapshot,
        from: Int = -55,
        to: Int = -88,
        holdTicks: Int = 14,
        motion: Boolean = true,
        tempAway: Boolean = false,
    ): GuardEngine.Tick = tickDescentTicks(eng, v, from, to, holdTicks, motion, tempAway).last()

    /** 同 [tickDescent]，但返回整段 tick（用于断言过程中没有复核）。 */
    private fun tickDescentTicks(
        eng: GuardEngine,
        v: VehicleSnapshot,
        from: Int = -55,
        to: Int = -88,
        holdTicks: Int = 14,
        motion: Boolean = true,
        tempAway: Boolean = false,
    ): List<GuardEngine.Tick> {
        val ticks = ArrayList<GuardEngine.Tick>()
        var at = t0
        var value = from
        ticks += eng.tick(at, value, v, GuardEngine.Env(motionEvent = motion, tempAwayActive = tempAway))
        while (value > to) {
            at += 500
            value = (value - 4).coerceAtLeast(to)
            ticks += eng.tick(at, value, v, GuardEngine.Env(motionEvent = motion, tempAwayActive = tempAway))
        }
        repeat(holdTicks) {
            at += 500
            ticks += eng.tick(at, value, v, GuardEngine.Env(motionEvent = motion, tempAwayActive = tempAway))
        }
        return ticks
    }

    /** 走到「已离场」（OUTSIDE），返回最后一次 tick 的时刻。 */
    private fun establishOutside(eng: GuardEngine, v: VehicleSnapshot = cleanVehicle(locked = false)): Long {
        val last = tickDescent(eng, v)
        assertEquals("该场景应已确认离场", PresenceState.Zone.OUTSIDE, last.zone)
        return last.at
    }

    @Test
    fun allSwitchesOff_producesNoAction_evenWhenNear() {
        val eng = engine()
        // 信号很强（-50）但所有开关默认 OFF → 不应有解锁动作。
        val t = eng.tick(t0, -50, cleanVehicle())
        assertEquals(Decision.NONE, t.decision)
    }

    @Test
    fun allSwitchesOff_producesNoAction_evenWhenLeaving() {
        val eng = engine()
        // 无样本 + 无车况 + 开关全关 → 不锁车。
        val t = eng.tick(t0, Int.MIN_VALUE, cleanVehicle())
        assertEquals(Decision.NONE, t.decision)
    }

    @Test
    fun nearWithAutoUnlock_producesUnlock() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        // 车内强信号（-50 ≥ enter -72），滞回已满，车况干净 → 靠近解锁应触发。
        val d = tickNearToUnlock(eng, cleanVehicle())
        assertEquals(Decision.UNLOCK, d)
    }

    @Test
    fun leave_withAutoLock_producesLock() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        // 模拟离开：judged 逐拍越过 exit(-80)，且给 departure 运动事件满足 OUTSIDE 双证据，
        // 离开滞回保持满 5s 后触发锁车；20s 官方锁冷却内后续 tick 不再重复 LOCK。
        val ticks = tickDescentTicks(eng, cleanVehicle())
        assertTrue("离开过程中应触发自动锁车", ticks.any { it.decision == Decision.LOCK })
    }

    @Test
    fun lossOfSignal_5min_cloudFallback_producesCloudLock() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        eng.setSwitch(GuardEngine.SwitchKeys.CLOUD_FALLBACK, true)
        // 先建立样本（有效 RSSI），再断链超 5min。
        eng.tick(t0, -55, cleanVehicle())
        // 断链：tick 用 Int.MIN_VALUE，且时间超过 LOSS_LOCK_MS。
        val t = eng.tick(t0 + GuardEngine.LOSS_LOCK_MS + 1_000, Int.MIN_VALUE, cleanVehicle())
        // 失联补锁必须走 CLOUD_LOCK（云端链），不能和普通 BLE 锁车混淆。
        assertEquals(Decision.CLOUD_LOCK, t.decision)
    }

    @Test
    fun lossOfSignal_withoutCloudFallback_noLock() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        // 未开云端兜底：断链超 5min 仍不补锁。
        eng.tick(t0, -55, cleanVehicle())
        val t = eng.tick(t0 + GuardEngine.LOSS_LOCK_MS + 1_000, Int.MIN_VALUE, cleanVehicle())
        assertEquals(Decision.NONE, t.decision)
    }

    @Test
    fun cloudFallback_failed_retryAllowedAfter60s() {
        // ROADMAP A3：兜底 FAILED（不回 reportLockOk）后 60s 即可再次补锁，
        // 不再像旧 10min 冷却那样让本周期锁车报废。
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        eng.setSwitch(GuardEngine.SwitchKeys.CLOUD_FALLBACK, true)
        eng.tick(t0, -55, cleanVehicle())

        val firstAt = t0 + GuardEngine.LOSS_LOCK_MS + 1_000
        val first = eng.tick(firstAt, Int.MIN_VALUE, cleanVehicle())
        assertEquals(Decision.CLOUD_LOCK, first.decision)
        // 模拟 FAILED：不调用 reportLockOk。

        // 60s 内：仍在节流窗，第二次不放行。
        val withinWindow = eng.tick(firstAt + GuardEngine.CLOUD_LOCK_INTERVAL_MS - 1_000,
            Int.MIN_VALUE, cleanVehicle())
        assertEquals("60s 节流窗内第二次云兜底仍应拦截", Decision.NONE, withinWindow.decision)

        // 满足 60s 间隔后：FAILED 重试放行（且仍在 LOSS_LOCK_MAX_AGE 30min 内）。
        val retry = eng.tick(firstAt + GuardEngine.CLOUD_LOCK_INTERVAL_MS,
            Int.MIN_VALUE, cleanVehicle())
        assertEquals("兜底 FAILED 满足 60s 后应放行重试", Decision.CLOUD_LOCK, retry.decision)
    }

    @Test
    fun cloudFallback_success_keeps10minSemantics_noRepeatWithinWindow() {
        // ROADMAP A3：成功路径语义保持——reportLockOk 后下一次云兜底仍按 10min 间隔
        // （防云端风暴原语义），60s 快通道只给失败重试用。
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        eng.setSwitch(GuardEngine.SwitchKeys.CLOUD_FALLBACK, true)
        eng.tick(t0, -55, cleanVehicle())

        val firstAt = t0 + GuardEngine.LOSS_LOCK_MS + 1_000
        assertEquals(Decision.CLOUD_LOCK,
            eng.tick(firstAt, Int.MIN_VALUE, cleanVehicle()).decision)
        // 成功：执行链回 reportLockOk。
        eng.reportLockOk(firstAt)

        // 60s 后车况仍未确认 locked（用户未解锁、无新样本）：成功路径 10min 内不重锁。
        val later = eng.tick(firstAt + GuardEngine.CLOUD_LOCK_INTERVAL_MS,
            Int.MIN_VALUE, cleanVehicle())
        assertEquals("成功路径 10min 内不应重复云锁", Decision.NONE, later.decision)

        // 10min 后仍失联且未确认 locked：允许再次云兜底（原语义）。
        val after10min = eng.tick(
            firstAt + GuardEngine.CLOUD_LOCK_INTERVAL_SUCCESS_MS, Int.MIN_VALUE, cleanVehicle(),
        )
        assertEquals("成功路径 10min 后仍失联应可重锁", Decision.CLOUD_LOCK, after10min.decision)
    }

    @Test
    fun chargingPause_whenSwitchOn_producesPaused() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.PAUSE_WHEN_CHARGING, true)
        // 信号强 + 充电 + 开关开 → 暂停（暂停层优先，不依赖滞回）。
        val t = eng.tick(t0, -50, cleanVehicle(), GuardEngine.Env(charging = true))
        assertEquals(Decision.PAUSED, t.decision)
    }

    @Test
    fun chargingPause_whenSwitchOff_stillUnlocks() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        // 充电但开关关 → 不暂停，仍可解锁。
        val d = tickNearToUnlock(eng, cleanVehicle(), -50, charging = true)
        assertEquals(Decision.UNLOCK, d)
    }

    @Test
    fun pocketSilence_blocksUnlock_for3s() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        // 制造口袋翻转：覆盖 + 暗光 → 候选在口袋，稳定 1.5s 后翻转，翻转后 3s 静默。
        eng.tick(t0, -50, cleanVehicle(),
            GuardEngine.Env(proximityCovered = true, lightLux = 2f))
        eng.tick(t0 + 1_600, -50, cleanVehicle(),
            GuardEngine.Env(proximityCovered = true, lightLux = 2f))
        // 翻转时刻附近：静默期内不解锁（即便 nearHoldOk 已满）。
        val during = eng.tick(t0 + 1_700, -50, cleanVehicle(),
            GuardEngine.Env(proximityCovered = true, lightLux = 2f))
        assertEquals(Decision.NONE, during.decision)
    }

    @Test
    fun washMode_pausesFor30min() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.WASH_MODE, true)
        eng.startWashMode(t0)
        // 洗车模式开启：30min 内暂停，即使信号强也不解锁。
        val t = eng.tick(t0 + 10_000, -50, cleanVehicle())
        assertEquals(Decision.PAUSED, t.decision)
    }

    @Test
    fun washMode_afterWindow_resumes() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        eng.setSwitch(GuardEngine.SwitchKeys.WASH_MODE, true)
        eng.startWashMode(t0)
        // 超过 30min 后恢复，再累计靠近滞回 → 解锁。
        eng.tick(t0 + GuardEngine.WASH_PAUSE_MS + 1_000, -50, cleanVehicle())
        val d = eng.tick(t0 + GuardEngine.WASH_PAUSE_MS + 2_600, -50, cleanVehicle()).decision
        assertEquals(Decision.UNLOCK, d)
    }

    @Test
    fun lockRecheck_afterLock_whenOutsideAndUnconfirmed() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val lockAt = establishOutside(eng, cleanVehicle(locked = false))
        eng.reportLockOk(lockAt)
        // 已离场 + 5s 后车况仍未确认 locked → 补发复核。
        val t = eng.tick(lockAt + 6_000, -88, cleanVehicle(locked = false),
            GuardEngine.Env(motionEvent = true))
        assertEquals(Decision.LOCK_RECHECK, t.decision)
    }

    @Test
    fun lockRecheck_cappedAtThreePerDeparture() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val lockAt = establishOutside(eng, cleanVehicle(locked = false))
        eng.reportLockOk(lockAt)
        var at = lockAt
        val decisions = ArrayList<Decision>()
        repeat(4) {
            at += 5_000
            decisions += eng.tick(at, -88, cleanVehicle(locked = false),
                GuardEngine.Env(motionEvent = true)).decision
        }
        // 前三次按 5s 间隔复核；额度用尽后不再补发（后续由正常离车锁车链兜底）。
        assertEquals(Decision.LOCK_RECHECK, decisions[0])
        assertEquals(Decision.LOCK_RECHECK, decisions[1])
        assertEquals(Decision.LOCK_RECHECK, decisions[2])
        assertTrue("第 4 次不应再复核", decisions[3] != Decision.LOCK_RECHECK)
        assertEquals(3, decisions.count { it == Decision.LOCK_RECHECK })
    }

    @Test
    fun lockRecheck_requiresConfirmedAway() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        eng.reportLockOk(t0)
        // 无离场证据（UNKNOWN）：即使超时且未锁，也不能补发复核。
        val t = eng.tick(t0 + 6_000, -70, cleanVehicle(locked = false))
        assertEquals(PresenceState.Zone.UNKNOWN, t.zone)
        assertEquals(Decision.NONE, t.decision)
    }

    @Test
    fun lockRecheck_skipped_whenLockedConfirmed() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val lockAt = establishOutside(eng, cleanVehicle(locked = false))
        eng.reportLockOk(lockAt)
        // 车况已确认 locked → 不复核（leaveHold 仍可能继续输出普通锁车链，但不能再补发复核）。
        val t = eng.tick(lockAt + 6_000, -88, cleanVehicle(locked = true),
            GuardEngine.Env(motionEvent = true))
        assertTrue(t.decision != Decision.LOCK_RECHECK)
    }

    @Test
    fun approachUnlock_cancelsPendingLockRecheck() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        // 一个早已到期的复核计时：若未取消，下一次确认离场就会补锁。
        // 取 30s 前，避开官方「锁后 20s 内不解锁」冷却。
        eng.reportLockOk(t0 - 30_000)
        val unlock = tickNearToUnlock(eng, cleanVehicle(locked = true))
        assertEquals(Decision.UNLOCK, unlock)
        // 解锁后快速确认离场（2 个运动事件 + judged≤exit）：不应出现 LOCK_RECHECK。
        val decisions = listOf(
            eng.tick(t0 + 2_100, -83, cleanVehicle(locked = false),
                GuardEngine.Env(motionEvent = true)).decision,
            eng.tick(t0 + 2_600, -88, cleanVehicle(locked = false),
                GuardEngine.Env(motionEvent = true)).decision,
        )
        assertFalse("走近解锁应取消复核", decisions.any { it == Decision.LOCK_RECHECK })
    }

    @Test
    fun reportUnlock_cancelsPendingLockRecheck() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        eng.reportLockOk(t0 - 10_000)
        eng.reportUnlock()
        val decisions = listOf(
            eng.tick(t0, -83, cleanVehicle(locked = false),
                GuardEngine.Env(motionEvent = true)).decision,
            eng.tick(t0 + 500, -88, cleanVehicle(locked = false),
                GuardEngine.Env(motionEvent = true)).decision,
        )
        assertFalse("解锁后应取消复核", decisions.any { it == Decision.LOCK_RECHECK })
    }

    @Test
    fun reportLockOk_resetsRecheckBudget() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val lockAt = establishOutside(eng, cleanVehicle(locked = false))
        eng.reportLockOk(lockAt)
        var at = lockAt
        repeat(3) {
            at += 5_000
            assertEquals(
                Decision.LOCK_RECHECK,
                eng.tick(at, -88, cleanVehicle(locked = false),
                    GuardEngine.Env(motionEvent = true)).decision,
            )
        }
        // 再次确认锁车成功：新一轮额度恢复，5s 后仍可复核。
        eng.reportLockOk(at)
        val t = eng.tick(at + 6_000, -88, cleanVehicle(locked = false),
            GuardEngine.Env(motionEvent = true))
        assertEquals(Decision.LOCK_RECHECK, t.decision)
    }

    @Test
    fun autoCloseWindows_onLock_producesLockCloseWindows() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_CLOSE_WINDOWS_ON_LOCK, true)
        // 离开 + 车窗开着 → 锁车伴随关窗（窗开不拦锁车，先关窗再锁）。
        val ticks = tickDescentTicks(eng, cleanVehicle(windowsOpen = true))
        assertTrue("应出现锁车+关窗伴随决策", ticks.any { it.decision == Decision.LOCK_CLOSE_WINDOWS })
    }

    @Test
    fun flameoutOnLock_producesLockFlameout() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        eng.setSwitch(GuardEngine.SwitchKeys.FLAMEOUT_ON_LOCK, true)
        // 离开 + 车已下电 + 无车窗问题 → 锁车伴随熄火。
        val ticks = tickDescentTicks(eng, cleanVehicle())
        assertTrue("应出现锁车+熄火伴随决策", ticks.any { it.decision == Decision.LOCK_FLAMEOUT })
    }

    @Test
    fun driving_blocksAutoLock() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        // 行车（车速>0）→ 在场判 IN_CAR，不触发离开锁车。
        val t = tickDescent(eng, cleanVehicle(speed = 30, gear = Gear.D))
        assertEquals("行车中不应自动锁车", Decision.NONE, t.decision)
    }

    @Test
    fun tempPark_blocksLock_butAllowsUnlock() {
        // 临时下车：离开也不锁车。
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        eng.setSwitch(GuardEngine.SwitchKeys.TEMP_PARK, true)
        val leave = tickDescent(eng, cleanVehicle())
        assertEquals(Decision.NONE, leave.decision)

        // 但靠近仍解锁（临时下车只拦锁车/熄火）。
        val eng2 = engine()
        eng2.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        eng2.setSwitch(GuardEngine.SwitchKeys.TEMP_PARK, true)
        val near = tickNearToUnlock(eng2, cleanVehicle())
        assertEquals(Decision.UNLOCK, near)
    }

    @Test
    fun tempAwayActive_strongNear_stillUnlocks() {
        // 官方 TEMP_AWAY：窗口内自动解锁照常走 nearUnlockDecision，不能被当成 PAUSED。
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        val v = cleanVehicle(locked = true)
        val env = GuardEngine.Env(tempAwayActive = true)
        eng.tick(t0, -50, v, env)
        val t = eng.tick(t0 + 1_600, -50, v, env)
        assertEquals(Decision.UNLOCK, t.decision)
    }

    @Test
    fun tempAwayActive_blocksCloudFallbackLock() {
        // TEMP_AWAY 期间 SamplingPolicy 会停采，5min 后不能把停采误判为失联而发云端补锁。
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        eng.setSwitch(GuardEngine.SwitchKeys.CLOUD_FALLBACK, true)
        eng.tick(t0, -55, cleanVehicle())
        val t = eng.tick(
            t0 + GuardEngine.LOSS_LOCK_MS + 1_000, Int.MIN_VALUE, cleanVehicle(),
            GuardEngine.Env(tempAwayActive = true),
        )
        assertEquals(Decision.NONE, t.decision)
    }

    @Test
    fun tempAwayActive_blocksLock_thenResumesAfterCleared() {
        // 窗口内低信号离开：只拦自动锁车，不返回 PAUSED。
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val blocked = tickDescent(eng, cleanVehicle(locked = false), tempAway = true)
        assertEquals(Decision.NONE, blocked.decision)
        assertTrue("应记录临时下车拦截原因", blocked.blockReason.contains("临时下车"))

        // 取消 TEMP_AWAY 后，同一段离场证据应立即恢复锁车。
        val at = blocked.at + 500
        val resumed = eng.tick(
            at, -88,
            cleanVehicle(locked = false).copy(observedAt = at),
            GuardEngine.Env(motionEvent = true),
        )
        assertEquals("取消临时下车后应恢复自动锁车", Decision.LOCK, resumed.decision)
    }

    @Test
    fun openDoor_blocksAutoLock() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        // 门开着离开 → SceneGuard 拦截锁车。
        val v = cleanVehicle().copy(
            doorsOpen = Door.entries.associateWith {
                Field(it == Door.FR, Source.CLOUD, t0)
            },
        )
        val t = tickDescent(eng, v)
        assertEquals(Decision.NONE, t.decision)
        assertTrue("应记录门拦截原因", t.blockReason.isNotEmpty())
    }

    @Test
    fun hoodBlockedLock_armsRearm() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val hoodOpen = cleanVehicle(locked = false).copy(
            doorsOpen = Door.entries.associateWith {
                Field(it == Door.HOOD, Source.CLOUD, t0)
            },
        )
        val blocked = tickDescent(eng, hoodOpen)
        assertEquals(Decision.NONE, blocked.decision)
        assertTrue("应记录引擎盖拦截原因", blocked.blockReason.contains("引擎盖"))
        assertTrue("引擎盖拦截后也应布防补锁", eng.lockRecoveryState().active)
    }

    @Test
    fun doorBlockedLock_rearmsAndLocksOnce_afterDoorClosed() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val doorOpen = cleanVehicle(locked = false).copy(
            doorsOpen = Door.entries.associateWith {
                Field(it == Door.FR, Source.CLOUD, t0)
            },
        )
        val blocked = tickDescent(eng, doorOpen)
        assertEquals(Decision.NONE, blocked.decision)
        assertTrue("门开拦截应记录原因", blocked.blockReason.contains("车门"))
        assertTrue("门开拦截后应布防 3min 补锁", eng.lockRecoveryState().active)

        // 3min 内关好门、信号仍持续低 → 补发一次 LOCK。
        val closeAt = blocked.at + 500
        val closed = cleanVehicle(locked = false).copy(observedAt = closeAt)
        val rearm = eng.tick(closeAt, -88, closed, GuardEngine.Env(motionEvent = true))
        assertEquals("布防窗口内关好门应补锁", Decision.LOCK, rearm.decision)
        assertFalse("补锁成功后布防应清空", eng.lockRecoveryState().active)

        // 同一段离场证据内只补一次；后续有 LOCK_RECHECK / 20s 冷却兜底。
        val nextAt = closeAt + 500
        val next = eng.tick(
            nextAt, -88,
            cleanVehicle(locked = false).copy(observedAt = nextAt),
            GuardEngine.Env(motionEvent = true),
        )
        assertEquals("补锁只发一次", Decision.NONE, next.decision)
    }

    @Test
    fun doorBlockedLock_doesNotRearmAfter3minuteWindow() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val doorOpen = cleanVehicle(locked = false).copy(
            doorsOpen = Door.entries.associateWith {
                Field(it == Door.FR, Source.CLOUD, t0)
            },
        )
        val blocked = tickDescent(eng, doorOpen)
        assertTrue(eng.lockRecoveryState().active)
        val expiredAt = eng.lockRecoveryState().until + 1_000
        // 窗口过期时门仍开着：确保是 3min 超时，而不是“场景恢复”消费了布防。
        eng.tick(
            expiredAt, -88,
            doorOpen.copy(observedAt = expiredAt),
            GuardEngine.Env(motionEvent = true),
        )
        assertFalse("3min 后布防应超时清空", eng.lockRecoveryState().active)
        assertTrue("超时应标记本轮已超时", eng.lockRecoveryState().expired)

        // 超时后再关门：同一段离场证据内不再补锁。
        val closeAt = expiredAt + 500
        val closed = cleanVehicle(locked = false).copy(observedAt = closeAt)
        val t = eng.tick(closeAt, -88, closed, GuardEngine.Env(motionEvent = true))
        assertEquals("超时后关好门不应补锁", Decision.NONE, t.decision)
    }

    @Test
    fun rearmLock_stillRespectsSceneGuard() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val doorOpen = cleanVehicle(locked = false).copy(
            doorsOpen = Door.entries.associateWith {
                Field(it == Door.FR, Source.CLOUD, t0)
            },
        )
        val blocked = tickDescent(eng, doorOpen)
        assertTrue(eng.lockRecoveryState().active)

        // 门关好但尾箱仍开：补锁也必须重新过 SceneGuard。
        val closeAt = blocked.at + 500
        val trunkOpen = cleanVehicle(locked = false).copy(
            trunkOpen = Field(true, Source.CLOUD, closeAt),
            observedAt = closeAt,
        )
        val stillBlocked = eng.tick(closeAt, -88, trunkOpen, GuardEngine.Env(motionEvent = true))
        assertEquals(Decision.NONE, stillBlocked.decision)
        assertTrue("应记录尾箱拦截原因", stillBlocked.blockReason.contains("后备箱"))
        assertTrue("尾箱未关时布防应保留", eng.lockRecoveryState().active)

        val okAt = closeAt + 500
        val t = eng.tick(
            okAt, -88,
            cleanVehicle(locked = false).copy(observedAt = okAt),
            GuardEngine.Env(motionEvent = true),
        )
        assertEquals("尾箱关好后应补锁", Decision.LOCK, t.decision)
    }

    @Test
    fun restartQuietPeriod_blocksAutoActionsFor10s() {
        val quiet = GuardEngine.Env(quietUntil = t0 + 10_000)

        // 解锁方向：静默期内信号再强也不解锁。
        val unlockEng = engine()
        unlockEng.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        val locked = cleanVehicle(locked = true)
        unlockEng.tick(t0, -50, locked, quiet)
        val duringUnlock = unlockEng.tick(t0 + 1_600, -50, locked, quiet)
        assertEquals(Decision.NONE, duringUnlock.decision)
        assertEquals("服务重启静默期", duringUnlock.judgment)
        val afterUnlock = unlockEng.tick(t0 + 10_100, -50, locked, quiet)
        assertEquals("静默期结束应恢复自动解锁", Decision.UNLOCK, afterUnlock.decision)

        // 锁车方向：静默期内离开证据已满也不锁。
        val lockEng = engine()
        lockEng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val unlocked = cleanVehicle(locked = false)
        val quietMotion = quiet.copy(motionEvent = true)
        lockEng.tick(t0, -88, unlocked, quietMotion)
        val duringLock = lockEng.tick(t0 + 6_000, -88, unlocked, quietMotion)
        assertEquals(Decision.NONE, duringLock.decision)
        assertEquals("服务重启静默期", duringLock.judgment)
        val at = t0 + 10_100
        val afterLock = lockEng.tick(
            at, -88,
            cleanVehicle(locked = false).copy(observedAt = at),
            quietMotion,
        )
        assertEquals("静默期结束应恢复自动锁车", Decision.LOCK, afterLock.decision)

        // 静默期不覆盖暂停层：用户手动暂停仍应返回 PAUSED。
        val paused = engine().tick(
            t0, -50, cleanVehicle(),
            quiet.copy(tempPaused = true),
        )
        assertEquals(Decision.PAUSED, paused.decision)
    }

    @Test
    fun autoUnlock_cooldown30s_blocksSecondUnlock() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        val v = cleanVehicle(locked = true)
        eng.tick(t0, -50, v)
        val first = eng.tick(t0 + 1_600, -50, v)
        assertEquals(Decision.UNLOCK, first.decision)

        val second = eng.tick(t0 + 3_000, -50, v)
        assertEquals("30s 内不重复自动解锁", Decision.NONE, second.decision)

        val third = eng.tick(t0 + 1_600 + GuardEngine.AUTO_UNLOCK_MIN_GAP_MS, -50, v)
        assertEquals("超过 30s 后可再次解锁", Decision.UNLOCK, third.decision)
    }

    @Test
    fun autoUnlock_blockedWithin20sAfterAutoLock() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        // 模拟刚完成一次自动锁车（服务回调口径）。
        eng.reportLockOk(t0)
        val v = cleanVehicle(locked = true)
        eng.tick(t0, -50, v)
        val early = eng.tick(t0 + 1_600, -50, v)
        assertEquals("锁后 20s 内不解锁", Decision.NONE, early.decision)

        val later = eng.tick(t0 + GuardEngine.AUTO_UNLOCK_AFTER_LOCK_MS + 100, -50, v)
        assertEquals("超过 20s 后恢复解锁", Decision.UNLOCK, later.decision)
    }

    @Test
    fun autoLock_cooldown20s_blocksSecondLock() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val locked = cleanVehicle(locked = true)
        val ticks = tickDescentTicks(eng, locked)
        val first = ticks.first { it.decision == Decision.LOCK }
        assertEquals("锁车成功", Decision.LOCK, first.decision)

        val earlyAt = first.at + 1_000
        val early = eng.tick(
            earlyAt, -88,
            cleanVehicle(locked = true).copy(observedAt = earlyAt),
            GuardEngine.Env(motionEvent = true),
        )
        assertEquals("20s 内不重复自动锁车", Decision.NONE, early.decision)

        val laterAt = first.at + GuardEngine.AUTO_LOCK_MIN_GAP_MS + 100
        val later = eng.tick(
            laterAt, -88,
            cleanVehicle(locked = true).copy(observedAt = laterAt),
            GuardEngine.Env(motionEvent = true),
        )
        assertEquals("超过 20s 后可再次锁车", Decision.LOCK, later.decision)
    }

    @Test
    fun rearmLock_obeysLockCooldown() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        // 模拟 20s 内刚完成一次自动锁车；车况仍显示已锁，避免复核链抢先。
        eng.reportLockOk(t0)
        val doorOpen = cleanVehicle(locked = true).copy(
            doorsOpen = Door.entries.associateWith {
                Field(it == Door.FR, Source.CLOUD, t0)
            },
        )
        val blocked = tickDescent(eng, doorOpen)
        assertTrue("门开拦截应布防", eng.lockRecoveryState().active)

        // 关门后仍在 20s 锁冷却内：布防保留，但不能立刻补锁。
        val closeAt = blocked.at + 500
        val early = eng.tick(
            closeAt, -88,
            cleanVehicle(locked = true).copy(observedAt = closeAt),
            GuardEngine.Env(motionEvent = true),
        )
        assertEquals("20s 锁冷却内不补锁", Decision.NONE, early.decision)
        assertTrue("冷却期内布防应保留", eng.lockRecoveryState().active)

        // 冷却结束后补锁。
        val lateAt = t0 + GuardEngine.AUTO_LOCK_MIN_GAP_MS + 100
        val late = eng.tick(
            lateAt, -88,
            cleanVehicle(locked = true).copy(observedAt = lateAt),
            GuardEngine.Env(motionEvent = true),
        )
        assertEquals("锁冷却结束后应补锁", Decision.LOCK, late.decision)
    }

    @Test
    fun reset_clearsState() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        eng.tick(t0, -50, cleanVehicle())
        eng.reset()
        // reset 后滞回清零，强信号也需重新累计保持。
        val t = eng.tick(t0, -50, cleanVehicle())
        assertEquals(Decision.NONE, t.decision)
    }

    @Test
    fun tick_pushesRawAndJudgedToBus() {
        RssiBus.clear()
        val eng = engine()
        eng.tick(t0, -61, cleanVehicle())
        val pts = RssiBus.snapshotPoints()
        assertEquals("每个有效 tick 应推一个采样点", 1, pts.size)
        assertEquals("原始值原样入总线", -61, pts.last().raw)
        assertEquals("judged 为净化值（首帧等于原始值）", -61, pts.last().judged)
    }

    @Test
    fun noSampleTick_holdsFilterAcrossShortGap_andResetsAfterLongGap() {
        RssiBus.clear()
        val eng = engine()
        eng.tick(t0, -61, cleanVehicle())
        // 短断采（口袋遮挡/广播稀疏）：不推点，但保留净化窗，避免掏出后瞬跳。
        eng.tick(t0 + 500, Int.MIN_VALUE, cleanVehicle())
        assertEquals(1, RssiBus.snapshotPoints().size)
        eng.tick(t0 + 1_000, -75, cleanVehicle())
        assertTrue("短断采后 judged 应继续平滑，而不是直接落到 -75",
            RssiBus.snapshotPoints().last().judged > -75)
        // 超过 30s 仍无样本：重建净化窗，下一帧以原始值为起点。
        eng.tick(t0 + 32_000, Int.MIN_VALUE, cleanVehicle())
        eng.tick(t0 + 32_500, -75, cleanVehicle())
        assertEquals(-75, RssiBus.snapshotPoints().last().judged)
    }

    @Test
    fun staleSample_holdsJudgedButDoesNotFakeWavePoints() {
        RssiBus.clear()
        val eng = engine()
        eng.tick(t0, -61, cleanVehicle())
        val before = RssiBus.snapshotPoints().size
        // 广播稀疏：服务把最后样本标记为 stale，判定可保持，但总线不能再造新点。
        eng.tick(t0 + 5_000, -61, cleanVehicle(), GuardEngine.Env(rssiStale = true))
        assertEquals(before, RssiBus.snapshotPoints().size)
    }

    @Test
    fun thresholdsFromStore_drivePresenceAndFilter() {
        val store = InMemoryKeyValueStore()
        store.write(GuardEngine.ENTER_DB_KEY, "-60")
        store.write(GuardEngine.LEAVE_DB_KEY, "-70")
        val eng = GuardEngine(store)
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        // -65 未达到 store 的 enter(-60)，不应解锁（旧默认 -70 会误判靠近）。
        eng.tick(t0, -65, cleanVehicle())
        val t = eng.tick(t0 + 1_600, -65, cleanVehicle())
        assertEquals(Decision.NONE, t.decision)
        assertEquals("阈值应同步进 PresenceState", -60, PresenceState.enterDb)
        assertEquals(-70, PresenceState.exitDb)
    }

    @Test
    fun invalidStoredThresholds_fallBackToOfficialDefaults() {
        val store = InMemoryKeyValueStore()
        store.write(GuardEngine.ENTER_DB_KEY, "abc")
        store.write(GuardEngine.LEAVE_DB_KEY, "-80")
        val eng = GuardEngine(store)
        eng.tick(t0, -50, cleanVehicle())
        assertEquals(-70, PresenceState.enterDb)
        assertEquals(-80, PresenceState.exitDb)
    }

    @Test
    fun switches_persistedToStore() {
        val store = InMemoryKeyValueStore()
        val eng = GuardEngine(store)
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        assertTrue(store.read(GuardEngine.SwitchKeys.AUTO_UNLOCK).toBoolean())
        val read = GuardEngine.SwitchKeys.read(store)
        assertTrue(read.autoUnlock)
        assertFalse(read.autoLock)
    }

    /**
     * ROADMAP A4（审计 #10）：每 tick 只读一次开关（8 键一次快照）+ 一次阈值快照。
     * 计数 store：统计 read() 次数，不做真实读写。
     */
    private class CountingStore : KeyValueStore {
        val readCount = java.util.concurrent.atomic.AtomicInteger()
        val writeCount = java.util.concurrent.atomic.AtomicInteger()
        private val map = LinkedHashMap<String, String>()

        override fun read(key: String): String? {
            readCount.incrementAndGet()
            return map[key]
        }

        override fun write(key: String, value: String?) {
            writeCount.incrementAndGet()
            if (value == null) map.remove(key) else map[key] = value
        }
    }

    @Test
    fun tick_readsSwitchesAndThresholdsOncePerTick() {
        val store = CountingStore()
        val eng = GuardEngine(store)
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        // warm-up tick：消耗构造期/全局单例（PresenceState.bind / PresenceFusion.load）
        // 的一次性读，之后每个 tick 的增量应稳定为 10（8 开关 + 2 阈值）。
        eng.tick(t0, -50, cleanVehicle())
        eng.tick(t0 + 500, -50, cleanVehicle())
        val baseline = store.readCount.get()

        eng.tick(t0 + 1_000, -50, cleanVehicle())
        val afterTick = store.readCount.get()
        eng.tick(t0 + 1_500, -50, cleanVehicle())
        val afterTwo = store.readCount.get()

        assertEquals("每 tick 读 10 次：开关快照 8 键 + 阈值快照 2 键", 10, afterTick - baseline)
        assertEquals("第二个 tick 增量同为 10（缓存复用，无重复读）", 10, afterTwo - afterTick)
        // A4 前每次 tick 为 2×8 + 2×2 = 20 次；收敛后应明显低于 20。
        assertTrue("每 tick 读取次数应收敛到 20 以下", afterTick - baseline < 20)
    }

    @Test
    fun switchesCache_invalidatedOnWrite() {
        val store = InMemoryKeyValueStore()
        val eng = GuardEngine(store)
        eng.tick(t0, -50, cleanVehicle())
        // tick 已建缓存；写开关后 switches() 必须立即反映新值（写入口同步重建缓存）。
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        assertTrue("写入后缓存应立即更新", eng.switches().autoLock)
        assertTrue(store.read(GuardEngine.SwitchKeys.AUTO_LOCK).toBoolean())
    }

    /** 带充电参数的靠近解锁 tick。 */
    private fun tickNearToUnlock(
        eng: GuardEngine,
        v: VehicleSnapshot,
        rssi: Int = -50,
        charging: Boolean = false,
    ): Decision {
        eng.tick(t0, rssi, v, GuardEngine.Env(charging = charging))
        return eng.tick(t0 + 1_600, rssi, v, GuardEngine.Env(charging = charging)).decision
    }
}
