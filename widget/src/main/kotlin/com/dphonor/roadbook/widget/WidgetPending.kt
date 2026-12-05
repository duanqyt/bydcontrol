package com.dphonor.roadbook.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/**
 * PendingIntent 工厂（ROADMAP F7）。
 *
 * requestCode 组合 appWidgetId + 槽位 + 动作序号，保证不同实例/不同槽位
 * 不互相覆写（同 intent 不同 requestCode 时 FLAG_UPDATE_CURRENT 才安全）。
 */
object WidgetPending {

    const val EXTRA_APP_WIDGET_ID = "appWidgetId"
    const val EXTRA_SLOT_INDEX = "slotIndex"
    const val EXTRA_ACTION_NAME = "actionName"

    fun pendingBroadcast(
        context: Context,
        action: com.dphonor.roadbook.core.domain.ActionId,
        appWidgetId: Int,
        slotIndex: Int,
    ): PendingIntent {
        val intent = Intent(context, WidgetActionReceiver::class.java).apply {
            setAction(WidgetActionReceiver.ACTION)
            putExtra(EXTRA_APP_WIDGET_ID, appWidgetId)
            putExtra(EXTRA_SLOT_INDEX, slotIndex)
            putExtra(EXTRA_ACTION_NAME, action.name)
        }
        val code = (appWidgetId * 100) + slotIndex
        return PendingIntent.getBroadcast(
            context, code, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun pendingActivity(context: Context, intent: Intent): PendingIntent =
        PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
