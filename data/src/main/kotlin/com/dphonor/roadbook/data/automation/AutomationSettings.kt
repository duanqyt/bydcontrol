package com.dphonor.roadbook.data.automation

import android.content.Context
import android.content.SharedPreferences
import com.dphonor.roadbook.core.runtime.GuardEngine
import com.dphonor.roadbook.core.runtime.KeyValueStore
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 统一自动化配置读写层（收敛冲刺 P0-1）。
 *
 * 唯一事实源：prefs("guard")，键沿用 [GuardEngine.SwitchKeys]（guard_auto_unlock /
 * guard_auto_lock），服务侧 BydControlService 的 GuardEngine 直接读同一份。
 * 放在 data 模块：UI（features/ble、features/settings、features/home）与 service
 * 都能依赖，避免 service ↔ features 循环依赖。
 *
 * 一次性迁移：旧入口 BleLiveController 把开关存在 prefs("roadbook_ble") 的
 * auto_approach_unlock / auto_leave_lock。首次访问时把旧值搬过来并删除旧键，
 * 避免升级用户丢设置。
 *
 * 阈值同源：进入/离开 dB 阈值的唯一事实源是 guard prefs 的 guard_enter_db /
 * guard_leave_db（官方默认 -70/-80，可在 BLE 页调节）。本对象负责读写与校验，
 * GuardEngine 每 tick 读同一份并同步给 PresenceState / ProximityRssiFilter。
 *
 * 注意：guard prefs 的 KeyValueStore 用 SharedPreferences.getString 读取，
 * 阈值必须以 String 写入（不能 putInt，否则读取方 ClassCastException）。
 */
object AutomationSettings {

    /** guard prefs 名（与 BydControlService / GuardWatchdogJobService 一致）。 */
    const val GUARD_PREFS = "guard"

    /** 旧自动化 prefs（一次性迁移源）。 */
    private const val LEGACY_PREFS = "roadbook_ble"
    private const val LEGACY_AUTO_APPROACH = "auto_approach_unlock"
    private const val LEGACY_AUTO_LEAVE = "auto_leave_lock"
    private const val MIGRATED_KEY = "automation_migrated_v1"

    /** 进入/离开 RSSI 阈值（dBm）：官方默认值；实际生效值以 prefs 为准。 */
    const val ENTER_THRESHOLD_DB = -70
    const val LEAVE_THRESHOLD_DB = -80

    /** 阈值 prefs 键（GuardEngine 每 tick 读同一份；必须用 String 写入）。 */
    const val ENTER_DB_KEY = "guard_enter_db"
    const val LEAVE_DB_KEY = "guard_leave_db"

    /** 阈值合法区间（dBm）：超出即视为非法，读侧回退默认、写侧拒绝落盘。 */
    private const val THRESHOLD_MIN_DB = -100
    private const val THRESHOLD_MAX_DB = -40

    /** 滞回死区下限（dB）：enter 至少比 leave 高 4dB，避免两线贴合抖动。 */
    private const val MIN_HYSTERESIS_DB = 4

    /** 锁车复核窗口（ms）：唯一参数，CloudLockReviewer 与 GuardEngine 复核共用。 */
    const val LOCK_VERIFY_WINDOW_MS = 15_000L

    /** 临时下车最长 60 分钟（官方 TEMP_AWAY 上限）。 */
    const val MAX_TEMP_AWAY_MINUTES = 60

    private val _switches = MutableStateFlow(GuardEngine.Switches())

    /** 自动化开关状态（UI 收集渲染；服务侧 GuardEngine 每 tick 直接读 prefs，双口径同源）。 */
    val switches: StateFlow<GuardEngine.Switches> = _switches.asStateFlow()

    /** 开关变化事件（UI 写入后通知各处刷新，如 BLE 页开关回读）。 */
    val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    private var prefsRef: SharedPreferences? = null

    /** 拿 guard prefs；首次调用做旧值迁移。UI 与服务都从这里拿。 */
    fun prefs(context: Context): SharedPreferences {
        prefsRef?.let { return it }
        val prefs = context.applicationContext
            .getSharedPreferences(GUARD_PREFS, Context.MODE_PRIVATE)
        migrateIfNeeded(context.applicationContext, prefs)
        prefsRef = prefs
        return prefs
    }

    /** 一次性迁移：roadbook_ble 的 auto_approach_unlock / auto_leave_lock → guard。 */
    private fun migrateIfNeeded(context: Context, guardPrefs: SharedPreferences) {
        if (guardPrefs.getBoolean(MIGRATED_KEY, false)) return
        val legacy = context.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
        if (legacy.contains(LEGACY_AUTO_APPROACH) || legacy.contains(LEGACY_AUTO_LEAVE)) {
            val editor = guardPrefs.edit()
            if (legacy.contains(LEGACY_AUTO_APPROACH)) {
                editor.putBoolean(
                    GuardEngine.SwitchKeys.AUTO_UNLOCK,
                    legacy.getBoolean(LEGACY_AUTO_APPROACH, false),
                )
            }
            if (legacy.contains(LEGACY_AUTO_LEAVE)) {
                editor.putBoolean(
                    GuardEngine.SwitchKeys.AUTO_LOCK,
                    legacy.getBoolean(LEGACY_AUTO_LEAVE, false),
                )
            }
            editor.putBoolean(MIGRATED_KEY, true).apply()
            legacy.edit()
                .remove(LEGACY_AUTO_APPROACH)
                .remove(LEGACY_AUTO_LEAVE)
                .apply()
        } else {
            guardPrefs.edit().putBoolean(MIGRATED_KEY, true).apply()
        }
    }

    private fun store(context: Context): KeyValueStore = object : KeyValueStore {
        val prefs = prefs(context)
        override fun read(key: String): String? = prefs.getString(key, null)
        override fun write(key: String, value: String?) {
            prefs.edit().apply {
                if (value == null) remove(key) else putString(key, value)
            }.apply()
        }
    }

    /** 读当前开关（同步口径，供设置页初始值/服务直接读）。 */
    fun readSwitches(context: Context): GuardEngine.Switches =
        GuardEngine.SwitchKeys.read(store(context))

    /** 写开关 + 刷新 Flow + 广播变化。不启停服务（data 层不依赖 service），见 [shouldRunService]。 */
    fun writeSwitches(context: Context, next: GuardEngine.Switches) {
        val ctx = context.applicationContext
        GuardEngine.SwitchKeys.write(store(ctx), next)
        _switches.value = next
        changes.tryEmit(Unit)
        syncServiceEnabled(ctx, next)
    }

    /** 只改单个开关（走近解锁 / 离开锁车）。 */
    fun setSwitch(context: Context, key: String, on: Boolean) {
        writeSwitches(context, readSwitches(context).let {
            when (key) {
                GuardEngine.SwitchKeys.AUTO_UNLOCK -> it.copy(autoUnlock = on)
                GuardEngine.SwitchKeys.AUTO_LOCK -> it.copy(autoLock = on)
                else -> it
            }
        })
    }

    // ---- RSSI 阈值（唯一事实源：guard prefs，字符串存储）----

    /** 读进入阈值（guard_enter_db）；缺失/非法回退 [ENTER_THRESHOLD_DB]。 */
    fun enterThreshold(context: Context): Int =
        readThreshold(context, ENTER_DB_KEY, ENTER_THRESHOLD_DB)

    /** 读离开阈值（guard_leave_db）；缺失/非法回退 [LEAVE_THRESHOLD_DB]。 */
    fun leaveThreshold(context: Context): Int =
        readThreshold(context, LEAVE_DB_KEY, LEAVE_THRESHOLD_DB)

    private fun readThreshold(context: Context, key: String, fallback: Int): Int {
        // 历史版本若误用 putInt 写入，getString 会抛 ClassCastException：按缺失处理。
        val raw = try {
            prefs(context).getString(key, null)
        } catch (_: ClassCastException) {
            null
        } ?: return fallback
        val value = raw.trim().toIntOrNull() ?: return fallback
        return if (value in THRESHOLD_MIN_DB..THRESHOLD_MAX_DB) value else fallback
    }

    /**
     * 写进入/离开阈值（唯一事实源）。
     *
     * 校验：两者都在 [-100,-40]，且 enter >= leave + 4（滞回死区至少 4dB）。
     * 有效才以 String 写入并广播变化，返回 true；无效返回 false 且不落盘。
     */
    fun setThresholds(context: Context, enter: Int, leave: Int): Boolean {
        if (enter !in THRESHOLD_MIN_DB..THRESHOLD_MAX_DB) return false
        if (leave !in THRESHOLD_MIN_DB..THRESHOLD_MAX_DB) return false
        if (enter < leave + MIN_HYSTERESIS_DB) return false
        prefs(context).edit()
            .putString(ENTER_DB_KEY, enter.toString())
            .putString(LEAVE_DB_KEY, leave.toString())
            .apply()
        changes.tryEmit(Unit)
        return true
    }

    /** 临时下车暂停截止时刻（ms）；0 = 未暂停。持久化，进程重启不丢。 */
    fun pausedUntil(context: Context): Long =
        prefs(context).getLong(KEY_PAUSED_UNTIL, 0L)

    /**
     * 开启官方 TEMP_AWAY（临时下车）：写入暂停截止时刻。
     *
     * 语义：最长 60 分钟；期间只拦自动锁车/熄火，不拦自动解锁；停采由
     * [com.dphonor.roadbook.core.runtime.SamplingPolicy] 读同一 pausedUntil 决定。
     * 传入分钟数会收敛到 1..60，避免负值/超长窗口。
     */
    fun startTempAway(context: Context, minutes: Int = MAX_TEMP_AWAY_MINUTES) {
        val capped = minutes.coerceIn(1, MAX_TEMP_AWAY_MINUTES)
        prefs(context).edit()
            .putLong(KEY_PAUSED_UNTIL, System.currentTimeMillis() + capped * 60_000L)
            .apply()
        changes.tryEmit(Unit)
    }

    /** 当前是否处于临时下车窗口（pausedUntil 未到期）。 */
    fun isTempAwayActive(context: Context): Boolean =
        pausedUntil(context) > System.currentTimeMillis()

    /** 取消临时下车（手动/自动解锁成功后调用）。 */
    fun clearTempAway(context: Context) {
        prefs(context).edit().putLong(KEY_PAUSED_UNTIL, 0L).apply()
        changes.tryEmit(Unit)
    }

    /** 兼容旧入口：统一写同一 pausedUntil（TEMP_AWAY 语义，最长 60 分钟）。 */
    fun pauseAutomation(context: Context, minutes: Int) {
        startTempAway(context, minutes)
    }

    /** 兼容旧入口：统一清同一 pausedUntil。 */
    fun resumeAutomation(context: Context) {
        clearTempAway(context)
    }

    private const val KEY_PAUSED_UNTIL = "automation_paused_until"

    // ---- 采样策略开关（Wave 2，guard prefs，Boolean 存储）----
    // 服务每 tick 直接读 prefs，不需要 changes 广播；UI 接线时只需调用 setter。

    /** 充电停采：充电时暂停 BLE 采样（默认 false）。 */
    const val KEY_SAMPLING_PAUSE_CHARGING = "sampling_pause_charging"

    /** 手动停采：用户主动暂停采样（默认 false）。 */
    const val KEY_SAMPLING_MANUAL_PAUSE = "sampling_manual_paused"

    fun samplingPauseCharging(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SAMPLING_PAUSE_CHARGING, false)

    fun setSamplingPauseCharging(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SAMPLING_PAUSE_CHARGING, enabled).apply()
    }

    fun samplingManualPaused(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SAMPLING_MANUAL_PAUSE, false)

    fun setSamplingManualPaused(context: Context, paused: Boolean) {
        prefs(context).edit().putBoolean(KEY_SAMPLING_MANUAL_PAUSE, paused).apply()
    }

    /** bg_service_enabled 键（BootReceiver 同用此键决定开机自启）。 */
    const val BG_SERVICE_KEY = "bg_service_enabled"

    /** 任一自动化开关 ON → 服务应运行（「开关 = 生效」）。 */
    fun shouldRunService(s: GuardEngine.Switches): Boolean = s.autoUnlock || s.autoLock

    /** 写 bg_service_enabled（调用方据此启停服务）。 */
    fun syncServiceEnabled(context: Context, s: GuardEngine.Switches) {
        prefs(context).edit().putBoolean(BG_SERVICE_KEY, shouldRunService(s)).apply()
    }
}
