package com.dphonor.roadbook.widget

import android.content.Context
import android.content.SharedPreferences
import com.dphonor.roadbook.core.domain.ActionId

/**
 * 组件实例配置持久化（ROADMAP F7）。
 *
 * key 带 appWidgetId：`slot_0_<id>` / `alpha_<id>` / `confirm_<id>` / `screen_<id>`；
 * 尺寸档位写在 `size_<id>`（enum name）。删除实例时 [deleteFor] 清空该实例全部键。
 * SharedPreferences 生命周期由宿主管理（同进程）；测试用内存 SharedPreferences 注入。
 */
class WidgetConfigPrefs(private val prefs: SharedPreferences) {

    fun load(context: Context, appWidgetId: Int): WidgetConfig {
        val size = prefs.getString(sizeKey(appWidgetId), null)
            ?.let { name ->
                // 旧版实例（无 size 键）按 RESIZABLE 档处理；未知值回退 4×2。
                if (name == WidgetSize.RESIZABLE) null else
                    runCatching { WidgetSize.valueOf(name) }.getOrNull()
            }
            ?: WidgetSize.W4X2
        val def = WidgetConfig.defaultFor(size)
        val slots = (0 until size.expectedSlotCount()).map { i ->
            prefs.getString(slotKey(i, appWidgetId), null)?.let { raw ->
                runCatching { ActionId.valueOf(raw) }.getOrNull()
            } ?: def.slots.getOrNull(i)
        }
        return WidgetConfig(
            size = size,
            slots = slots,
            backgroundAlpha = prefs.getInt(
                alphaKey(appWidgetId), def.backgroundAlpha,
            ).coerceIn(WidgetConfig.ALPHA_MIN, WidgetConfig.ALPHA_MAX),
            confirmBeforeSend = prefs.getBoolean(confirmKey(appWidgetId), def.confirmBeforeSend),
            keepScreenOnRefresh = prefs.getBoolean(screenKey(appWidgetId), def.keepScreenOnRefresh),
        )
    }

    fun save(context: Context, appWidgetId: Int, config: WidgetConfig) {
        val editor = prefs.edit()
        editor.putString(sizeKey(appWidgetId), config.size.name)
        // 全量覆写该实例的槽位键（尺寸缩小后残留键不再被读取，也一并清掉）。
        WidgetSize.entries.maxOf { it.expectedSlotCount() }.let { maxSlots ->
            (0 until maxSlots).forEach { i ->
                val v = config.paddedSlots.getOrNull(i)
                val key = slotKey(i, appWidgetId)
                if (v == null) editor.remove(key) else editor.putString(key, v.name)
            }
        }
        editor.putInt(alphaKey(appWidgetId), config.backgroundAlpha)
        editor.putBoolean(confirmKey(appWidgetId), config.confirmBeforeSend)
        editor.putBoolean(screenKey(appWidgetId), config.keepScreenOnRefresh)
        editor.apply()
    }

    fun deleteFor(appWidgetId: Int) {
        val editor = prefs.edit()
        editor.remove(sizeKey(appWidgetId))
        WidgetSize.entries.maxOf { it.expectedSlotCount() }.let { maxSlots ->
            (0 until maxSlots).forEach { i -> editor.remove(slotKey(i, appWidgetId)) }
        }
        editor.remove(alphaKey(appWidgetId))
        editor.remove(confirmKey(appWidgetId))
        editor.remove(screenKey(appWidgetId))
        editor.apply()
    }

    companion object {
        const val PREFS_NAME = "byd_widget_config"

        fun sizeKey(id: Int) = "size_$id"
        fun slotKey(index: Int, id: Int) = "slot_${index}_$id"
        fun alphaKey(id: Int) = "alpha_$id"
        fun confirmKey(id: Int) = "confirm_$id"
        fun screenKey(id: Int) = "screen_$id"

        fun from(context: Context): WidgetConfigPrefs =
            WidgetConfigPrefs(
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
            )
    }
}
