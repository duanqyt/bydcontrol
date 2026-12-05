package com.dphonor.roadbook.data.charge

import android.content.Context
import android.content.SharedPreferences

/**
 * 充电管理配置（ROADMAP F11 · P3/P4 契约补齐）。
 *
 * 两组语义：
 *  1. **阈值提醒**（默认可用）：电量到 [thresholdPercent] 时发一条系统通知，
 *     **只通知不发指令**（任务口径：非控制）；
 *  2. **云端充电控制**（默认关，同 VPDREMOTEPOWER 模式）：云端充电启停接口
 *     属未验证假设（qinl watch 通道无 CHARGE 指令），真机确认前映射代码完成但
 *     不下发。运行时开关 [KEY_CLOUD_CONTROL_ENABLED] 默认 false。
 */
object ChargePrefs {

    const val PREFS_NAME = "charge"

    // ---- 阈值提醒 ----

    const val NOTIFY_ENABLED_KEY = "charge_notify_enabled"
    const val THRESHOLD_KEY = "charge_threshold_percent"

    const val NOTIFY_ENABLED_DEFAULT = false
    const val THRESHOLD_DEFAULT = 80
    const val THRESHOLD_MIN = 10
    const val THRESHOLD_MAX = 100

    // ---- 云端充电控制（未验证，默认关）----

    const val CLOUD_CONTROL_ENABLED_KEY = "cloud.charge_control.enabled"
    const val CLOUD_CONTROL_ENABLED_DEFAULT = false

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 阈值提醒开关（默认 false：用户显式开启才提醒）。 */
    fun notifyEnabled(context: Context): Boolean =
        prefs(context).getBoolean(NOTIFY_ENABLED_KEY, NOTIFY_ENABLED_DEFAULT)

    fun writeNotifyEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(NOTIFY_ENABLED_KEY, on).apply()
    }

    /** 电量阈值（10~100；非法回退默认 80）。 */
    fun thresholdPercent(context: Context): Int =
        prefs(context).getString(THRESHOLD_KEY, null)?.trim()?.toIntOrNull()
            ?.coerceIn(THRESHOLD_MIN, THRESHOLD_MAX)
            ?: THRESHOLD_DEFAULT

    fun writeThresholdPercent(context: Context, percent: Int) {
        prefs(context).edit()
            .putString(THRESHOLD_KEY, percent.coerceIn(THRESHOLD_MIN, THRESHOLD_MAX).toString())
            .apply()
    }

    /**
     * 云端充电控制运行时开关（同 VPDREMOTEPOWER 口径）。
     * 默认 false：云端充电接口未验证，真机确认前绝不开启。
     */
    fun cloudControlEnabled(context: Context): Boolean =
        prefs(context).getBoolean(CLOUD_CONTROL_ENABLED_KEY, CLOUD_CONTROL_ENABLED_DEFAULT)

    fun writeCloudControlEnabled(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(CLOUD_CONTROL_ENABLED_KEY, on).apply()
    }

    // ---- 纯逻辑判定（可脱离 Android 单测）----

    /**
     * 阈值通知判定（纯函数）：
     *  - 开关关 → 不通知；
     *  - 已发过（[lastNotifiedAt] 在今天，本机日历口径）→ 不重复；
     *  - 未充电 → 不通知（只在充电状态下判断电量达标）；
     *  - 电量未知（null）→ 不通知（不猜）；
     *  - 电量 ≥ 阈值 → 通知。
     */
    fun shouldNotify(
        enabled: Boolean,
        thresholdPercent: Int,
        batteryPercent: Int?,
        charging: Boolean?,
        lastNotifiedAt: Long,
        nowAt: Long,
    ): Boolean {
        if (!enabled) return false
        if (batteryPercent == null) return false
        if (charging != true) return false
        if (batteryPercent < thresholdPercent) return false
        if (lastNotifiedAt > 0L && !crossedDayBoundary(lastNotifiedAt, nowAt)) return false
        return true
    }

    /** 是否跨过自然日（本机日历），跨日允许再次提醒。 */
    fun crossedDayBoundary(prevAt: Long, nowAt: Long): Boolean {
        if (nowAt <= prevAt) return false
        val cal1 = java.util.Calendar.getInstance().apply { timeInMillis = prevAt }
        val cal2 = java.util.Calendar.getInstance().apply { timeInMillis = nowAt }
        return cal1.get(java.util.Calendar.DAY_OF_YEAR) != cal2.get(java.util.Calendar.DAY_OF_YEAR) ||
            cal1.get(java.util.Calendar.YEAR) != cal2.get(java.util.Calendar.YEAR)
    }
}
