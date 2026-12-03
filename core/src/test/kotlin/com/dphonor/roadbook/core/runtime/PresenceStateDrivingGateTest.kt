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
 * 行驶证据判据（审计 P0-3）验证：只有「车速已知且 >0」才算在行驶。
 *
 * 原判据「gear != P 即行驶，无速度条件」：D 档驻车/等红灯（车速 0）被硬钉成
 * IN_CAR 0.99 → 离车判定被永久压制 → 离车不锁（提案痛点 3B）。
 *
 * 修复后：
 *  - speed>0 → driving=true（行车硬拦截，语义不变）；
 *  - gear=D + speed=0 / speed 未知 → driving=false，不再伪造行驶证据；
 *    真在行车时 MotionGate 的 NOT_PARK / SceneGuard DRIVING 拦截链兜底拦锁。
 */
class PresenceStateDrivingGateTest {

    private val t0 = 1_764_000_000_000L

    @Before
    fun setUp() {
        PresenceFusion.resetState()
    }

    private fun vehicle(
        speed: Int?,
        gear: Gear?,
        locked: Boolean = false,
    ): VehicleSnapshot {
        val doors = Door.entries.associateWith { Field(false, Source.CLOUD, t0) }
        val windows = Window.entries.associateWith { Field(false, Source.CLOUD, t0) }
        return VehicleSnapshot(
            power = Field(PowerState.ON, Source.CLOUD, t0),
            speedKph = Field(speed, Source.CLOUD, t0),
            gear = Field(gear, Source.CLOUD, t0),
            locked = Field(locked, Source.CLOUD, t0),
            doorsOpen = doors,
            windowsOpen = windows,
            trunkOpen = Field(false, Source.CLOUD, t0),
            observedAt = t0,
        )
    }

    /** 挂 D 档但车速 0（等红灯/充电挂 D）：不应判成「人在车内」，离车锁车链不被压制。 */
    @Test
    fun gearD_speedZero_notTreatedAsDriving() {
        val eng = GuardEngine(InMemoryKeyValueStore())
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val v = vehicle(speed = 0, gear = Gear.D, locked = false)

        // 离开证据序列：judged 逐拍降到 -88。
        var at = t0
        var value = -55
        var last: GuardEngine.Tick? = null
        while (value > -88) {
            at += 500
            value = (value - 4).coerceAtMost(-88)
            last = eng.tick(at, value, v.copy(observedAt = at), GuardEngine.Env(motionEvent = true))
        }
        repeat(14) { n ->
            at += 500
            last = eng.tick(at, -88, v.copy(observedAt = at), GuardEngine.Env(motionEvent = true))
        }
        // speed=0：在场层不再判「行驶」（修复点）。但 qinl 安全语义要求只在 P 挡锁车，
        // MotionGate 对 NOT_PARK（D 档）fail-closed 拦截 → 引擎输出 NONE + 拦截原因。
        // 关键断言：
        // 1) 在场判定不再用「车速/挡位显示车辆在行驶」硬钉 IN_CAR；
        // 2) 决策层 NONE 的拦截原因必须是运动门（挡位非 P），而不是在场压制。
        val d = last!!.decision
        assertTrue(
            "D 档驻车(speed=0)不应以'行驶'为由判 IN_CAR（实际 ${last!!.judgment}）",
            last!!.judgment != "车速/挡位显示车辆在行驶",
        )
        if (d == Decision.NONE) {
            assertTrue(
                "NONE 时拦截原因应是运动门 NOT_PARK（实际 blockReason=${last!!.blockReason}）",
                last!!.blockReason.contains("NOT_PARK") || last!!.blockReason.contains("行车") ||
                    last!!.blockReason.contains("拦截"),
            )
        }
    }

    /** 挂 D 档但车速未知：同样不判行驶，离车判定不被压制。 */
    @Test
    fun gearD_speedUnknown_notTreatedAsDriving() {
        val eng = GuardEngine(InMemoryKeyValueStore())
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val v = vehicle(speed = null, gear = Gear.D, locked = false)

        var at = t0
        var value = -55
        var last: GuardEngine.Tick? = null
        while (value > -88) {
            at += 500
            value = (value - 4).coerceAtMost(-88)
            last = eng.tick(at, value, v.copy(observedAt = at), GuardEngine.Env(motionEvent = true))
        }
        repeat(14) { n ->
            at += 500
            last = eng.tick(at, -88, v.copy(observedAt = at), GuardEngine.Env(motionEvent = true))
        }
        // speed 未知：MotionGate fail-closed 可能拦锁（NOT_PARK），但关键断言是
        // 在场层不再用「行驶」压制成 IN_CAR——锁车链是否放行由运动门独立决定。
        assertTrue(
            "speed 未知时不应以'行驶'为由判 IN_CAR（实际 ${last!!.judgment}）",
            last!!.judgment != "车速/挡位显示车辆在行驶",
        )
    }

    /** 车速 >0：行车硬拦截语义保持不变（安全回归）。 */
    @Test
    fun speedPositive_stillTreatedAsDriving() {
        val eng = GuardEngine(InMemoryKeyValueStore())
        eng.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val v = vehicle(speed = 30, gear = Gear.D, locked = false)

        var at = t0
        var value = -55
        var last: GuardEngine.Tick? = null
        while (value > -88) {
            at += 500
            value = (value - 4).coerceAtMost(-88)
            last = eng.tick(at, value, v.copy(observedAt = at), GuardEngine.Env(motionEvent = true))
        }
        repeat(14) { n ->
            at += 500
            last = eng.tick(at, -88, v.copy(observedAt = at), GuardEngine.Env(motionEvent = true))
        }
        assertEquals(
            "车速>0 行车中不应自动锁车",
            Decision.NONE, last!!.decision,
        )
    }
}
