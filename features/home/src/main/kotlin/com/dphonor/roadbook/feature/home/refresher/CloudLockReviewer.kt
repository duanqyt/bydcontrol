package com.dphonor.roadbook.feature.home.refresher

import android.content.Context
import com.dphonor.roadbook.core.runtime.ActionFeedback
import com.dphonor.roadbook.core.runtime.LockReview
import com.dphonor.roadbook.core.state.VehicleStateCache
import com.dphonor.roadbook.data.automation.AutomationSettings
import kotlinx.coroutines.delay

/**
 * 锁车复核器（阶段 3，照 qinl VehicleScreen.kt:187-207/272-286 freshStatus 语义）。
 *
 * 锁车/解锁 Confirmed 后：拉一次新鲜车况，校验 [VehicleStatusRefresher.ui] 的
 * lastVehicleRefreshAt ≥ actionAt（拒绝旧缓存报成功），再经 [LockReview.review]
 * 输出三态文案。窗口 15s/20s 两次尝试（qinl 语义）：首次失败/未确认则等 20s 再拉一次。
 *
 * 复核结果经 [ActionFeedback] 记录（构造时注入 KeyValueStore 实现，app 层供
 * PrefsKeyValueStore）。
 */
object CloudLockReviewer {

    /**
     * 复核窗口（收敛冲刺 P1-11）：唯一参数 [AutomationSettings.LOCK_VERIFY_WINDOW_MS]
     * （15s，guard prefs 同源）。首次尝试前等 15s，失败后再等 15s 重试一次；
     * 旧的 15s/20s 双常量与设置页 1-10s 滑条已删除。
     */
    private val FIRST_WINDOW_MS = AutomationSettings.LOCK_VERIFY_WINDOW_MS
    private val SECOND_WINDOW_MS = AutomationSettings.LOCK_VERIFY_WINDOW_MS

    /**
     * 对一次已确认的锁车/解锁动作做复核。
     *
     * @param action 复核动作（锁车/解锁）。
     * @param actionAt 动作下发时刻（毫秒），用于校验车况新鲜度。
     * @param feedback ActionFeedback，记录复核结果；传 null 时跳过记录。
     * @return 最终三态结果。
     */
    suspend fun review(
        context: Context,
        action: LockReview.Action,
        actionAt: Long,
        feedback: ActionFeedback?,
    ): LockReview.Result {
        // ActionFeedback 记录：动作派发时 begin，复核结果 finish。
        // 只在 feedback 非空时 begin，避免拿到 nullable id 再传进 finish。
        fun record(result: LockReview.Result) {
            val fb = feedback ?: return
            val id = fb.begin(
                action = if (action == LockReview.Action.LOCK) ActionFeedback.ACTION_LOCK
                else ActionFeedback.ACTION_UNLOCK,
                trigger = ActionFeedback.TRIGGER_MANUAL,
                note = "锁车复核",
                rssi = -999,
                judged = -999,
            )
            fb.finish(id = id, ok = result.confirmed, detail = result.label)
        }
        // 首次尝试：拉一次新鲜车况。
        val first = pullAndReview(context, action, actionAt)
        if (first.confirmed || first.contradicted) {
            record(first)
            return first
        }
        // 首次未确认：等二次窗口再拉一次（qinl 15s/20s 两次尝试语义）。
        delay(SECOND_WINDOW_MS)
        val second = pullAndReview(context, action, actionAt)
        record(second)
        return second
    }

    /** 拉一次新鲜车况并做复核；拉取失败时返回未确认态，绝不报成功。 */
    private suspend fun pullAndReview(
        context: Context,
        action: LockReview.Action,
        actionAt: Long,
    ): LockReview.Result {
        // 拉取前先等首次窗口，给车端/云端一点回写时间。
        delay(FIRST_WINDOW_MS)
        val ok = VehicleStatusRefresher.refresh(context)
        if (!ok) {
            // 拉取失败：不清缓存，返回未确认，绝不报成功。
            return LockReview.Result(LockReview.Outcome.UNCONFIRMED, unconfirmedLabel(action))
        }
        val refreshAt = VehicleStatusRefresher.ui.value.lastVehicleRefreshAt
        // 新鲜度校验：刷新时刻必须 ≥ 动作时刻，拒绝旧缓存报成功。
        if (refreshAt < actionAt) {
            return LockReview.Result(LockReview.Outcome.UNCONFIRMED, unconfirmedLabel(action))
        }
        return LockReview.review(
            action = action,
            snapshot = VehicleStateCache.state.value,
            actionAt = actionAt,
            now = System.currentTimeMillis(),
        )
    }

    private fun unconfirmedLabel(action: LockReview.Action): String =
        if (action == LockReview.Action.LOCK) LockReview.LABEL_LOCK_UNCONFIRMED
        else LockReview.LABEL_UNLOCK_UNCONFIRMED
}
