package com.dphonor.roadbook.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.widget.RemoteViews
import com.dphonor.roadbook.core.domain.ActionId

/**
 * 尺寸档位 → 独立 receiver 类的映射（AndroidManifest 同名注册）。
 * 配置页写完配置后按档位刷新对应 receiver 的全部实例。
 */
object WidgetSizeReceivers {

    /** RESIZABLE 档位的兼容 receiver（旧 manifest 保留）。 */
    fun providerClass(size: WidgetSize): Class<*> = when (size) {
        WidgetSize.W1X1 -> BydWidget1x1Provider::class.java
        WidgetSize.W4X1 -> BydWidget4x1Provider::class.java
        WidgetSize.W4X2 -> BydWidget4x2Provider::class.java
        WidgetSize.W4X3 -> BydWidget4x3Provider::class.java
    }

    fun componentName(context: Context, size: WidgetSize): ComponentName =
        ComponentName(context, providerClass(size))

    fun allComponentNames(context: Context): List<ComponentName> =
        WidgetSize.entries.map { componentName(context, it) }

    fun refresh(context: Context, size: WidgetSize) {
        val manager = AppWidgetManager.getInstance(context)
        val cls = providerClass(size)
        manager.getAppWidgetIds(ComponentName(context, cls)).forEach { id ->
            val prefs = WidgetConfigPrefs.from(context)
            val config = prefs.load(context, id)
            manager.updateAppWidget(id, WidgetRenderer.build(context, id, config))
        }
    }

    fun refreshAll(context: Context) {
        WidgetSize.entries.forEach { refresh(context, it) }
    }
}

/**
 * 数据驱动渲染（ROADMAP F7）：按 [WidgetConfig] 组装 RemoteViews。
 *
 * 槽位 id 规则：固定 8 个槽位 view id（slot_1..slot_8），
 * 各尺寸布局按需占用前面的 id，渲染时只给「有动作的槽位」绑定 PendingIntent，
 * 空槽隐藏 view（setVisibility GONE），超出档位槽位数的 id 不绑定。
 * 状态行 [R.id.widget_status] 全尺寸保留。
 */
object WidgetRenderer {

    /** 布局内的固定槽位 id（与 res/layout 中 widget_slot_* 对应）。 */
    val SLOT_IDS = intArrayOf(
        R.id.widget_slot_1, R.id.widget_slot_2, R.id.widget_slot_3, R.id.widget_slot_4,
        R.id.widget_slot_5, R.id.widget_slot_6, R.id.widget_slot_7, R.id.widget_slot_8,
    )

    /** 各档位按钮字号：1×1 用大字，其余按行高收敛。 */
    fun buttonTextSp(size: WidgetSize): Int = when (size) {
        WidgetSize.W1X1 -> 15
        WidgetSize.W4X1 -> 11
        WidgetSize.W4X2 -> 12
        WidgetSize.W4X3 -> 11
    }

    fun build(context: Context, appWidgetId: Int, config: WidgetConfig): RemoteViews {
        val layout = when (config.size) {
            WidgetSize.W1X1 -> R.layout.widget_byd_1x1
            WidgetSize.W4X1 -> R.layout.widget_byd_4x1
            WidgetSize.W4X2 -> R.layout.widget_byd_4x2
            WidgetSize.W4X3 -> R.layout.widget_byd_4x3
        }
        val views = RemoteViews(context.packageName, layout)
        // 背景透明度：玻璃底 drawable 是 LayerList 里的 solid color，
        // RemoteViews 不支持直接 setColorFilter，改为 setInt(R.id.widget_root, setBackgroundResource)
        // 不可行——用 alpha 由「预置 3 档背景 drawable + 选中项」近似：0x00/0x33/0x99/0xFF。
        val bgRes = backgroundResFor(config.backgroundAlpha)
        views.setInt(R.id.widget_root, "setBackgroundResource", bgRes)
        // 状态行文案（锁态走 VehicleStateCache，与旧版同一来源）。
        views.setTextViewText(R.id.widget_status, statusText(context))
        // 槽位绑定。
        val fixed = config.size.expectedSlotCount()
        SLOT_IDS.forEachIndexed { index, viewId ->
            if (index >= fixed) return@forEachIndexed
            val action = config.paddedSlots.getOrNull(index)
            if (action == null) {
                views.setViewVisibility(viewId, android.view.View.GONE)
            } else {
                views.setViewVisibility(viewId, android.view.View.VISIBLE)
                views.setTextViewText(viewId, labelFor(context, action))
                views.setTextViewTextSize(viewId, android.util.TypedValue.COMPLEX_UNIT_SP, buttonTextSp(config.size).toFloat())
                views.setOnClickPendingIntent(
                    viewId,
                    WidgetPending.pendingBroadcast(context, action, appWidgetId, index),
                )
            }
        }
        // 标题/状态行点击打开 App（与旧版一致）。
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { open ->
            val pi = WidgetPending.pendingActivity(context, open)
            views.setOnClickPendingIntent(R.id.widget_title, pi)
            views.setOnClickPendingIntent(R.id.widget_status, pi)
        }
        return views
    }

    /** 透明度 → 4 档预置背景 drawable（RemoteViews 不能逐 alpha 渲染 LayerList）。 */
    fun backgroundResFor(alpha: Int): Int = when {
        alpha <= 0x0F -> R.drawable.widget_bg_alpha_00
        alpha <= 0x55 -> R.drawable.widget_bg_alpha_33
        alpha <= 0xAA -> R.drawable.widget_bg_alpha_99
        else -> R.drawable.widget_bg_alpha_ff
    }

    /** 槽位动作展示文案：AC 智能键按车况显示「空调」统一词（下发时才翻转）。 */
    fun labelFor(context: Context, action: ActionId): String = when (action) {
        ActionId.UNLOCK -> context.getString(R.string.widget_unlock)
        ActionId.LOCK -> context.getString(R.string.widget_lock)
        ActionId.TRUNK_OPEN -> context.getString(R.string.widget_trunk)
        ActionId.TRUNK_CLOSE -> context.getString(R.string.widget_trunk_close)
        ActionId.AC_ON -> context.getString(R.string.widget_ac)
        ActionId.AC_OFF -> context.getString(R.string.widget_ac_off)
        ActionId.FLASH -> context.getString(R.string.widget_flash)
        ActionId.FIND -> context.getString(R.string.widget_find)
        else -> context.getString(R.string.widget_unsupported)
    }

    /** 状态行文案：有锁态 → 锁态描述；无 → 静态引导文案（与旧版同口径）。 */
    fun statusText(context: Context): String {
        val locked = com.dphonor.roadbook.core.state.VehicleStateCache
            .state.value.locked.value
        return when (locked) {
            true -> context.getString(R.string.widget_status_locked)
            false -> context.getString(R.string.widget_status_unlocked)
            null -> context.getString(R.string.widget_status_idle)
        }
    }

    /** 「已发出：…」状态行文案（下发后临时显示）。 */
    fun sentText(context: Context, action: ActionId): String = when (action) {
        ActionId.UNLOCK -> context.getString(R.string.widget_status_sent_unlock)
        ActionId.LOCK -> context.getString(R.string.widget_status_sent_lock)
        ActionId.TRUNK_OPEN -> context.getString(R.string.widget_status_sent_trunk)
        ActionId.TRUNK_CLOSE -> context.getString(R.string.widget_status_sent_trunk_close)
        ActionId.AC_ON -> context.getString(R.string.widget_status_sent_ac)
        ActionId.AC_OFF -> context.getString(R.string.widget_status_sent_ac_off)
        ActionId.FLASH -> context.getString(R.string.widget_status_sent_flash)
        ActionId.FIND -> context.getString(R.string.widget_status_sent_find)
        else -> context.getString(R.string.widget_status_sent_unknown)
    }
}
