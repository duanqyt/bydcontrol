package com.dphonor.roadbook.protocol.real

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import com.dphonor.bydguard.ble.BleAction
import com.dphonor.bydguard.ble.BleDirectChannel
import com.dphonor.bydguard.ble.VehicleStatusFrameParser
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.Confirmation
import com.dphonor.roadbook.core.error.AppError
import com.dphonor.roadbook.core.protocol.BleCoordinator
import com.dphonor.roadbook.core.protocol.BleState
import com.dphonor.roadbook.core.protocol.ConnectReason
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.UUID
import kotlin.coroutines.resume

/**
 * 真实 BLE 直连通道。
 *
 * 复用 `com.dphonor.bydguard.ble.BleDirectChannel`（用户自研的 GATT 实现），
 * 把它包装成 [BleCoordinator]：连接 / 认证 / 分片写 / 回执全部由底层处理，
 * 这里只负责动作映射、状态归并和权限检查。
 */
@SuppressLint("MissingPermission")
class LegacyBleCoordinator(
    context: Context,
    private val prefs: SharedPreferences = context.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE,
    ),
) : BleCoordinator {

    private val appContext = context.applicationContext
    private val channel = BleDirectChannel(appContext, prefs)

    private val _state = MutableStateFlow<BleState>(BleState.Idle)
    override val state: StateFlow<BleState> = _state.asStateFlow()

    private val _connState = MutableStateFlow(BleDirectChannel.ST_IDLE)
    /** 底层连接状态机原文（IDLE/SCANNING/CONNECTING/STANDBY/READY/AUTH_FAILED…）。 */
    val connState: StateFlow<String> = _connState.asStateFlow()

    private val _authDetail = MutableStateFlow("")
    val authDetail: StateFlow<String> = _authDetail.asStateFlow()

    private val _rssi = MutableStateFlow(Int.MIN_VALUE)
    val rssi: StateFlow<Int> = _rssi.asStateFlow()

    /** 当前车机地址（连接成功后由底层 activeMac 自动记忆/更新；空串=未知）。 */
    private val _boundMacFlow = MutableStateFlow(boundMac)
    val boundMacFlow: StateFlow<String> = _boundMacFlow.asStateFlow()

    /** 最近一帧 0x3D 车况（未收到/未识别为 null；字段级 null=未确认）。 */
    private val _vehicleStatus = MutableStateFlow<VehicleStatusFrameParser.VehicleStatus?>(null)
    val vehicleStatus: StateFlow<VehicleStatusFrameParser.VehicleStatus?> = _vehicleStatus.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val observing = AtomicBoolean(false)
    private val busy = AtomicBoolean(false)

    val hasKey: Boolean
        get() = !prefs.getString(KEY_DK, "").isNullOrBlank()

    val keyNumber: String
        get() = prefs.getString(KEY_NO, "0") ?: "0"

    val boundMac: String
        get() = prefs.getString(K_BLE_MAC, "").orEmpty()

    /** 绑定车机 MAC 后，底层直接用该地址建连。 */
    fun bindMac(mac: String) {
        val normalized = mac.trim().uppercase()
        prefs.edit().putString(K_BLE_MAC, normalized).apply()
        _boundMacFlow.value = normalized
    }

    /**
     * 扫描附近 BLE 设备，BYD 车机（广播 ServiceData 0x0888/0x0889/0x0666/0x0667）
     * 排在最前。车机休眠时不广播，需先唤醒车辆。
     */
    suspend fun scanVehicles(timeoutMs: Long = 12_000L): List<BleCandidate> =
        withContext(Dispatchers.IO) {
            val manager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter = manager?.adapter ?: return@withContext emptyList()
            if (!adapter.isEnabled) return@withContext emptyList()
            val scanner = adapter.bluetoothLeScanner ?: return@withContext emptyList()
            val found = LinkedHashMap<String, BleCandidate>()
            val callback = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    val device = result.device ?: return
                    val record = result.scanRecord
                    val byd = record?.serviceData?.keys?.any { it.uuid in BYD_UUIDS } == true
                    val name = record?.deviceName?.takeIf { it.isNotBlank() }
                        ?: runCatching { device.name }.getOrNull().orEmpty()
                    if (name.isBlank() && !byd) return
                    val mac = runCatching { device.address }.getOrNull() ?: return
                    val previous = found[mac]
                    if (previous == null || result.rssi > previous.rssi) {
                        found[mac] = BleCandidate(
                            name = name.ifBlank { "未命名设备" },
                            mac = mac.uppercase(),
                            rssi = result.rssi,
                            isByd = byd,
                        )
                    }
                }
            }
            val started = runCatching {
                scanner.startScan(
                    null,
                    ScanSettings.Builder()
                        .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                        .build(),
                    callback,
                )
            }.isSuccess
            if (!started) return@withContext emptyList()
            delay(timeoutMs)
            runCatching { scanner.stopScan(callback) }
            found.values.sortedWith(
                compareByDescending<BleCandidate> { it.isByd }.thenByDescending { it.rssi }
            )
        }

    val dkMasked: String
        get() {
            val dk = prefs.getString(KEY_DK, "").orEmpty()
            if (dk.length < 8) return ""
            return dk.take(4) + "…" + dk.takeLast(4)
        }

    init {
        channel.setRssiListener { dbm, _ -> _rssi.value = dbm }
        channel.setVehicleStatusListener { status -> _vehicleStatus.value = status }
        startObserver()
    }

    /** 接线状态订阅（P0-3）。传 null 取消。 */
    fun setStateSubscribeListener(listener: BleDirectChannel.StateSubscribeListener?) {
        channel.setStateSubscribeListener(listener)
    }

    /** 发送一条状态订阅指令帧（P0-3）。 */
    fun sendSubscribe(on: Boolean, intervalMs: Int, frameType: Int): Boolean =
        channel.sendSubscribeFrame(on, intervalMs, frameType)

    /** 写入车端 DK（hex）与钥匙序号；写盘后立即注入底层通道。 */
    fun importKey(dkHex: String, keyNo: String): Result<Unit> {
        val dk = dkHex.trim().replace(" ", "")
        val no = keyNo.trim().ifEmpty { "0" }
        if (dk.length < 16 || !dk.matches(HEX)) {
            return Result.failure(IllegalArgumentException("DK 应为至少 16 位十六进制字符串"))
        }
        prefs.edit().putString(KEY_DK, dk).putString(KEY_NO, no).apply()
        channel.setDk(dk, no)
        return Result.success(Unit)
    }

    fun clearKey() {
        prefs.edit().remove(KEY_DK).remove(KEY_NO).apply()
        channel.setDk("", "0")
    }

    /** 扫码授权后重新把落盘的 DK/keyNo 注入底层通道。 */
    fun reloadKey() {
        val dk = prefs.getString(KEY_DK, "").orEmpty()
        val no = prefs.getString(KEY_NO, "0") ?: "0"
        channel.setDk(dk, no)
        // 扫码授权会直接写 bleMac：这里同步一份给 UI 收集。
        val storedMac = prefs.getString(K_BLE_MAC, "").orEmpty().trim().uppercase()
        if (_boundMacFlow.value != storedMac) _boundMacFlow.value = storedMac
    }

    override suspend fun connect(reason: ConnectReason): Result<Unit> {
        if (!hasKey) {
            _state.value = BleState.Degraded(AppError.NoKey)
            return Result.failure(IllegalStateException("no key"))
        }
        if (!hasBlePermission()) {
            _state.value = BleState.Degraded(AppError.BleConnect)
            return Result.failure(SecurityException("missing BLUETOOTH_SCAN/CONNECT"))
        }
        _state.value = BleState.Connecting
        val ok = withContext(Dispatchers.IO) { channel.connectNow(CONNECT_TIMEOUT_MS) }
        return if (ok) {
            // 认证是异步的，状态观察器会推进到 Authenticating / Ready。
            Result.success(Unit)
        } else {
            _state.value = BleState.Degraded(AppError.BleConnect)
            Result.failure(IllegalStateException(channel.getConnFailDetail()))
        }
    }

    override suspend fun execute(request: CommandRequest): CommandResult {
        val started = System.currentTimeMillis()
        if (!hasKey) {
            return CommandResult.Failed(request.id, Channel.BLE, AppError.NoKey, retryable = false)
        }
        if (!channel.isAuthReady()) {
            val connected = connect(ConnectReason.USER).isSuccess
            if (!connected) {
                return CommandResult.Failed(
                    request.id, Channel.BLE, AppError.BleConnect, retryable = true,
                )
            }
        }
        val action = request.action.toBleAction()
            ?: return CommandResult.Failed(
                request.id, Channel.BLE, AppError.Unsupported, retryable = false,
            )
        if (!busy.compareAndSet(false, true)) {
            return CommandResult.Failed(
                request.id, Channel.BLE, AppError.SafetyBlocked, retryable = true,
            )
        }
        return try {
            val outcome = withTimeoutOrNull(COMMAND_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    val callback = object : BleDirectChannel.Callback {
                        override fun onResult(
                            ok: Boolean,
                            resultCode: Int,
                            doorStatus: Int,
                            detail: String?,
                        ) {
                            if (cont.isActive) {
                                cont.resume(BleOutcome(ok, resultCode, detail.orEmpty()))
                            }
                        }
                    }
                    channel.send(action, callback)
                }
            }
            val latency = System.currentTimeMillis() - started
            when {
                outcome == null -> CommandResult.Failed(
                    request.id, Channel.BLE, AppError.NoAck, retryable = true,
                )
                outcome.ok -> CommandResult.Confirmed(
                    request.id, Channel.BLE, Confirmation.STATE_0X3D, latency,
                )
                else -> CommandResult.Failed(
                    request.id,
                    Channel.BLE,
                    outcome.code.toAppError(),
                    retryable = outcome.code != BleDirectChannel.RCODE_CMAC_FAIL &&
                        outcome.code != BleDirectChannel.RCODE_ID_FAIL,
                )
            }
        } finally {
            busy.set(false)
        }
    }

    override suspend fun subscribeState() {
        // 底层 GATT 已是常驻会话，通知订阅在连接流程内完成。
        if (channel.isConnected()) _state.value = BleState.Ready
    }

    override fun close() {
        channel.close()
        _state.value = BleState.Idle
    }

    fun disconnect() {
        channel.disconnectLink()
        _state.value = BleState.Idle
    }

    /** 主动触发一次认证重试（认证失败后使用）。 */
    fun retryAuth() {
        channel.retryAuth()
    }

    fun recentFrames(): List<String> = channel.recentFrames().orEmpty()

    private fun startObserver() {
        if (!observing.compareAndSet(false, true)) return
        scope.launch {
            // 底层 lastRssi 会跨链路残留：重连后的首个 READY tick 不转发，
            // 等 500ms GATT 轮询写入本链路的新样本后再推。
            var linkRssiFresh = false
            while (isActive) {
                val raw = channel.connState
                val authReady = channel.isAuthReady()
                _connState.value = raw
                _authDetail.value = channel.authDetail.orEmpty()
                // 自动记忆车机地址：链路 READY 后底层 activeMac 才是可信地址，
                // 与落盘值不同（首次绑定/地址轮换）就回写 prefs 并通知 UI。
                val activeMac = channel.getActiveMac().orEmpty().trim().uppercase()
                val storedMac = prefs.getString(K_BLE_MAC, "").orEmpty().trim().uppercase()
                val effectiveMac = if (raw == BleDirectChannel.ST_READY &&
                    activeMac.isNotEmpty() && activeMac != storedMac
                ) {
                    prefs.edit().putString(K_BLE_MAC, activeMac).apply()
                    activeMac
                } else {
                    storedMac
                }
                if (_boundMacFlow.value != effectiveMac) _boundMacFlow.value = effectiveMac
                // 只有 READY 且已认证的链路才推 RSSI；断链/认证中/失败时旧采样作废，
                // 避免断链后传感器把过期的 RSSI 当新样本继续喂给服务。
                if (raw == BleDirectChannel.ST_READY && authReady) {
                    if (linkRssiFresh && channel.lastRssi != Int.MIN_VALUE) {
                        _rssi.value = channel.lastRssi
                    }
                    linkRssiFresh = true
                } else {
                    linkRssiFresh = false
                    if (_rssi.value != Int.MIN_VALUE) _rssi.value = Int.MIN_VALUE
                }
                _state.value = mapState(raw, authReady)
                delay(OBSERVE_MS)
            }
        }
    }

    private fun mapState(raw: String, authReady: Boolean): BleState = when {
        raw == BleDirectChannel.ST_READY && authReady -> BleState.Ready
        raw == BleDirectChannel.ST_READY -> BleState.Authenticating
        raw == BleDirectChannel.ST_AUTHING -> BleState.Authenticating
        raw == BleDirectChannel.ST_AUTH_FAILED -> BleState.Degraded(AppError.AuthFailed)
        raw == BleDirectChannel.ST_SCANNING -> BleState.Scanning
        raw == BleDirectChannel.ST_CONNECTING || raw == BleDirectChannel.ST_DISCOVERING ->
            BleState.Connecting
        raw == BleDirectChannel.ST_FAILED -> BleState.Degraded(AppError.BleConnect)
        raw == BleDirectChannel.ST_DISCONNECTED -> BleState.Idle
        else -> BleState.Idle
    }

    private fun hasBlePermission(): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 31) {
            return appContext.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
        return appContext.checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) ==
            PackageManager.PERMISSION_GRANTED &&
            appContext.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun ActionId.toBleAction(): BleAction? = when (this) {
        ActionId.UNLOCK -> BleAction.UNLOCK
        ActionId.LOCK -> BleAction.LOCK
        ActionId.TRUNK_OPEN -> BleAction.TRUNK_OPEN
        ActionId.TRUNK_CLOSE -> BleAction.TRUNK_CLOSE
        ActionId.FLASH -> BleAction.FLASH
        ActionId.FIND -> BleAction.FIND
        ActionId.WINDOWS_CLOSE -> BleAction.CLOSE_WINDOWS
        ActionId.ENGINE_START -> BleAction.START
        ActionId.ENGINE_STOP -> BleAction.FLAMEOUT
        ActionId.AC_ON -> BleAction.AC_ON
        ActionId.AC_OFF -> BleAction.AC_OFF
        ActionId.WINDOWS_VENT,
        ActionId.SUNROOF_CLOSE,
        ActionId.SUNROOF_OPEN,
        ActionId.SEAT_CLIMATE,
        -> null
    }

    private fun Int.toAppError(): AppError = when (this) {
        BleDirectChannel.RCODE_CMAC_FAIL, BleDirectChannel.RCODE_ID_FAIL -> AppError.AuthFailed
        BleDirectChannel.RCODE_REJECTED -> AppError.SessionRevoked
        BleDirectChannel.RCODE_NO_RESPONSE -> AppError.NoAck
        BleDirectChannel.RCODE_TRANSPORT -> AppError.WriteFailed
        else -> AppError.Unknown
    }

    private data class BleOutcome(val ok: Boolean, val code: Int, val detail: String)

    data class BleCandidate(
        val name: String,
        val mac: String,
        val rssi: Int,
        val isByd: Boolean,
    )

    companion object {
        const val PREFS_NAME = "roadbook_ble"
        const val KEY_DK = "ble_dk_key"
        const val KEY_NO = "ble_key_no"
        const val K_BLE_MAC = "bleMac"
        private const val CONNECT_TIMEOUT_MS = 15_000L
        private const val COMMAND_TIMEOUT_MS = 20_000L
        private const val OBSERVE_MS = 800L
        private val HEX = Regex("^[0-9a-fA-F]+$")
        private val BYD_UUIDS = setOf(0x0888, 0x0889, 0x0666, 0x0667).mapTo(HashSet()) {
            UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", it))
        }
    }
}
