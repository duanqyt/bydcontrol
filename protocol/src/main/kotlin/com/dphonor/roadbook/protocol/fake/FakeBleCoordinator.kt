package com.dphonor.roadbook.protocol.fake

import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.Confirmation
import com.dphonor.roadbook.core.protocol.BleCoordinator
import com.dphonor.roadbook.core.protocol.BleState
import com.dphonor.roadbook.core.protocol.ConnectReason
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 内存版 [BleCoordinator]。
 *
 * 连接与订阅始终成功并进入 [BleState.Ready]；[FakeMode] 只影响 [execute]。
 * 每次 [execute] 都会追加到 [sent]，包括模拟失败，便于统计尝试次数。
 */
class FakeBleCoordinator(
    private val mode: FakeMode = FakeMode.SUCCESS,
    private val delayMs: Long = 0L,
    initialState: BleState = BleState.Idle,
) : BleCoordinator {

    init {
        require(delayMs >= 0L) { "delayMs must not be negative" }
    }

    private val _state = MutableStateFlow(initialState)
    override val state: StateFlow<BleState> = _state.asStateFlow()

    private val _sent = MutableStateFlow<List<CommandRequest>>(emptyList())

    /** 已交给通道的请求快照，按调用顺序；包含模拟失败。 */
    val sent: List<CommandRequest>
        get() = _sent.value

    /** [sent] 的可观察版本。 */
    val sentFlow: StateFlow<List<CommandRequest>> = _sent.asStateFlow()

    override suspend fun connect(reason: ConnectReason): Result<Unit> {
        _state.value = BleState.Connecting
        fakeLatency(delayMs)
        _state.value = BleState.Ready
        return Result.success(Unit)
    }

    override suspend fun execute(request: CommandRequest): CommandResult {
        val latencyMs = fakeLatency(delayMs)
        _sent.update { it + request }
        return mode.toCommandResult(
            request = request,
            channel = Channel.BLE,
            confirmedBy = Confirmation.STATE_0X3D,
            latencyMs = latencyMs,
        )
    }

    override suspend fun subscribeState() {
        fakeLatency(delayMs)
        _state.value = BleState.Ready
    }

    override fun close() {
        _state.value = BleState.Idle
    }
}
