package com.dphonor.roadbook.service

import com.dphonor.roadbook.data.charge.ChargePrefs

/**
 * 充电云指令映射（ROADMAP F11）。
 *
 * 口径与 VPDREMOTEPOWER 完全一致（CloudControlChannel.kt:55 的「未验证假设」）：
 *  - qinl watch 通道的 commandType 表（CloudControl.java:19）没有充电启停指令，
 *    `START_CHARGE` / `STOP_CHARGE` 是映射代码层面的假设命名；
 *  - 运行时开关 `cloud.charge_control.enabled`（[ChargePrefs.CLOUD_CONTROL_ENABLED_KEY]）
 *    **默认 false**——真机确认云端接口可用之前，[cloudCommandType] 恒返回 null，
 *    调用方得到「不支持」语义，绝不把未验证指令当可用能力。
 */
object ChargeCommandMapper {

    /** 充电启动云指令（未验证假设命名）。 */
    const val CMD_START_CHARGE = "START_CHARGE"

    /** 充电停止云指令（未验证假设命名）。 */
    const val CMD_STOP_CHARGE = "STOP_CHARGE"

    /**
     * ActionId 语义 → 云端 commandType。
     * 开关关闭（默认）→ null；开关开启后仍按假设命名下发，真机验证前不启用。
     */
    fun cloudCommandType(startCharge: Boolean, controlEnabled: Boolean): String? =
        if (!controlEnabled) null else if (startCharge) CMD_START_CHARGE else CMD_STOP_CHARGE

    /** 便捷读法：从 prefs 取运行时开关再映射。 */
    fun cloudCommandType(context: android.content.Context, startCharge: Boolean): String? =
        cloudCommandType(startCharge, ChargePrefs.cloudControlEnabled(context))
}
