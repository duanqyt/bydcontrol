package com.dphonor.roadbook.feature.ble

import android.content.Context
import com.dphonor.roadbook.core.state.VehicleStateCache
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.ChannelPolicy
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.TriggerSource
import com.dphonor.roadbook.core.protocol.BleState
import com.dphonor.roadbook.core.protocol.ConnectReason
import com.dphonor.roadbook.protocol.real.LegacyBleCoordinator
import com.dphonor.roadbook.protocol.real.StatusSubscriber
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class BleMode { DEMO, REAL }

/** 存在感自动化参数；默认全关，只有用户显式打开才生效。 */
data class BleAutomation(
    val approachUnlock: Boolean = false,
    val leaveLock: Boolean = false,
    val cloudOnly: Boolean = false,
    val cloudFallback: Boolean = false,
    val enterThreshold: Int = -65,
    val leaveThreshold: Int = -80,
    val pausedUntil: Long = 0L,
)

data class BleLogEntry(val at: String, val text: String, val error: Boolean = false)

data class BleLiveUi(
    val mode: BleMode = BleMode.DEMO,
    val connection: BleState = BleState.Idle,
    val connStateRaw: String = "IDLE",
    val authDetail: String = "",
    val rssi: Int = Int.MIN_VALUE,
    val hasKey: Boolean = false,
    val keyMasked: String = "",
    val keyNumber: String = "0",
    val busyAction: String? = null,
    val log: List<BleLogEntry> = emptyList(),
) {
    val isReady: Boolean get() = connection is BleState.Ready
    val isWorking: Boolean get() = connection is BleState.Connecting ||
        connection is BleState.Authenticating || connection is BleState.Scanning
}

/**
 * BLE 页的运行时状态容器。持有唯一一个 GATT 所有者的 [LegacyBleCoordinator]，
 * 把底层连接状态机、RSSI 和操作日志聚合为一份 UI 模型。
 */
class BleLiveController(context: Context) {

    private val coordinator = LegacyBleCoordinator(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = context.getSharedPreferences(
        LegacyBleCoordinator.PREFS_NAME, Context.MODE_PRIVATE,
    )

    /** 状态订阅协调器（P0-3）：认证后订阅 0x28/0x32/0x36，接收推送状态帧。 */
    private val statusSubscriber = StatusSubscriber(
        coordinator,
        onPush = { frameType, raw ->
            // 推送帧字段偏移待 HCI 抓包确认：先落原始帧，确认偏移后再写 VehicleStateCache，
            // 不把未标定的偏移当作已确认事实写入（与 0x3D 解析器同原则）。
            log("订阅推送 0x${frameType.toString(16)} ${raw.size}B 原始帧已记录（待标定偏移）")
        },
    )
    /** 当前已订阅的帧类型。 */
    val subscribed: StateFlow<Set<Int>> = statusSubscriber.subscribed
    /** 订阅操作日志。 */
    val subscribeLog: StateFlow<List<String>> = statusSubscriber.log

    private val _mode = MutableStateFlow(
        runCatching {
            BleMode.valueOf(prefs.getString(KEY_MODE, BleMode.DEMO.name) ?: BleMode.DEMO.name)
        }.getOrDefault(BleMode.DEMO)
    )
    /** 全局控车模式：首页与蓝牙页共用。 */
    val mode: StateFlow<BleMode> = _mode.asStateFlow()
    private val _busyAction = MutableStateFlow<String?>(null)
    private val _log = MutableStateFlow<List<BleLogEntry>>(emptyList())
    private val _keyMasked = MutableStateFlow(coordinator.dkMasked)
    private val _keyNumber = MutableStateFlow(coordinator.keyNumber)
    private val _boundMac = MutableStateFlow(coordinator.boundMac)

    private val _automation = MutableStateFlow(
        BleAutomation(
            approachUnlock = prefs.getBoolean(AUTO_APPROACH, false),
            leaveLock = prefs.getBoolean(AUTO_LEAVE, false),
            enterThreshold = prefs.getInt(AUTO_ENTER, -65),
            leaveThreshold = prefs.getInt(AUTO_LEAVE_RSSI, -80),
        )
    )
    val automation: StateFlow<BleAutomation> = _automation.asStateFlow()

    private val _rssiHistory = MutableStateFlow<List<Int>>(emptyList())
    /** 最近 60 个 RSSI 采样，供蓝牙页波形使用。 */
    val rssiHistory: StateFlow<List<Int>> = _rssiHistory.asStateFlow()

    /** 已绑定的车机 MAC；空串表示尚未绑定。 */
    val boundMac: StateFlow<String> = _boundMac

    private val _ui = combine(
        _mode, _busyAction, _log, _keyMasked, _keyNumber,
    ) { mode, busy, log, masked, keyNo ->
        Base(mode, busy, log, masked, keyNo)
    }.combine(coordinator.state) { b, state ->
        WithState(b, state)
    }.combine(coordinator.connState) { w, raw ->
        WithRaw(w, raw)
    }.combine(coordinator.authDetail) { w, detail ->
        WithDetail(w, detail)
    }.combine(coordinator.rssi) { w, rssi ->
        BleLiveUi(
            mode = w.withRaw.withState.base.mode,
            connection = w.withRaw.withState.state,
            connStateRaw = w.withRaw.raw,
            authDetail = w.detail,
            rssi = rssi,
            hasKey = w.withRaw.withState.base.masked.isNotEmpty(),
            keyMasked = w.withRaw.withState.base.masked,
            keyNumber = w.withRaw.withState.base.keyNo,
            busyAction = w.withRaw.withState.base.busy,
            log = w.withRaw.withState.base.log,
        )
    }.stateIn(scope, kotlinx.coroutines.flow.SharingStarted.Eagerly, BleLiveUi())

    val ui: StateFlow<BleLiveUi> = _ui

    init {
        scope.launch { presenceLoop() }
        scope.launch {
            coordinator.rssi.collect { value ->
                if (value != Int.MIN_VALUE) {
                    _rssiHistory.value = (_rssiHistory.value + value).takeLast(RSSI_HISTORY)
                }
            }
        }
        // 真实车况帧（0x3D flow）：coordinator 已解析为 VehicleStatus，这里落盘进状态缓存。
        // 半行级接线：只做写入，不做业务判定；字段级 null 保持当前值不动。
        scope.launch {
            coordinator.vehicleStatus.collect { status ->
                status?.let { VehicleStateCache.applyVehicleStatus(it) }
            }
        }
        // 状态订阅（P0-3）：接线订阅协调器，认证通过后自动发订阅指令、收推送帧。
        statusSubscriber.start()
    }

    /** 临时下车：暂停自动解锁/锁车 30 分钟，手动控制不受影响。 */
    fun pauseAutomation(minutes: Int = 30) {
        val until = System.currentTimeMillis() + minutes * 60_000L
        _automation.value = _automation.value.copy(pausedUntil = until)
        log("自动化已暂停 $minutes 分钟")
    }

    fun resumeAutomation() {
        _automation.value = _automation.value.copy(pausedUntil = 0L)
        log("自动化已恢复")
    }

    fun updateAutomation(transform: (BleAutomation) -> BleAutomation) {
        val next = transform(_automation.value)
        _automation.value = next
        prefs.edit()
            .putBoolean(AUTO_APPROACH, next.approachUnlock)
            .putBoolean(AUTO_LEAVE, next.leaveLock)
            .putInt(AUTO_ENTER, next.enterThreshold)
            .putInt(AUTO_LEAVE_RSSI, next.leaveThreshold)
            .apply()
        log(
            "自动化：走近${if (next.approachUnlock) "开" else "关"} / " +
                "离开${if (next.leaveLock) "开" else "关"} " +
                "(${next.enterThreshold}/${next.leaveThreshold} dBm)"
        )
    }

    /**
     * 前台存在感自动化：连接就绪后按 RSSI 回差判定近/远场。
     * 连续 3 个采样（约 2.4s）才切换，成功后 20s 冷却，避免边界抖动。
     * 只在 App 存活时运行；后台常驻在后续服务化里补。
     */
    private suspend fun presenceLoop() {
        var inside: Boolean? = null
        var above = 0
        var below = 0
        var lastUnlock = 0L
        var lastLock = 0L

        combine(coordinator.state, coordinator.rssi, _automation) { state, rssi, cfg ->
            Triple(state, rssi, cfg)
        }.collect { (state, rssi, cfg) ->
            if (state !is BleState.Ready || rssi == Int.MIN_VALUE) {
                above = 0
                below = 0
                return@collect
            }
            if (rssi >= cfg.enterThreshold) {
                above += 1
                below = 0
            } else if (rssi <= cfg.leaveThreshold) {
                below += 1
                above = 0
            } else {
                above = 0
                below = 0
            }

            val now = System.currentTimeMillis()
            if (now < cfg.pausedUntil) {
                return@collect
            }
            if (above >= SAMPLES_TO_SWITCH) {
                if (inside != true) {
                    inside = true
                    log("进入近场（$rssi dBm）")
                }
                val locked = VehicleStateCache.state.value.locked.value
                if (cfg.approachUnlock && locked == true && now - lastUnlock > AUTO_COOLDOWN_MS) {
                    lastUnlock = now
                    log("自动化：走近解锁")
                    run(ActionId.UNLOCK, "走近解锁") { result ->
                        if (result is CommandResult.Confirmed) VehicleStateCache.setLocked(false)
                    }
                }
            }
            if (below >= SAMPLES_TO_SWITCH) {
                if (inside != false) {
                    inside = false
                    log("离开近场（$rssi dBm）")
                }
                val locked = VehicleStateCache.state.value.locked.value
                if (cfg.leaveLock && locked == false && now - lastLock > AUTO_COOLDOWN_MS) {
                    lastLock = now
                    log("自动化：离开锁车")
                    run(ActionId.LOCK, "离开锁车") { result ->
                        if (result is CommandResult.Confirmed) VehicleStateCache.setLocked(true)
                    }
                }
            }
        }
    }

    fun setMode(mode: BleMode) {
        _mode.value = mode
        prefs.edit().putString(KEY_MODE, mode.name).apply()
        if (mode == BleMode.DEMO) {
            coordinator.disconnect()
        }
    }

    fun connect() {
        scope.launch {
            log("请求连接车辆…")
            val r = coordinator.connect(ConnectReason.USER)
            if (r.isFailure) log("连接失败：${r.exceptionOrNull()?.message}", error = true)
        }
    }

    fun disconnect() {
        coordinator.disconnect()
        log("已断开")
    }

    fun retryAuth() {
        coordinator.retryAuth()
        log("重试钥匙认证")
    }

    fun importKey(dk: String, keyNo: String): Boolean {
        val r = coordinator.importKey(dk, keyNo)
        return if (r.isSuccess) {
            _keyMasked.value = coordinator.dkMasked
            _keyNumber.value = coordinator.keyNumber
            log("已导入车钥匙 ${coordinator.dkMasked} / keyNo=${coordinator.keyNumber}")
            true
        } else {
            log("导入失败：${r.exceptionOrNull()?.message}", error = true)
            false
        }
    }

    fun clearKey() {
        coordinator.clearKey()
        _keyMasked.value = ""
        _keyNumber.value = "0"
        log("已清除车钥匙")
    }

    fun bindMac(mac: String) {
        coordinator.bindMac(mac)
        _boundMac.value = coordinator.boundMac
        log("已绑定车机 ${coordinator.boundMac}")
    }

    /** 扫码授权成功后调用：把新钥匙与车机 MAC 同步进当前通道。 */
    fun refreshKey() {
        coordinator.reloadKey()
        _keyMasked.value = coordinator.dkMasked
        _keyNumber.value = coordinator.keyNumber
        _boundMac.value = coordinator.boundMac
    }

    suspend fun scanVehicles(): List<LegacyBleCoordinator.BleCandidate> {
        log("扫描附近车辆…")
        val list = coordinator.scanVehicles()
        log(if (list.isEmpty()) "没有扫到车辆广播" else "扫到 ${list.size} 台设备")
        return list
    }

    fun frames(): List<String> = coordinator.recentFrames()

    fun run(
        action: ActionId,
        label: String,
        onResult: ((CommandResult) -> Unit)? = null,
    ) {
        if (_busyAction.value != null) return
        scope.launch {
            _busyAction.value = label
            log("发送：$label")
            val result = coordinator.execute(
                CommandRequest(
                    action = action,
                    policy = ChannelPolicy.BLE_ONLY,
                    trigger = TriggerSource.UI,
                    createdAt = System.currentTimeMillis(),
                )
            )
            when (result) {
                is CommandResult.Confirmed -> log(
                    "$label 已确认（${result.latencyMs}ms）"
                )
                is CommandResult.Sent -> log("$label 已发出，等待回执")
                is CommandResult.Failed -> log(
                    "$label 失败：${result.error.userMessage}", error = true,
                )
            }
            _busyAction.value = null
            onResult?.invoke(result)
        }
    }

    /**
     * 锁车链：锁车 → 800ms → 关窗；任一步失败都会记录并保留已完成项。
     *
     * @param onLockConfirmed 锁车 Confirmed 后触发，传入动作下发时刻（毫秒），
     *   供调用方（HomeScreen）做云端锁车复核；传 null 时跳过复核。
     */
    fun lockChain(onLockConfirmed: ((Long) -> Unit)? = null) {
        if (_busyAction.value != null) return
        scope.launch {
            _busyAction.value = "锁车链"
            val actionAt = System.currentTimeMillis()
            try {
                log("锁车链：锁车")
                val lock = coordinator.execute(request(ActionId.LOCK))
                if (lock !is CommandResult.Confirmed) {
                    log(
                        "锁车链中止：${(lock as? CommandResult.Failed)?.error?.userMessage ?: "未确认"}",
                        error = true,
                    )
                    return@launch
                }
                VehicleStateCache.setLocked(true)
                log("锁车链：锁车已确认，关窗")
                // 锁车已确认：触发复核（不阻塞关窗，复核在调用方协程里跑）。
                onLockConfirmed?.invoke(actionAt)
                delay(800)
                val windows = coordinator.execute(request(ActionId.WINDOWS_CLOSE))
                if (windows is CommandResult.Confirmed) {
                    VehicleStateCache.setWindowsClosed()
                    log("锁车链：车窗已关")
                } else {
                    log("锁车链：锁车完成，关窗未确认", error = true)
                }
            } finally {
                _busyAction.value = null
            }
        }
    }

    private fun request(action: ActionId) = CommandRequest(
        action = action,
        policy = ChannelPolicy.BLE_ONLY,
        trigger = TriggerSource.UI,
        createdAt = System.currentTimeMillis(),
    )

    /** 写一条操作日志（账户页操作日志卡直接消费 _log 流）。云端控车路径也经此落日志。 */
    fun log(text: String, error: Boolean = false) {
        val at = TIME.format(Date())
        _log.value = (listOf(BleLogEntry(at, text, error)) + _log.value).take(LOG_LIMIT)
    }

    private data class Base(
        val mode: BleMode,
        val busy: String?,
        val log: List<BleLogEntry>,
        val masked: String,
        val keyNo: String,
    )

    private data class WithState(val base: Base, val state: BleState)
    private data class WithRaw(val withState: WithState, val raw: String)
    private data class WithDetail(val withRaw: WithRaw, val detail: String)

    companion object {
        private const val LOG_LIMIT = 40
        private const val KEY_MODE = "control_mode"
        private const val AUTO_APPROACH = "auto_approach_unlock"
        private const val AUTO_LEAVE = "auto_leave_lock"
        private const val AUTO_ENTER = "auto_enter_rssi"
        private const val AUTO_LEAVE_RSSI = "auto_leave_rssi"
        private const val SAMPLES_TO_SWITCH = 3
        private const val AUTO_COOLDOWN_MS = 20_000L
        private const val RSSI_HISTORY = 60
        private val TIME = SimpleDateFormat("HH:mm:ss", Locale.CHINA)
    }
}
