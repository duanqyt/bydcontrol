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
import com.dphonor.roadbook.core.runtime.IgnitionGate
import com.dphonor.roadbook.core.runtime.presence.RssiBus
import com.dphonor.roadbook.core.runtime.presence.SceneGuard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
 * 伴随链（锁车+关窗 / 锁车+熄火）是串行安全链：先发 LOCK 并用动作后的新鲜车况确认
 * 锁车成功，才继续关窗/熄火；锁车未确认或车况矛盾时立即停止，绝不把伴随动作和
 * 锁车“互相替换”。每条链只写一条链级 ActionFeedback。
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
    /** 当前车况快照提供者（服务注入 vehicleRepo.snapshot.value）。 */
    private val snapshotProvider: () -> VehicleSnapshot? = { null },
    /** 发帧后强制刷新车况（服务注入云端/车况刷新）。 */
    private val refreshSnapshot: suspend () -> Unit = {},
    /** 发帧后等待「新鲜车况」的最长时间；超时只记待确认，不用旧车况判失败。 */
    private val verifyTimeoutMs: Long = 12_000L,
    /** 等待新鲜车况的轮询间隔。 */
    private val verifyPollMs: Long = 400L,
    /** retryable 失败的重试间隔（审计 P1：BLE/云控单次抖动不应让本周期动作丢失）。 */
    private val retryDelayMs: Long = 2_000L,
    /** ROADMAP A2：幂等时钟（单测注入；默认系统时钟）。 */
    private val idempotencyClock: () -> Long = System::currentTimeMillis,
    /**
     * ROADMAP F2：锁车链终态回调（ok=链级成功，detail=最终 detail）。
     * 服务注入告警通知（FAILED → guard_alert 高优通知；成功 → 撤销已有告警）。
     * 回调在执行协程内同步调用，只通知不发指令。
     */
    private val onLockChainFinished: ((ok: Boolean, detail: String) -> Unit)? = null,
) {

    /** 发帧抽象：BLE 直连或云端兜底。 */
    interface Sender {
        /** 发 BLE 动作。 */
        suspend fun sendBle(action: ActionId): CommandResult

        /** 发云端兜底动作（如云锁车）。 */
        suspend fun sendCloud(action: ActionId): CommandResult
    }

    /** 单步复核结果（链级汇总用）。 */
    private enum class StepStatus { CONFIRMED, PENDING, FAILED }

    /** ROADMAP A2：幂等缓存条目（发送结果 + 记录时刻）。 */
    private data class CachedSend(val result: CommandResult, val recordedAt: Long)

    /** ROADMAP A2：幂等键 → 缓存；访问限于执行协程（scope.launch 单协程链内）。 */
    private val sendWithRetryCache = LinkedHashMap<String, CachedSend>()

    private data class Step(val status: StepStatus, val detail: String) {
        val confirmed: Boolean get() = status == StepStatus.CONFIRMED

        fun label(): String = when (status) {
            StepStatus.CONFIRMED -> "已确认：$detail"
            StepStatus.PENDING -> "待确认：$detail"
            StepStatus.FAILED -> "失败：$detail"
        }
    }

    /** 一次「发送 + 动作后新鲜车况复核」的完整证据。 */
    private data class VerifiedStep(
        val result: CommandResult,
        /** 动作后采到的车况；发送失败或无新鲜车况时为 null。 */
        val snapshot: VehicleSnapshot?,
        val verify: ControlVerifier.Result,
        val step: Step,
    )

    /**
     * 执行一条自动化链。
     *
     * @param chain    目标链
     * @param snapshot 当前车况
     * @param now      当前时刻（ms）；同时作为 ROADMAP A2 幂等键的时间分量
     * @param lastRssi 最近实测 RSSI
     * @param charging 手机是否充电
     * @param tempPaused 是否临时暂停
     * @param tempPark 是否临时下车
     * @param cloudFallback 是否云端兜底链
     * @param outsidePresence 是否已确认车外/离开中（熄火等价证明；不得硬编码 true）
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
        outsidePresence: Boolean = false,
    ) {
        // ROADMAP A2：链级幂等键 = chain+actionAt 毫秒值。执行链内部（sendAndVerify →
        // sendWithRetry）在每次真实下发前先查缓存：同键 5s 内重复请求直接复用上一次结果，
        // 防超时重发/重复回调造成指令风暴；手动路径（BleLiveController lockChain）已自带
        // chainId 幂等，本键只覆盖引擎/执行链侧（LOCK_RECHECK / CLOUD_LOCK / UNLOCK 链）。
        val idempotencyKey = "${chain.name}@$now"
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
            outsidePresence = outsidePresence,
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

        // 2) 放行后按链执行（每条链只 begin/finish 一次，中间步骤不单独记反馈）。
        scope.launch {
            val id = feedback.begin(
                action = actionLabel(chain),
                trigger = if (cloudFallback) ActionFeedback.TRIGGER_CONN_LOST else triggerOf(chain),
                note = verdict.message.ifEmpty { "已派发" },
                rssi = lastRssi,
                judged = lastRssi,
            )
            when (chain) {
                GuardActionGate.Chain.LOCK_CLOSE_WINDOWS -> executeLockThenCloseWindows(id, idempotencyKey)
                GuardActionGate.Chain.LOCK_FLAMEOUT -> executeLockThenFlameout(id, idempotencyKey, outsidePresence)
                else -> executeSingle(id, chain, cloudFallback, idempotencyKey)
            }
        }
    }

    /** 其它链：保持单动作（发帧 → 复核 → 记录）。 */
    private suspend fun executeSingle(
        id: String,
        chain: GuardActionGate.Chain,
        cloudFallback: Boolean,
        idempotencyKey: String,
    ) {
        val action = actionOf(chain)
        val verified = sendAndVerify(action, cloudFallback, idempotencyKey)
        pushEventIfConfirmed(chain, verified)
        val lockFamily = chain != GuardActionGate.Chain.APPROACH_UNLOCK
        feedback.finish(
            id = id,
            ok = verified.step.confirmed,
            detail = verified.step.label(),
            verifiedLock = action == ActionId.LOCK && verified.step.confirmed,
            verifiedPowerOff = action == ActionId.ENGINE_STOP && verified.step.confirmed,
        )
        // ROADMAP F2：锁车族链终态回调（告警通知在服务层接线；只通知不发指令）。
        if (lockFamily) onLockChainFinished?.invoke(verified.step.confirmed, verified.step.label())
    }

    /**
     * 锁车 + 关窗串行链：
     * LOCK → 等动作后新鲜车况复核锁车 → 未确认/矛盾立即停 → WINDOWS_CLOSE → 复核全关。
     */
    private suspend fun executeLockThenCloseWindows(id: String, idempotencyKey: String) {
        val lock = sendAndVerify(ActionId.LOCK, cloudFallback = false, idempotencyKey = idempotencyKey)
        if (!lock.step.confirmed) {
            val detail = Step(
                lock.step.status,
                "锁车未确认，已停止关窗：${lock.step.detail}",
            ).label()
            feedback.finish(
                id = id,
                ok = false,
                detail = detail,
                verifiedLock = false,
            )
            // ROADMAP F2：锁车未确认（关窗链的锁车步）也触发告警回调。
            onLockChainFinished?.invoke(false, detail)
            return
        }
        pushEventIfConfirmed(GuardActionGate.Chain.LOCK_CLOSE_WINDOWS, lock)

        val windows = sendAndVerify(
            ActionId.WINDOWS_CLOSE,
            cloudFallback = false,
            // 伴随动作共用链级幂等键 + 动作名后缀：同链关窗 5s 内重复也去重。
            idempotencyKey = "$idempotencyKey#${ActionId.WINDOWS_CLOSE.name}",
        )
        val ok = windows.step.confirmed
        val detail = when (windows.step.status) {
            StepStatus.CONFIRMED ->
                "已确认：锁车已确认，关窗已确认（${windows.step.detail}）"
            StepStatus.PENDING ->
                "待确认：锁车已确认，关窗待确认（${windows.step.detail}）"
            StepStatus.FAILED ->
                "失败：锁车已确认，关窗未成功（${windows.step.detail}）"
        }
        feedback.finish(
            id = id,
            ok = ok,
            detail = detail,
            verifiedLock = true,
            verifiedPowerOff = false,
        )
        // ROADMAP F2：锁车已确认时撤销已有告警（关窗失败不告警锁车）。
        onLockChainFinished?.invoke(true, detail)
    }

    /**
     * 锁车 + 熄火串行链：
     * LOCK → 复核锁车 → 未确认立即停 → 动作后新鲜车况 + lockConfirmed=true + outsidePresence
     * 重新过 IgnitionGate → 不放行停 → ENGINE_STOP → 复核已下电。
     */
    private suspend fun executeLockThenFlameout(
        id: String,
        idempotencyKey: String,
        outsidePresence: Boolean,
    ) {
        val lock = sendAndVerify(ActionId.LOCK, cloudFallback = false, idempotencyKey = idempotencyKey)
        if (!lock.step.confirmed) {
            val detail = Step(
                lock.step.status,
                "锁车未确认，已停止熄火：${lock.step.detail}",
            ).label()
            feedback.finish(
                id = id,
                ok = false,
                detail = detail,
                verifiedLock = false,
            )
            // ROADMAP F2：锁车未确认（关窗/熄火链的锁车步）也触发告警回调。
            onLockChainFinished?.invoke(false, detail)
            return
        }
        pushEventIfConfirmed(GuardActionGate.Chain.LOCK_FLAMEOUT, lock)

        // 熄火前置必须在“锁车后的新鲜车况”上重新判定：锁车成功不等于可以熄火。
        val lockSnapshot = lock.snapshot
        if (lockSnapshot == null) {
            val detail = "失败：锁车已确认，但无动作后车况，已停止熄火"
            feedback.finish(
                id = id,
                ok = false,
                detail = detail,
                verifiedLock = true,
            )
            // ROADMAP F2：锁车已确认即撤销告警（熄火失败不告警锁车）。
            onLockChainFinished?.invoke(true, detail)
            return
        }
        val ignition = IgnitionGate.evaluate(
            snapshot = lockSnapshot,
            lockConfirmed = true,
            now = System.currentTimeMillis(),
            outsidePresence = outsidePresence,
        )
        if (ignition.skip) {
            // 车况已经证明下电/熄火：不重复发 0x09，但这是已确认的成功结果。
            val detail = "已确认：锁车已确认；${ignition.reason}"
            feedback.finish(
                id = id,
                ok = true,
                detail = detail,
                verifiedLock = true,
                verifiedPowerOff = true,
            )
            onLockChainFinished?.invoke(true, detail)
            return
        }
        if (!ignition.allowSend) {
            val detail = "拦截：锁车已确认，熄火前置未通过：${ignition.reason}"
            feedback.finish(
                id = id,
                ok = false,
                detail = detail,
                verifiedLock = true,
            )
            // ROADMAP F2：锁车已确认即撤销告警（熄火被拦不告警锁车）。
            onLockChainFinished?.invoke(true, detail)
            return
        }

        val powerOff = sendAndVerify(
            ActionId.ENGINE_STOP,
            cloudFallback = false,
            idempotencyKey = "$idempotencyKey#${ActionId.ENGINE_STOP.name}",
        )
        val ok = powerOff.step.confirmed
        val detail = when (powerOff.step.status) {
            StepStatus.CONFIRMED ->
                "已确认：锁车已确认，熄火已确认（${powerOff.step.detail}）"
            StepStatus.PENDING ->
                "待确认：锁车已确认，熄火待确认（${powerOff.step.detail}）"
            StepStatus.FAILED ->
                "失败：锁车已确认，熄火未成功（${powerOff.step.detail}）"
        }
        feedback.finish(
            id = id,
            ok = ok,
            detail = detail,
            verifiedLock = true,
            verifiedPowerOff = ok,
        )
        // ROADMAP F2：锁车已确认即撤销告警（熄火结果不影响锁车告警状态）。
        onLockChainFinished?.invoke(true, detail)
    }

    /** 发送一个动作，并只用车况复核该动作的结果。 */
    private suspend fun sendAndVerify(
        action: ActionId,
        cloudFallback: Boolean,
        idempotencyKey: String,
    ): VerifiedStep {
        val result = sendWithRetry(action, cloudFallback, idempotencyKey)
        val sentAt = System.currentTimeMillis()
        if (result is CommandResult.Failed) {
            return VerifiedStep(
                result = result,
                snapshot = null,
                verify = ControlVerifier.Result(ControlVerifier.Verdict.UNCONFIRMED, "发送失败"),
                step = Step(StepStatus.FAILED, result.error.userMessage),
            )
        }
        val verifySnapshot = awaitFreshSnapshot(sentAt)
        val verify = if (verifySnapshot == null) {
            ControlVerifier.Result(
                ControlVerifier.Verdict.UNCONFIRMED,
                "无动作后新鲜车况，待确认",
            )
        } else {
            ControlVerifier.verify(controlAction(action), verifySnapshot, System.currentTimeMillis())
        }
        val status = when {
            verify.confirmed -> StepStatus.CONFIRMED
            verify.contradicted -> StepStatus.FAILED
            else -> StepStatus.PENDING
        }
        val detail = when (status) {
            // BLE 只回 Sent 但车况复核通过，同样算成功；回执本身不作为唯一证据。
            StepStatus.CONFIRMED ->
                if (result is CommandResult.Sent) {
                    "${verify.detail}（已发出，复核通过）"
                } else {
                    verify.detail
                }
            else -> verify.detail
        }
        return VerifiedStep(
            result = result,
            snapshot = verifySnapshot,
            verify = verify,
            step = Step(status, detail),
        )
    }

    /**
     * 发送一个动作，retryable 失败（BLE 忙/写失败/无 ACK/云端离线等）延迟重试一次。
     *
     * 审计 P1：原先 BLE/云控发一次失败就结束本周期——BLE 通道偶发 busy、云控抖动
     * 都会让「离车锁车」直接丢失。这里单次重试（间隔 [retryDelayMs]，默认 2s），
     * 不做多次重试：真实锁失败时由引擎的 LOCK_RECHECK 链（5s 粒度 ×3 次）兜底，
     * 本层重试只覆盖「单次抖动」。
     *
     * ROADMAP A2（执行链幂等键）：[idempotencyKey] = chain+actionAt 毫秒值（伴随动作
     * 带动作名后缀）。同键 5s 内的重复请求（超时重发/重复回调/重试撞车）直接复用
     * 第一次的发送结果——重试封顶一次 + 同键去重，双重防重复指令风暴。
     * 不可重试失败（车端拒绝、认证失效、PIN 锁定等）直接返回，不重试。
     */
    private suspend fun sendWithRetry(
        action: ActionId,
        cloudFallback: Boolean,
        idempotencyKey: String,
    ): CommandResult {
        sendWithRetryCache[idempotencyKey]?.let { cached ->
            if (idempotencyClock() - cached.recordedAt < IDEMPOTENCY_DEDUPE_MS) {
                return cached.result
            }
            sendWithRetryCache.remove(idempotencyKey)
        }
        val first = if (cloudFallback) sender.sendCloud(action) else sender.sendBle(action)
        val result = if (first !is CommandResult.Failed || !first.retryable) {
            first
        } else {
            delay(retryDelayMs)
            if (cloudFallback) sender.sendCloud(action) else sender.sendBle(action)
        }
        sendWithRetryCache[idempotencyKey] = CachedSend(result, idempotencyClock())
        while (sendWithRetryCache.size > IDEMPOTENCY_CACHE_MAX) {
            sendWithRetryCache.remove(sendWithRetryCache.keys.firstOrNull() ?: break)
        }
        return result
    }

    /**
     * 等一份「动作之后」的车况：sampleAt/observedAt 晚于发帧时刻才算证据。
     *
     * 刷新节奏（用户口径：任务执行后立即刷新车况）：
     *  - 先立刻拉一次（lastRefresh 初始 0 保证首圈必拉）；
     *  - 之后每 1s 再拉，直到拿到动作后新鲜样本或超时。
     * 首页 2s 静默轮询与此并行，这里保证自动化链（走近解锁/离开锁车等）
     * 的确认证据不依赖轮询时机。
     */
    private suspend fun awaitFreshSnapshot(sentAt: Long): VehicleSnapshot? {
        val initial = snapshotProvider() ?: return null
        if (isAfterSend(initial, sentAt)) return initial
        val deadline = sentAt + verifyTimeoutMs
        var lastRefresh = 0L
        while (System.currentTimeMillis() < deadline) {
            val nowMs = System.currentTimeMillis()
            if (nowMs - lastRefresh >= 1_000L) {
                lastRefresh = nowMs
                runCatching { refreshSnapshot() }
            }
            delay(verifyPollMs)
            val snap = snapshotProvider() ?: continue
            if (isAfterSend(snap, sentAt)) return snap
        }
        return null
    }

    /** 动作后新鲜度：车端样本时间或本机观测时间任一晚于发帧时刻即算新样本。 */
    private fun isAfterSend(snapshot: VehicleSnapshot, sentAt: Long): Boolean =
        snapshot.observedAt > sentAt || snapshot.sampleAt > sentAt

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

    /**
     * 自动动作确认成功后写入 [RssiBus]，让蓝牙页波形出现解锁/锁车事件竖线。
     *
     * 只在回执为 [CommandResult.Confirmed] 且车况复核确认成功时写；拦截、失败、
     * 待确认（包括 BLE 只回 Sent）都不写。串行锁车链只由锁车步骤写一次事件，
     * 后续关窗/熄火即使成功也不重复记锁车。
     */
    private fun pushEventIfConfirmed(chain: GuardActionGate.Chain, verified: VerifiedStep) {
        if (verified.result !is CommandResult.Confirmed || !verified.step.confirmed) return
        val event = when (chain) {
            GuardActionGate.Chain.APPROACH_UNLOCK -> RssiBus.EVENT_UNLOCK
            GuardActionGate.Chain.LEAVE_LOCK,
            GuardActionGate.Chain.LOCK_RECHECK,
            GuardActionGate.Chain.LOCK_CLOSE_WINDOWS,
            GuardActionGate.Chain.LOCK_FLAMEOUT,
            GuardActionGate.Chain.CLOUD_FALLBACK_LOCK,
            -> RssiBus.EVENT_LOCK
        }
        RssiBus.pushEvent(System.currentTimeMillis(), event)
    }

    private fun triggerOf(chain: GuardActionGate.Chain): String = when (chain) {
        GuardActionGate.Chain.APPROACH_UNLOCK -> ActionFeedback.TRIGGER_AUTO_APPROACH
        GuardActionGate.Chain.LEAVE_LOCK,
        GuardActionGate.Chain.LOCK_RECHECK,
        -> ActionFeedback.TRIGGER_AUTO_LEAVE
        GuardActionGate.Chain.LOCK_CLOSE_WINDOWS -> ActionFeedback.TRIGGER_AUTO_LEAVE
        GuardActionGate.Chain.LOCK_FLAMEOUT -> ActionFeedback.TRIGGER_AUTO_LEAVE
        GuardActionGate.Chain.CLOUD_FALLBACK_LOCK -> ActionFeedback.TRIGGER_CONN_LOST
    }

    /** 供注入用的 BLE 请求构造（保留与 BleLiveController 一致的口径）。 */
    companion object {
        /** ROADMAP A2：同键去重窗口（ms）——5s 内重复请求复用上一次发送结果。 */
        const val IDEMPOTENCY_DEDUPE_MS = 5_000L
        /** ROADMAP A2：幂等缓存容量上限。 */
        const val IDEMPOTENCY_CACHE_MAX = 32

        fun request(action: ActionId, now: Long) = CommandRequest(
            action = action,
            policy = ChannelPolicy.BLE_ONLY,
            trigger = TriggerSource.AUTOMATION,
            createdAt = now,
        )
    }
}
