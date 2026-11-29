package com.dphonor.roadbook.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.dphonor.roadbook.service.BydControlService

/**
 * 桌面组件：4×2 起步，可横向/纵向拉伸到 4×1 / 4×3 / 1×1。
 * 按钮通过 [BydControlService] 走同一把 BLE 通道，避免组件自己持有 GATT。
 */
class BydWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { id -> manager.updateAppWidget(id, buildViews(context)) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = when (intent.action) {
            ACTION_UNLOCK -> "UNLOCK"
            ACTION_LOCK -> "LOCK"
            ACTION_FLASH -> "FLASH"
            ACTION_FIND -> "FIND"
            else -> null
        } ?: return
        BydControlService.command(context, action)
        val manager = AppWidgetManager.getInstance(context)
        val ids = manager.getAppWidgetIds(ComponentName(context, BydWidgetProvider::class.java))
        ids.forEach { id -> manager.updateAppWidget(id, buildViews(context)) }
    }

    private fun buildViews(context: Context): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_byd)
        views.setOnClickPendingIntent(R.id.widget_unlock, pending(context, ACTION_UNLOCK, 1))
        views.setOnClickPendingIntent(R.id.widget_lock, pending(context, ACTION_LOCK, 2))
        views.setOnClickPendingIntent(R.id.widget_flash, pending(context, ACTION_FLASH, 3))
        views.setOnClickPendingIntent(R.id.widget_find, pending(context, ACTION_FIND, 4))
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
        const val ACTION_FLASH = "com.dphonor.roadbook.widget.FLASH"
        const val ACTION_FIND = "com.dphonor.roadbook.widget.FIND"
    }
}
