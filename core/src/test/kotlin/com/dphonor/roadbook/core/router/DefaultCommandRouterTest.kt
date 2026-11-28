package com.dphonor.roadbook.core.router

import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.ActionPhase
import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.ChannelPolicy
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.Confirmation
import com.dphonor.roadbook.core.domain.TriggerSource
import com.dphonor.roadbook.core.error.AppError
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DefaultCommandRouterTest {

    @Test
    fun bleFirst_success_confirmsOnBleAndKeepsRequestId() = runTest {
        val ble = FakeBleCoordinator(FakeMode.SUCCESS)
        val cloud = FakeCloudChannel(FakeMode.SUCCESS)
        val router = DefaultCommandRouter(ble, cloud, clock = { 42L })
        val request = request()

        val result = router.execute(request) as CommandResult.Confirmed

        assertEquals(request.id, result.requestId)
        assertEquals(Channel.BLE, result.channel)
        assertEquals(Confirmation.STATE_0X3D, result.by)

        val state = router.operations.value.getValue(request.id)
        assertEquals(ActionId.UNLOCK, state.action)
        assertEquals(ActionPhase.CONFIRMED, state.phase)
        assertEquals(Channel.BLE, state.channel)
        assertEquals(42L, state.startedAt)
        assertNull(state.error)

        assertEquals(listOf(request), ble.sent)
        assertTrue(cloud.sent.isEmpty())
        assertEquals(listOf(Channel.BLE), router.attemptedChannels(request.id))
    }

    @Test
    fun bleFirst_retryableWriteFailureOrNoAck_fallsBackToCloud() = runTest {
        listOf(
            FakeMode.FAIL to ChannelPolicy.BLE_FIRST,
            FakeMode.TIMEOUT to ChannelPolicy.AUTO,
        ).forEach { (bleMode, policy) ->
            val ble = FakeBleCoordinator(bleMode)
            val cloud = FakeCloudChannel(FakeMode.SUCCESS)
            val router = DefaultCommandRouter(ble, cloud)
            val request = request(
                id = "req-${bleMode.name.lowercase()}",
                policy = policy,
            )

            val result = router.execute(request) as CommandResult.Confirmed

            assertEquals(request.id, result.requestId)
            assertEquals(Channel.CLOUD, result.channel)
            assertEquals(Confirmation.CLOUD_RESULT, result.by)
            assertEquals(listOf(request), ble.sent)
            assertEquals(listOf(request), cloud.sent)
            assertEquals(
                listOf(Channel.BLE, Channel.CLOUD),
                router.attemptedChannels(request.id),
            )

            val state = router.operations.value.getValue(request.id)
            assertEquals(ActionPhase.CONFIRMED, state.phase)
            assertEquals(Channel.CLOUD, state.channel)
        }
    }

    @Test
    fun bleFirst_sessionRevoked_doesNotFallBackToCloud() = runTest {
        val ble = FakeBleCoordinator(FakeMode.REVOKED)
        val cloud = FakeCloudChannel(FakeMode.SUCCESS)
        val router = DefaultCommandRouter(ble, cloud)
        val request = request()

        val result = router.execute(request) as CommandResult.Failed

        assertEquals(request.id, result.requestId)
        assertEquals(Channel.BLE, result.channel)
        assertEquals(AppError.SessionRevoked, result.error)
        assertFalse(result.retryable)

        assertTrue(cloud.sent.isEmpty())
        assertEquals(listOf(Channel.BLE), router.attemptedChannels(request.id))

        val state = router.operations.value.getValue(request.id)
        assertEquals(ActionPhase.FAILED, state.phase)
        assertEquals(Channel.BLE, state.channel)
        assertEquals(AppError.SessionRevoked, state.error)
    }

    @Test
    fun cloudOnly_neverTouchesBle() = runTest {
        val ble = FakeBleCoordinator(FakeMode.SUCCESS)
        val cloud = FakeCloudChannel(FakeMode.FAIL)
        val router = DefaultCommandRouter(ble, cloud)
        val request = request(policy = ChannelPolicy.CLOUD_ONLY)

        val result = router.execute(request) as CommandResult.Failed

        assertEquals(request.id, result.requestId)
        assertEquals(Channel.CLOUD, result.channel)
        assertEquals(AppError.WriteFailed, result.error)

        assertTrue(ble.sent.isEmpty())
        assertEquals(listOf(request), cloud.sent)
        assertEquals(listOf(Channel.CLOUD), router.attemptedChannels(request.id))
        assertEquals(
            ActionPhase.FAILED,
            router.operations.value.getValue(request.id).phase,
        )
    }

    @Test
    fun bleOnly_doesNotFallBackToCloud() = runTest {
        val ble = FakeBleCoordinator(FakeMode.FAIL)
        val cloud = FakeCloudChannel(FakeMode.SUCCESS)
        val router = DefaultCommandRouter(ble, cloud)
        val request = request(policy = ChannelPolicy.BLE_ONLY)

        val result = router.execute(request) as CommandResult.Failed

        assertEquals(request.id, result.requestId)
        assertEquals(Channel.BLE, result.channel)
        assertEquals(AppError.WriteFailed, result.error)

        assertTrue(cloud.sent.isEmpty())
        assertEquals(listOf(Channel.BLE), router.attemptedChannels(request.id))
        assertEquals(
            ActionPhase.FAILED,
            router.operations.value.getValue(request.id).phase,
        )
    }

    @Test
    fun sentOnly_marksAckedInsteadOfConfirmed() = runTest {
        val ble = FakeBleCoordinator(FakeMode.SENT_ONLY)
        val cloud = FakeCloudChannel(FakeMode.SUCCESS)
        val router = DefaultCommandRouter(ble, cloud)
        val request = request()

        val result = router.execute(request) as CommandResult.Sent

        assertEquals(request.id, result.requestId)
        assertEquals(Channel.BLE, result.channel)

        val state = router.operations.value.getValue(request.id)
        assertEquals(ActionPhase.ACKED, state.phase)
        assertNotEquals(ActionPhase.CONFIRMED, state.phase)
        assertEquals(Channel.BLE, state.channel)
    }

    @Test
    fun duplicateIdempotency_whileInFlight_reusesResultAndSendsOnce() = runTest {
        val ble = FakeBleCoordinator(FakeMode.SUCCESS, delayMs = 100L)
        val cloud = FakeCloudChannel(FakeMode.SUCCESS)
        val router = DefaultCommandRouter(ble, cloud)
        val original = request(id = "req-original")
        val duplicate = request(
            id = "req-duplicate",
            idempotencyKey = original.idempotencyKey,
        )

        val first = async { router.execute(original) }
        runCurrent()
        assertEquals(
            ActionPhase.SENDING,
            router.operations.value.getValue(original.id).phase,
        )

        val second = async { router.execute(duplicate) }
        runCurrent()
        assertEquals(
            ActionPhase.SENDING,
            router.operations.value.getValue(original.id).phase,
        )
        assertEquals(1, router.operations.value.size)

        advanceUntilIdle()
        val firstResult = first.await()
        val secondResult = second.await()

        assertEquals(firstResult, secondResult)
        val secondConfirmed = secondResult as CommandResult.Confirmed
        assertEquals(original.id, secondConfirmed.requestId)
        assertEquals(1, ble.sent.size)
        assertEquals(original, ble.sent.single())
        assertTrue(cloud.sent.isEmpty())
        assertEquals(1, router.operations.value.size)
        assertEquals(listOf(Channel.BLE), router.attemptedChannels(original.id))
    }

    private fun request(
        id: String = "req-1",
        idempotencyKey: String = id,
        policy: ChannelPolicy = ChannelPolicy.BLE_FIRST,
    ): CommandRequest = CommandRequest(
        id = id,
        action = ActionId.UNLOCK,
        policy = policy,
        trigger = TriggerSource.TEST,
        createdAt = 1_000L,
        idempotencyKey = idempotencyKey,
    )
}
