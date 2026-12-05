package com.dphonor.roadbook.core.regression

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import com.dphonor.roadbook.core.runtime.GuardEngine
import com.dphonor.roadbook.core.runtime.InMemoryKeyValueStore
import com.dphonor.roadbook.core.runtime.presence.MotionGate
import com.dphonor.roadbook.core.runtime.presence.PresenceFusion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * F9 回归矩阵 · core 层补充：行车/unknown 的双层断言（MotionGate + SceneGuard），
 * 与 testing 模块的场景矩阵共用语义口径，但不依赖 testing 模块（core 模块自身可跑）。
 *
 * 注意：本文件是「只新增回归测试文件」约束下的新文件；已有 core 测试一律不改。
 */
class GuardEngineRegressionMatrixTest {

    private val t0 = 1_764_000_000_000L

    @Before
    fun resetSingletons() {
        PresenceFusion.resetState()
    }

    private fun driving(speed: Int = 6, gear: Gear = Gear.P): VehicleSnapshot {
        val at = t0
        return VehicleSnapshot(
            // 行车证据必须保留（power=OFF 会把 parkedByEngineOff 置真并压制 driving 判定）。
            power = Field(PowerState.ON, Source.CLOUD, at),
            speedKph = Field(speed, Source.CLOUD, at),
            gear = Field(gear, Source.CLOUD, at),
            locked = Field(true, Source.CLOUD, at),
            doorsOpen = Door.entries.associateWith { Field(false, Source.CLOUD, at) },
            windowsOpen = Window.entries.associateWith { Field(false, Source.CLOUD, at) },
            trunkOpen = Field(false, Source.CLOUD, at),
            observedAt = at,
        )
    }

    @Test
    fun motionGate_drivingSpeed_blocks() {
        val c = MotionGate.check(driving())
        assertFalse(c.allow)
        assertEquals(MotionGate.State.DRIVING, c.state)
    }

    @Test
    fun motionGate_gearD_blocks() {
        val c = MotionGate.check(driving(gear = Gear.D, speed = 0))
        assertFalse(c.allow)
        assertEquals(MotionGate.State.NOT_PARK, c.state)
    }

    @Test
    fun sceneGuard_driving_lockBlocked_relaxedOrNot() {
        val sg = com.dphonor.roadbook.core.runtime.presence.SceneGuard()
        val input = com.dphonor.roadbook.core.runtime.presence.SceneGuard.Input(
            charging = false,
            tempPaused = false,
            vehicle = driving(),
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
        )
        val d = sg.decide(false, input)
        assertFalse("行车中 SceneGuard 拦锁车", d.allow)
        assertEquals(
            com.dphonor.roadbook.core.runtime.presence.SceneGuard.BlockReason.DRIVING,
            d.reason,
        )
    }

    @Test
    fun guardEngine_driving_neverLockFamily() {
        val eng = GuardEngine(InMemoryKeyValueStore())
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val snap = driving(gear = Gear.D, speed = 0, )
        var value = -55
        var anyLock = false
        while (value > -88) {
            value = (value - 4).coerceAtLeast(-88)
            anyLock = anyLock || eng.tick(
                t0, value, snap, GuardEngine.Env(motionEvent = true),
            ).decision.isLockFamily()
        }
        repeat(14) {
            anyLock = anyLock || eng.tick(
                t0, value, snap, GuardEngine.Env(motionEvent = true),
            ).decision.isLockFamily()
        }
        assertFalse("D 档行车中不应出现锁车族决策", anyLock)
    }

    @Test
    fun guardEngine_unknown_failClosedForLock() {
        val eng = GuardEngine(InMemoryKeyValueStore())
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val at = t0
        val unknown = VehicleSnapshot(
            power = Field(null as PowerState?, Source.CLOUD, at),
            speedKph = Field(null as Int?, Source.CLOUD, at),
            gear = Field(Gear.UNKNOWN, Source.CLOUD, at),
            locked = Field(null as Boolean?, Source.CLOUD, at),
            doorsOpen = Door.entries.associateWith { Field(null as Boolean?, Source.CLOUD, at) },
            windowsOpen = Window.entries.associateWith { Field(null as Boolean?, Source.CLOUD, at) },
            trunkOpen = Field(null as Boolean?, Source.CLOUD, at),
            observedAt = at,
        )
        var value = -55
        var anyLock = false
        while (value > -88) {
            value = (value - 4).coerceAtLeast(-88)
            anyLock = anyLock || eng.tick(
                t0, value, unknown, GuardEngine.Env(motionEvent = true),
            ).decision == GuardEngine.Decision.LOCK
        }
        repeat(14) {
            anyLock = anyLock || eng.tick(
                t0, value, unknown, GuardEngine.Env(motionEvent = true),
            ).decision == GuardEngine.Decision.LOCK
        }
        assertFalse("unknown 车况自动锁必须 fail-closed", anyLock)
    }

    @Test
    fun quietWindow_newEngineInstance_sameStore_forcesNone() {
        // 服务重启口径：同一份 store（guard prefs），新引擎实例。
        val store = InMemoryKeyValueStore()
        val first = GuardEngine(store)
        first.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, true)
        // 模拟杀进程：first 不再使用，重建。
        val second = GuardEngine(store)
        val quiet = GuardEngine.Env(quietUntil = t0 + 10_000L)
        val snap = driving(speed = 0, gear = Gear.P).copy(
            power = Field(PowerState.OFF, Source.CLOUD, t0),
        )
        val during = second.tick(t0 + 1_600, -50, snap, quiet)
        assertEquals(GuardEngine.Decision.NONE, during.decision)
        assertEquals("服务重启静默期", during.judgment)
    }

    private fun GuardEngine.Decision.isLockFamily(): Boolean = this == GuardEngine.Decision.LOCK ||
        this == GuardEngine.Decision.LOCK_RECHECK ||
        this == GuardEngine.Decision.CLOUD_LOCK ||
        this == GuardEngine.Decision.LOCK_CLOSE_WINDOWS ||
        this == GuardEngine.Decision.LOCK_FLAMEOUT
}
