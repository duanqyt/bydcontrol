package com.dphonor.roadbook.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.RemoteViews
import com.dphonor.roadbook.core.state.VehicleStateCache
import com.dphonor.roadbook.service.BydControlService

/**
 * 桌面组件：4×2 起步，可横向/纵向拉伸到 4×1 / 4×3 / 1×1。
 * 按钮通过 [BydControlService] 走同一把 BLE 通道，避免组件自己持有 GATT。
 *
 * 6 键（GAP §三.7 整改）：解锁 / 锁车 / 后备箱 / 空调（按车况智能开/关）/ 闪灯 / 寻车。
 * 后备箱固定发开尾门（service handleCommand 无 TRUNK_CLOSE 入口，关尾门走 App 内云端）。
 * 状态行（GAP P0-2/UI P0-2）：不再永远显示静态「打开 App 连接车辆」——
 * 有车况（BLE 或云端落盘）时显示锁态；指令下发后先显示「已发出：…」，3s 后回落到真实车况。
 */
class BydWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { id -> manager.updateAppWidget(id, buildViews(context)) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val (serviceAction, statusText) = when (intent.action) {
            ACTION_UNLOCK -> "UNLOCK" to R.string.widget_status_sent_unlock
            ACTION_LOCK -> "LOCK" to R.string.widget_status_sent_lock
            ACTION_TRUNK -> "TRUNK" to R.string.widget_status_sent_trunk
            ACTION_AC -> "AC" to R.string.widget_status_sent_ac
            ACTION_FLASH -> "FLASH" to R.string.widget_status_sent_flash
            ACTION_FIND -> "FIND" to R.string.widget_status_sent_find
            else -> null
        } ?: return

        // AC 智能键：按缓存空调态翻转；TRUNK 固定开尾门（service 无关尾门入口）。
        val command = if (serviceAction == "AC") {
            if (VehicleStateCache.state.value.ac.value?.on == true) "AC_OFF" else "AC_ON"
        } else {
            serviceAction
        }
        BydControlService.command(context, command)

        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, BydWidgetProvider::class.java))
        // 先把状态行置为「已发出：…」，3s 后回落为真实车况（车端回执/车况回写有延迟）。
        ids.forEach { id ->
            val views = buildViews(context)
            views.setTextViewText(R.id.widget_status, context.getString(statusText))
            manager.updateAppWidget(id, views)
        }
        Handler(Looper.getMainLooper()).postDelayed(
            { refreshAll(context) },
            STATUS_REVERT_DELAY_MS,
        )
    }

    /** 按当前车况重建全部组件（锁态可见 / 未连接回落静态文案）。 */
    private fun refreshAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, BydWidgetProvider::class.java))
        ids.forEach { id -> manager.updateAppWidget(id, buildViews(context)) }
    }

    private fun buildViews(context: Context): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_byd)
        views.setOnClickPendingIntent(R.id.widget_unlock, pending(context, ACTION_UNLOCK, 1))
        views.setOnClickPendingIntent(R.id.widget_lock, pending(context, ACTION_LOCK, 2))
        views.setOnClickPendingIntent(R.id.widget_trunk, pending(context, ACTION_TRUNK, 3))
        views.setOnClickPendingIntent(R.id.widget_ac, pending(context, ACTION_AC, 4))
        views.setOnClickPendingIntent(R.id.widget_flash, pending(context, ACTION_FLASH, 5))
        views.setOnClickPendingIntent(R.id.widget_find, pending(context, ACTION_FIND, 6))
        // 状态行动态化：缓存里有锁态（BLE 0x3D/0x32 或云端补丁落盘）就显示真实锁态，
        // 没有（从未刷新/未授权）才回落静态「打开 App 连接车辆」。
        views.setTextViewText(R.id.widget_status, statusText(context))
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
        if (open != null) {
            val pi = PendingIntent.getActivity(
                context, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            views.setOnClickPendingIntent(R.id.widget_title, pi)
            views.setOnClickPendingIntent(R.id.widget_status, pi)
        }
        return views
    }

    /** 状态行文案：有锁态 → 锁态描述；无 → 静态引导文案。 */
    private fun statusText(context: Context): String {
        val locked = VehicleStateCache.state.value.locked.value
        return when (locked) {
            true -> context.getString(R.string.widget_status_locked)
            false -> context.getString(R.string.widget_status_unlocked)
            null -> context.getString(R.string.widget_status_idle)
        }
    }

    private fun pending(context: Context, action: String, code: Int): PendingIntent {
        val intent = Intent(context, BydWidgetProvider::class.java).setAction(action)
        return PendingIntent.getBroadcast(
            context, code, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val ACTION_UNLOCK = "com.dphonor.roadbook.widget.UNLOCK"
        const val ACTION_LOCK = "com.dphonor.roadbook.widget.LOCK"
        const val ACTION_TRUNK = "com.dphonor.roadbook.widget.TRUNK"
        const val ACTION_AC = "com.dphonor.roadbook.widget.AC"
        const val ACTION_FLASH = "com.dphonor.roadbook.widget.FLASH"
        const val ACTION_FIND = "com.dphonor.roadbook.widget.FIND"

        /** 「已发出：…」展示时长；之后回落真实车况（车况回写通常 1~3s）。 */
        private const val STATUS_REVERT_DELAY_MS = 3_000L
    }
}
