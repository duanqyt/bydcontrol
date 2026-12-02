package com.dphonor.roadbook.service

import com.dphonor.roadbook.core.domain.Confirmation
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.Channel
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
 * [GuardActionExecutor] 拦截链 + 串行安全链 + 复核记录单测（阶段 3）。
 *
 * 重点覆盖：
 *  - 锁车+关窗必须先锁车、锁车复核通过后才关窗；
 *  - 锁车未确认时立即断路，绝不继续熄火；
 *  - BLE 只回 Sent 但车况复核通过，同样算成功。
 */
class GuardActionExecutorTest {

    private val guard = SceneGuard()

    @Before
    fun clearRssiBusBefore() {
        RssiBus.clear()
    }

    @After
    fun clearRssiBusAfter() {
        RssiBus.clear()
    }

    /** 测试用可变化的车辆状态：发帧后由假 Sender 改写，快照每次按时钟重新生成。 */
    private class VehicleState(
        var locked: Boolean = false,
        var windowsOpen: Boolean = false,
        var poweredOn: Boolean = false,
    ) {
        fun snapshot(): VehicleSnapshot {
            val at = System.currentTimeMillis()
            val doors = Door.entries.associateWith { Field(false, Source.CLOUD, at) }
            val windows = Window.entries.associateWith { Field(windowsOpen, Source.CLOUD, at) }
            return VehicleSnapshot(
                power = Field(
                    if (poweredOn) PowerState.ON else PowerState.OFF,
                    Source.CLOUD, at,
                ),
                speedKph = Field(0, Source.CLOUD, at),
                gear = Field(Gear.P, Source.CLOUD, at),
                locked = Field(locked, Source.CLOUD, at),
                doorsOpen = doors,
                windowsOpen = windows,
                trunkOpen = Field(false, Source.CLOUD, at),
                observedAt = at,
                sampleAt = at,
            )
        }
    }

    /** 假 Sender：记录动作顺序，并把动作效果写回 [VehicleState]。 */
    private class EffectSender(
        private val state: VehicleState,
        /** false 时模拟“发了锁车但车没锁上”，用于验证断路。 */
        var lockHasEffect: Boolean = true,
        /** 返回类型可替换（Confirmed / Sent / Failed）。 */
        var reply: (ActionId) -> CommandResult = {
            CommandResult.Confirmed("r", Channel.BLE, Confirmation.STATE_0X3D, 50)
        },
    ) : GuardActionExecutor.Sender {
        val bleActions = ArrayList<ActionId>()
        val cloudActions = ArrayList<ActionId>()

        override suspend fun sendBle(action: ActionId): CommandResult {
            bleActions += action
            apply(action)
            return reply(action)
        }

        override suspend fun sendCloud(action: ActionId): CommandResult {
            cloudActions += action
            apply(action)
            return reply(action)
        }

        private fun apply(action: ActionId) {
            when (action) {
                ActionId.LOCK -> if (lockHasEffect) state.locked = true
                ActionId.UNLOCK -> state.locked = false
                ActionId.WINDOWS_CLOSE -> state.windowsOpen = false
                ActionId.ENGINE_STOP -> state.poweredOn = false
                else -> Unit
            }
        }
    }

    private fun executor(
        sender: GuardActionExecutor.Sender,
        state: VehicleState,
        verifyTimeoutMs: Long = 1_500L,
    ): Pair<GuardActionExecutor, ActionFeedback> {
        val feedback = ActionFeedback(InMemoryKeyValueStore())
        val ex = GuardActionExecutor(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            sceneGuard = guard,
            feedback = feedback,
            sender = sender,
            snapshotProvider = { state.snapshot() },
            verifyTimeoutMs = verifyTimeoutMs,
            verifyPollMs = 20L,
        )
        return ex to feedback
    }

    @Test
    fun lockCloseWindows_locksFirst_thenClosesWindowsAfterVerification() = runBlocking {
        val state = VehicleState(locked = false, windowsOpen = true)
        val sender = EffectSender(state)
        val (ex, feedback) = executor(sender, state)

        ex.execute(
            chain = GuardActionGate.Chain.LOCK_CLOSE_WINDOWS,
            snapshot = state.snapshot(),
            now = System.currentTimeMillis(),
            lastRssi = -80,
            charging = false,
            tempPaused = false,
            tempPark = false,
            cloudFallback = false,
        )
        waitFor(feedback)

        assertEquals(
            "必须先 LOCK 再 WINDOWS_CLOSE，不能互相替换",
            listOf(ActionId.LOCK, ActionId.WINDOWS_CLOSE),
            sender.bleActions,
        )
        val entry = feedback.entries.first()
        assertTrue("锁车+关窗复核通过应算成功", entry.ok)
        assertTrue("成功详情应写明已确认", entry.detail.startsWith("已确认"))
        assertTrue(entry.verifiedLock)
        assertFalse(entry.pending)
    }

    @Test
    fun lockFailure_stopsBeforeFlameout() = runBlocking {
        val state = VehicleState(locked = false, poweredOn = true)
        // 发了 LOCK 但车没锁上：复核矛盾 → 必须停止，不能继续发 0x09。
        val sender = EffectSender(state, lockHasEffect = false)
        val (ex, feedback) = executor(sender, state)

        ex.execute(
            chain = GuardActionGate.Chain.LOCK_FLAMEOUT,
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

        assertEquals("只应发出锁车帧", listOf(ActionId.LOCK), sender.bleActions)
        assertFalse("锁车未确认时不应发熄火帧", sender.bleActions.contains(ActionId.ENGINE_STOP))
        val entry = feedback.entries.first()
        assertFalse(entry.ok)
        assertTrue("应明确记录已停止熄火：${entry.detail}",
            entry.detail.contains("锁车未确认，已停止熄火"))
        assertFalse(entry.verifiedPowerOff)
    }

    @Test
    fun sentButVerified_countsAsSuccess() = runBlocking {
        val state = VehicleState(locked = false)
        val sender = EffectSender(state) { action ->
            CommandResult.Sent("r", Channel.BLE, 30)
        }
        val (ex, feedback) = executor(sender, state)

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
        waitFor(feedback)

        val entry = feedback.entries.first()
        assertTrue("BLE 返回 Sent 但车况复核通过也算成功", entry.ok)
        assertTrue("详情应说明复核通过：${entry.detail}", entry.detail.contains("复核通过"))
        assertTrue(entry.verifiedLock)
    }

    @Test
    fun lockFlameout_verifiesLock_rerunsIgnitionGate_thenStopsEngine() = runBlocking {
        val state = VehicleState(locked = false, poweredOn = true)
        val sender = EffectSender(state)
        val (ex, feedback) = executor(sender, state)

        ex.execute(
            chain = GuardActionGate.Chain.LOCK_FLAMEOUT,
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
            listOf(ActionId.LOCK, ActionId.ENGINE_STOP),
            sender.bleActions,
        )
        val entry = feedback.entries.first()
        assertTrue(entry.ok)
        assertTrue(entry.detail.contains("熄火已确认"))
        assertTrue(entry.verifiedLock)
        assertTrue(entry.verifiedPowerOff)
    }

    @Test
    fun blockedChain_doesNotSend_recordsBlock() = runBlocking {
        val state = VehicleState(locked = false)
        val doors = Door.entries.associateWith { Field(true, Source.CLOUD, System.currentTimeMillis()) }
        val openDoor = state.snapshot().copy(doorsOpen = doors)
        val sender = EffectSender(state)
        val (ex, feedback) = executor(sender, state)

        ex.execute(
            chain = GuardActionGate.Chain.LEAVE_LOCK,
            snapshot = openDoor,
            now = System.currentTimeMillis(),
            lastRssi = -80,
            charging = false,
            tempPaused = false,
            tempPark = false,
            cloudFallback = false,
        )
        assertEquals("拦截时不应发帧", 0, sender.bleActions.size)
        val last = feedback.entries.firstOrNull()
        assertTrue("拦截应记录一条失败动作", last != null)
        assertFalse(last!!.ok)
        assertTrue("记录应含拦截原因", last.detail.contains("拦截") || last.note.contains("拦截"))
    }

    @Test
    fun tempPaused_blocksBeforeSend() = runBlocking {
        val state = VehicleState(locked = false)
        val sender = EffectSender(state)
        val (ex, _) = executor(sender, state)
        ex.execute(
            chain = GuardActionGate.Chain.APPROACH_UNLOCK,
            snapshot = state.snapshot(),
            now = System.currentTimeMillis(),
            lastRssi = -50,
            charging = false,
            tempPaused = true,
            tempPark = false,
            cloudFallback = false,
        )
        assertEquals("临时暂停不应发帧", 0, sender.bleActions.size)
    }

    @Test
    fun cloudFallback_usesCloudChannel() = runBlocking {
        val state = VehicleState(locked = false)
        val sender = EffectSender(state)
        val (ex, feedback) = executor(sender, state)
        ex.execute(
            chain = GuardActionGate.Chain.CLOUD_FALLBACK_LOCK,
            snapshot = state.snapshot(),
            now = System.currentTimeMillis(),
            lastRssi = -90,
            charging = false,
            tempPaused = false,
            tempPark = false,
            cloudFallback = true,
        )
        waitFor(feedback)
        assertEquals("云端兜底应走云通道", 1, sender.cloudActions.size)
        assertEquals(0, sender.bleActions.size)
    }

    @Test
    fun approachUnlockConfirmed_pushesUnlockEvent() = runBlocking {
        val state = VehicleState(locked = true)
        val sender = EffectSender(state) {
            CommandResult.Confirmed("r", Channel.BLE, Confirmation.STATE_0X3D, 50)
        }
        val (ex, feedback) = executor(sender, state)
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

        val events = RssiBus.snapshotEvents()
        assertTrue(
            "走近解锁确认成功应写入 UNLOCK 事件：$events",
            events.any { it.second == RssiBus.EVENT_UNLOCK },
        )
        assertFalse(
            "解锁不应写入 LOCK 事件：$events",
            events.any { it.second == RssiBus.EVENT_LOCK },
        )
    }

    @Test
    fun cloudFallbackLockConfirmed_pushesLockEvent() = runBlocking {
        val state = VehicleState(locked = false)
        val sender = EffectSender(state) {
            CommandResult.Confirmed("r", Channel.CLOUD, Confirmation.STATE_0X3D, 50)
        }
        val (ex, feedback) = executor(sender, state)
        ex.execute(
            chain = GuardActionGate.Chain.CLOUD_FALLBACK_LOCK,
            snapshot = state.snapshot(),
            now = System.currentTimeMillis(),
            lastRssi = -90,
            charging = false,
            tempPaused = false,
            tempPark = false,
            cloudFallback = true,
        )
        waitFor(feedback)

        val events = RssiBus.snapshotEvents()
        assertTrue(
            "云端兜底锁车确认成功应写入 LOCK 事件：$events",
            events.any { it.second == RssiBus.EVENT_LOCK },
        )
    }

    /** 轮询等待反馈记录完成（发帧协程异步完成，条目非 pending）。 */
    private suspend fun waitFor(feedback: ActionFeedback) {
        for (i in 0 until 400) {
            val e = feedback.entries.firstOrNull()
            if (e != null && !e.pending) return
            delay(10)
        }
    }
}
