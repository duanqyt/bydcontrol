package com.dphonor.roadbook.feature.ble

import android.content.Context
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.ChannelPolicy
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.TriggerSource
import com.dphonor.roadbook.core.protocol.BleState
import com.dphonor.roadbook.core.protocol.ConnectReason
import com.dphonor.roadbook.protocol.real.LegacyBleCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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

    private val _mode = MutableStateFlow(BleMode.DEMO)
    private val _busyAction = MutableStateFlow<String?>(null)
    private val _log = MutableStateFlow<List<BleLogEntry>>(emptyList())
    private val _keyMasked = MutableStateFlow(coordinator.dkMasked)
    private val _keyNumber = MutableStateFlow(coordinator.keyNumber)
    private val _boundMac = MutableStateFlow(coordinator.boundMac)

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

    fun setMode(mode: BleMode) {
        _mode.value = mode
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

    suspend fun scanVehicles(): List<LegacyBleCoordinator.BleCandidate> {
        log("扫描附近车辆…")
        val list = coordinator.scanVehicles()
        log(if (list.isEmpty()) "没有扫到车辆广播" else "扫到 ${list.size} 台设备")
        return list
    }

    fun frames(): List<String> = coordinator.recentFrames()

    fun run(action: ActionId, label: String) {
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
        }
    }

    private fun log(text: String, error: Boolean = false) {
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
        private val TIME = SimpleDateFormat("HH:mm:ss", Locale.CHINA)
    }
}
