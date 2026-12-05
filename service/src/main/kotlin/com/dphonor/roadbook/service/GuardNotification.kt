package com.dphonor.roadbook.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log

/**
 * ROADMAP F2：锁车失败告警通知（任务板 T036 第一段）。
 *
 * 锁车链终态 FAILED（GuardActionExecutor 记录 ok=false 且含锁车语义的失败）时发系统通知：
 *  - 通道 "guard_alert"，IMPORTANCE_HIGH（锁车失败是安全相关事件，必须拉横幅）；
 *  - 点击跳转 App（与前台通知同一入口 pendingIntent）；
 *  - 两种文案：锁车指令失败（FAILED） / 离车未锁但车况异常（拦截链放行失败或复核矛盾）；
 *  - 同文案 60s 去重，防执行链重试/复核反复刷屏；
 *  - 锁车成功（reportLockOk / 链级 CONFIRMED）时撤销已有告警通知；
 *  - **只通知不发指令**：不绕过防误触确认，不触发任何补锁/重发动作。
 *
 * 独立对象而非 Service 内联：文案/去重/撤销逻辑可脱离 Android Service 单测（文字断言 +
 * 模拟 NotificationManager 记录器）；真机接线在 [BydControlService]。
 */
object GuardNotification {

    /** 通知通道 ID（任务规格）。 */
    const val CHANNEL_ID = "guard_alert"

    /** 通知 ID（独立于前台 4101 / 门态拦截 4102）。 */
    const val NOTIF_ID = 4103

    /** 同文案去重窗口（ms）。 */
    const val DEDUPE_MS = 60_000L

    /** 告警文案：锁车指令链终态失败。 */
    const val TEXT_LOCK_FAILED = "锁车失败：自动锁车指令未成功，请手动确认车辆已锁"

    /** 告警文案：离车未锁 + 车况异常（门/窗/尾箱未关等导致锁车未完成）。 */
    const val TEXT_VEHICLE_ABNORMAL = "离车未锁：车况异常（门窗/后备箱未关），请回车检查"

    /** 通知标题。 */
    const val TITLE = "自动锁车告警"

    /**
     * 文案选择：锁车链失败原因 → 用户文案。
     * detail 含「拦截」/车况语义（门/窗/尾箱/引擎盖）→ 车况异常文案；
     * 其余 FAILED（BLE 失败/云拒绝/无 ACK 等）→ 锁车失败文案。
     */
    fun textFor(detail: String): String {
        val d = detail
        val vehicleAbnormal = listOf("拦截", "车门", "车窗", "后备箱", "引擎盖", "车况")
            .any { d.contains(it) }
        return if (vehicleAbnormal) TEXT_VEHICLE_ABNORMAL else TEXT_LOCK_FAILED
    }

    /** 是否为可发告警的锁车链终态失败（门态拦截 60s 通知走 BydControlService 旧链，不重复）。 */
    fun shouldNotify(ok: Boolean, pending: Boolean, detail: String): Boolean {
        if (ok || pending) return false
        val d = detail
        // 已有专责通知链的原因不重复告警（门态拦截由 BydControlService.maybeNotifyLockBlocked 处理）。
        val doorBlocked = listOf("车门未关", "后备箱未关", "引擎盖未关").any { d.contains(it) }
        if (doorBlocked) return false
        // 只对锁车语义失败告警（解锁失败不在此链）。
        return d.contains("失败") || d.contains("拦截") || d.contains("未确认")
    }

    /**
     * 发送告警通知（同文案 [DEDUPE_MS] 去重）。
     * @param now 当前时刻（ms）
     * @param detail 失败详情（决定文案）
     * @return 实际发出返回 true；去重/权限失败返回 false
     */
    fun notifyLockFailed(context: Context, now: Long, detail: String): Boolean {
        if (!shouldNotify(ok = false, pending = false, detail = detail)) return false
        val text = textFor(detail)
        val last = lastNoticeAt[text]
        if (last != null && now - last < DEDUPE_MS) return false
        lastNoticeAt[text] = now
        return runCatching {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return false
            createChannel(manager)
            manager.notify(NOTIF_ID, build(context, text))
            true
        }.getOrElse {
            Log.w("GuardNotification", "锁车失败告警通知失败: ${it.message}")
            false
        }
    }

    /** 锁车成功：撤销已有告警通知（若当前有）。 */
    fun cancelIfActive(context: Context) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)
                ?.cancel(NOTIF_ID)
        }
    }

    /** 测试/诊断：清空去重状态。 */
    fun resetDedupeState() {
        lastNoticeAt.clear()
    }

    /** 测试/诊断：当前去重表快照（文案 → 最近发送时刻）。 */
    fun dedupeSnapshot(): Map<String, Long> = lastNoticeAt.toMap()

    /**
     * 单测注入路径：跳过 NotificationManager（Android 运行时依赖），只走文案选择 + 去重。
     * @return (是否实际会发出, 选中的文案)
     */
    internal fun notifyLockFailedForTest(now: Long, detail: String): TestOutcome {
        if (!shouldNotify(ok = false, pending = false, detail = detail)) return TestOutcome(false, "")
        val text = textFor(detail)
        val last = lastNoticeAt[text]
        if (last != null && now - last < DEDUPE_MS) return TestOutcome(false, text)
        lastNoticeAt[text] = now
        return TestOutcome(true, text)
    }

    /** 单测注入路径的返回值。 */
    internal data class TestOutcome(val notified: Boolean, val text: String)

    // ---- 内部 ----

    private val lastNoticeAt = HashMap<String, Long>()

    private fun createChannel(manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "锁车告警",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "自动锁车失败/离车未锁车况异常时提醒"
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    private fun build(context: Context, text: String): Notification {
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent()
        open.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        open.putExtra("tab", "BLE")
        val pending = PendingIntent.getActivity(
            context,
            NOTIF_ID,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        return builder
            .setContentTitle(TITLE)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
    }
}
