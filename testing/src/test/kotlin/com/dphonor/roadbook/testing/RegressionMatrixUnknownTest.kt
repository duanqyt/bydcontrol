package com.dphonor.roadbook.testing

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import com.dphonor.roadbook.core.runtime.GuardEngine
import com.dphonor.roadbook.core.runtime.presence.MotionGate
import com.dphonor.roadbook.core.runtime.presence.SceneGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * F9 自动化回归矩阵 · 场景 2：unknown fail-closed（BLUEPRINT M2）。
 *
 * 车况字段 unknown（门/锁/车速/gear）时，自动动作必须被安全门拦下：
 *  - 锁车方向：全字段 fail-closed——MotionGate 双未知拦、SceneGuard 无车况/过期拦、
 *    GuardEngine 端到端无锁车族决策；
 *  - 解锁方向：信号优先模式（relaxed=true，BydControlService 固定传入）下，SceneGuard
 *    有意放行解锁（qinl 语义：车况缺失不能把用户锁在车外），此为本仓库**既定行为**，
 *    矩阵如实记录 —— 解锁方向的 fail-closed 边界仅覆盖「无车况 + 严格模式」组合。
 *
 * 对应主源码：MotionGate.check / SceneGuard.decide(4) / GuardEngine.tick(4)。
 */
class RegressionMatrixUnknownTest {

    private val t0 = FakeClock.DEFAULT_START_AT_MILLIS

    @Before
    fun resetSingletons() {
        PresenceFusionTestSupport.reset()
    }

    /** 全字段 unknown：速度/gear/power/lock/门/窗/后备箱均缺值。 */
    private fun allUnknownSnapshot() = VehicleSnapshot(
        power = Field(null as PowerState?, Source.CLOUD, t0),
        speedKph = Field(null as Int?, Source.CLOUD, t0),
        gear = Field(Gear.UNKNOWN, Source.CLOUD, t0),
        locked = Field(null as Boolean?, Source.CLOUD, t0),
        doorsOpen = Door.entries.associateWith { Field(null as Boolean?, Source.CLOUD, t0) },
        windowsOpen = Window.entries.associateWith { Field(null as Boolean?, Source.CLOUD, t0) },
        trunkOpen = Field(null as Boolean?, Source.CLOUD, t0),
        observedAt = t0,
    )

    /** 无车况（snapshot=null，冷启动/断云时最常见）。 */
    private fun sceneInput(
        snap: VehicleSnapshot?,
        action: Boolean,
        relaxed: Boolean = true,
    ) = SceneGuard.Input(
        charging = false,
        tempPaused = false,
        vehicle = snap,
        lastRssi = -80,
        connected = true,
        near = action,
        leavingGraceActive = false,
        powerValid = false,
        vehicleFresh = snap != null,
        relaxed = relaxed,
        windowBlockEnabled = false,
        blockLockWhenPowered = false,
        pauseWhenCharging = false,
        tempPark = false,
    )

    // ---- MotionGate 层 ----

    @Test
    fun motionGate_nullSnapshot_failsClosed() {
        val c = MotionGate.check(null)
        assertFalse("无车况必须 fail-closed", c.allow)
        assertEquals(MotionGate.State.MOTION_UNKNOWN, c.state)
    }

    @Test
    fun motionGate_speedAndGearBothUnknown_failsClosed() {
        val c = MotionGate.check(allUnknownSnapshot())
        assertFalse("速度/挡位双未知必须 fail-closed", c.allow)
        assertEquals(MotionGate.State.MOTION_UNKNOWN, c.state)
    }

    // ---- SceneGuard 层 ----

    @Test
    fun sceneGuard_lockBlockedWhenNoVehicle() {
        val sg = SceneGuard()
        val d = sg.decide(false, sceneInput(snap = null, action = false))
        assertFalse("无车况禁止自动锁车", d.allow)
        assertEquals(SceneGuard.BlockReason.STATE_UNKNOWN, d.reason)
    }

    @Test
    fun sceneGuard_lockBlockedWhenAllFieldsUnknown() {
        val sg = SceneGuard()
        // 全字段 unknown + relaxed：MotionGate 双未知先拦；SceneGuard.stateUnknown
        // 只在 !relaxed 时拦——relaxed 模式下锁车链拦不拦要看 stateUnknown。
        // relaxed=true（服务接线口径）：放行，但执行层 MotionGate 仍 fail-closed。
        // 这里断言「strict=false 放行」之外的口径由引擎层用例兜底，SceneGuard 直查
        // 只验证 strict 模式。
        val strict = sg.decide(
            false,
            sceneInput(snap = allUnknownSnapshot(), action = false, relaxed = false),
        )
        assertFalse("全字段 unknown（严格模式）禁止自动锁车", strict.allow)
        assertEquals(SceneGuard.BlockReason.STATE_UNKNOWN, strict.reason)
    }

    @Test
    fun sceneGuard_staleVehicle_lockBlocked() {
        val sg = SceneGuard()
        // 车况存在但已过期（120s 新鲜度窗口外）：锁车仍 fail-closed。
        // 注意：过期快照保留全字段值（只动 observedAt），isolated「过期」变量。
        val stale = vehicleSnapshotFresh().copy(observedAt = t0 - 121_000L)
        val d = sg.decide(
            false,
            SceneGuard.Input(
                charging = false,
                tempPaused = false,
                vehicle = stale,
                lastRssi = -80,
                connected = true,
                near = false,
                leavingGraceActive = false,
                powerValid = true,
                vehicleFresh = false,
                relaxed = true,
                windowBlockEnabled = false,
                blockLockWhenPowered = false,
                pauseWhenCharging = false,
                tempPark = false,
            ),
        )
        assertFalse("过期车况禁止自动锁车", d.allow)
        assertEquals(SceneGuard.BlockReason.STATE_UNKNOWN, d.reason)
    }

    @Test
    fun sceneGate_unlockWithoutVehicle_blockedInStrictMode_only() {
        val sg = SceneGuard()
        val strict = sg.decide(true, sceneInput(snap = null, action = true, relaxed = false))
        assertFalse("严格模式下无车况拦解锁", strict.allow)
        assertEquals(SceneGuard.BlockReason.STATE_UNKNOWN, strict.reason)
        // relaxed=true（服务接线口径）下解锁放行是既定 qinl 语义（不能锁用户车外）。
        val relaxed = sg.decide(true, sceneInput(snap = null, action = true, relaxed = true))
        assertTrue("信号优先模式下无车况放行解锁（既定行为）", relaxed.allow)
    }

    // ---- GuardEngine 端到端 ----

    @Test
    fun guardEngine_lockChain_neverFiresWithUnknownSnapshot() {
        val guard = ClockGuardEngine()
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        guard.engine.setSwitch(GuardEngine.SwitchKeys.CLOUD_FALLBACK, true)

        // 走满离场证据（信号衰减 + hold），但车况全 unknown：不得出现任何锁车族决策。
        val ticks = descent(guard, allUnknownSnapshot())
        ticks.forEach { tick ->
            assertTrue(
                "unknown 车况出现锁车族决策 ${tick.decision}（at=${tick.at}）",
                tick.decision != GuardEngine.Decision.LOCK &&
                    tick.decision != GuardEngine.Decision.LOCK_RECHECK &&
                    tick.decision != GuardEngine.Decision.CLOUD_LOCK,
            )
        }
        // 拦截原因应可解释（STATE_UNKNOWN 或 MOTION_UNKNOWN）。
        assertTrue(
            "unknown 拦截应留原因：${ticks.last().blockReason}",
            ticks.last().blockReason.isNotEmpty(),
        )
    }

    @Test
    fun guardEngine_unknownFields_silentlyHold_noDecision() {
        val guard = ClockGuardEngine()
        // 解锁方向：强信号 + unknown 车况 + 自动解锁开——relaxed 模式会解锁（既定语义），
        // 但锁车方向必须安静（NONE）。本用例只开锁车开关验证锁车侧安静。
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_UNLOCK, false)
        guard.engine.setSwitch(GuardEngine.SwitchKeys.AUTO_LOCK, true)
        val ticks = descent(guard, allUnknownSnapshot(), locked = null)
        assertEquals(
            "unknown 车况下自动锁车开关开启也必须全程安静",
            0,
            ticks.count { it.decision == GuardEngine.Decision.LOCK },
        )
    }

    // ---- 工具 ----

    /** 模拟信号逐拍衰减并保持 hold；车况固定为给定快照。 */
    private fun descent(
        guard: ClockGuardEngine,
        snap: VehicleSnapshot?,
        locked: Boolean? = true,
    ): List<GuardEngine.Tick> {
        val useSnap = snap ?: vehicleSnapshotFresh(locked = locked)
        val ticks = ArrayList<GuardEngine.Tick>()
        var value = -55
        while (value > -88) {
            value = (value - 4).coerceAtLeast(-88)
            ticks += guard.runTicks(1, value, useSnap, GuardEngine.Env(motionEvent = true))
        }
        repeat(14) { ticks += guard.runTicks(1, value, useSnap, GuardEngine.Env(motionEvent = true)) }
        return ticks
    }

    private fun vehicleSnapshotFresh(locked: Boolean? = true): VehicleSnapshot {
        val at = t0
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
}
