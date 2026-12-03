package com.dphonor.roadbook.service

import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.CommandResult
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
import com.dphonor.roadbook.core.runtime.presence.RssiBus
import com.dphonor.roadbook.core.runtime.presence.SceneGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * retryable 失败单次重试（审计 P1-7）验证。
 *
 * 场景：BLE/云控发一次失败就结束本周期 → BLE 通道偶发 busy/云端抖动会让
 * 「离车锁车」直接丢失。sendAndVerify 的 sendWithRetry 对 retryable 失败
 * 延迟重试一次；不可重试失败（车端拒绝/认证失效）直接返回不重试；
 * 重试仍有上限（单次），真实锁失败由引擎 LOCK_RECHECK 链兜底。
 */
class ServiceSenderRetryTest {

    private val guard = SceneGuard()

    @Before
    fun clearRssiBusBefore() {
        RssiBus.clear()
    }

    @After
    fun clearRssiBusAfter() {
        RssiBus.clear()
    }

    /** 干净车况：已下电、P 挡、静止、门关窗关、未锁（LEAVE_LOCK 可放行）。 */
    private fun cleanVehicle(): VehicleSnapshot {
        val at = System.currentTimeMillis()
        val doors = Door.entries.associateWith { Field(false, Source.CLOUD, at) }
        val windows = Window.entries.associateWith { Field(false, Source.CLOUD, at) }
        return VehicleSnapshot(
            power = Field(PowerState.OFF, Source.CLOUD, at),
            speedKph = Field(0, Source.CLOUD, at),
            gear = Field(Gear.P, Source.CLOUD, at),
            locked = Field(false, Source.CLOUD, at),
            doorsOpen = doors,
            windowsOpen = windows,
            trunkOpen = Field(false, Source.CLOUD, at),
            observedAt = at,
            sampleAt = at,
        )
    }

    /** 计数 Sender：前 failTimes 次发指定失败，之后成功。 */
    private class CountingSender(
        private val failTimes: Int,
        private val error: AppError,
        private val retryable: Boolean,
    ) : GuardActionExecutor.Sender {
        val calls = ArrayList<ActionId>()

        override suspend fun sendBle(action: ActionId): CommandResult {
            calls += action
            if (calls.size <= failTimes) {
                return CommandResult.Failed("r", Channel.BLE, error, retryable)
            }
            return CommandResult.Sent("r", Channel.BLE, 30)
        }

        override suspend fun sendCloud(action: ActionId): CommandResult {
            calls += action
            if (calls.size <= failTimes) {
                return CommandResult.Failed("r", Channel.CLOUD, error, retryable)
            }
            return CommandResult.Sent("r", Channel.CLOUD, 30)
        }
    }

    private fun executor(
        sender: GuardActionExecutor.Sender,
        snapshot: VehicleSnapshot,
    ): GuardActionExecutor = GuardActionExecutor(
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        sceneGuard = guard,
        feedback = ActionFeedback(InMemoryKeyValueStore()),
        sender = sender,
        snapshotProvider = { snapshot },
        verifyTimeoutMs = 100L,
        verifyPollMs = 10L,
        retryDelayMs = 10L,
    )

    private suspend fun executeLeaveLock(ex: GuardActionExecutor, snapshot: VehicleSnapshot) {
        ex.execute(
            chain = GuardActionGate.Chain.LEAVE_LOCK,
            snapshot = snapshot,
            now = System.currentTimeMillis(),
            lastRssi = -88,
            charging = false,
            tempPaused = false,
            tempPark = false,
            cloudFallback = false,
        )
        // 等执行协程完成（sendWithRetry 间隔 10ms，复核窗口 100ms）。
        delay(600)
    }

    /** retryable 失败 → 重试一次成功：LOCK 应发两次。 */
    @Test
    fun retryableFailure_retriesOnce_thenSucceeds() = runBlocking {
        val snapshot = cleanVehicle()
        val sender = CountingSender(failTimes = 1, error = AppError.BleBusy, retryable = true)
        val ex = executor(sender, snapshot)
        executeLeaveLock(ex, snapshot)
        assertEquals(
            "retryable 失败应重试一次（LOCK 共发 2 帧）",
            2, sender.calls.size,
        )
        assertEquals(listOf(ActionId.LOCK, ActionId.LOCK), sender.calls)
    }

    /** 首次成功：只发一次。 */
    @Test
    fun firstSendSucceeds_noRetry() = runBlocking {
        val snapshot = cleanVehicle()
        val sender = CountingSender(failTimes = 0, error = AppError.BleBusy, retryable = true)
        val ex = executor(sender, snapshot)
        executeLeaveLock(ex, snapshot)
        assertEquals("首次成功不应重试", 1, sender.calls.size)
    }

    /** 不可重试失败（车端拒绝）：不重试，只发一次。 */
    @Test
    fun nonRetryableFailure_noRetry() = runBlocking {
        val snapshot = cleanVehicle()
        val sender = CountingSender(failTimes = 1, error = AppError.CloudRejected, retryable = false)
        val ex = executor(sender, snapshot)
        executeLeaveLock(ex, snapshot)
        assertEquals(
            "不可重试失败不应重试（CloudRejected 是终态）",
            1, sender.calls.size,
        )
    }

    /** 重试后仍失败：总共两次（重试封顶一次），由引擎 LOCK_RECHECK 链兜底。 */
    @Test
    fun retryAlsoFails_cappedAtOneRetry() = runBlocking {
        val snapshot = cleanVehicle()
        val sender = CountingSender(failTimes = 2, error = AppError.NoAck, retryable = true)
        val ex = executor(sender, snapshot)
        executeLeaveLock(ex, snapshot)
        assertEquals(
            "重试封顶一次（共 2 帧），后续靠引擎复核链兜底",
            2, sender.calls.size,
        )
    }
}
