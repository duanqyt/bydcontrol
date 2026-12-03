package com.dphonor.roadbook.service

import android.content.Context
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.ChannelPolicy
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.TriggerSource
import com.dphonor.roadbook.core.error.AppError
import com.dphonor.roadbook.feature.ble.BleLiveController
import com.dphonor.roadbook.protocol.real.CloudControlChannel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 真实发帧器（[GuardActionExecutor.Sender] 的 service 侧实现）。
 *
 *  - BLE 直连：经 [BleLiveController.run] 下发，用 [CompletableDeferred] 挂起等待回执；
 *  - 云端兜底：经 [CloudControlChannel] 下发云锁车（未登录/无车况时按失败返回，不谎报）。
 * 动作已由 [GuardActionGate] 完整拦截链校验，这里只负责真正发帧并回报结果。
 */
class ServiceSender(
    private val controller: BleLiveController,
    context: Context,
) : GuardActionExecutor.Sender {

    private val cloud: CloudControlChannel? = runCatching {
        CloudControlChannel.from(context.applicationContext, "")
    }.getOrNull()

    override suspend fun sendBle(action: ActionId): CommandResult {
        val deferred = CompletableDeferred<CommandResult>()
        controller.run(action, action.name, onResult = { deferred.complete(it) })
        // 审计 P0：deferred.await() 原先无超时——controller 协程被取消（服务重建）或
        // 通道忙丢弃回调时 deferred 永不 complete，sendAndVerify 永久挂起，执行链协程泄漏。
        // BLE 帧交互（含车端确认）正常 <10s；超时按 NoAck(retryable=true) 失败返回，
        // 让上层幂等重试接手。超时后显式 tryComplete：controller 若稍后仍回执，
        // 不得复用旧 deferred（回调闭包已释放，结果直接丢弃），避免悬挂引用。
        val result = withTimeoutOrNull(BLE_SEND_TIMEOUT_MS) { deferred.await() }
        if (result == null) {
            deferred.complete(
                CommandResult.Failed(
                    requestId = action.name,
                    channel = Channel.BLE,
                    error = AppError.NoAck,
                    retryable = true,
                ),
            )
            return CommandResult.Failed(
                requestId = action.name,
                channel = Channel.BLE,
                error = AppError.NoAck,
                retryable = true,
            )
        }
        return result
    }

    override suspend fun sendCloud(action: ActionId): CommandResult {
        val ch = cloud ?: return CommandResult.Failed(
            "cloud", null, AppError.CloudOffline, retryable = true,
        )
        return withContext(Dispatchers.IO) {
            val request = CommandRequest(
                action = action,
                policy = ChannelPolicy.CLOUD_ONLY,
                trigger = TriggerSource.AUTOMATION,
                createdAt = System.currentTimeMillis(),
            )
            ch.execute(request)
        }
    }

    companion object {
        /** BLE 发帧等待回执超时（ms）；覆盖 GATT 写 + 车端 ACK 的正常上限。 */
        const val BLE_SEND_TIMEOUT_MS = 10_000L
    }
}
