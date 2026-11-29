package com.dphonor.roadbook.service

import com.dphonor.roadbook.core.domain.Confirmation
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.error.AppError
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
import com.dphonor.roadbook.core.runtime.presence.SceneGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [GuardActionExecutor] 拦截链 + 复核记录单测（阶段 3）。
 * 验证：拦截链未放行时不发帧并记录；放行时发帧并按车况复核记录。
 */
class GuardActionExecutorTest {

    private val now = 1_764_000_000_000L
    private val guard = SceneGuard()

    private fun vehicle(
        locked: Boolean = true,
        poweredOn: Boolean = false,
        speed: Int? = 0,
        gear: Gear? = Gear.P,
        doorOpen: Boolean = false,
    ): VehicleSnapshot {
        val doors = Door.entries.associateWith { Field(doorOpen, Source.CLOUD, now) }
        val windows = Window.entries.associateWith { Field(false, Source.CLOUD, now) }
        return VehicleSnapshot(
            power = Field(
                if (poweredOn) PowerState.ON else PowerState.OFF,
                Source.CLOUD, now,
            ),
            speedKph = Field(speed, Source.CLOUD, now),
            gear = Field(gear, Source.CLOUD, now),
            locked = Field(locked, Source.CLOUD, now),
            doorsOpen = doors,
            windowsOpen = windows,
            trunkOpen = Field(false, Source.CLOUD, now),
            observedAt = now,
        )
    }

    private class RecordingSender : GuardActionExecutor.Sender {
        var bleSent = 0
        var cloudSent = 0
        override suspend fun sendBle(action: ActionId): CommandResult {
            bleSent++
            return CommandResult.Confirmed("r", Channel.BLE, Confirmation.STATE_0X3D, 50)
        }

        override suspend fun sendCloud(action: ActionId): CommandResult {
            cloudSent++
            return CommandResult.Confirmed("r", Channel.CLOUD, Confirmation.CLOUD_RESULT, 80)
        }
    }

    private fun executor(sender: GuardActionExecutor.Sender): Pair<GuardActionExecutor, ActionFeedback> {
        val feedback = ActionFeedback(InMemoryKeyValueStore())
        val ex = GuardActionExecutor(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            sceneGuard = guard,
            feedback = feedback,
            sender = sender,
        )
        return ex to feedback
    }

    @Test
    fun blockedChain_doesNotSend_recordsBlock() = runTest {
        val sender = RecordingSender()
        val (ex, feedback) = executor(sender)
        // 门开着：离开锁车链被 SceneGuard 拦截。
        ex.execute(
            chain = GuardActionGate.Chain.LEAVE_LOCK,
            snapshot = vehicle(doorOpen = true),
            now = now,
            lastRssi = -80,
            charging = false,
            tempPaused = false,
            tempPark = false,
            cloudFallback = false,
        )
        assertEquals("拦截时不应发帧", 0, sender.bleSent)
        val last = feedback.entries.firstOrNull()
        assertTrue("拦截应记录一条失败动作", last != null)
        assertFalse(last!!.ok)
        assertTrue("记录应含拦截原因", last.detail.contains("拦截") || last.note.contains("拦截"))
    }

    @Test
    fun allowedChain_sendsAndRecords() = runBlocking {
        val sender = RecordingSender()
        val (ex, feedback) = executor(sender)
        // 干净车况 + 强信号：解锁链放行并发帧。
        ex.execute(
            chain = GuardActionGate.Chain.APPROACH_UNLOCK,
            snapshot = vehicle(),
            now = now,
            lastRssi = -50,
            charging = false,
            tempPaused = false,
            tempPark = false,
            cloudFallback = false,
        )
        // 等待异步发帧协程完成。
        waitFor(feedback)
        assertEquals(1, sender.bleSent)
        val last = feedback.entries.first()
        assertFalse("未确认前默认非完成态", last.pending)
    }

    @Test
    fun tempPaused_blocksBeforeSend() = runBlocking {
        val sender = RecordingSender()
        val (ex, _) = executor(sender)
        ex.execute(
            chain = GuardActionGate.Chain.APPROACH_UNLOCK,
            snapshot = vehicle(),
            now = now,
            lastRssi = -50,
            charging = false,
            tempPaused = true,
            tempPark = false,
            cloudFallback = false,
        )
        assertEquals("临时暂停不应发帧", 0, sender.bleSent)
    }

    @Test
    fun cloudFallback_usesCloudChannel() = runBlocking {
        val sender = RecordingSender()
        val (ex, feedback) = executor(sender)
        ex.execute(
            chain = GuardActionGate.Chain.CLOUD_FALLBACK_LOCK,
            snapshot = vehicle(),
            now = now,
            lastRssi = -90,
            charging = false,
            tempPaused = false,
            tempPark = false,
            cloudFallback = true,
        )
        waitFor(feedback)
        assertEquals("云端兜底应走云通道", 1, sender.cloudSent)
    }

    /** 轮询等待反馈记录完成（发帧协程异步完成，条目非 pending）。 */
    private suspend fun waitFor(feedback: ActionFeedback) {
        for (i in 0 until 200) {
            val e = feedback.entries.firstOrNull()
            if (e != null && !e.pending) return
            kotlinx.coroutines.delay(10)
        }
    }
}
