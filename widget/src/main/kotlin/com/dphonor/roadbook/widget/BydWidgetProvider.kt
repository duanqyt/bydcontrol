package com.dphonor.roadbook.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context

/**
 * 旧版单 receiver（兼容保留，ROADMAP F7）。
 *
 * 升级前的桌面实例不会被系统自动迁移到新档位 receiver；保留本类保证老实例
 * 仍按旧 6 键布局渲染（RESIZABLE 档）。新实例由 4 个新档位 receiver 提供。
 */
class BydWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        // 老实例没有新档位配置，按 RESIZABLE 档默认布局渲染（WidgetRenderer 不适用）。
        ids.forEach { id ->
            manager.updateAppWidget(id, buildLegacyViews(context))
        }
    }

    private fun buildLegacyViews(context: Context): android.widget.RemoteViews {
        val views = android.widget.RemoteViews(context.packageName, R.layout.widget_byd)
        views.setOnClickPendingIntent(R.id.widget_unlock, legacyPending(context, ACTION_UNLOCK, 1))
        views.setOnClickPendingIntent(R.id.widget_lock, legacyPending(context, ACTION_LOCK, 2))
        views.setOnClickPendingIntent(R.id.widget_trunk, legacyPending(context, ACTION_TRUNK, 3))
        views.setOnClickPendingIntent(R.id.widget_ac, legacyPending(context, ACTION_AC, 4))
        views.setOnClickPendingIntent(R.id.widget_flash, legacyPending(context, ACTION_FLASH, 5))
        views.setOnClickPendingIntent(R.id.widget_find, legacyPending(context, ACTION_FIND, 6))
        views.setTextViewText(R.id.widget_status, WidgetRenderer.statusText(context))
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { open ->
            val pi = WidgetPending.pendingActivity(context, open)
            views.setOnClickPendingIntent(R.id.widget_title, pi)
            views.setOnClickPendingIntent(R.id.widget_status, pi)
        }
        return views
    }

    private fun legacyPending(context: Context, action: String, code: Int): android.app.PendingIntent {
        val intent = android.content.Intent(context, BydWidgetProvider::class.java).setAction(action)
        return android.app.PendingIntent.getBroadcast(
            context, code, intent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
    }

    override fun onReceive(context: Context, intent: android.content.Intent) {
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
        val command = if (serviceAction == "AC") {
            if (com.dphonor.roadbook.core.state.VehicleStateCache
                    .state.value.ac.value?.on == true
            ) {
                "AC_OFF"
            } else {
                "AC_ON"
            }
        } else {
            serviceAction
        }
        com.dphonor.roadbook.service.BydControlService.command(context, command)
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(
            android.content.ComponentName(context, BydWidgetProvider::class.java),
        )
        ids.forEach { id ->
            val views = buildLegacyViews(context)
            views.setTextViewText(R.id.widget_status, context.getString(statusText))
            manager.updateAppWidget(id, views)
        }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
            {
                val m = AppWidgetManager.getInstance(context)
                m.getAppWidgetIds(
                    android.content.ComponentName(context, BydWidgetProvider::class.java),
                ).forEach { id ->
                    m.updateAppWidget(id, buildLegacyViews(context))
                }
            },
            STATUS_REVERT_DELAY_MS,
        )
    }

    companion object {
        const val ACTION_UNLOCK = "com.dphonor.roadbook.widget.UNLOCK"
        const val ACTION_LOCK = "com.dphonor.roadbook.widget.LOCK"
        const val ACTION_TRUNK = "com.dphonor.roadbook.widget.TRUNK"
        const val ACTION_AC = "com.dphonor.roadbook.widget.AC"
        const val ACTION_FLASH = "com.dphonor.roadbook.widget.FLASH"
        const val ACTION_FIND = "com.dphonor.roadbook.widget.FIND"
        private const val STATUS_REVERT_DELAY_MS = 3_000L
    }
}
