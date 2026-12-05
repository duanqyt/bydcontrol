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
 * ROADMAP A2（执行链幂等键）：调用方传入 idempotencyKey（chain+actionAt 毫秒值）时，
 * 同键 [IDEMPOTENCY_TTL_MS] 内的重复请求直接返回上一次结果（防超时重发/回调重复触发
 * 造成重复指令风暴）；过期键自动失效放行。缓存容量 [IDEMPOTENCY_MAX_ENTRIES] 封顶。
 *
 * 依赖全部通过构造参数注入接口，便于单测替换为 fake。
 */
class ActionRunner(
    private val ble: BleCoordinator,
    private val cloud: CloudRoute,
    private val vehicle: VehicleRepository,
    /** 幂等缓存容量上限（ROADMAP A2；LRU 语义防止长期运行无限增长）。 */
    private val idempotencyMaxEntries: Int = IDEMPOTENCY_MAX_ENTRIES,
    /** 幂等键 TTL（ms，ROADMAP A2：默认 5s，过期自动失效放行）。 */
    private val idempotencyTtlMs: Long = IDEMPOTENCY_TTL_MS,
    /** 幂等时钟（单测注入）。 */
    private val idempotencyClock: () -> Long = System::currentTimeMillis,
) {

    /** 串行门：协程互斥锁，同一时刻仅允许一个 [execute] 的下发段在途。 */
    private val serialGate = Mutex()

    /** 幂等键 → (结果, 记录时刻)。访问经 [serialGate]（与下发共用一把锁，保持串行语义）。 */
    private val idempotency = LinkedHashMap<String, Pair<CommandResult, Long>>()

    /**
     * @param ctx 执行上下文（接线时传 Android Context 等；core 视为不透明值，路由不依赖它）。
     * @param idempotencyKey ROADMAP A2：执行链幂等键（chain+actionAt 毫秒值）。
     *   同键 [idempotencyTtlMs] 内重复请求直接去重并返回上一次结果；null 时每次直接下发。
     */
    suspend fun execute(
        ctx: Any,
        action: ActionId,
        trigger: TriggerSource,
        bleOnly: Boolean,
        forceCloud: Boolean,
        noCloudFallback: Boolean,
        idempotencyKey: String? = null,
    ): CommandResult {
        // ROADMAP A2：同键 TTL 内去重——直接返回缓存结果，不进入串行队列下发。
        if (idempotencyKey != null) {
            val cached = idempotency[idempotencyKey]
            val nowMs = idempotencyClock()
            if (cached != null && nowMs - cached.second < idempotencyTtlMs) {
                return cached.first
            }
            if (cached != null) idempotency.remove(idempotencyKey)
        }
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
        // ROADMAP A2：缓存本次结果供同键去重；超容量时按插入序淘汰最旧条目。
        if (idempotencyKey != null) {
            idempotency[idempotencyKey] = result to idempotencyClock()
            while (idempotency.size > idempotencyMaxEntries) {
                idempotency.remove(idempotency.keys.firstOrNull() ?: break)
            }
        }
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

    companion object {
        /** ROADMAP A2：幂等键 TTL（ms）——同键 5s 内重复请求去重。 */
        const val IDEMPOTENCY_TTL_MS = 5_000L
        /** ROADMAP A2：幂等缓存容量上限（防止长期运行无限增长）。 */
        const val IDEMPOTENCY_MAX_ENTRIES = 32
    }
}
