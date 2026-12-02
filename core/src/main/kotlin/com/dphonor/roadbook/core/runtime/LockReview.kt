package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.VehicleSnapshot

/**
 * 锁车复核（阶段 3，照 qinl VehicleScreen.kt:187-207/272-286 freshStatus 语义）。
 *
 * 纯函数：不接触网络/线程，只依据调用方传入的新鲜车况做判定。
 *
 * 复核语义（三态，绝不把「指令已受理」当成功）：
 *  - 必须校验车况新鲜度：[snapshot] 的 observedAt（服务端样本时间）必须 ≥ [actionAt]
 *    （动作下发时刻），拒绝用动作之前的旧缓存报成功；
 *  - 校验通过后走 [ControlVerifier.verify] 判定门锁目标是否达成，
 *    再结合电源态输出「已锁车 · 已下电 / 已锁车 · 车辆仍上电」；
 *  - 校验不通过（车况缺失/过期/样本时间早于动作时刻）→ 第三态
 *    「指令已发送，但车况未确认，请手动检查」，不宣称成功也不断言失败。
 */
object LockReview {

    enum class Action { LOCK, UNLOCK }

    enum class Outcome {
        /** 车况明确显示目标状态已达成，且电源态符合预期。 */
        CONFIRMED,

        /** 车况明确显示目标状态未达成或电源态与预期相反。 */
        CONTRADICTED,

        /** 没拿到可用的新鲜车况，不能宣称成功，也不能断言失败。 */
        UNCONFIRMED,
    }

    data class Result(
        val outcome: Outcome,
        /** 用户可读三态文案（照审计④/qinl 语义，不猜）。 */
        val label: String,
        val proofAgeMs: Long = -1L,
    ) {
        val confirmed: Boolean get() = outcome == Outcome.CONFIRMED
        val contradicted: Boolean get() = outcome == Outcome.CONTRADICTED
        val unconfirmed: Boolean get() = outcome == Outcome.UNCONFIRMED
    }

    /** 锁车复核三态文案。 */
    const val LABEL_LOCKED_OFF = "已锁车 · 已下电"
    const val LABEL_LOCKED_POWERED = "已锁车 · 车辆仍上电"
    const val LABEL_LOCK_UNCONFIRMED = "指令已发送，但车况未确认，请手动检查"

    /** 解锁复核三态文案。 */
    const val LABEL_UNLOCKED_OFF = "已解锁 · 已下电"
    const val LABEL_UNLOCKED_POWERED = "已解锁 · 车辆仍上电"
    const val LABEL_UNLOCK_UNCONFIRMED = "指令已发送，但车况未确认，请手动检查"

    /** 车况明确与目标相反（不是“未确认”，是失败）。 */
    const val LABEL_LOCK_CONTRADICTED = "锁车未成功，请手动检查"
    const val LABEL_UNLOCK_CONTRADICTED = "解锁未成功，请手动检查"

    /**
     * @param actionAt 动作下发时刻（毫秒）。车况服务端样本时间必须 ≥ 该时刻才算新鲜。
     * @param maxAgeMs 车况样本允许的最大年龄（毫秒）。锁/门/窗默认 30s，与 [ControlVerifier] 一致。
     */
    fun review(
        action: Action,
        snapshot: VehicleSnapshot?,
        actionAt: Long,
        now: Long,
        maxAgeMs: Long = 30_000L,
    ): Result {
        if (snapshot == null) {
            return Result(Outcome.UNCONFIRMED, unconfirmedLabel(action))
        }
        val serverSampleAt = snapshot.observedAt
        if (serverSampleAt <= 0L) {
            return Result(Outcome.UNCONFIRMED, unconfirmedLabel(action))
        }
        // 新鲜度校验：车况样本必须 ≥ 动作时刻，拒绝动作之前的旧缓存报成功。
        if (serverSampleAt < actionAt) {
            return Result(
                Outcome.UNCONFIRMED,
                unconfirmedLabel(action),
                proofAgeMs = now - serverSampleAt,
            )
        }
        val age = now - serverSampleAt
        if (age < 0L || age > maxAgeMs) {
            return Result(
                Outcome.UNCONFIRMED,
                unconfirmedLabel(action),
                proofAgeMs = age,
            )
        }

        val targetAction = if (action == Action.LOCK) ControlVerifier.Action.LOCK else ControlVerifier.Action.UNLOCK
        val verdict = ControlVerifier.verify(targetAction, snapshot, now, maxAgeMs)
        return when (verdict.verdict) {
            ControlVerifier.Verdict.UNCONFIRMED ->
                Result(Outcome.UNCONFIRMED, unconfirmedLabel(action), verdict.proofAgeMs)

            ControlVerifier.Verdict.CONTRADICTED ->
                Result(Outcome.CONTRADICTED, contradictedLabel(action), verdict.proofAgeMs)

            ControlVerifier.Verdict.CONFIRMED -> {
                // 目标状态已达成，再结合电源态区分「已下电 / 仍上电」。
                val poweredOn = snapshot.power.value
                val poweredOnText = poweredOn != null &&
                    poweredOn != PowerState.UNKNOWN && poweredOn != PowerState.OFF
                if (poweredOnText) {
                    Result(Outcome.CONFIRMED, poweredLabel(action, powered = true), verdict.proofAgeMs)
                } else {
                    Result(Outcome.CONFIRMED, poweredLabel(action, powered = false), verdict.proofAgeMs)
                }
            }
        }
    }

    private fun unconfirmedLabel(action: Action): String =
        if (action == Action.LOCK) LABEL_LOCK_UNCONFIRMED else LABEL_UNLOCK_UNCONFIRMED

    private fun contradictedLabel(action: Action): String =
        if (action == Action.LOCK) LABEL_LOCK_CONTRADICTED else LABEL_UNLOCK_CONTRADICTED

    private fun poweredLabel(action: Action, powered: Boolean): String =
        if (action == Action.LOCK) {
            if (powered) LABEL_LOCKED_POWERED else LABEL_LOCKED_OFF
        } else {
            if (powered) LABEL_UNLOCKED_POWERED else LABEL_UNLOCKED_OFF
        }
}
