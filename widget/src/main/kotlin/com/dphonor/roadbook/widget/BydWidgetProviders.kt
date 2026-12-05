package com.dphonor.roadbook.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context

/**
 * 各尺寸档位的 AppWidgetProvider（ROADMAP F7）。
 *
 * 只做 onUpdate / onDeleted：渲染走 [WidgetRenderer]，配置走 [WidgetConfigPrefs]；
 * 按钮点击统一由 [WidgetActionReceiver] 分发。
 * 兼容旧版：保留 RESIZABLE 档（[BydWidgetProvider]），老实例不重建、按旧布局渲染。
 */
abstract class BaseBydWidgetProvider : AppWidgetProvider() {

    protected abstract val size: WidgetSize

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val prefs = WidgetConfigPrefs.from(context)
        ids.forEach { id ->
            val config = prefs.load(context, id)
            manager.updateAppWidget(id, WidgetRenderer.build(context, id, config))
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val prefs = WidgetConfigPrefs.from(context)
        appWidgetIds.forEach { prefs.deleteFor(it) }
    }

    override fun onEnabled(context: Context) {
        WidgetSizeReceivers.refresh(context, size)
    }
}

class BydWidget1x1Provider : BaseBydWidgetProvider() {
    override val size = WidgetSize.W1X1
}

class BydWidget4x1Provider : BaseBydWidgetProvider() {
    override val size = WidgetSize.W4X1
}

class BydWidget4x2Provider : BaseBydWidgetProvider() {
    override val size = WidgetSize.W4X2
}

class BydWidget4x3Provider : BaseBydWidgetProvider() {
    override val size = WidgetSize.W4X3
}
