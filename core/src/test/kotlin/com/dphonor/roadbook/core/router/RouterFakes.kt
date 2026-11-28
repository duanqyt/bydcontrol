package com.dphonor.roadbook.core.router

import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.Confirmation
import com.dphonor.roadbook.core.error.AppError
import com.dphonor.roadbook.core.model.VehiclePatch
import com.dphonor.roadbook.core.protocol.BleCoordinator
import com.dphonor.roadbook.core.protocol.BleState
import com.dphonor.roadbook.core.protocol.CloudChannel
import com.dphonor.roadbook.core.protocol.CloudState
import com.dphonor.roadbook.core.protocol.ConnectReason
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Test mirror of the `:protocol` fake modes.
 *
 * `:protocol` depends on `:core`, so core tests cannot import the protocol
 * fakes without a reverse module dependency. Keep this mapping in sync with
 * `FakeCommandOutcome.kt`.
 */
internal enum class FakeMode {
    SUCCESS,
    SENT_ONLY,
    FAIL,
    TIMEOUT,
    REVOKED,
}

internal class FakeBleCoordinator(
    private val mode: FakeMode = FakeMode.SUCCESS,
    private val delayMs: Long = 0L,
) : BleCoordinator {

    private val _state = MutableStateFlow<BleState>(BleState.Ready)
    override val state: StateFlow<BleState> = _state.asStateFlow()

    private val _sent = MutableStateFlow<List<CommandRequest>>(emptyList())
    val sent: List<CommandRequest> get() = _sent.value

    override suspend fun connect(reason: ConnectReason): Result<Unit> {
        _state.value = BleState.Ready
        return Result.success(Unit)
    }

    override suspend fun execute(request: CommandRequest): CommandResult {
        if (delayMs > 0L) delay(delayMs)
        _sent.update { it + request }
        return mode.toCommandResult(
            request = request,
            channel = Channel.BLE,
            confirmedBy = Confirmation.STATE_0X3D,
        )
    }

    override suspend fun subscribeState() {
        _state.value = BleState.Ready
    }

    override fun close() {
        _state.value = BleState.Idle
    }
}

internal class FakeCloudChannel(
    private val mode: FakeMode = FakeMode.SUCCESS,
    private val delayMs: Long = 0L,
) : CloudChannel {

    private val _state = MutableStateFlow<CloudState>(CloudState.Ready)
    override val state: StateFlow<CloudState> = _state.asStateFlow()

    private val _sent = MutableStateFlow<List<CommandRequest>>(emptyList())
    val sent: List<CommandRequest> get() = _sent.value

    override suspend fun login(): Result<Unit> {
        _state.value = CloudState.Ready
        return Result.success(Unit)
    }

    override suspend fun execute(request: CommandRequest): CommandResult {
        if (delayMs > 0L) delay(delayMs)
        _sent.update { it + request }
        return mode.toCommandResult(
            request = request,
            channel = Channel.CLOUD,
            confirmedBy = Confirmation.CLOUD_RESULT,
        )
    }

    override suspend fun fetchSnapshot(): Result<VehiclePatch> {
        if (delayMs > 0L) delay(delayMs)
        return Result.success(VehiclePatch(emptyMap()))
    }
}

private fun FakeMode.toCommandResult(
    request: CommandRequest,
    channel: Channel,
    confirmedBy: Confirmation,
): CommandResult = when (this) {
    FakeMode.SUCCESS -> CommandResult.Confirmed(
        requestId = request.id,
        channel = channel,
        by = confirmedBy,
        latencyMs = 0L,
    )

    FakeMode.SENT_ONLY -> CommandResult.Sent(
        requestId = request.id,
        channel = channel,
        latencyMs = 0L,
    )

    FakeMode.FAIL -> CommandResult.Failed(
        requestId = request.id,
        channel = channel,
        error = AppError.WriteFailed,
        retryable = true,
    )

    FakeMode.TIMEOUT -> CommandResult.Failed(
        requestId = request.id,
        channel = channel,
        error = AppError.NoAck,
        retryable = true,
    )

    FakeMode.REVOKED -> CommandResult.Failed(
        requestId = request.id,
        channel = channel,
        error = AppError.SessionRevoked,
        retryable = false,
    )
}
