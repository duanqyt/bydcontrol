package com.dphonor.roadbook.feature.ble

import android.content.Context
import com.dphonor.roadbook.core.state.VehicleStateCache
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.ChannelPolicy
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.TriggerSource
import com.dphonor.roadbook.core.error.AppError
import com.dphonor.roadbook.core.log.CommandLogProvider
import com.dphonor.roadbook.core.log.CommandLogStore
import com.dphonor.roadbook.core.log.LogActor
import com.dphonor.roadbook.core.log.LogChannel
import com.dphonor.roadbook.core.log.logEvidence
import com.dphonor.roadbook.core.log.logLatencyMs
import com.dphonor.roadbook.core.log.logOutcome
import com.dphonor.roadbook.core.log.logPhase
import com.dphonor.roadbook.core.log.logReasonCode
import com.dphonor.roadbook.core.log.logRequestId
import com.dphonor.roadbook.core.protocol.BleState
import com.dphonor.roadbook.core.protocol.ConnectReason
import com.dphonor.roadbook.core.runtime.GuardEngine
import com.dphonor.roadbook.core.runtime.KeyValueStore
import com.dphonor.roadbook.core.runtime.LockByteCalibration
import com.dphonor.roadbook.core.runtime.parse32
import com.dphonor.roadbook.core.runtime.presence.PresenceState
import com.dphonor.roadbook.core.runtime.presence.RssiBus
import com.dphonor.roadbook.protocol.real.Frame36RichParser
import com.dphonor.roadbook.protocol.real.LegacyBleCoordinator
import com.dphonor.roadbook.protocol.real.SubscribeIntervalMode
import com.dphonor.roadbook.protocol.real.StatusSubscriber
import com.dphonor.roadbook.data.automation.AutomationSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

enum class BleMode { DEMO, REAL }

/**
 * 存在感自动化状态（收敛冲刺后为只读展示口径）。
 *
 * 开关的唯一事实源在 prefs("guard")（[AutomationSettings]），由蓝牙页 UI 写入；
 * 判定只由 BydControlService 的 GuardEngine 跑。本控制器只聚合一份只读快照，
 * 供 BLE 页展示开关状态与阈值线。
 */
data class BleAutomation(
    val approachUnlock: Boolean = false,
    val leaveLock: Boolean = false,
    val cloudOnly: Boolean = false,
    val cloudFallback: Boolean = false,
    val enterThreshold: Int = AutomationSettings.ENTER_THRESHOLD_DB,
    val leaveThreshold: Int = AutomationSettings.LEAVE_THRESHOLD_DB,
    val pausedUntil: Long = 0L,
)

data class BleLogEntry(val at: String, val text: String, val error: Boolean = false)

/** 单个 RSSI 采样：信号值 + 采样时刻（毫秒），供时序图绘制时间轴。 */
data class RssiSample(val rssi: Int, val at: Long)

/** 控制事件种类：用于时序图上的竖线标记。 */
enum class ControlEventKind { LOCK, UNLOCK, OTHER }

/** 一次控制动作回执事件：时序图上的标记线（解锁/锁车控制线）。 */
data class ControlEvent(
    val at: Long,
    val label: String,
    val kind: ControlEventKind,
)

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
class BleLiveController(
    context: Context,
    private val commandLog: CommandLogStore = CommandLogProvider.store,
) {

    private val appContext: Context = context.applicationContext
    private val coordinator = LegacyBleCoordinator(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = context.getSharedPreferences(
        LegacyBleCoordinator.PREFS_NAME, Context.MODE_PRIVATE,
    )

    /** guard prefs：锁字节标定与自动化开关共用同一份持久化。 */
    private val guardPrefs = appContext.getSharedPreferences(
        AutomationSettings.GUARD_PREFS, Context.MODE_PRIVATE,
    )

    /** 0x32 锁字节两点标定；未完成标定时 map() 返回 null，不猜锁态。 */
    private val lockCalibration = LockByteCalibration(object : KeyValueStore {
        override fun read(key: String): String? = guardPrefs.getString(key, null)

        override fun write(key: String, value: String?) {
            if (value == null) {
                guardPrefs.edit().remove(key).apply()
            } else {
                guardPrefs.edit().putString(key, value).apply()
            }
        }
    })

    /** 锁动作 Confirmed 后的期望锁态，供 10s 内到达的 0x32 帧学习锁字节。 */
    private var lockExpectation: LockExpectation? = null

    /** 关窗 Confirmed 后的期望窗态，供 10s 内到达的 0x32 帧学习「全关」车窗字节。 */
    private var windowExpectation: WindowExpectation? = null

    /**
     * 控制反馈提速（2026-12-05）：锁动作期望锁态流（期望态 + 下发时刻）。
     * 0x32 推送帧到达且锁态与期望一致时，HomeScreen 读该流立即把「已发出」
     * 翻「已确认」（Success，文案复用 textActionConfirmedTemplate），不等云端。
     * StateFlow + null 清空语义：StateFlow 需要非空值，用包装 data class 表达「无期望」。
     */
    private val _lockExpectationFlow = MutableStateFlow(LockExpectationState.NONE)
    val lockExpectationFlow: StateFlow<LockExpectationState> = _lockExpectationFlow.asStateFlow()

    /** 状态订阅协调器（P0-3）：认证后订阅 0x28/0x32/0x36，接收推送状态帧。 */
    private val statusSubscriber = StatusSubscriber(
        coordinator,
        onPush = { frameType, raw -> handleStatePush(frameType, raw) },
    )
    /** 当前已订阅的帧类型。 */
    val subscribed: StateFlow<Set<Int>> = statusSubscriber.subscribed
    /** 订阅操作日志。 */
    val subscribeLog: StateFlow<List<String>> = statusSubscriber.log
    /** 当前订阅节拍模式（E5：前台实时/后台兜底/停采慢推）。 */
    val intervalMode: StateFlow<SubscribeIntervalMode> = statusSubscriber.intervalMode

    /**
     * E5：暴露订阅节拍切换（由 BydControlService tick 按 SamplingPolicy/前台状态调用）。
     * 只发订阅帧（合法 BLE 控制，只改车端推送节拍），不触发任何车控指令。
     */
    fun setIntervalMode(mode: SubscribeIntervalMode) {
        statusSubscriber.setDynamicInterval(mode)
    }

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

    private val _automation = MutableStateFlow(readAutomation(AutomationSettings.readSwitches(appContext)))
    val automation: StateFlow<BleAutomation> = _automation.asStateFlow()

    /** 同步读车钥匙状态：服务冷启动时 ui 首次组合尚未发射，用这里避免漏连。 */
    val hasKeyNow: Boolean get() = coordinator.hasKey

    private val _rssiHistory = MutableStateFlow<List<Int>>(emptyList())
    /** 最近 60 个 RSSI 采样，供蓝牙页波形使用。 */
    val rssiHistory: StateFlow<List<Int>> = _rssiHistory.asStateFlow()

    /** 带时间戳的 RSSI 采样（最近 120 个），供时序图坐标轴绘制。 */
    private val _rssiTimeline = MutableStateFlow<List<RssiSample>>(emptyList())
    val rssiTimeline: StateFlow<List<RssiSample>> = _rssiTimeline.asStateFlow()

    /** 最近一次有效 RSSI 的时间戳（扫描或 GATT），服务据此判断样本是否新鲜。 */
    val rssiAt: StateFlow<Long> = coordinator.rssiAt

    /** 控制事件标记（解锁/锁车/其他指令确认时刻），叠加在时序图上。 */
    private val _controlEvents = MutableStateFlow<List<ControlEvent>>(emptyList())
    val controlEvents: StateFlow<List<ControlEvent>> = _controlEvents.asStateFlow()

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
        // 自动化开关/阈值只读同步：唯一事实源在 AutomationSettings（guard prefs），
        // UI 写入后经 switches / changes 回流到这里，BLE 页展示与阈值线同源刷新。
        scope.launch {
            combine(
                AutomationSettings.switches,
                AutomationSettings.changes.onStart { emit(Unit) },
            ) { switches, _ -> switches }.collect { switches ->
                _automation.value = readAutomation(switches)
            }
        }
        // 连接成功后协调器会学习车机 MAC 并更新该流；绑定/扫码后也经此回流。
        scope.launch {
            coordinator.boundMacFlow.collect { mac ->
                if (mac != _boundMac.value) _boundMac.value = mac
            }
        }
        // 扫描采样时连接态可能是 Idle，不能按连接态清历史；
        // 历史改由用户主动 disconnect() 清理，避免广播稀疏时误清。
        scope.launch {
            coordinator.rssi.collect { value ->
                if (value != Int.MIN_VALUE) {
                    _rssiHistory.value = (_rssiHistory.value + value).takeLast(RSSI_HISTORY)
                    val now = System.currentTimeMillis()
                    _rssiTimeline.value = (_rssiTimeline.value + RssiSample(value, now))
                        .takeLast(RSSI_TIMELINE)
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

    /**
     * 状态订阅推送消费：
     * - 0x32：解析锁/车窗/电源/挡位原始字节，锁字节两点标定完成后写入缓存；
     * - 0x36：富车况位域（Frame36RichParser，qinl decode36 位域表）→ 电源/挡位/车门码写缓存；
     * - 0x23/0x28：依赖车机 so，本轮不解析，只保留原始帧日志。
     */
    private fun handleStatePush(frameType: Int, raw: ByteArray) {
        log("订阅推送 0x${frameType.toString(16)} ${raw.size}B 原始帧已记录（0x23/0x28 偏移待标定）")
        // 推送新鲜度戳（E5 轮询降频用）：0x36/0x32 任一推送帧到达即更新，
        // VehicleStatusRefresher.shouldSkipPoll 读该值决定是否跳过云端拉取。
        VehicleStateCache.notePushAt(System.currentTimeMillis())
        when (frameType) {
            0x32 -> handleLockFrame(raw)
            0x36 -> handleConditionFrame(raw)
            else -> Unit
        }
    }

    /** 0x32：锁字节经两点标定映射后才写 locked；未标定不猜，继续交给云端复核。 */
    private fun handleLockFrame(raw: ByteArray) {
        val frame = parse32(raw)
        if (frame == null) {
            log("0x32 解析失败：短帧 ${raw.size}B 或帧类型不符，忽略")
            return
        }
        val rawLock = frame.lockRaw
        val now = System.currentTimeMillis()
        val expected = lockExpectation
        if (expected != null) {
            val age = now - expected.atMs
            if (age > LOCK_LEARN_WINDOW_MS) {
                lockExpectation = null
                _lockExpectationFlow.value = LockExpectationState.NONE
                log("0x32 锁字节学习超时（>${LOCK_LEARN_WINDOW_MS / 1000}s），本次不学习")
            } else if (rawLock != null) {
                if (lockCalibration.learn(rawLock, expected.locked)) {
                    lockExpectation = null
                    _lockExpectationFlow.value = LockExpectationState.NONE
                    log("0x32 锁字节学习：${hexByte(rawLock)} → ${lockName(expected.locked)}")
                } else {
                    log("0x32 锁字节学习被拒：${hexByte(rawLock)}（255/越界或与已标定点冲突）")
                }
            }
        }
        val mapped = rawLock?.let(lockCalibration::map)
        if (mapped != null) {
            VehicleStateCache.applyVehicleStatus(StatusFields(locked = mapped))
        }
        // 控制反馈提速（2026-12-05）：0x32 帧锁态与期望一致 → 立即消费期望
        // （期望流清空 + 帧时刻随流事件通知 UI），首页把「已发出」翻「已确认」，
        // 不等云端复核。不一致时不消费（车端未执行/数据未到），等下一帧或超时。
        val expNow = _lockExpectationFlow.value
        if (expNow.confirmedAtMs > 0L && mapped != null && mapped == expNow.locked) {
            _lockExpectationFlow.value = LockExpectationState.NONE
            log("0x32 锁态与期望一致（${lockName(mapped)}）：动作即时确认（不等云端）")
        }
        val lockText = when (mapped) {
            true -> "已上锁"
            false -> "已解锁"
            null -> "未标定"
        } + (rawLock?.let { "(${hexByte(it)})" } ?: "")
        // 车窗字节：只写「标定过的全关值 → 全关」；未标定/值不匹配不猜开窗侧，
        // windowsOpen 缓存保持原值，交由云端车况/0x3D 覆盖（qinl：车窗不反推开侧）。
        // 学习窗：关窗 Confirmed 后 10s 内的首个 0x32 到达时，若该窗尚未标定则记录全关值。
        val winExpected = windowExpectation
        if (winExpected != null) {
            val age = now - winExpected.atMs
            if (age > LOCK_LEARN_WINDOW_MS) {
                windowExpectation = null
                log("0x32 车窗学习超时（>${LOCK_LEARN_WINDOW_MS / 1000}s），本次不学习")
            } else if (winExpected.closed && frame.windowRaw != null &&
                frame.windowRaw != RAW_WINDOW_UNKNOWN &&
                guardPrefs.getString(KEY_WINDOW_CLOSED, null).isNullOrBlank()
            ) {
                guardPrefs.edit()
                    .putString(KEY_WINDOW_CLOSED, frame.windowRaw.toString())
                    .apply()
                windowExpectation = null
                log("0x32 车窗全关字节学习：${hexByte(frame.windowRaw)} → 全关")
            }
        }
        val windowClosedAll = mapWindowsAllClosed(frame.windowRaw)
        if (windowClosedAll != null) {
            val fields = StatusFields(windowOpenMap = windowAllClosedSlots(windowClosedAll))
            VehicleStateCache.applyVehicleStatus(fields)
        }
        log(
            "0x32 解析：锁=$lockText 车窗=${hexByte(frame.windowRaw)}" +
                (windowClosedAll?.let { if (it) "（全关）" else "（未全关，不反推开侧）" } ?: "（未标定全关值）") +
                " 电源=${frame.powerRaw ?: "-"} 挡位=${frame.gearRaw ?: "-"}"
        )
    }

    /**
     * 0x32 车窗字节 → 「是否全关」三态。
     * 已标定全关值：raw==closedValue → true；其他值 → false；
     * 未标定/255（无效哨兵）→ null（不写缓存）。
     */
    private fun mapWindowsAllClosed(raw: Int?): Boolean? {
        if (raw == null || raw == RAW_WINDOW_UNKNOWN) return null
        val closed = guardPrefs.getString(KEY_WINDOW_CLOSED, null)
            ?.trim()?.toIntOrNull()?.takeIf { it in 0..MAX_LEARNABLE_WINDOW } ?: return null
        return raw == closed
    }

    /** 全关判定写缓存：五窗槽位统一标 open=false（qinl 口径：字节是聚合值，无法拆单窗）。 */
    private fun windowAllClosedSlots(closedAll: Boolean): Map<VehicleStateCache.VehicleStatusFields.WindowSlot, Boolean?> =
        if (closedAll) {
            VehicleStateCache.VehicleStatusFields.WindowSlot.entries.associateWith { false }
        } else {
            emptyMap()
        }

    /**
     * 0x36 富车况位域解析（E5，qinl decode36 位域表）：
     * - 电源 startState 1=OFF / 2=ON（与旧 parse36 语义一致，加 INIT/DISABLE 三档）；
     * - 挡位 gearState 1..4=P/R/N/D，未知值不猜；
     * - 车门码 doorCode 0=全关 / 1=尾门开 / 2=其他门开 → trunkOpen/anyDoorOpen 写缓存；
     * - 泊车 tcp 辅助状态只记日志（真机抓包比对位域后再决定是否进缓存）；
     * - 电量/续航/温度不在 0x36 帧内（0x3D so 位域，未标定 TODO），绝不猜测填充。
     */
    private fun handleConditionFrame(raw: ByteArray) {
        val rich = Frame36RichParser.parse(raw)
        if (rich == null) {
            log("0x36 解析失败：短帧 ${raw.size}B（位域表需≥13B）或帧类型不符，忽略")
            return
        }
        val powerName = when (rich.powerState) {
            Frame36RichParser.Power36.OFF -> "OFF"
            Frame36RichParser.Power36.ON -> "ON"
            else -> null
        }
        val gearName = rich.gearName
        if (powerName != null || gearName != null) {
            VehicleStateCache.applyVehicleStatus(
                StatusFields(powerStateName = powerName, gearName = gearName)
            )
        }
        if (rich.trunkOpen != null) {
            VehicleStateCache.setTrunk(rich.trunkOpen == true)
        }
        log(
            "0x36 电源=${powerName ?: "未知"}(start=${rich.powerState?.name ?: "-"}) " +
                "挡位=${gearName ?: "未知"} " +
                "门码=${rich.doorCode}(尾门=${rich.trunkOpen ?: "未知"}) " +
                "钥匙位=${rich.keyPosRaw} 提示码=${rich.hintCodeRaw} " +
                "tcp[mode=${rich.tcpModeRaw} state=${rich.tcpStateRaw} 剩余=${rich.tcpRemainCm}cm]"
        )
    }

    /** LOCK/UNLOCK Confirmed 后开启 10s 学习窗口；0x32 到达时用该锁字节标定对应锁态。 */
    private fun expectLock(locked: Boolean) {
        val atMs = System.currentTimeMillis()
        lockExpectation = LockExpectation(locked, atMs)
        // 控制反馈提速：期望锁态流同步更新，HomeScreen 据此把「已发出」翻「已确认」。
        _lockExpectationFlow.value = LockExpectationState(locked = locked, confirmedAtMs = atMs)
        log("锁字节学习窗口开启：期望=${lockName(locked)}，${LOCK_LEARN_WINDOW_MS / 1000}s 内等待 0x32")
    }

    /**
     * 关窗 Confirmed 后开启 10s 车窗学习窗口；0x32 到达时学习「全关」字节值。
     * qinl 语义（changelog_raw:11-12）：车窗只标定「全关」单点——非全关值不反推开窗侧，
     * 缓存保持不变，交由云端车况复核；关窗动作成功而字节仍等于旧全关值（窗已在关）不重复学习。
     */
    private fun expectWindows(closed: Boolean) {
        windowExpectation = WindowExpectation(closed, System.currentTimeMillis())
        log("车窗学习窗口开启：期望=${if (closed) "全关" else "有开窗"}，${LOCK_LEARN_WINDOW_MS / 1000}s 内等待 0x32")
    }

    private fun lockName(locked: Boolean): String = if (locked) "锁定" else "解锁"

    private fun hexByte(value: Int?): String =
        value?.let { "0x" + it.toString(16).uppercase(Locale.US).padStart(2, '0') } ?: "--"

    /** 读取同一份 guard prefs 的自动化快照（开关 + 阈值 + 暂停截止）。 */
    private fun readAutomation(switches: GuardEngine.Switches): BleAutomation = BleAutomation(
        approachUnlock = switches.autoUnlock,
        leaveLock = switches.autoLock,
        enterThreshold = AutomationSettings.enterThreshold(appContext),
        leaveThreshold = AutomationSettings.leaveThreshold(appContext),
        pausedUntil = AutomationSettings.pausedUntil(appContext),
    )

    /**
     * 落盘进入/离开阈值（唯一事实源 guard prefs，GuardEngine 判定同源）。
     * 无效值（越界或进入不高于离开）不改动任何状态并返回 false。
     */
    fun setThresholds(enter: Int, leave: Int): Boolean {
        val ok = AutomationSettings.setThresholds(appContext, enter, leave)
        if (ok) {
            _automation.value = readAutomation(AutomationSettings.readSwitches(appContext))
            log("阈值已保存：进入 $enter dBm / 离开 $leave dBm")
        } else {
            log("阈值未保存：进入 $enter / 离开 $leave 无效", error = true)
        }
        return ok
    }

    /**
     * 临时下车（官方 TEMP_AWAY）：最长 60 分钟。
     *
     * 期间只拦自动锁车/熄火，不拦自动解锁；停采由 SamplingPolicy 读 pausedUntil 负责。
     * 持久化到 guard prefs。
     */
    fun pauseAutomation(minutes: Int = AutomationSettings.MAX_TEMP_AWAY_MINUTES) {
        val effective = minutes.coerceIn(1, AutomationSettings.MAX_TEMP_AWAY_MINUTES)
        AutomationSettings.startTempAway(appContext, effective)
        log("临时下车：$effective 分钟内仅拦自动锁车/熄火（解锁仍可用，手动控制不受影响）")
    }

    fun resumeAutomation() {
        AutomationSettings.resumeAutomation(appContext)
        log("自动化已恢复")
    }

    /**
     * 存在感近/远场状态展示（收敛冲刺后不再自动发帧）。
     *
     * 自动解锁/锁车判定唯一由 BydControlService 的 GuardEngine 驱动（500ms tick）；
     * 这里只产出「进入/离开近场」日志，供 BLE 页与操作日志观察信号与判定节奏。
     */
    private suspend fun presenceLoop() {
        var inside: Boolean? = null
        var above = 0
        var below = 0

        combine(coordinator.state, coordinator.rssi) { state, rssi ->
            state to rssi
        }.collect { (state, rssi) ->
            if (state !is BleState.Ready || rssi == Int.MIN_VALUE) {
                above = 0
                below = 0
                return@collect
            }
            val thresholds = _automation.value
            if (rssi >= thresholds.enterThreshold) {
                above += 1
                below = 0
            } else if (rssi <= thresholds.leaveThreshold) {
                below += 1
                above = 0
            } else {
                above = 0
                below = 0
            }
            if (above >= SAMPLES_TO_SWITCH && inside != true) {
                inside = true
                log("进入近场（$rssi dBm）")
            }
            if (below >= SAMPLES_TO_SWITCH && inside != false) {
                inside = false
                log("离开近场（$rssi dBm）")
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
        // 主动断开才清本地历史，避免新旧曲线拼接；波形总线也立即清空，
        // 不让“待连接 + 旧曲线”同时停在页面上。
        _rssiHistory.value = emptyList()
        _rssiTimeline.value = emptyList()
        RssiBus.clearPoints()
        RssiBus.resetSignal()
        log("已断开")
    }

    fun retryAuth() {
        coordinator.retryAuth()
        log("重试钥匙认证")
    }

    /** 服务停采/息屏省电：开关常驻扫描与 RSSI 采样（不触碰 GATT 连接）。 */
    fun setSamplingEnabled(enabled: Boolean) = coordinator.setSamplingEnabled(enabled)

    /** 稀疏扫描：true 切 SCAN_MODE_LOW_POWER，false 回 SCAN_MODE_LOW_LATENCY。 */
    fun setSparseScan(enabled: Boolean) = coordinator.setSparseScan(enabled)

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
        actor: LogActor = LogActor.MANUAL,
        onResult: ((CommandResult) -> Unit)? = null,
    ) {
        if (_busyAction.value != null) {
            // 忙时不静默丢弃：落日志并把明确的失败回执交给调用方（可重试）。
            log("$label 未发送：车辆通道忙（${_busyAction.value}）", error = true)
            val busy = CommandResult.Failed(
                requestId = "",
                channel = Channel.BLE,
                error = AppError.BleBusy,
                retryable = true,
            )
            recordResult(action, label, busy, actor)
            onResult?.invoke(busy)
            return
        }
        scope.launch {
            _busyAction.value = label
            log("发送：$label")
            val startedAt = System.currentTimeMillis()
            val result = coordinator.execute(
                CommandRequest(
                    action = action,
                    policy = ChannelPolicy.BLE_ONLY,
                    trigger = if (actor == LogActor.AUTOMATION) {
                        TriggerSource.AUTOMATION
                    } else {
                        TriggerSource.UI
                    },
                    createdAt = startedAt,
                )
            )
            recordResult(action, label, result, actor)
            when (result) {
                is CommandResult.Confirmed -> log(
                    "$label 已确认（${result.latencyMs}ms）"
                )
                is CommandResult.Sent -> log("$label 已发出，等待回执")
                is CommandResult.Failed -> log(
                    "$label 失败：${result.error.userMessage}", error = true,
                )
            }
            val uiNow = ui.value
            trace(
                "$label result=${resultLabel(result)} cost=${System.currentTimeMillis() - startedAt}ms " +
                    "latency=${(result as? CommandResult.Confirmed)?.latencyMs ?: "-"} " +
                    // 审计 #19 / ROADMAP S2：authDetail 含密钥派生片段，落 trace 前脱敏。
                    "rssi=${uiNow.rssi} state=${uiNow.connStateRaw} " +
                    "auth=${com.dphonor.roadbook.data.security.Masking.maskAuthDetail(uiNow.authDetail)}"
            )
            if (result is CommandResult.Confirmed) {
                val now = System.currentTimeMillis()
                when (action) {
                    ActionId.UNLOCK -> {
                        RssiBus.pushEvent(now, RssiBus.EVENT_UNLOCK)
                        expectLock(false)
                        // 官方语义：自动/手动解锁成功都立即退出 TEMP_AWAY（手动与自动都经 run）。
                        // 锁车链（lockChain）不在此列，锁车成功不取消临时下车。
                        val wasTempAway = AutomationSettings.isTempAwayActive(appContext)
                        AutomationSettings.clearTempAway(appContext)
                        if (wasTempAway) log("解锁成功：临时下车已取消")
                    }
                    ActionId.LOCK -> {
                        RssiBus.pushEvent(now, RssiBus.EVENT_LOCK)
                        // 官方语义：手动锁车成功记一笔，避免自动补锁重复动作。
                        PresenceState.reportManualLockOk(now)
                        expectLock(true)
                    }
                    else -> Unit
                }
                // 关窗 Confirmed：开 10s 车窗学习窗（qinl 语义——学习 0x32 车窗字节的「全关」值）。
                if (action == ActionId.WINDOWS_CLOSE) expectWindows(closed = true)
            }
            // 指令回执时刻记为控制事件，供蓝牙页时序图叠加标记线。
            val kind = when (action) {
                ActionId.LOCK -> ControlEventKind.LOCK
                ActionId.UNLOCK -> ControlEventKind.UNLOCK
                else -> ControlEventKind.OTHER
            }
            _controlEvents.value = (
                _controlEvents.value + ControlEvent(
                    at = System.currentTimeMillis(),
                    label = label,
                    kind = kind,
                )
                ).takeLast(CONTROL_EVENT_LIMIT)
            _busyAction.value = null
            onResult?.invoke(result)
        }
    }

    /**
     * 锁车链：锁车 → 800ms → 关窗（实际行为，与文案一致；不含熄火）。
     *
     * @param onLockConfirmed 锁车 Confirmed 后触发，传入动作下发时刻（毫秒），
     *   供调用方（HomeScreen）做云端锁车复核；传 null 时跳过复核。
     */
    fun lockChain(onLockConfirmed: ((Long) -> Unit)? = null) {
        if (_busyAction.value != null) return
        scope.launch {
            _busyAction.value = "锁车链"
            val actionAt = System.currentTimeMillis()
            val chainId = UUID.randomUUID().toString()
            try {
                log("锁车链：锁车")
                val lock = coordinator.execute(
                    request(ActionId.LOCK).copy(id = chainId, idempotencyKey = chainId)
                )
                recordResult(ActionId.LOCK, "锁车", lock, LogActor.MANUAL)
                if (lock !is CommandResult.Confirmed) {
                    log(
                        "锁车链中止：${(lock as? CommandResult.Failed)?.error?.userMessage ?: "未确认"}",
                        error = true,
                    )
                    return@launch
                }
                VehicleStateCache.setLocked(true)
                expectLock(true)
                log("锁车链：锁车已确认，关窗")
                // 锁车已确认：触发复核（不阻塞关窗，复核在调用方协程里跑）。
                onLockConfirmed?.invoke(actionAt)
                delay(800)
                val windows = coordinator.execute(
                    request(ActionId.WINDOWS_CLOSE).copy(id = chainId, idempotencyKey = chainId)
                )
                recordResult(ActionId.WINDOWS_CLOSE, "关窗", windows, LogActor.MANUAL)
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

    private fun recordResult(
        action: ActionId,
        label: String,
        result: CommandResult,
        actor: LogActor,
    ) {
        commandLog.record(
            channel = LogChannel.BLE,
            outcome = result.logOutcome(),
            title = label,
            action = action,
            actor = actor,
            requestId = result.logRequestId(),
            phase = result.logPhase(),
            reasonCode = result.logReasonCode(),
            evidence = result.logEvidence(),
            latencyMs = result.logLatencyMs(),
        )
    }

    /** 写一条蓝牙页诊断日志；账户页的操作审计走 [commandLog]。 */
    fun log(text: String, error: Boolean = false) {
        val at = TIME.format(Date())
        _log.value = (listOf(BleLogEntry(at, text, error)) + _log.value).take(LOG_LIMIT)
    }

    /** 控车结果落一份外部文件（logcat 缓冲区易被其他应用刷掉，便于事后回查）。 */
    private fun trace(text: String) {
        runCatching {
            val dir = appContext.getExternalFilesDir(null) ?: appContext.filesDir
            val file = File(dir, "ble_actions.log")
            if (file.length() > 256_000L) file.writeText("")
            file.appendText("${TIME.format(Date())} $text\n")
        }
    }

    private fun resultLabel(result: CommandResult): String = when (result) {
        is CommandResult.Confirmed -> "CONFIRMED"
        is CommandResult.Sent -> "SENT"
        is CommandResult.Failed -> "FAILED(${result.error})"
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

    /** 锁动作 Confirmed 后的期望锁态 + 确认时刻（内部控制与学习窗共用）。 */
    private data class LockExpectation(val locked: Boolean, val atMs: Long)

    /**
     * 期望锁态流值（控制反馈提速）：StateFlow 不能为 null，用本包装表达
     * 「无期望（NONE）/ 有期望」两态。期望本体独立公开（UI 只需锁态 + 时刻），
     * 内部 [LockExpectation] 保持 private 不外泄。
     */
    data class LockExpectationState(
        val locked: Boolean,
        val confirmedAtMs: Long,
    ) {
        companion object {
            /** 无待确认动作（StateFlow 需要非空值，locked=false + 时刻 0 表示 NONE）。 */
            val NONE = LockExpectationState(locked = false, confirmedAtMs = 0L)
        }
    }

    /** 关窗 Confirmed 后的期望窗态 + 确认时刻（学习窗内首个 0x32 车窗字节做全关标定）。 */
    private data class WindowExpectation(val closed: Boolean, val atMs: Long)

    /**
     * 0x32/0x36 的缓存写入适配器：只暴露本帧实际解析出的字段，
     * 其余保持 null，[VehicleStateCache.applyVehicleStatus] 不会覆盖既有值。
     */
    private class StatusFields(
        override val locked: Boolean? = null,
        override val powerStateName: String? = null,
        override val gearName: String? = null,
        override val windowOpenMap: Map<VehicleStateCache.VehicleStatusFields.WindowSlot, Boolean?> =
            emptyMap(),
    ) : VehicleStateCache.VehicleStatusFields {
        override val doorOpenMap: Map<VehicleStateCache.VehicleStatusFields.DoorSlot, Boolean?>
            get() = emptyMap()
        override val tireKpaList: List<Int?>
            get() = emptyList()
    }

    companion object {
        private const val LOG_LIMIT = 40
        private const val KEY_MODE = "control_mode"
        private const val SAMPLES_TO_SWITCH = 3
        private const val RSSI_HISTORY = 60
        /** 时序图保留最近 120 个采样（约 5 分钟 @2.4s 间隔）。 */
        private const val RSSI_TIMELINE = 120
        /** 时序图保留最近 20 个控制事件标记。 */
        private const val CONTROL_EVENT_LIMIT = 20
        /** 锁动作确认后，仅在该窗口内到达的 0x32 才用于锁字节学习。 */
        private const val LOCK_LEARN_WINDOW_MS = 10_000L

        /** 0x32 车窗「全关」字节标定的 guard prefs 键（与锁字节标定同份存储）。 */
        private const val KEY_WINDOW_CLOSED = "window.closedValue"

        /** 车窗字节「无效/未上报」哨兵（与 qinl 0xFF 口径一致），不参与标定。 */
        private const val RAW_WINDOW_UNKNOWN = 0xFF

        /** 车窗字节可学习上限（0xFE，与 LockByteCalibration 口径一致）。 */
        private const val MAX_LEARNABLE_WINDOW = 0xFE
        private val TIME = SimpleDateFormat("HH:mm:ss", Locale.CHINA)
    }
}
