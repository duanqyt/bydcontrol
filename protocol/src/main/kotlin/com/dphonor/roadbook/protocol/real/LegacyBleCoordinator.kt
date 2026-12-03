package com.dphonor.roadbook.protocol.real

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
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

    /** 常驻广播扫描：未连车也能出 RSSI，并用真身 MAC 兜住车机地址轮换。 */
    private val scanner = BleVehicleScanner(appContext)

    /** 是否需要常驻扫描（disconnect 关、connect 开；由观察循环幂等启停）。 */
    @Volatile
    private var scanWanted = true

    /** 是否允许采样（服务停采/息屏省电时为 false：不常扫、不采 GATT RSSI）。 */
    @Volatile
    private var samplingEnabled = true

    /** 最近一次扫描样本时刻；单独记录，避免 GATT 兜底刷新 rssiAt 后被误判成「扫描新鲜」。 */
    @Volatile
    private var lastScanAt = 0L

    /** 最近一次 GATT RSSI 回调时刻（用于区分是不是本链路的样本）。 */
    @Volatile
    private var gattRssiAt = 0L

    /** 手动扫描（蓝牙页「扫描车辆」）期间暂停常驻扫描，避免并发扫描冲突。 */
    @Volatile
    private var manualScanUntil = 0L

    private val _state = MutableStateFlow<BleState>(BleState.Idle)
    override val state: StateFlow<BleState> = _state.asStateFlow()

    private val _connState = MutableStateFlow(BleDirectChannel.ST_IDLE)
    /** 底层连接状态机原文（IDLE/SCANNING/CONNECTING/STANDBY/READY/AUTH_FAILED…）。 */
    val connState: StateFlow<String> = _connState.asStateFlow()

    private val _authDetail = MutableStateFlow("")
    val authDetail: StateFlow<String> = _authDetail.asStateFlow()

    private val _rssi = MutableStateFlow(Int.MIN_VALUE)
    val rssi: StateFlow<Int> = _rssi.asStateFlow()

    private val _rssiAt = MutableStateFlow(0L)
    /** 最近一次有效 RSSI 的时间戳（扫描或 GATT 都算）；0=从未采到。 */
    val rssiAt: StateFlow<Long> = _rssiAt.asStateFlow()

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
            // 常驻扫描与手动扫描不能同时跑（BLE 栈并发扫描会直接 scan failed）：
            // 手动扫描期间暂停常驻扫描，结束后由 800ms 观察循环自动恢复。
            manualScanUntil = SystemClock.elapsedRealtime() + timeoutMs + MANUAL_SCAN_GRACE_MS
            scanner.stop()
            try {
                val manager =
                    appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                val adapter = manager?.adapter ?: return@withContext emptyList()
                if (!adapter.isEnabled) return@withContext emptyList()
                val leScanner = adapter.bluetoothLeScanner ?: return@withContext emptyList()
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
                    leScanner.startScan(
                        null,
                        ScanSettings.Builder()
                            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                            .build(),
                        callback,
                    )
                }.isSuccess
                if (!started) return@withContext emptyList()
                delay(timeoutMs)
                runCatching { leScanner.stopScan(callback) }
                found.values.sortedWith(
                    compareByDescending<BleCandidate> { it.isByd }.thenByDescending { it.rssi }
                )
            } finally {
                // 无论正常结束还是提前返回，都把暂停窗口收回成短余量，
                // 下一轮观察循环即可恢复常驻扫描（留一点时间给 BLE 栈释放旧扫描）。
                manualScanUntil = SystemClock.elapsedRealtime() + MANUAL_SCAN_GRACE_MS
            }
        }

    val dkMasked: String
        get() {
            // ROADMAP S1：读取走 SecretPrefs（旧明文自动迁移，密文解密），再脱敏。
            val dk = com.dphonor.bydguard.watch.SecretPrefs.getStringDecrypted(prefs, appContext, KEY_DK)
            if (dk.length < 8) return ""
            return dk.take(4) + "…" + dk.takeLast(4)
        }

    init {
        // GATT RSSI 这里只记采样时刻：扫描样本新鲜时以扫描为准，
        // 优先级（扫描 > GATT 兜底）在 800ms 观察循环里统一裁决。
        channel.setRssiListener { _, ts -> gattRssiAt = ts }
        channel.setVehicleStatusListener { status -> _vehicleStatus.value = status }
        startObserver()
        scope.launch {
            scanner.samples.collect { sample ->
                runCatching { onScanSample(sample) }
                    .onFailure { Log.w(TAG, "处理广播样本异常: ${it.message}") }
            }
        }
    }

    /**
     * 广播样本匹配与学习（对齐 docs/reverse/01、06）：
     * - 未绑定 MAC：任意 BYD 广播都算命中（首台车即完成绑定）；
     * - 已绑定：实时地址相等，或厂商数据还原的真身 MAC 等于已学习的 bleIdentity；
     * - 命中即刷新 RSSI/时间戳、把实时地址喂给 GATT 重连，并学习/更新
     *   bleMac（车机随机地址轮换时改写）与 bleIdentity。
     */
    private fun onScanSample(sample: BleVehicleScanner.Sample) {
        // 采样已禁用：丢弃停止扫描前残留的在途样本，避免 RSSI/MAC 继续被刷新。
        if (!samplingEnabled) return
        val bound = boundMac.trim().uppercase()
        val identity = prefs.getString(K_BLE_IDENTITY, "").orEmpty().trim().uppercase()
        val addressHit = bound.isNotEmpty() && sample.address.equals(bound, ignoreCase = true)
        val identityHit = identity.isNotEmpty() && !sample.identityMac.isNullOrBlank() &&
            sample.identityMac.equals(identity, ignoreCase = true)
        val hit = if (bound.isEmpty()) sample.isByd else addressHit || identityHit
        if (!hit) return

        // 实时地址：轮换后改写 bleMac，避免底层 GATT 一直连旧地址。
        val addr = sample.address.trim().uppercase()
        if (addr.isNotEmpty() && addr != bound) {
            prefs.edit().putString(K_BLE_MAC, addr).apply()
            Log.i(TAG, "学习车机实时地址 $addr（原绑定=${bound.ifEmpty { "空" }}）")
        }
        if (addr.isNotEmpty() && _boundMacFlow.value != addr) _boundMacFlow.value = addr

        // 真身 MAC：首次命中或轮换后补齐，后续靠它跨地址识别同一台车。
        val ident = sample.identityMac?.trim()?.uppercase().orEmpty()
        if (ident.isNotEmpty() && ident != identity) {
            prefs.edit().putString(K_BLE_IDENTITY, ident).apply()
            Log.i(TAG, "学习车机真身 MAC $ident")
        }

        _rssi.value = sample.rssi
        _rssiAt.value = sample.at
        lastScanAt = sample.at
        // 让底层 GATT 重连优先用刚看到的实时地址。
        runCatching { channel.noteAdvertisedDevice(sample.device, sample.rssi) }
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
        // ROADMAP S1：手动导入的 DK 同口径加密落盘。
        prefs.edit().putString(
            KEY_DK,
            com.dphonor.bydguard.watch.SecretPrefs.encryptForStore(appContext, dk),
        ).putString(KEY_NO, no).apply()
        channel.setDk(dk, no)
        return Result.success(Unit)
    }

    fun clearKey() {
        prefs.edit().remove(KEY_DK).remove(KEY_NO).apply()
        channel.setDk("", "0")
    }

    /** 扫码授权后重新把落盘的 DK/keyNo 注入底层通道。 */
    fun reloadKey() {
        // ROADMAP S1：读取走 SecretPrefs（旧明文自动迁移，密文解密）。
        val dk = com.dphonor.bydguard.watch.SecretPrefs.getStringDecrypted(prefs, appContext, KEY_DK)
        val no = prefs.getString(KEY_NO, "0") ?: "0"
        channel.setDk(dk, no)
        // 扫码授权会直接写 bleMac：这里同步一份给 UI 收集。
        val storedMac = prefs.getString(K_BLE_MAC, "").orEmpty().trim().uppercase()
        if (_boundMacFlow.value != storedMac) _boundMacFlow.value = storedMac
    }

    override suspend fun connect(reason: ConnectReason): Result<Unit> {
        // 恢复常驻扫描：下一次观察循环自动 start（未授权时等授权后再开始）。
        scanWanted = true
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
        scanWanted = false
        scanner.stop()
        channel.close()
        _state.value = BleState.Idle
    }

    fun disconnect() {
        // 主动断开：停扫描并清空信号，避免服务继续把旧 RSSI 当有效样本。
        scanWanted = false
        scanner.stop()
        lastScanAt = 0L
        if (_rssi.value != Int.MIN_VALUE) _rssi.value = Int.MIN_VALUE
        _rssiAt.value = 0L
        channel.disconnectLink()
        _state.value = BleState.Idle
    }

    /**
     * 服务停采/息屏省电开关（不触碰 GATT 连接）：
     * - false：停止常驻扫描并作废旧 RSSI 样本，观察循环不再用 GATT 兜底；
     * - true：只恢复扫描意图，由下一轮 800ms 观察循环自动 start；不自动连接 GATT。
     */
    fun setSamplingEnabled(enabled: Boolean) {
        samplingEnabled = enabled
        if (enabled) {
            scanWanted = true
            return
        }
        scanWanted = false
        scanner.stop()
        lastScanAt = 0L
        if (_rssi.value != Int.MIN_VALUE) _rssi.value = Int.MIN_VALUE
        _rssiAt.value = 0L
    }

    /** 稀疏扫描模式：true=SCAN_MODE_LOW_POWER，false=SCAN_MODE_LOW_LATENCY。 */
    fun setSparseScan(enabled: Boolean) {
        scanner.setLowPower(enabled)
    }

    /** 主动触发一次认证重试（认证失败后使用）。 */
    fun retryAuth() {
        channel.retryAuth()
    }

    fun recentFrames(): List<String> = channel.recentFrames().orEmpty()

    /**
     * 常驻扫描幂等启停：只有「有钥匙 + 有蓝牙权限 + 需要」才扫。
     * 每轮 800ms 调一次，权限后授予 / 重新 connect 后都会自动开始。
     * 手动扫描（蓝牙页扫车）期间让路，避免 BLE 栈并发扫描失败。
     */
    private fun syncScanner() {
        val needScan = samplingEnabled && scanWanted && hasKey && hasBlePermission() &&
            SystemClock.elapsedRealtime() >= manualScanUntil
        if (!needScan) {
            if (scanner.isScanning) scanner.stop()
            return
        }
        if (scanner.isScanning) {
            // 系统关蓝牙时扫描会被静默终止且不会回调 onScanFailed：
            // 这里兜底复位，蓝牙重新打开后下一轮观察循环自动重启扫描。
            if (!isBluetoothEnabled()) {
                scanner.stop()
                return
            }
            // 部分 ROM（含口袋/息屏场景）会静默停扫但仍认为已注册：
            // 样本断流超过 45s 时重启一次扫描，避免“信号没检测到”永久卡死。
            if (lastScanAt > 0L && System.currentTimeMillis() - lastScanAt > SCAN_RESTART_MS) {
                Log.i(TAG, "扫描样本断流超过 ${SCAN_RESTART_MS}ms，重启常驻扫描")
                scanner.stop()
                scanner.start()
            }
            return
        }
        scanner.start()
    }

    private fun isBluetoothEnabled(): Boolean = runCatching {
        (appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)
            ?.adapter?.isEnabled == true
    }.getOrDefault(false)

    private fun startObserver() {
        if (!observing.compareAndSet(false, true)) return
        scope.launch {
            // 底层 lastRssi 会跨链路残留：用 linkReadyAt 区分本链路样本，
            // 重连后的首个 READY tick 不转发，等 500ms GATT 轮询写入新样本后再兜底。
            var linkReadyAt = 0L
            while (isActive) {
                syncScanner()
                val now = System.currentTimeMillis()
                val raw = channel.connState
                val authReady = channel.isAuthReady()
                _connState.value = raw
                _authDetail.value = channel.authDetail.orEmpty()
                // 自动记忆车机地址：链路 READY 后底层 activeMac 才是可信地址，
                // 与落盘值不同（首次绑定/地址轮换）就回写 prefs 并通知 UI。
                // 但扫描刚学到新地址时以扫描为准：GATT 可能还挂在轮换前的旧地址上，
                // 若这时回写会与扫描学习来回抖动。
                val scanFreshNow = samplingEnabled && lastScanAt > 0L &&
                    now - lastScanAt <= SCAN_FRESH_MS
                val activeMac = channel.getActiveMac().orEmpty().trim().uppercase()
                val storedMac = prefs.getString(K_BLE_MAC, "").orEmpty().trim().uppercase()
                val effectiveMac = if (raw == BleDirectChannel.ST_READY &&
                    activeMac.isNotEmpty() && activeMac != storedMac && !scanFreshNow
                ) {
                    prefs.edit().putString(K_BLE_MAC, activeMac).apply()
                    activeMac
                } else {
                    storedMac
                }
                if (_boundMacFlow.value != effectiveMac) _boundMacFlow.value = effectiveMac
                val linkReady = raw == BleDirectChannel.ST_READY && authReady
                if (linkReady) {
                    if (linkReadyAt == 0L) linkReadyAt = now
                } else {
                    linkReadyAt = 0L
                }
                // RSSI 优先级：广播扫描样本新鲜（<=2500ms）时以扫描为准（未连车也有波形）；
                // 否则已就绪链路用 GATT lastRssi 兜底并刷新时间戳；都没有就置空。
                // 采样被禁用时两条来源都不可用，_rssi 必须保持 MIN。
                when {
                    !samplingEnabled -> _rssi.value = Int.MIN_VALUE
                    // 扫描样本已由 onScanSample 写入 _rssi / _rssiAt。
                    scanFreshNow -> Unit
                    linkReady && channel.lastRssi != Int.MIN_VALUE &&
                        gattRssiAt >= linkReadyAt -> {
                        _rssi.value = channel.lastRssi
                        _rssiAt.value = now
                    }
                    _rssi.value != Int.MIN_VALUE -> _rssi.value = Int.MIN_VALUE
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
        /** 厂商数据还原的真身 MAC（车机随机地址轮换后靠它认车）。 */
        const val K_BLE_IDENTITY = "bleIdentity"
        private const val TAG = "LegacyBle"
        private const val CONNECT_TIMEOUT_MS = 15_000L
        private const val COMMAND_TIMEOUT_MS = 20_000L
        private const val OBSERVE_MS = 800L
        /** 扫描样本新鲜期：超过则回落到 GATT lastRssi。 */
        private const val SCAN_FRESH_MS = 2_500L
        /** 扫描样本断流超过该时长就重启扫描（兜底部分 ROM 的静默停扫）。 */
        private const val SCAN_RESTART_MS = 45_000L
        /** 手动扫描结束后多留一点余量，等 BLE 栈释放旧扫描再恢复常驻扫描。 */
        private const val MANUAL_SCAN_GRACE_MS = 1_500L
        private val HEX = Regex("^[0-9a-fA-F]+$")
        private val BYD_UUIDS = setOf(0x0888, 0x0889, 0x0666, 0x0667).mapTo(HashSet()) {
            UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", it))
        }
    }
}
