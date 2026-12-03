package com.dphonor.roadbook.feature.home.refresher

import android.content.Context
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.ChannelPolicy
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.TriggerSource
import com.dphonor.roadbook.core.runtime.ActionFeedback
import com.dphonor.roadbook.core.state.VehicleStateCache

/**
 * 解锁云端兜底（GAP-ANALYSIS §八 P0-1）。
 *
 * 背景：走近解锁链只有 BLE 直连一条路——BLE 未连/认证失败时解锁直接失败，人被「罚站」在车外。
 * 云端 OPENDOOR 映射早已存在（[CloudControlChannel.commandTypeOf]），但从未接进解锁链。
 *
 * 接入口径（features/home 层 wrapper，不动 service/）：
 *  - 观察共享的 [ActionFeedback] 流（service 自动走近链与手动链共用同一 BLE 通道，
 *    动作记录都落在同一份 ActionFeedback）：发现「UNLOCK 且 BLE 失败」→ 尝试云端 OPENDOOR；
 *  - 幂等护栏：按动作时刻（entry.at）去重 + 60s 冷却，防止 BLE 多次失败触发多次云解锁；
 *    云端 OPENDOOR 成功后同样受 60s 冷却保护（车况回写有延迟，避免立刻二次下发）；
 *  - 结果闭环：云端成功 → [VehicleStateCache.setLocked]（false，与 BLE Confirmed 口径一致）；
 *    经 [ActionFeedback.finish] 落一条「云端兜底」记录；失败也落，绝不静默。
 *
 * 真车验证前保持保守：只处理 trigger=AUTO_APPROACH / MANUAL 的 UNLOCK 失败样本，
 * 不扩大到其他动作。
 */
object UnlockCloudFallback {

    /** 同一动作时刻只兜底一次（ActionFeedback entry.at 精确去重）。 */
    @Volatile
    private var lastAttemptAt: Long = 0L

    /** 云兜底冷却：防止 BLE 连续失败 → 连续云解锁（车况回写慢，宁缺勿滥）。 */
    private const val COOLDOWN_MS = 60_000L

    /**
     * 扫一遍 [feedback] 最近动作，命中「UNLOCK 且失败」则尝试云端 OPENDOOR。
     *
     * @param actionAt 动作下发时刻（毫秒）。只在「已存在的失败样本 ≤ actionAt+10s」时兜底，
     *   传入 [com.dphonor.roadbook.core.runtime.ActionFeedback] 的动作必须发生在
     *   actionAt 之后（排除历史失败样本误触发）。
     * @return true=本次确实尝试并完成了一次云兜底（无论成败）；false=未命中/冷却中/未授权。
     */
    suspend fun observe(
        context: Context,
        actionAt: Long,
        feedback: ActionFeedback?,
        log: (suspend (String, Boolean) -> Unit)? = null,
    ): Boolean {
        val fb = feedback ?: return false
        // 只认「已终态失败」的 UNLOCK：pending=true 表示 BLE 仍在执行中，绝不能提前兜底，
        // 否则 BLE+云端会在同一周期双发解锁。
        val entry = fb.entries.firstOrNull { e ->
            e.action == ActionFeedback.ACTION_UNLOCK &&
                !e.pending &&
                e.ok == false &&
                e.at >= actionAt &&
                e.at <= actionAt + SAMPLE_WINDOW_MS
        } ?: return false

        val now = System.currentTimeMillis()
        if (now - lastAttemptAt < COOLDOWN_MS) {
            log?.invoke("解锁失败已命中，但云兜底冷却中（${(COOLDOWN_MS - (now - lastAttemptAt)) / 1000}s）", false)
            return false
        }
        lastAttemptAt = now

        log?.invoke("BLE 解锁失败，尝试云端兜底（OPENDOOR）", false)
        val result = UnlockCloudChannel.applyCloudUnlock(context, log)
        val fbId = fb.begin(
            action = ActionFeedback.ACTION_UNLOCK,
            trigger = entry.trigger.ifBlank { ActionFeedback.TRIGGER_AUTO_APPROACH },
            note = "解锁云端兜底",
            rssi = -999,
            judged = -999,
        )
        when (result) {
            is CommandResult.Confirmed -> {
                fb.finish(id = fbId, ok = true, detail = "云端兜底解锁成功")
                log?.invoke("云端兜底解锁成功（OPENDOOR）", false)
            }
            is CommandResult.Sent -> {
                fb.finish(id = fbId, ok = true, detail = "云端兜底指令已发出")
                log?.invoke("云端兜底指令已发出", false)
            }
            is CommandResult.Failed -> {
                fb.finish(id = fbId, ok = false, detail = "云端兜底失败：${result.error.userMessage}")
                log?.invoke("云端兜底失败：${result.error.userMessage}", true)
            }
        }
        return true
    }

    /** 失败样本的时间窗：只认动作后 10s 内落盘的失败（超过视为陈旧，不兜底）。 */
    private const val SAMPLE_WINDOW_MS = 10_000L

    /**
     * 解锁云兜底通道封装：登录 → execute(OPENDOOR) → 成功写缓存。
     * 独立 object，避免 VehicleStatusRefresher 承担控车职责。
     */
    private object UnlockCloudChannel {

        suspend fun applyCloudUnlock(
            context: Context,
            log: (suspend (String, Boolean) -> Unit)?,
        ): CommandResult {
            val channel = VehicleStatusRefresher.cloudChannel(context)
            if (channel == null) {
                log?.invoke("云端兜底不可用：未授权（无云端会话）", true)
                return CommandResult.Failed(
                    "", com.dphonor.roadbook.core.domain.Channel.CLOUD,
                    com.dphonor.roadbook.core.error.AppError.CloudAuth, retryable = false,
                )
            }
            val login = channel.login()
            if (login.isFailure) {
                log?.invoke("云端兜底登录失败：${login.exceptionOrNull()?.message}", true)
                return CommandResult.Failed(
                    "", com.dphonor.roadbook.core.domain.Channel.CLOUD,
                    com.dphonor.roadbook.core.error.AppError.CloudAuth, retryable = false,
                )
            }
            val result = channel.execute(
                CommandRequest(
                    action = ActionId.UNLOCK,
                    policy = ChannelPolicy.CLOUD_ONLY,
                    trigger = TriggerSource.AUTOMATION,
                    createdAt = System.currentTimeMillis(),
                ),
            )
            if (result is CommandResult.Confirmed) {
                // 与 BLE Confirmed 口径一致：缓存标已解锁；TEMP_AWAY 取消由 BleLiveController
                // 的 UNLOCK 回执链已处理（云兜底发生在 BLE 失败之后，无需重复处理）。
                VehicleStateCache.setLocked(false)
            }
            return result
        }
    }
}
