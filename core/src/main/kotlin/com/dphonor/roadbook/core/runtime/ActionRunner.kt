package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.ChannelPolicy
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.TriggerSource
import com.dphonor.roadbook.core.error.AppError
import com.dphonor.roadbook.core.model.VehiclePatch
import com.dphonor.roadbook.core.protocol.BleCoordinator
import com.dphonor.roadbook.core.protocol.BleState
import com.dphonor.roadbook.core.protocol.VehicleRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 双云路由统一出口的抽象。
 *
 * core 不能依赖 protocol 的具体 [com.dphonor.roadbook.protocol.real.CloudRoute]，
 * 因此这里只声明 [ActionRunner] 需要的入口：登录、执行、拉取车况。protocol 的
 * `CloudRoute` 单例实现本接口，ActionRunner 通过构造参数注入，不硬编码具体通道。
 */
interface CloudRoute {
    suspend fun login(): Result<Unit>
    suspend fun execute(request: CommandRequest): CommandResult
    suspend fun fetchSnapshot(): Result<VehiclePatch>
}

/**
 * 统一指令入口（对齐 qinl `CarActionRunner.execute`）。
 *
 * 一个签名管三件事：蓝牙优先、云端兜底、执行后状态刷新：
 *  - `!bleOnly && !forceCloud && BLE 就绪` → 走 BLE（[BleCoordinator.execute]）；
 *    BLE 返回可重试失败（[AppError.WriteFailed]/[AppError.NoAck]）且未禁用云端兜底时，
 *    再走 [CloudRoute.execute]。
 *  - 其余情况直接走 [CloudRoute.execute]。
 *  - 执行后调用 [refreshStateAfterAction]（请求车况刷新，`VehicleRepository.refresh(force=true)`）。
 *
 * ROADMAP A6（审计 #16）：[execute] 整段经 [serialGate] 串行——同一时刻仅一个动作在途
 * （BLE/云端下发 + 车况刷新都算在途）。多链并发、20s 超时重发或用户手动动作同时到达时，
 * 后到者按到达顺序排队等待，绝不与前序动作交错发帧。刷新放到锁外：它只是状态跟随，
 * 不影响动作正确性，也不应阻塞下一个动作的开始。
 *
 * 依赖全部通过构造参数注入接口，便于单测替换为 fake。
 */
class ActionRunner(
    private val ble: BleCoordinator,
    private val cloud: CloudRoute,
    private val vehicle: VehicleRepository,
) {

    /** 串行门：协程互斥锁，同一时刻仅允许一个 [execute] 的下发段在途。 */
    private val serialGate = Mutex()

    /**
     * @param ctx 执行上下文（接线时传 Android Context 等；core 视为不透明值，路由不依赖它）。
     */
    suspend fun execute(
        ctx: Any,
        action: ActionId,
        trigger: TriggerSource,
        bleOnly: Boolean,
        forceCloud: Boolean,
        noCloudFallback: Boolean,
    ): CommandResult {
        val request = CommandRequest(
            action = action,
            policy = ChannelPolicy.BLE_FIRST,
            trigger = trigger,
            createdAt = System.currentTimeMillis(),
        )

        // ROADMAP A6：并发进入时在 Mutex 上排队，同一时刻仅一个动作在途。
        val result = serialGate.withLock {
            if (!bleOnly && !forceCloud && ble.state.value is BleState.Ready) {
                val bleResult = ble.execute(request)
                if (bleResult.canFallBackToCloud(noCloudFallback)) {
                    cloud.execute(request)
                } else {
                    bleResult
                }
            } else {
                cloud.execute(request)
            }
        }

        refreshStateAfterAction()
        return result
    }

    /** 标记本地已执行 + 请求车况刷新；刷新失败不改变指令结果。 */
    private suspend fun refreshStateAfterAction() {
        try {
            vehicle.refresh(force = true)
        } catch (_: Exception) {
            // 刷新失败不影响指令结果，调用方可另行拉取。
        }
    }

    private fun CommandResult.canFallBackToCloud(noCloudFallback: Boolean): Boolean =
        !noCloudFallback &&
            this is CommandResult.Failed &&
            retryable &&
            (error == AppError.WriteFailed || error == AppError.NoAck)
}
