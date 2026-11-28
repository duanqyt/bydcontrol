package com.dphonor.roadbook.protocol.fake

import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.Confirmation
import com.dphonor.roadbook.core.error.AppError
import kotlinx.coroutines.delay

/** 模拟耗时，并把配置的延迟同时作为结果里的 latencyMs。 */
internal suspend fun fakeLatency(delayMs: Long): Long {
    if (delayMs > 0L) delay(delayMs)
    return delayMs
}

internal fun FakeMode.toCommandResult(
    request: CommandRequest,
    channel: Channel,
    confirmedBy: Confirmation,
    latencyMs: Long,
): CommandResult = when (this) {
    FakeMode.SUCCESS -> CommandResult.Confirmed(
        requestId = request.id,
        channel = channel,
        by = confirmedBy,
        latencyMs = latencyMs,
    )

    FakeMode.SENT_ONLY -> CommandResult.Sent(
        requestId = request.id,
        channel = channel,
        latencyMs = latencyMs,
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
