package com.dphonor.roadbook.feature.settings

import android.content.Context
import android.content.SharedPreferences

/**
 * F8 高级调参 prefs（ROADMAP T042 / F8）。
 *
 * 8 个旋钮的存储口径：
 *  - 进入/离开阈值：唯一事实源是 guard prefs 的 guard_enter_db / guard_leave_db
 *    （AutomationSettings），守护引擎每 tick 读取——**已接引擎**；
 *  - 其余 6 项（口袋补偿开关 / 接近滞回 / 离开滞回 / 自动解锁冷却 / 自动锁车冷却 /
 *    复核次数上限）：GuardEngine 当前为编译期常量（NEAR_HOLD_MS=1500 / LEAVE_HOLD_MS=3000 /
 *    AUTO_UNLOCK_MIN_GAP_MS=30s / AUTO_LOCK_MIN_GAP_MS=20s / MAX_LOCK_RECHECKS=3），
 *    core 无对应 prefs 键。本对象先把值落在独立 SharedPreferences（"advanced_tuning"），
 *    **仅存 prefs 待接**；等 core owner agent 增加对应键后由服务侧读取生效。
 *
 * 默认值全部对齐 GuardEngine 现行常量，恢复默认即回到引擎当前行为。
 */
object AdvancedTuningPrefs {

    /** 独立 prefs 名：避免与 guard/ui 等既有文件混淆，core 接线时按名接入。 */
    const val PREFS_NAME = "advanced_tuning"

    private const val KEY_POCKET = "pocket_compensation_enabled"
    private const val KEY_APPROACH_HYSTERESIS_MS = "approach_hysteresis_ms"
    private const val KEY_LEAVE_HYSTERESIS_MS = "leave_hysteresis_ms"
    private const val KEY_UNLOCK_COOLDOWN_S = "auto_unlock_cooldown_s"
    private const val KEY_LOCK_COOLDOWN_S = "auto_lock_cooldown_s"
    private const val KEY_RECHECK_MAX = "recheck_max"

    /** 默认值（与 GuardEngine 编译期常量一致）。 */
    const val DEFAULT_POCKET_COMPENSATION = true
    const val DEFAULT_APPROACH_HYSTERESIS_MS = 1_500
    const val DEFAULT_LEAVE_HYSTERESIS_MS = 3_000
    const val DEFAULT_UNLOCK_COOLDOWN_S = 30
    const val DEFAULT_LOCK_COOLDOWN_S = 20
    const val DEFAULT_RECHECK_MAX = 3

    /** 合法区间（滑杆范围；写侧收敛，读侧越界回退默认）。 */
    const val APPROACH_HYSTERESIS_MIN_MS = 500L
    const val APPROACH_HYSTERESIS_MAX_MS = 5_000L
    const val LEAVE_HYSTERESIS_MIN_MS = 1_000L
    const val LEAVE_HYSTERESIS_MAX_MS = 10_000L
    const val COOLDOWN_MIN_S = 5
    const val COOLDOWN_MAX_S = 120
    const val RECHECK_MIN = 1
    const val RECHECK_MAX = 5

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 口袋补偿开关（口袋内解锁阈值下移 10dB）。core 尚未接 prefs，仅存本机。 */
    fun pocketCompensation(context: Context): Boolean =
        try {
            prefs(context).getBoolean(KEY_POCKET, DEFAULT_POCKET_COMPENSATION)
        } catch (_: ClassCastException) {
            DEFAULT_POCKET_COMPENSATION
        }

    fun setPocketCompensation(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_POCKET, enabled).apply()
    }

    /** 接近滞回（引擎 NEAR_HOLD_MS，当前 1500ms 编译期常量）。仅存 prefs 待接。 */
    fun approachHysteresisMs(context: Context): Int = readInt(
        context, KEY_APPROACH_HYSTERESIS_MS, DEFAULT_APPROACH_HYSTERESIS_MS,
        APPROACH_HYSTERESIS_MIN_MS.toInt(), APPROACH_HYSTERESIS_MAX_MS.toInt(),
    )

    fun setApproachHysteresisMs(context: Context, valueMs: Int) {
        val clamped = valueMs.coerceIn(
            APPROACH_HYSTERESIS_MIN_MS.toInt(), APPROACH_HYSTERESIS_MAX_MS.toInt(),
        )
        prefs(context).edit().putInt(KEY_APPROACH_HYSTERESIS_MS, clamped).apply()
    }

    /** 离开滞回（引擎 LEAVE_HOLD_MS，当前 3000ms 编译期常量）。仅存 prefs 待接。 */
    fun leaveHysteresisMs(context: Context): Int = readInt(
        context, KEY_LEAVE_HYSTERESIS_MS, DEFAULT_LEAVE_HYSTERESIS_MS,
        LEAVE_HYSTERESIS_MIN_MS.toInt(), LEAVE_HYSTERESIS_MAX_MS.toInt(),
    )

    fun setLeaveHysteresisMs(context: Context, valueMs: Int) {
        val clamped = valueMs.coerceIn(
            LEAVE_HYSTERESIS_MIN_MS.toInt(), LEAVE_HYSTERESIS_MAX_MS.toInt(),
        )
        prefs(context).edit().putInt(KEY_LEAVE_HYSTERESIS_MS, clamped).apply()
    }

    /** 自动解锁冷却（引擎 AUTO_UNLOCK_MIN_GAP_MS，当前 30s 编译期常量）。仅存 prefs 待接。 */
    fun autoUnlockCooldownS(context: Context): Int = readInt(
        context, KEY_UNLOCK_COOLDOWN_S, DEFAULT_UNLOCK_COOLDOWN_S, COOLDOWN_MIN_S, COOLDOWN_MAX_S,
    )

    fun setAutoUnlockCooldownS(context: Context, valueS: Int) {
        prefs(context).edit()
            .putInt(KEY_UNLOCK_COOLDOWN_S, valueS.coerceIn(COOLDOWN_MIN_S, COOLDOWN_MAX_S))
            .apply()
    }

    /** 自动锁车冷却（引擎 AUTO_LOCK_MIN_GAP_MS，当前 20s 编译期常量）。仅存 prefs 待接。 */
    fun autoLockCooldownS(context: Context): Int = readInt(
        context, KEY_LOCK_COOLDOWN_S, DEFAULT_LOCK_COOLDOWN_S, COOLDOWN_MIN_S, COOLDOWN_MAX_S,
    )

    fun setAutoLockCooldownS(context: Context, valueS: Int) {
        prefs(context).edit()
            .putInt(KEY_LOCK_COOLDOWN_S, valueS.coerceIn(COOLDOWN_MIN_S, COOLDOWN_MAX_S))
            .apply()
    }

    /** 锁车复核补发次数上限（引擎 MAX_LOCK_RECHECKS，当前 3）。仅存 prefs 待接。 */
    fun recheckMax(context: Context): Int = readInt(
        context, KEY_RECHECK_MAX, DEFAULT_RECHECK_MAX, RECHECK_MIN, RECHECK_MAX,
    )

    fun setRecheckMax(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_RECHECK_MAX, value.coerceIn(RECHECK_MIN, RECHECK_MAX)).apply()
    }

    /** 恢复全部默认（只清本 prefs 的 6 个键；guard 阈值由调用方走 AutomationSettings 恢复）。 */
    fun resetAdvanced(context: Context) {
        prefs(context).edit()
            .remove(KEY_POCKET)
            .remove(KEY_APPROACH_HYSTERESIS_MS)
            .remove(KEY_LEAVE_HYSTERESIS_MS)
            .remove(KEY_UNLOCK_COOLDOWN_S)
            .remove(KEY_LOCK_COOLDOWN_S)
            .remove(KEY_RECHECK_MAX)
            .apply()
    }

    private fun readInt(context: Context, key: String, fallback: Int, min: Int, max: Int): Int =
        try {
            val raw = prefs(context).getInt(key, fallback)
            if (raw in min..max) raw else fallback
        } catch (_: ClassCastException) {
            fallback
        }
}
