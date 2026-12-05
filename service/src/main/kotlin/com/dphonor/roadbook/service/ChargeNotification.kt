package com.dphonor.roadbook.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build

/**
 * ROADMAP F11：充电阈值提醒通知（只通知，不下发指令）。
 * 通道 "charge_alert"，IMPORTANCE_DEFAULT；文案固定，点击回 App。
 */
object ChargeNotification {

    const val CHANNEL_ID = "charge_alert"
    const val NOTIF_ID = 4104

    /** 文案生成（可脱离 Android 单测）。 */
    fun textFor(thresholdPercent: Int): String = "车辆电量已到 $thresholdPercent%，可以拔枪或继续充电"

    /**
     * 发送阈值提醒（通知权限缺失/通道失败静默，不打断守护循环）。
     * @return 实际发出返回 true
     */
    fun notifyThresholdReached(context: Context, now: Long): Boolean = runCatching {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        val threshold = com.dphonor.roadbook.data.charge.ChargePrefs.thresholdPercent(context)
        createChannel(manager)
        manager.notify(NOTIF_ID, build(context, textFor(threshold)))
        true
    }.getOrDefault(false)

    private fun createChannel(manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "充电提醒",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "电量到设定阈值时提醒（只通知不下发指令）"
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }

    private fun build(context: Context, text: String): Notification {
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: android.content.Intent()
        open.flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
        val pending = android.app.PendingIntent.getActivity(
            context,
            NOTIF_ID,
            open,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }
        return builder
            .setContentTitle("充电提醒")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
    }
}
