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
 * 阈值同源：PresenceState 的进入/离开 dB 阈值默认 -72/-82（qinl 标定）。
 * UI 不暴露阈值调节入口（死资源已清理），固定值只在此处定义一次，
 * GuardEngine 判定与 BLE 页时序图共用同一常量。
 */
object AutomationSettings {

    /** guard prefs 名（与 BydControlService / GuardWatchdogJobService 一致）。 */
    const val GUARD_PREFS = "guard"

    /** 旧自动化 prefs（一次性迁移源）。 */
    private const val LEGACY_PREFS = "roadbook_ble"
    private const val LEGACY_AUTO_APPROACH = "auto_approach_unlock"
    private const val LEGACY_AUTO_LEAVE = "auto_leave_lock"
    private const val MIGRATED_KEY = "automation_migrated_v1"

    /** 进入/离开 RSSI 阈值（dBm）：qinl 标定值，判定与展示共用，不留第二套。 */
    const val ENTER_THRESHOLD_DB = -72
    const val LEAVE_THRESHOLD_DB = -82

    /** 锁车复核窗口（ms）：唯一参数，CloudLockReviewer 与 GuardEngine 复核共用。 */
    const val LOCK_VERIFY_WINDOW_MS = 15_000L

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

    /** 临时下车暂停截止时刻（ms）；0 = 未暂停。持久化，进程重启不丢。 */
    fun pausedUntil(context: Context): Long =
        prefs(context).getLong(KEY_PAUSED_UNTIL, 0L)

    fun pauseAutomation(context: Context, minutes: Int) {
        prefs(context).edit()
            .putLong(KEY_PAUSED_UNTIL, System.currentTimeMillis() + minutes * 60_000L)
            .apply()
        changes.tryEmit(Unit)
    }

    fun resumeAutomation(context: Context) {
        prefs(context).edit().putLong(KEY_PAUSED_UNTIL, 0L).apply()
        changes.tryEmit(Unit)
    }

    private const val KEY_PAUSED_UNTIL = "automation_paused_until"

    /** bg_service_enabled 键（BootReceiver 同用此键决定开机自启）。 */
    const val BG_SERVICE_KEY = "bg_service_enabled"

    /** 任一自动化开关 ON → 服务应运行（「开关 = 生效」）。 */
    fun shouldRunService(s: GuardEngine.Switches): Boolean = s.autoUnlock || s.autoLock

    /** 写 bg_service_enabled（调用方据此启停服务）。 */
    fun syncServiceEnabled(context: Context, s: GuardEngine.Switches) {
        prefs(context).edit().putBoolean(BG_SERVICE_KEY, shouldRunService(s)).apply()
    }
}
