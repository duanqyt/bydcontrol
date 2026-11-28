package com.dphonor.roadbook.protocol.fake

import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.Confirmation
import com.dphonor.roadbook.core.error.AppError
import com.dphonor.roadbook.core.protocol.BleState
import com.dphonor.roadbook.core.protocol.CloudState
import com.dphonor.roadbook.core.protocol.ConnectReason
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FakeCommandModesTest {

    private val request = FakeFixtures.command()

    @Test
    fun successMode_returnsConfirmedForBleAndCloud() = runTest {
        val ble = FakeBleCoordinator(mode = FakeMode.SUCCESS, delayMs = 25L)
        assertTrue(ble.connect(ConnectReason.TEST).isSuccess)
        assertEquals(BleState.Ready, ble.state.value)

        val bleResult = ble.execute(request) as CommandResult.Confirmed
        assertEquals(request.id, bleResult.requestId)
        assertEquals(Channel.BLE, bleResult.channel)
        assertEquals(Confirmation.STATE_0X3D, bleResult.by)
        assertEquals(25L, bleResult.latencyMs)
        assertEquals(listOf(request), ble.sent)

        val cloud = FakeCloudChannel(mode = FakeMode.SUCCESS, delayMs = 10L)
        assertTrue(cloud.login().isSuccess)
        assertEquals(CloudState.Ready, cloud.state.value)

        val cloudResult = cloud.execute(request) as CommandResult.Confirmed
        assertEquals(request.id, cloudResult.requestId)
        assertEquals(Channel.CLOUD, cloudResult.channel)
        assertEquals(Confirmation.CLOUD_RESULT, cloudResult.by)
        assertEquals(10L, cloudResult.latencyMs)
        assertEquals(listOf(request), cloud.sent)
    }

    @Test
    fun sentOnlyMode_returnsSentWithoutConfirmation() = runTest {
        val ble = FakeBleCoordinator(mode = FakeMode.SENT_ONLY, delayMs = 5L)

        val result = ble.execute(request) as CommandResult.Sent

        assertEquals(request.id, result.requestId)
        assertEquals(Channel.BLE, result.channel)
        assertEquals(5L, result.latencyMs)
        assertEquals(listOf(request), ble.sent)
    }

    @Test
    fun failMode_returnsRetryableWriteFailure() = runTest {
        val cloud = FakeCloudChannel(mode = FakeMode.FAIL, delayMs = 3L)

        val result = cloud.execute(request) as CommandResult.Failed

        assertEquals(request.id, result.requestId)
        assertEquals(Channel.CLOUD, result.channel)
        assertEquals(AppError.WriteFailed, result.error)
        assertTrue(result.retryable)
        assertEquals(listOf(request), cloud.sent)
    }

    @Test
    fun timeoutMode_returnsRetryableNoAck() = runTest {
        val ble = FakeBleCoordinator(mode = FakeMode.TIMEOUT, delayMs = 3L)

        val result = ble.execute(request) as CommandResult.Failed

        assertEquals(request.id, result.requestId)
        assertEquals(Channel.BLE, result.channel)
        assertEquals(AppError.NoAck, result.error)
        assertTrue(result.retryable)
        assertEquals(listOf(request), ble.sent)
    }

    @Test
    fun revokedMode_returnsNonRetryableSessionRevoked() = runTest {
        val cloud = FakeCloudChannel(mode = FakeMode.REVOKED, delayMs = 3L)

        val result = cloud.execute(request) as CommandResult.Failed

        assertEquals(request.id, result.requestId)
        assertEquals(Channel.CLOUD, result.channel)
        assertEquals(AppError.SessionRevoked, result.error)
        assertFalse(result.retryable)
        assertEquals(listOf(request), cloud.sent)
    }
}
