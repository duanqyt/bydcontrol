package com.dphonor.roadbook.widget

import com.dphonor.roadbook.core.catalog.ActionCatalog
import com.dphonor.roadbook.core.domain.ActionId

/**
 * 桌面组件尺寸档位（ROADMAP F7）。
 *
 * [RESIZABLE] 是旧版单个 receiver 的兼容档位：老桌面上的既有实例不会被重建，
 * 升级后仍按旧布局渲染；新尺寸档位独立于它，不受拉伸影响。
 * 各档位独立 receiver 注册（AndroidManifest + provider info xml），互不拉伸串档。
 */
enum class WidgetSize(val cellWidth: Int, val cellHeight: Int) {
    W1X1(1, 1),
    W4X1(4, 1),
    W4X2(4, 2),
    W4X3(4, 3),
    ;

    /** 该档位固定槽位数量（1×1=1、4×1=4、4×2=6、4×3=8）。 */
    fun expectedSlotCount(): Int = when (this) {
        W1X1 -> 1
        W4X1 -> 4
        W4X2 -> 6
        W4X3 -> 8
    }

    companion object {
        /** 兼容旧版单个 receiver（允许桌面拉伸）的档位标记。 */
        const val RESIZABLE = "RESIZABLE"
    }
}

/**
 * 组件槽位配置：每个实例（appWidgetId）一份，决定该实例显示哪些动作键。
 *
 * 槽位长度按尺寸档位收敛（1×1=1、4×1=4、4×2=6、4×3=8）：
 * 超长截断，不足用空槽占位；动作从 [ActionCatalog] 全集选择。
 */
data class WidgetConfig(
    val size: WidgetSize,
    val slots: List<ActionId?>,
    val backgroundAlpha: Int,
    val confirmBeforeSend: Boolean,
    val keepScreenOnRefresh: Boolean,
) {
    val paddedSlots: List<ActionId?>
        get() {
            val fixed = size.expectedSlotCount()
            val current = slots.take(fixed)
            return current + List(fixed - current.size) { null }
        }

    companion object {
        fun defaultFor(size: WidgetSize): WidgetConfig = WidgetConfig(
            size = size,
            slots = defaultSlots(size),
            backgroundAlpha = DEFAULT_BACKGROUND_ALPHA,
            confirmBeforeSend = false,
            keepScreenOnRefresh = false,
        )

        fun defaultSlots(size: WidgetSize): List<ActionId?> = when (size) {
            WidgetSize.W1X1 -> listOf(ActionId.LOCK)
            WidgetSize.W4X1 -> listOf(
                ActionId.UNLOCK, ActionId.LOCK, ActionId.TRUNK_OPEN, ActionId.FLASH,
            )
            WidgetSize.W4X2 -> listOf(
                ActionId.UNLOCK, ActionId.LOCK, ActionId.TRUNK_OPEN,
                ActionId.AC_ON, ActionId.FLASH, ActionId.FIND,
            )
            WidgetSize.W4X3 -> listOf(
                ActionId.UNLOCK, ActionId.LOCK, ActionId.TRUNK_OPEN, ActionId.TRUNK_CLOSE,
                ActionId.AC_ON, ActionId.AC_OFF, ActionId.FLASH, ActionId.FIND,
            )
        }

        /** 配置页背景透明度滑杆范围（0 全透明 ~ 255 全不透明）。 */
        const val ALPHA_MIN = 0
        const val ALPHA_MAX = 255
        const val DEFAULT_BACKGROUND_ALPHA = 0x33

        /** 兼容旧版单 receiver 的默认 6 键顺序（RESIZABLE 档位）。 */
        val RESIZABLE_DEFAULT_SLOTS: List<ActionId?> = listOf(
            ActionId.UNLOCK, ActionId.LOCK, ActionId.TRUNK_OPEN,
            ActionId.AC_ON, ActionId.FLASH, ActionId.FIND,
        )
    }
}

/**
 * AC 智能键常量：沿用旧 widget 的「按缓存空调态翻转开/关」语义，
 * 槽位配置与默认布局里都用 [ActionId.AC_ON] 表达，下发前由
 * [resolveSlotCommand] 按车况翻转为 AC_ON / AC_OFF。
 */
object WidgetActions {
    /** 槽位里的「空调智能键」表达值。 */
    val AC_SMART: ActionId = ActionId.AC_ON

    /** 空调细分键（4×3 八键布局使用）。 */
    val AC_ON: ActionId = ActionId.AC_ON
    val AC_OFF: ActionId = ActionId.AC_OFF
}

/**
 * 槽位 → 下发动作串（BydControlService.handleCommand 的 action 词表）。
 * AC 智能键按缓存空调态翻转为 AC_ON / AC_OFF；其余直发。
 */
fun slotCommand(action: ActionId, acCurrentlyOn: Boolean): String = resolveSlotCommand(action, acCurrentlyOn)

/**
 * provider 侧用：按缓存空调态解析 AC 智能键的实际下发动作。
 * 纯函数便于单测；Android 侧把 VehicleStateCache 的当前空调态传入。
 */
fun resolveSlotCommand(action: ActionId, acCurrentlyOn: Boolean): String = when (action) {
    ActionId.AC_ON -> if (acCurrentlyOn) "AC_OFF" else "AC_ON"
    else -> action.name
}
