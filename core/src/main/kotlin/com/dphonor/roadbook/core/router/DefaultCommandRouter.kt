package com.dphonor.roadbook.core.router

import com.dphonor.roadbook.core.domain.ActionPhase
import com.dphonor.roadbook.core.domain.ActionUiState
import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.ChannelPolicy
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.error.AppError
import com.dphonor.roadbook.core.protocol.BleCoordinator
import com.dphonor.roadbook.core.protocol.CloudChannel
import com.dphonor.roadbook.core.protocol.CommandRouter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * One actual channel write made while executing a command.
 *
 * [result] is the raw channel result, so a fallback run is visible as
 * `BLE -> Failed` followed by `CLOUD -> Confirmed/Failed`.
 */
data class CommandAttempt(
    val requestId: String,
    val idempotencyKey: String,
    val channel: Channel,
    val result: CommandResult,
)

/**
 * Serial command executor with channel policy, acknowledgement mapping and
 * idempotent replay.
 *
 * All executions share one [Mutex], matching the single-writer rule for the
 * BLE coordinator. A repeated [CommandRequest.idempotencyKey] waits for the
 * first execution and then receives the cached terminal result without a
 * second channel write.
 */
class DefaultCommandRouter(
    private val ble: BleCoordinator,
    private val cloud: CloudChannel,
    private val clock: () -> Long = { System.currentTimeMillis() },
) : CommandRouter {

    private val mutex = Mutex()

    private val _operations = MutableStateFlow<Map<String, ActionUiState>>(emptyMap())
    override val operations: StateFlow<Map<String, ActionUiState>> = _operations.asStateFlow()

    private val _attempts = MutableStateFlow<Map<String, List<CommandAttempt>>>(emptyMap())

    /** Channel writes grouped by the canonical request id, in attempt order. */
    val attempts: StateFlow<Map<String, List<CommandAttempt>>> = _attempts.asStateFlow()

    /** Terminal results indexed by idempotency key; accessed only under [mutex]. */
    private val completed = mutableMapOf<String, CommandResult>()

    override suspend fun execute(request: CommandRequest): CommandResult = mutex.withLock {
        completed[request.idempotencyKey]?.let { return@withLock it }

        val startedAt = clock()
        val result = dispatch(request, startedAt)

        completed[request.idempotencyKey] = result
        publishTerminal(request, startedAt, result)
        result
    }

    /** Attempted channels for [requestId], in send order. */
    fun attemptedChannels(requestId: String): List<Channel> =
        attempts.value[requestId].orEmpty().map { it.channel }

    private suspend fun dispatch(request: CommandRequest, startedAt: Long): CommandResult =
        when (request.policy) {
            ChannelPolicy.CLOUD_ONLY -> attempt(request, Channel.CLOUD, startedAt)
            ChannelPolicy.BLE_ONLY -> attempt(request, Channel.BLE, startedAt)
            ChannelPolicy.BLE_FIRST,
            ChannelPolicy.AUTO,
            -> {
                val bleResult = attempt(request, Channel.BLE, startedAt)
                if (bleResult.canFallBackToCloud()) {
                    attempt(request, Channel.CLOUD, startedAt)
                } else {
                    bleResult
                }
            }
        }

    private suspend fun attempt(
        request: CommandRequest,
        channel: Channel,
        startedAt: Long,
    ): CommandResult {
        publishSending(request, channel, startedAt)

        val result = try {
            when (channel) {
                Channel.BLE -> ble.execute(request)
                Channel.CLOUD -> cloud.execute(request)
                Channel.CACHE -> CommandResult.Failed(
                    requestId = request.id,
                    channel = Channel.CACHE,
                    error = AppError.Unsupported,
                    retryable = false,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            CommandResult.Failed(
                requestId = request.id,
                channel = channel,
                error = AppError.Unknown,
                retryable = false,
            )
        }.withRequestId(request.id)

        _attempts.update { current ->
            val attempt = CommandAttempt(
                requestId = request.id,
                idempotencyKey = request.idempotencyKey,
                channel = channel,
                result = result,
            )
            current + (request.id to (current[request.id].orEmpty() + attempt))
        }
        return result
    }

    private fun publishSending(request: CommandRequest, channel: Channel, startedAt: Long) {
        _operations.update { current ->
            current + (
                request.id to ActionUiState(
                    action = request.action,
                    phase = ActionPhase.SENDING,
                    channel = channel,
                    startedAt = startedAt,
                )
            )
        }
    }

    private fun publishTerminal(
        request: CommandRequest,
        startedAt: Long,
        result: CommandResult,
    ) {
        val state = when (result) {
            is CommandResult.Sent -> ActionUiState(
                action = request.action,
                phase = ActionPhase.ACKED,
                channel = result.channel,
                startedAt = startedAt,
                message = "已发送，等待车辆确认",
            )

            is CommandResult.Confirmed -> ActionUiState(
                action = request.action,
                phase = ActionPhase.CONFIRMED,
                channel = result.channel,
                startedAt = startedAt,
            )

            is CommandResult.Failed -> ActionUiState(
                action = request.action,
                phase = ActionPhase.FAILED,
                channel = result.channel,
                startedAt = startedAt,
                error = result.error,
            )
        }
        _operations.update { current -> current + (request.id to state) }
    }

    private fun CommandResult.canFallBackToCloud(): Boolean =
        this is CommandResult.Failed &&
            retryable &&
            (error == AppError.WriteFailed || error == AppError.NoAck)

    /** The router owns correlation; a channel must not rewrite the request id. */
    private fun CommandResult.withRequestId(requestId: String): CommandResult =
        when (this) {
            is CommandResult.Sent ->
                if (this.requestId == requestId) this else copy(requestId = requestId)

            is CommandResult.Confirmed ->
                if (this.requestId == requestId) this else copy(requestId = requestId)

            is CommandResult.Failed ->
                if (this.requestId == requestId) this else copy(requestId = requestId)
        }
}
