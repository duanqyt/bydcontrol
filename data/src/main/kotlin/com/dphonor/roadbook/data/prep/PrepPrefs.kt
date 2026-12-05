package com.dphonor.roadbook.data.prep

import android.content.Context
import android.content.SharedPreferences

/**
 * 备车配置（ROADMAP F4）。
 *
 * 三种模式：
 *  - MANUAL：仅 UI 手动触发（不做任何自动执行）；
 *  - SCHEDULE：每日计划时刻 + [PrepParams]（空调开关/温度/时长）自动执行；
 *  - SEASONAL：温度低于 [PrepSeasonRule.thresholdC] 时自动预热空调（参数同上）。
 *
 * 纯 data 层：不依赖 service/protocol；时间字段统一「每天分钟数」（0~1439）。
 * 写入即广播变化，service 的调度器只消费 prefs，UI 只写 prefs。
 */
object PrepPrefs {

    const val PREFS_NAME = "prep"

    const val MODE_KEY = "prep_mode"
    const val SCHEDULE_MIN_KEY = "prep_schedule_min"
    const val SEASON_MIN_KEY = "prep_season_min"
    const val SEASON_MAX_KEY = "prep_season_max"
    const val SEASON_THRESHOLD_KEY = "prep_season_threshold_c"
    const val AC_ON_KEY = "prep_ac_on"
    const val AC_TEMP_KEY = "prep_ac_temp_c"
    const val AC_MINUTES_KEY = "prep_ac_minutes"

    const val DEFAULT_SCHEDULE_MIN = 480
    const val DEFAULT_SEASON_MIN = 480
    const val DEFAULT_SEASON_MAX = 540
    const val DEFAULT_THRESHOLD_C = 5
    const val DEFAULT_TEMP_C = 24
    const val DEFAULT_MINUTES = 15

    const val MINUTES_PER_DAY = 24 * 60
    const val MIN_TEMP_C = 17
    const val MAX_TEMP_C = 33
    const val MAX_MINUTES = 30

    const val MODE_MANUAL = "MANUAL"
    const val MODE_SCHEDULE = "SCHEDULE"
    const val MODE_SEASONAL = "SEASONAL"
    const val MODE_DEFAULT = MODE_MANUAL

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun mode(context: Context): PrepMode = modeOf(prefs(context).getString(MODE_KEY, MODE_DEFAULT))

    fun modeOf(raw: String?): PrepMode = when (raw?.trim()?.uppercase()) {
        MODE_SCHEDULE -> PrepMode.SCHEDULE
        MODE_SEASONAL -> PrepMode.SEASONAL
        else -> PrepMode.MANUAL
    }

    fun writeMode(context: Context, mode: PrepMode) {
        prefs(context).edit().putString(MODE_KEY, mode.name).apply()
    }

    /** 计划时刻（分钟数 0~1439；非法回退默认）。 */
    fun scheduleMinute(context: Context): Int =
        prefs(context).getString(SCHEDULE_MIN_KEY, null)?.trim()?.toIntOrNull()
            ?.coerceIn(0, MINUTES_PER_DAY - 1)
            ?: DEFAULT_SCHEDULE_MIN

    fun writeScheduleMinute(context: Context, minute: Int) {
        prefs(context).edit()
            .putString(SCHEDULE_MIN_KEY, minute.coerceIn(0, MINUTES_PER_DAY - 1).toString())
            .apply()
    }

    /** 季节窗口开始（分钟数 0~1439；非法回退默认）。 */
    fun seasonStartMinute(context: Context): Int =
        prefs(context).getString(SEASON_MIN_KEY, null)?.trim()?.toIntOrNull()
            ?.coerceIn(0, MINUTES_PER_DAY - 1)
            ?: DEFAULT_SEASON_MIN

    /** 季节窗口结束（分钟数 0~1439；非法回退默认）。 */
    fun seasonEndMinute(context: Context): Int =
        prefs(context).getString(SEASON_MAX_KEY, null)?.trim()?.toIntOrNull()
            ?.coerceIn(0, MINUTES_PER_DAY - 1)
            ?: DEFAULT_SEASON_MAX

    /** 季节温度阈值（℃），整数；非法回退 [DEFAULT_THRESHOLD_C]。 */
    fun seasonThreshold(context: Context): Int =
        prefs(context).getString(SEASON_THRESHOLD_KEY, null)?.trim()?.toIntOrNull()
            ?: DEFAULT_THRESHOLD_C

    /** 空调参数开关：计划/季节模式下自动预热是否开空调。 */
    fun acOn(context: Context): Boolean = prefs(context).getBoolean(AC_ON_KEY, true)

    fun writeAcOn(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(AC_ON_KEY, on).apply()
    }

    /** 空调目标温度（℃）；写侧 coerce 17~33，读侧非法回退 [DEFAULT_TEMP_C]。 */
    fun acTempC(context: Context): Int =
        prefs(context).getString(AC_TEMP_KEY, null)?.trim()?.toIntOrNull()
            ?.coerceIn(MIN_TEMP_C, MAX_TEMP_C)
            ?: DEFAULT_TEMP_C

    fun writeAcTempC(context: Context, tempC: Int) {
        prefs(context).edit()
            .putString(AC_TEMP_KEY, tempC.coerceIn(MIN_TEMP_C, MAX_TEMP_C).toString())
            .apply()
    }

    /** 空调时长（分钟，1~30）；非法回退 [DEFAULT_MINUTES]。 */
    fun acMinutes(context: Context): Int =
        prefs(context).getString(AC_MINUTES_KEY, null)?.trim()?.toIntOrNull()
            ?.coerceIn(1, MAX_MINUTES)
            ?: DEFAULT_MINUTES

    fun writeAcMinutes(context: Context, minutes: Int) {
        prefs(context).edit()
            .putString(AC_MINUTES_KEY, minutes.coerceIn(1, MAX_MINUTES).toString())
            .apply()
    }

    /** 写窗口（无校验边界时调用方先 coerce）。 */
    fun writeSeasonWindow(context: Context, startMinute: Int, endMinute: Int) {
        prefs(context).edit()
            .putString(
                SEASON_MIN_KEY,
                startMinute.coerceIn(0, MINUTES_PER_DAY - 1).toString(),
            )
            .putString(
                SEASON_MAX_KEY,
                endMinute.coerceIn(0, MINUTES_PER_DAY - 1).toString(),
            )
            .apply()
    }

    fun writeSeasonThreshold(context: Context, thresholdC: Int) {
        prefs(context).edit()
            .putString(SEASON_THRESHOLD_KEY, thresholdC.toString())
            .apply()
    }

    /** 一次性快照（UI 显示与调度器共用，避免逐字段读散）。 */
    fun snapshot(context: Context): PrepSnapshot = PrepSnapshot(
        mode = mode(context),
        scheduleMin = scheduleMinute(context),
        seasonStartMin = seasonStartMinute(context),
        seasonEndMin = seasonEndMinute(context),
        seasonThresholdC = seasonThreshold(context),
        acOn = acOn(context),
        acTempC = acTempC(context),
        acMinutes = acMinutes(context),
    )
}

/** 备车模式枚举（prefs 存 enum name）。 */
enum class PrepMode { MANUAL, SCHEDULE, SEASONAL }

/** 一次备车配置快照（不可变，UI/调度/单测共用）。 */
data class PrepSnapshot(
    val mode: PrepMode = PrepMode.MANUAL,
    val scheduleMin: Int = PrepPrefs.DEFAULT_SCHEDULE_MIN,
    val seasonStartMin: Int = PrepPrefs.DEFAULT_SEASON_MIN,
    val seasonEndMin: Int = PrepPrefs.DEFAULT_SEASON_MAX,
    val seasonThresholdC: Int = PrepPrefs.DEFAULT_THRESHOLD_C,
    val acOn: Boolean = true,
    val acTempC: Int = PrepPrefs.DEFAULT_TEMP_C,
    val acMinutes: Int = PrepPrefs.DEFAULT_MINUTES,
)
