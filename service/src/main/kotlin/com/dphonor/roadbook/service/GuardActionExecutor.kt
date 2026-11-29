package com.dphonor.roadbook.service

import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.ChannelPolicy
import com.dphonor.roadbook.core.domain.TriggerSource
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.runtime.ActionFeedback
import com.dphonor.roadbook.core.runtime.ControlVerifier
import com.dphonor.roadbook.core.runtime.GuardActionGate
import com.dphonor.roadbook.core.runtime.presence.SceneGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 自动化动作执行器（阶段 3）。
 *
 * 把 [com.dphonor.roadbook.core.runtime.GuardEngine.Tick] 的决策落成一次动作：
 *  1) [GuardActionGate.check] 完整拦截链（SceneGuard + MotionGate + CloudControlSafety
 *     / IgnitionGate）——拦截链一条不省；
 *  2) 放行后经 [Sender] 发帧（BLE 直连或云端兜底）；
 *  3) [ControlVerifier] 按车况复核动作结果；
 *  4) [ActionFeedback] 记录动作与拦截原因，供用户回查/诊断。
 *
 * 安全铁律 1：所有自动化默认 OFF——执行器只在开关开启、且判定循环输出对应决策时被调用；
 * 开关关闭时 [GuardEngine] 不会产出非 NONE/PAUSED 决策，执行器自然空转。
 *
 * 适配：发帧依赖抽象为 [Sender]，service 层注入基于 BleLiveController + CloudControlChannel
 * 的真实实现；core 单测可用假 Sender 验证拦截链与复核记录。
 */
class GuardActionExecutor(
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val sceneGuard: SceneGuard,
    private val feedback: ActionFeedback,
    private val sender: Sender,
) {

    /** 发帧抽象：BLE 直连或云端兜底。 */
    interface Sender {
        /** 发 BLE 动作。 */
        suspend fun sendBle(action: ActionId): CommandResult

        /** 发云端兜底动作（如云锁车）。 */
        suspend fun sendCloud(action: ActionId): CommandResult
    }

    /**
     * 执行一条自动化链。
     *
     * @param chain    目标链
     * @param snapshot 当前车况
     * @param now      当前时刻（ms）
     * @param lastRssi 最近实测 RSSI
     * @param charging 手机是否充电
     * @param tempPaused 是否临时暂停
     * @param tempPark 是否临时下车
     * @param cloudFallback 是否云端兜底链
     */
    fun execute(
        chain: GuardActionGate.Chain,
        snapshot: VehicleSnapshot?,
        now: Long,
        lastRssi: Int,
        charging: Boolean,
        tempPaused: Boolean,
        tempPark: Boolean,
        cloudFallback: Boolean,
    ) {
        // 1) 完整拦截链。
        val verdict = GuardActionGate.check(
            chain = chain,
            snapshot = snapshot,
            now = now,
            sceneGuard = sceneGuard,
            charging = charging,
            tempPaused = tempPaused,
            tempPark = tempPark,
            cloudFallback = cloudFallback,
            lastRssi = lastRssi,
        )
        if (!verdict.allow) {
            // 拦截链未放行：记录一条失败动作，拦截原因写入 note/detail。
            feedback.begin(
                action = actionLabel(chain),
                trigger = if (cloudFallback) ActionFeedback.TRIGGER_CONN_LOST else triggerOf(chain),
                note = verdict.message.ifEmpty { "拦截" },
                rssi = lastRssi,
                judged = lastRssi,
            ).also { id ->
                feedback.finish(id = id, ok = false, detail = "拦截：${verdict.reason}")
            }
            return
        }

        // 2) 发帧（云端兜底走云通道，其余走 BLE 直连）。
        scope.launch {
            val result = if (cloudFallback) {
                sender.sendCloud(actionOf(chain))
            } else {
                sender.sendBle(actionOf(chain))
            }
            // 3) ControlVerifier 按当前车况复核（动作前快照；未达成不谎报成功）。
            val action = actionOf(chain)
            val verify = ControlVerifier.verify(controlAction(action), snapshot, now)
            // 4) ActionFeedback 记录动作、回执与复核结果。
            val ok = result is CommandResult.Confirmed
            feedback.begin(
                action = actionLabel(chain),
                trigger = if (cloudFallback) ActionFeedback.TRIGGER_CONN_LOST else triggerOf(chain),
                note = verdict.message.ifEmpty { "已派发" },
                rssi = lastRssi,
                judged = lastRssi,
            ).also { id ->
                feedback.finish(
                    id = id,
                    ok = ok && verify.confirmed,
                    detail = resultLabel(result) + " 复核：${verify.detail}",
                    verifiedLock = action == ActionId.LOCK && verify.confirmed,
                    verifiedPowerOff = action == ActionId.ENGINE_STOP && verify.confirmed,
                )
            }
        }
    }

    /** 把 ActionId 映射到 ControlVerifier 的动作枚举。 */
    private fun controlAction(action: ActionId) = when (action) {
        ActionId.UNLOCK -> ControlVerifier.Action.UNLOCK
        ActionId.LOCK -> ControlVerifier.Action.LOCK
        ActionId.WINDOWS_CLOSE -> ControlVerifier.Action.WINDOWS_CLOSE
        ActionId.ENGINE_STOP -> ControlVerifier.Action.POWER_OFF
        else -> ControlVerifier.Action.LOCK
    }

    private fun actionOf(chain: GuardActionGate.Chain): ActionId = when (chain) {
        GuardActionGate.Chain.APPROACH_UNLOCK -> ActionId.UNLOCK
        GuardActionGate.Chain.LEAVE_LOCK -> ActionId.LOCK
        GuardActionGate.Chain.LOCK_RECHECK -> ActionId.LOCK
        GuardActionGate.Chain.LOCK_CLOSE_WINDOWS -> ActionId.WINDOWS_CLOSE
        GuardActionGate.Chain.LOCK_FLAMEOUT -> ActionId.ENGINE_STOP
        GuardActionGate.Chain.CLOUD_FALLBACK_LOCK -> ActionId.LOCK
    }

    private fun actionLabel(chain: GuardActionGate.Chain): String =
        if (chain == GuardActionGate.Chain.APPROACH_UNLOCK) ActionFeedback.ACTION_UNLOCK
        else ActionFeedback.ACTION_LOCK

    private fun triggerOf(chain: GuardActionGate.Chain): String = when (chain) {
        GuardActionGate.Chain.APPROACH_UNLOCK -> ActionFeedback.TRIGGER_AUTO_APPROACH
        GuardActionGate.Chain.LEAVE_LOCK,
        GuardActionGate.Chain.LOCK_RECHECK,
        -> ActionFeedback.TRIGGER_AUTO_LEAVE
        GuardActionGate.Chain.LOCK_CLOSE_WINDOWS -> ActionFeedback.TRIGGER_AUTO_LEAVE
        GuardActionGate.Chain.LOCK_FLAMEOUT -> ActionFeedback.TRIGGER_AUTO_LEAVE
        GuardActionGate.Chain.CLOUD_FALLBACK_LOCK -> ActionFeedback.TRIGGER_CONN_LOST
    }

    private fun resultLabel(result: CommandResult): String = when (result) {
        is CommandResult.Confirmed -> "已确认（${result.latencyMs}ms）"
        is CommandResult.Sent -> "已发出，等待回执"
        is CommandResult.Failed -> "失败：${result.error.userMessage}"
    }

    /** 供注入用的 BLE 请求构造（保留与 BleLiveController 一致的口径）。 */
    companion object {
        fun request(action: ActionId, now: Long) = CommandRequest(
            action = action,
            policy = ChannelPolicy.BLE_ONLY,
            trigger = TriggerSource.AUTOMATION,
            createdAt = now,
        )
    }
}
