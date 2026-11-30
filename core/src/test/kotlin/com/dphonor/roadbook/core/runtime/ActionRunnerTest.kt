package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.Confirmation
import com.dphonor.roadbook.core.domain.TriggerSource
import com.dphonor.roadbook.core.error.AppError
import com.dphonor.roadbook.core.model.VehicleCapabilities
import com.dphonor.roadbook.core.model.VehiclePatch
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.protocol.BleCoordinator
import com.dphonor.roadbook.core.protocol.BleState
import com.dphonor.roadbook.core.protocol.ConnectReason
import com.dphonor.roadbook.core.protocol.VehicleRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionRunnerTest {

    private class FakeBle(
        initialState: BleState,
        private val result: CommandResult,
    ) : BleCoordinator {
        private val _state = MutableStateFlow(initialState)
        override val state: StateFlow<BleState> = _state.asStateFlow()

        val sent = mutableListOf<CommandRequest>()

        override suspend fun connect(reason: ConnectReason): Result<Unit> {
            _state.value = BleState.Ready
            return Result.success(Unit)
        }

        override suspend fun execute(request: CommandRequest): CommandResult {
            sent.add(request)
            return result
        }

        override suspend fun subscribeState() {
            _state.value = BleState.Ready
        }

        override fun close() {
            _state.value = BleState.Idle
        }
    }

    private class FakeCloudRoute(
        private val result: CommandResult,
    ) : CloudRoute {
        val sent = mutableListOf<CommandRequest>()

        override suspend fun login(): Result<Unit> = Result.success(Unit)

        override suspend fun execute(request: CommandRequest): CommandResult {
            sent.add(request)
            return result
        }

        override suspend fun fetchSnapshot(): Result<VehiclePatch> = Result.success(VehiclePatch(emptyMap()))
    }

    private class FakeVehicleRepository : VehicleRepository {
        var refreshCount = 0
        var lastForce = false

        override val snapshot: StateFlow<VehicleSnapshot> =
            MutableStateFlow(VehicleSnapshot()).asStateFlow()

        override val capabilities: StateFlow<VehicleCapabilities> =
            MutableStateFlow(VehicleCapabilities()).asStateFlow()

        override suspend fun refresh(force: Boolean) {
            refreshCount++
            lastForce = force
        }

        override fun apply(patch: VehiclePatch) {}
    }

    private fun runner(
        ble: BleCoordinator,
        cloud: CloudRoute,
        vehicle: VehicleRepository = FakeVehicleRepository(),
    ) = ActionRunner(ble, cloud, vehicle)

    private fun request() = CommandRequest(
        action = ActionId.UNLOCK,
        trigger = TriggerSource.TEST,
        createdAt = 0L,
    )

    private fun confirmed(id: String, channel: Channel) =
        CommandResult.Confirmed(id, channel, Confirmation.CLOUD_RESULT, latencyMs = 0L)

    @Test
    fun `ble ready with default flags goes through ble`() = runTest {
        val ble = FakeBle(BleState.Ready, confirmed("ble", Channel.BLE))
        val cloud = FakeCloudRoute(confirmed("cloud", Channel.CLOUD))
        val vehicle = FakeVehicleRepository()
        val runner = runner(ble, cloud, vehicle)

        val result = runner.execute(Unit, ActionId.UNLOCK, TriggerSource.UI, false, false, false)

        assertTrue(result is CommandResult.Confirmed)
        assertEquals(Channel.BLE, (result as CommandResult.Confirmed).channel)
        assertEquals(1, ble.sent.size)
        assertTrue(cloud.sent.isEmpty())
        assertEquals(1, vehicle.refreshCount)
        assertTrue(vehicle.lastForce)
    }

    @Test
    fun `bleOnly true goes through cloud`() = runTest {
        val ble = FakeBle(BleState.Ready, confirmed("ble", Channel.BLE))
        val cloud = FakeCloudRoute(confirmed("cloud", Channel.CLOUD))
        val runner = runner(ble, cloud)

        val result = runner.execute(Unit, ActionId.UNLOCK, TriggerSource.UI, true, false, false)

        assertTrue(result is CommandResult.Confirmed)
        assertEquals(Channel.CLOUD, (result as CommandResult.Confirmed).channel)
        assertTrue(ble.sent.isEmpty())
        assertEquals(1, cloud.sent.size)
    }

    @Test
    fun `forceCloud true goes through cloud`() = runTest {
        val ble = FakeBle(BleState.Ready, confirmed("ble", Channel.BLE))
        val cloud = FakeCloudRoute(confirmed("cloud", Channel.CLOUD))
        val runner = runner(ble, cloud)

        val result = runner.execute(Unit, ActionId.UNLOCK, TriggerSource.UI, false, true, false)

        assertTrue(result is CommandResult.Confirmed)
        assertEquals(Channel.CLOUD, (result as CommandResult.Confirmed).channel)
        assertTrue(ble.sent.isEmpty())
        assertEquals(1, cloud.sent.size)
    }

    @Test
    fun `ble not ready goes through cloud`() = runTest {
        val ble = FakeBle(BleState.Idle, confirmed("ble", Channel.BLE))
        val cloud = FakeCloudRoute(confirmed("cloud", Channel.CLOUD))
        val runner = runner(ble, cloud)

        val result = runner.execute(Unit, ActionId.UNLOCK, TriggerSource.UI, false, false, false)

        assertTrue(result is CommandResult.Confirmed)
        assertEquals(Channel.CLOUD, (result as CommandResult.Confirmed).channel)
        assertTrue(ble.sent.isEmpty())
        assertEquals(1, cloud.sent.size)
    }

    @Test
    fun `ble retryable failure falls back to cloud when fallback enabled`() = runTest {
        val ble = FakeBle(
            BleState.Ready,
            CommandResult.Failed("ble", Channel.BLE, AppError.WriteFailed, retryable = true),
        )
        val cloud = FakeCloudRoute(confirmed("cloud", Channel.CLOUD))
        val runner = runner(ble, cloud)

        val result = runner.execute(Unit, ActionId.UNLOCK, TriggerSource.UI, false, false, false)

        assertTrue(result is CommandResult.Confirmed)
        assertEquals(Channel.CLOUD, (result as CommandResult.Confirmed).channel)
        assertEquals(1, ble.sent.size)
        assertEquals(1, cloud.sent.size)
    }

    @Test
    fun `ble retryable failure does not fall back when noCloudFallback is set`() = runTest {
        val ble = FakeBle(
            BleState.Ready,
            CommandResult.Failed("ble", Channel.BLE, AppError.WriteFailed, retryable = true),
        )
        val cloud = FakeCloudRoute(confirmed("cloud", Channel.CLOUD))
        val runner = runner(ble, cloud)

        val result = runner.execute(Unit, ActionId.UNLOCK, TriggerSource.UI, false, false, true)

        assertTrue(result is CommandResult.Failed)
        assertEquals(Channel.BLE, (result as CommandResult.Failed).channel)
        assertEquals(AppError.WriteFailed, (result as CommandResult.Failed).error)
        assertEquals(1, ble.sent.size)
        assertTrue(cloud.sent.isEmpty())
    }
}
