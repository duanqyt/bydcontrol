package com.dphonor.roadbook.protocol.fake

import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.Confirmation
import com.dphonor.roadbook.core.model.VehiclePatch
import com.dphonor.roadbook.core.protocol.CloudChannel
import com.dphonor.roadbook.core.protocol.CloudState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 内存版 [CloudChannel]。
 *
 * 登录始终成功并进入 [CloudState.Ready]；[FakeMode] 只影响 [execute]。
 * [fetchSnapshot] 返回构造时传入的稀疏补丁，默认是空补丁。
 */
class FakeCloudChannel(
    private val mode: FakeMode = FakeMode.SUCCESS,
    private val delayMs: Long = 0L,
    private val snapshotPatch: VehiclePatch = VehiclePatch(emptyMap()),
    initialState: CloudState = CloudState.LoggedOut,
) : CloudChannel {

    init {
        require(delayMs >= 0L) { "delayMs must not be negative" }
    }

    private val _state = MutableStateFlow(initialState)
    override val state: StateFlow<CloudState> = _state.asStateFlow()

    private val _sent = MutableStateFlow<List<CommandRequest>>(emptyList())

    /** 已交给通道的请求快照，按调用顺序；包含模拟失败。 */
    val sent: List<CommandRequest>
        get() = _sent.value

    /** [sent] 的可观察版本。 */
    val sentFlow: StateFlow<List<CommandRequest>> = _sent.asStateFlow()

    override suspend fun login(): Result<Unit> {
        _state.value = CloudState.LoggingIn
        fakeLatency(delayMs)
        _state.value = CloudState.Ready
        return Result.success(Unit)
    }

    override suspend fun execute(request: CommandRequest): CommandResult {
        val latencyMs = fakeLatency(delayMs)
        _sent.update { it + request }
        return mode.toCommandResult(
            request = request,
            channel = Channel.CLOUD,
            confirmedBy = Confirmation.CLOUD_RESULT,
            latencyMs = latencyMs,
        )
    }

    override suspend fun fetchSnapshot(): Result<VehiclePatch> {
        fakeLatency(delayMs)
        return Result.success(snapshotPatch)
    }
}
