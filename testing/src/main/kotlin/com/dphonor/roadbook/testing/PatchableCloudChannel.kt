package com.dphonor.roadbook.testing

import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.Confirmation
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.VehicleField
import com.dphonor.roadbook.core.model.VehiclePatch
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.protocol.CloudChannel
import com.dphonor.roadbook.core.protocol.CloudState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 可注入车况补丁（vehicle patch）的 CloudChannel fake（F9/T005 配套）。
 *
 * 与 protocol/fake 的 [com.dphonor.roadbook.protocol.fake.FakeCloudChannel] 的差异：
 *  - fetchSnapshot 返回**可变补丁槽位**：测试在任意时刻通过 [patch] / [clearPatch] /
 *    [patchFromSnapshot] 改写下一帧云端车况，模拟「云端状态逐步更新」「掉字段」
 *    「字段 unknown」等回归场景，而不用为每种组合重建通道实例；
 *  - fetchSnapshot 返回的补丁带 [VehiclePatch.sampleAt]，可直接被
 *    VehicleStateCache/SnapshotEvidence 消费（serverSampleAt 新鲜度判定有据可依）；
 *  - 请求记录/结果注入语义与既有 fake 一致：[mode] 决定 execute 的结果，
 *    [sent] 按调用顺序累积（含模拟失败），供回归矩阵断言「哪些请求真的发出去」。
 *
 * 注意：本类不模拟网络延迟/限流；回归矩阵关注的是**决策与联锁语义**，
 * 通道层延迟/重试由 protocol 模块自身测试覆盖。
 */
class PatchableCloudChannel(
    mode: Mode = Mode.SUCCESS,
    initialPatch: VehiclePatch = VehiclePatch(emptyMap()),
    initialState: CloudState = CloudState.LoggedOut,
) : CloudChannel {

    /** execute 的结果模式（与 FakeMode.SUCCESS/FAILURE/REJECT 对齐的最小子集）。 */
    enum class Mode {
        /** 全部成功并确认。 */
        SUCCESS,

        /** 全部失败（可重试）。 */
        FAILURE,

        /** 全部失败（不可重试）。 */
        REJECT,
    }

    private val _state = MutableStateFlow(initialState)
    override val state: StateFlow<CloudState> = _state.asStateFlow()

    /** 当前补丁槽位；fetchSnapshot 每次返回此刻的快照。 */
    @Volatile
    var currentPatch: VehiclePatch = initialPatch
        private set

    private val _sent = MutableStateFlow<List<CommandRequest>>(emptyList())

    /** 已收到的请求（按顺序，含模拟失败），供矩阵断言。 */
    val sent: List<CommandRequest>
        get() = _sent.value

    /** 结果模式；测试可随时切换（如「先成功后失败」的兜底链回归）。 */
    @Volatile
    var mode: Mode = mode

    /** fetchSnapshot 的调用计数（断言「车况刷新确实被触发」用）。 */
    @Volatile
    var fetchCount: Int = 0
        private set

    /** 覆盖下一帧云端车况补丁。 */
    fun patch(patch: VehiclePatch) {
        currentPatch = patch
    }

    /** 清空补丁（fetchSnapshot 回到空补丁=云端无新字段）。 */
    fun clearPatch() {
        currentPatch = VehiclePatch(emptyMap())
    }

    /**
     * 便捷入口：从一份完整 [VehicleSnapshot] 生成稀疏补丁。
     * 只携带与默认快照不同的字段语义由调用方保证；这里忠实搬运给定字段。
     */
    fun patchFromSnapshot(snapshot: VehicleSnapshot, sampleAt: Long) {
        currentPatch = VehiclePatch(emptyMap(), sampleAt).let { empty ->
            var fields = empty.fields
            fun <T> put(f: VehicleField, value: Field<T>?) {
                if (value != null && value.value != null) {
                    fields = fields + (f to value)
                }
            }
            put(VehicleField.LOCKED, snapshot.locked)
            put(VehicleField.GEAR, snapshot.gear)
            put(VehicleField.SPEED, snapshot.speedKph)
            put(VehicleField.CHARGING, snapshot.charging)
            put(VehicleField.POWER, snapshot.power)
            VehiclePatch(fields, sampleAt)
        }
    }

    override suspend fun login(): Result<Unit> {
        _state.value = CloudState.Ready
        return Result.success(Unit)
    }

    override suspend fun execute(request: CommandRequest): CommandResult {
        _sent.update { it + request }
        return when (mode) {
            Mode.SUCCESS -> CommandResult.Confirmed(
                requestId = request.id,
                channel = Channel.CLOUD,
                by = Confirmation.CLOUD_RESULT,
                latencyMs = 0L,
            )

            Mode.FAILURE -> CommandResult.Failed(
                requestId = request.id,
                channel = Channel.CLOUD,
                error = com.dphonor.roadbook.core.error.AppError.CloudOffline,
                retryable = true,
            )

            Mode.REJECT -> CommandResult.Failed(
                requestId = request.id,
                channel = Channel.CLOUD,
                error = com.dphonor.roadbook.core.error.AppError.CloudRejected,
                retryable = false,
            )
        }
    }

    override suspend fun fetchSnapshot(): Result<VehiclePatch> {
        fetchCount += 1
        return Result.success(currentPatch)
    }
}

/** MutableStateFlow.update 的最小内联实现（testing 模块不引 kotlinx-coroutines 内部 API）。 */
private inline fun MutableStateFlow<List<CommandRequest>>.update(
    transform: (List<CommandRequest>) -> List<CommandRequest>,
) {
    while (true) {
        val prev = value
        val next = transform(prev)
        if (compareAndSet(prev, next)) return
    }
}
