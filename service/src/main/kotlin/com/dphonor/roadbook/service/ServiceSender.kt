package com.dphonor.roadbook.service

import android.content.Context
import com.dphonor.roadbook.core.domain.ActionId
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
        return deferred.await()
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
}
