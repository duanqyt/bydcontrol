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
        // 模拟离开：judged 越过 exit(-82)，且给 departure 运动事件满足 OUTSIDE 双证据，
        // 离开滞回保持满 3s 后触发锁车。
        eng.tick(t0, -55, cleanVehicle(), GuardEngine.Env(motionEvent = true))
        eng.tick(t0 + 4_000, -85, cleanVehicle(), GuardEngine.Env(motionEvent = true))
        val t = eng.tick(t0 + 8_000, -85, cleanVehicle(), GuardEngine.Env(motionEvent = true))
        assertEquals(Decision.LOCK, t.decision)
    }

    @Test
    fun lossOfSignal_5min_cloudFallback_producesLock() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        eng.setSwitch(GuardEngine.SwitchKeys.CLOUD_FALLBACK, true)
        // 先建立样本（有效 RSSI），再断链超 5min。
        eng.tick(t0, -55, cleanVehicle())
        // 断链：tick 用 Int.MIN_VALUE，且时间超过 LOSS_LOCK_MS。
        val t = eng.tick(t0 + GuardEngine.LOSS_LOCK_MS + 1_000, Int.MIN_VALUE, cleanVehicle())
        assertEquals(Decision.LOCK, t.decision)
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
    fun lockRecheck_afterLock_whenUnconfirmed() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        // 模拟一次成功锁车（建立 lastLockAt）。
        eng.reportLockOk(t0)
        // 5s 后车况未确认 locked → 补发复核。
        val t = eng.tick(t0 + 6_000, -70, cleanVehicle(locked = false))
        assertEquals(Decision.LOCK_RECHECK, t.decision)
    }

    @Test
    fun lockRecheck_skipped_whenLockedConfirmed() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        eng.reportLockOk(t0)
        // 车况已确认 locked → 不复核。
        val t = eng.tick(t0 + 6_000, -70, cleanVehicle(locked = true))
        assertEquals(Decision.NONE, t.decision)
    }

    @Test
    fun autoCloseWindows_onLock_producesLockCloseWindows() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_CLOSE_WINDOWS_ON_LOCK, true)
        // 离开 + 车窗开着 → 锁车伴随关窗（窗开不拦锁车，先关窗再锁）。
        eng.tick(t0, -55, cleanVehicle(windowsOpen = true), GuardEngine.Env(motionEvent = true))
        eng.tick(t0 + 4_000, -85, cleanVehicle(windowsOpen = true), GuardEngine.Env(motionEvent = true))
        val t = eng.tick(t0 + 8_000, -85, cleanVehicle(windowsOpen = true),
            GuardEngine.Env(motionEvent = true))
        assertEquals(Decision.LOCK_CLOSE_WINDOWS, t.decision)
    }

    @Test
    fun flameoutOnLock_producesLockFlameout() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        eng.setSwitch(GuardEngine.SwitchKeys.FLAMEOUT_ON_LOCK, true)
        // 离开 + 车已下电 + 无车窗问题 → 锁车伴随熄火。
        eng.tick(t0, -55, cleanVehicle(), GuardEngine.Env(motionEvent = true))
        eng.tick(t0 + 4_000, -85, cleanVehicle(), GuardEngine.Env(motionEvent = true))
        val t = eng.tick(t0 + 8_000, -85, cleanVehicle(), GuardEngine.Env(motionEvent = true))
        assertEquals(Decision.LOCK_FLAMEOUT, t.decision)
    }

    @Test
    fun driving_blocksAutoLock() {
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        // 行车（车速>0）→ 在场判 IN_CAR，不触发离开锁车。
        eng.tick(t0, -55, cleanVehicle(speed = 30, gear = Gear.D), GuardEngine.Env(motionEvent = true))
        eng.tick(t0 + 4_000, -85, cleanVehicle(speed = 30, gear = Gear.D), GuardEngine.Env(motionEvent = true))
        val t = eng.tick(t0 + 8_000, -85, cleanVehicle(speed = 30, gear = Gear.D),
            GuardEngine.Env(motionEvent = true))
        assertEquals("行车中不应自动锁车", Decision.NONE, t.decision)
    }

    @Test
    fun tempPark_blocksLock_butAllowsUnlock() {
        // 临时下车：离开也不锁车。
        val eng = engine()
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        eng.setSwitch(GuardEngine.SwitchKeys.TEMP_PARK, true)
        eng.tick(t0, -55, cleanVehicle(), GuardEngine.Env(motionEvent = true))
        eng.tick(t0 + 4_000, -85, cleanVehicle(), GuardEngine.Env(motionEvent = true))
        val leave = eng.tick(t0 + 8_000, -85, cleanVehicle(), GuardEngine.Env(motionEvent = true))
        assertEquals(Decision.NONE, leave.decision)

        // 但靠近仍解锁（临时下车只拦锁车/熄火）。
        val eng2 = engine()
        eng2.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        eng2.setSwitch(GuardEngine.SwitchKeys.TEMP_PARK, true)
        val near = tickNearToUnlock(eng2, cleanVehicle())
        assertEquals(Decision.UNLOCK, near)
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
        eng.tick(t0, -55, v, GuardEngine.Env(motionEvent = true))
        eng.tick(t0 + 4_000, -85, v, GuardEngine.Env(motionEvent = true))
        val t = eng.tick(t0 + 8_000, -85, v, GuardEngine.Env(motionEvent = true))
        assertEquals(Decision.NONE, t.decision)
        assertTrue("应记录门拦截原因", t.blockReason.isNotEmpty())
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
    fun switches_persistedToStore() {
        val store = InMemoryKeyValueStore()
        val eng = GuardEngine(store)
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        assertTrue(store.read(GuardEngine.SwitchKeys.AUTO_UNLOCK).toBoolean())
        val read = GuardEngine.SwitchKeys.read(store)
        assertTrue(read.autoUnlock)
        assertFalse(read.autoLock)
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
