package com.dphonor.roadbook.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.state.VehicleStateCache
import com.dphonor.roadbook.service.BydControlService

/**
 * 组件动作分发 receiver（ROADMAP F7）。
 *
 * 所有尺寸的按钮点击都走这里：读槽位配置 → 按车况翻转 AC 智能键 →
 * [BydControlService.command] 下发（与旧 widget 同一链路，不新增直发路径）。
 * 二次确认开启时改为拉起配置页确认（App 内确认，不绕过确认链）。
 */
class WidgetActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val appWidgetId = intent.getIntExtra(WidgetPending.EXTRA_APP_WIDGET_ID, -1)
        val slotIndex = intent.getIntExtra(WidgetPending.EXTRA_SLOT_INDEX, -1)
        val actionName = intent.getStringExtra(WidgetPending.EXTRA_ACTION_NAME).orEmpty()
        val action = runCatching { ActionId.valueOf(actionName) }.getOrNull() ?: return

        val prefs = WidgetConfigPrefs.from(context)
        val config = prefs.load(context, appWidgetId)
        if (config.confirmBeforeSend) {
            WidgetConfigActivity.launchConfirm(context, appWidgetId, slotIndex)
            return
        }
        sendCommand(context, appWidgetId, slotIndex, action)
    }

    private fun sendCommand(
        context: Context,
        appWidgetId: Int,
        slotIndex: Int,
        action: ActionId,
    ) {
        val acOn = VehicleStateCache.state.value.ac.value?.on == true
        val command = resolveSlotCommand(action, acOn)
        if (command == null || command == ActionId.AC_ON.name && action == ActionId.AC_ON && !acOn) {
            // resolveSlotCommand 只对 AC 智能键翻转；这里正常不该进 null 分支。
            return
        }
        BydControlService.command(context, command)
        // 状态行「已发出：…」3s 后回落真实车况（沿用旧版时序）。
        val manager = android.appwidget.AppWidgetManager.getInstance(context)
        val size = WidgetConfigPrefs.from(context).load(context, appWidgetId).size
        val views = WidgetRenderer.build(
            context, appWidgetId,
            WidgetConfigPrefs.from(context).load(context, appWidgetId),
        )
        views.setTextViewText(R.id.widget_status, WidgetRenderer.sentText(context, action))
        manager.updateAppWidget(appWidgetId, views)
        Handler(Looper.getMainLooper()).postDelayed(
            { WidgetSizeReceivers.refresh(context, size) },
            STATUS_REVERT_DELAY_MS,
        )
    }

    companion object {
        const val ACTION = "com.dphonor.roadbook.widget.SLOT_CLICK"
        private const val STATUS_REVERT_DELAY_MS = 3_000L
    }
}
