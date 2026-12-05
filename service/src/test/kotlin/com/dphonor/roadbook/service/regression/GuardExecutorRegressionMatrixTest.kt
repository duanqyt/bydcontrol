package com.dphonor.roadbook.service.regression

import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.Confirmation
import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import com.dphonor.roadbook.core.runtime.ActionFeedback
import com.dphonor.roadbook.core.runtime.GuardActionGate
import com.dphonor.roadbook.core.runtime.InMemoryKeyValueStore
import com.dphonor.roadbook.core.runtime.presence.RssiBus
import com.dphonor.roadbook.core.runtime.presence.SceneGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * F9 回归矩阵 · service 层补充：执行器（GuardActionExecutor）在
 * 「充电中锁车放行」「行车拦截」「重启静默期不下发」三个场景的链级断言。
 *
 * service 层口径（与 testing 模块的引擎层断言互补）：
 *  - 引擎决策 ≠ 执行：引擎输出 LOCK 只代表判定通过，执行链还会过
 *    [GuardActionGate]（SceneGuard + MotionGate + CloudControlSafety）兜底；
 *  - 充电中（手机未充电、pauseWhenCharging=false）锁车链执行应放行并发 LOCK 帧；
 *  - 行车中（gear=D / speed>5）拦截链必须挡下（不允许发任何帧）。
 *
 * 本文件只新增，不改 service 既有测试。
 */
class GuardExecutorRegressionMatrixTest {

    private val guard = SceneGuard()

    @Before
    fun clearRssiBusBefore() {
        RssiBus.clear()
    }

    @After
    fun clearRssiBusAfter() {
        RssiBus.clear()
    }

    private class VehicleState(
        var locked: Boolean = false,
        var charging: Boolean = false,
        var speed: Int = 0,
        var gear: Gear = Gear.P,
    ) {
        fun snapshot(): VehicleSnapshot {
            val at = System.currentTimeMillis()
            return VehicleSnapshot(
                power = Field(PowerState.OFF, Source.CLOUD, at),
                speedKph = Field(speed, Source.CLOUD, at),
                gear = Field(gear, Source.CLOUD, at),
                locked = Field(locked, Source.CLOUD, at),
                charging = Field(charging, Source.CLOUD, at),
                doorsOpen = Door.entries.associateWith { Field(false, Source.CLOUD, at) },
                windowsOpen = Window.entries.associateWith { Field(false, Source.CLOUD, at) },
                trunkOpen = Field(false, Source.CLOUD, at),
                observedAt = at,
                sampleAt = at,
            )
        }
    }

    private class RecordingSender(
        private val state: VehicleState,
    ) : com.dphonor.roadbook.service.GuardActionExecutor.Sender {
        val bleActions = ArrayList<ActionId>()
        val cloudActions = ArrayList<ActionId>()

        override suspend fun sendBle(action: ActionId): CommandResult {
            bleActions += action
            when (action) {
                ActionId.LOCK -> state.locked = true
                ActionId.UNLOCK -> state.locked = false
                else -> Unit
            }
            return CommandResult.Confirmed(
                requestId = "r",
                channel = Channel.BLE,
                by = Confirmation.STATE_0X3D,
                latencyMs = 30L,
            )
        }

        override suspend fun sendCloud(action: ActionId): CommandResult {
            cloudActions += action
            return CommandResult.Confirmed(
                requestId = "r",
                channel = Channel.CLOUD,
                by = Confirmation.CLOUD_RESULT,
                latencyMs = 30L,
            )
        }
    }

    private fun executor(sender: RecordingSender, state: VehicleState) =
        com.dphonor.roadbook.service.GuardActionExecutor(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            sceneGuard = guard,
            feedback = ActionFeedback(InMemoryKeyValueStore()),
            sender = sender,
            snapshotProvider = { state.snapshot() },
            verifyTimeoutMs = 1_500L,
            verifyPollMs = 20L,
        )

    private suspend fun waitFor(feedback: ActionFeedback) {
        for (i in 0 until 400) {
            val e = feedback.entries.firstOrNull()
            if (e != null && !e.pending) return
            delay(10)
        }
    }

    @Test
    fun chargingCar_pauseSwitchOff_lockExecutes() = runBlocking {
        val state = VehicleState(locked = false, charging = true)
        val sender = RecordingSender(state)
        val feedback = ActionFeedback(InMemoryKeyValueStore())
        val ex = com.dphonor.roadbook.service.GuardActionExecutor(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            sceneGuard = guard,
            feedback = feedback,
            sender = sender,
            snapshotProvider = { state.snapshot() },
            verifyTimeoutMs = 1_500L,
            verifyPollMs = 20L,
        )
        ex.execute(
            chain = GuardActionGate.Chain.LEAVE_LOCK,
            snapshot = state.snapshot(),
            now = System.currentTimeMillis(),
            lastRssi = -88,
            charging = false, // 手机未充电：充电暂停层不生效
            tempPaused = false,
            tempPark = false,
            cloudFallback = false,
            outsidePresence = true,
        )
        waitFor(feedback)
        assertEquals(
            "充电中（手机未充电、充电暂停开关关）：锁车帧应发出",
            listOf(ActionId.LOCK),
            sender.bleActions,
        )
        val entry = feedback.entries.first()
        assertTrue(entry.ok)
    }

    @Test
    fun drivingGearD_lockBlocked_noFrameSent() = runBlocking {
        val state = VehicleState(locked = false, gear = Gear.D, speed = 0)
        val sender = RecordingSender(state)
        val feedback = ActionFeedback(InMemoryKeyValueStore())
        val ex = com.dphonor.roadbook.service.GuardActionExecutor(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            sceneGuard = guard,
            feedback = feedback,
            sender = sender,
            snapshotProvider = { state.snapshot() },
            verifyTimeoutMs = 1_500L,
            verifyPollMs = 20L,
        )
        ex.execute(
            chain = GuardActionGate.Chain.LEAVE_LOCK,
            snapshot = state.snapshot(),
            now = System.currentTimeMillis(),
            lastRssi = -88,
            charging = false,
            tempPaused = false,
            tempPark = false,
            cloudFallback = false,
            outsidePresence = true,
        )
        waitFor(feedback)
        assertEquals(
            "D 档行车中不应发任何锁车帧",
            0,
            sender.bleActions.size,
        )
        val entry = feedback.entries.first()
        assertFalse(entry.ok)
        assertTrue(
            "拦截详情应记录原因：${entry.detail}",
            entry.detail.contains("拦截"),
        )
    }

    @Test
    fun drivingSpeed_blockLockAndUnlock_noFrameSent() = runBlocking {
        val state = VehicleState(locked = false, speed = 6, gear = Gear.P)
        val sender = RecordingSender(state)
        val feedback = ActionFeedback(InMemoryKeyValueStore())
        val ex = com.dphonor.roadbook.service.GuardActionExecutor(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            sceneGuard = guard,
            feedback = feedback,
            sender = sender,
            snapshotProvider = { state.snapshot() },
            verifyTimeoutMs = 1_500L,
            verifyPollMs = 20L,
        )
        // 锁车链。
        ex.execute(
            chain = GuardActionGate.Chain.LEAVE_LOCK,
            snapshot = state.snapshot(),
            now = System.currentTimeMillis(),
            lastRssi = -88,
            charging = false,
            tempPaused = false,
            tempPark = false,
            cloudFallback = false,
        )
        // 解锁链。
        ex.execute(
            chain = GuardActionGate.Chain.APPROACH_UNLOCK,
            snapshot = state.snapshot(),
            now = System.currentTimeMillis(),
            lastRssi = -50,
            charging = false,
            tempPaused = false,
            tempPark = false,
            cloudFallback = false,
        )
        waitFor(feedback)
        assertEquals("行车中（speed>5）两条链都不应发帧", 0, sender.bleActions.size)
        assertEquals(2, feedback.entries.size)
        assertTrue(feedback.entries.all { !it.ok })
    }

    @Test
    fun tempPark_lockChainBlocked_unlockChainAllowed() = runBlocking {
        // TEMP_AWAY（临时下车）：锁车链拦截（GuardActionGate.tempPark=true），
        // 解锁链放行（SceneGuard 语义：tempPark 只拦锁车方向）。
        val state = VehicleState(locked = false)
        val sender = RecordingSender(state)
        val feedback = ActionFeedback(InMemoryKeyValueStore())
        val ex = com.dphonor.roadbook.service.GuardActionExecutor(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            sceneGuard = guard,
            feedback = feedback,
            sender = sender,
            snapshotProvider = { state.snapshot() },
            verifyTimeoutMs = 1_500L,
            verifyPollMs = 20L,
        )
        ex.execute(
            chain = GuardActionGate.Chain.LEAVE_LOCK,
            snapshot = state.snapshot(),
            now = System.currentTimeMillis(),
            lastRssi = -88,
            charging = false,
            tempPaused = false,
            tempPark = true,
            cloudFallback = false,
        )
        waitFor(feedback)
        assertEquals("TEMP_AWAY 拦锁车：不应发帧", 0, sender.bleActions.size)
        val entry = feedback.entries.first()
        assertFalse(entry.ok)
    }
}
