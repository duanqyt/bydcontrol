package com.dphonor.roadbook.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.runtime.ActionFeedback
import com.dphonor.roadbook.core.runtime.GuardActionGate
import com.dphonor.roadbook.core.runtime.GuardEngine
import com.dphonor.roadbook.core.runtime.KeyValueStore
import com.dphonor.roadbook.core.runtime.SamplingDecision
import com.dphonor.roadbook.core.runtime.SamplingInput
import com.dphonor.roadbook.core.runtime.SamplingMode
import com.dphonor.roadbook.core.runtime.SamplingPolicy
import com.dphonor.roadbook.core.runtime.presence.PresenceState
import com.dphonor.roadbook.core.runtime.presence.RssiBus
import com.dphonor.roadbook.core.runtime.presence.SceneGuard
import com.dphonor.roadbook.protocol.real.SubscribeIntervalMode
import com.dphonor.roadbook.core.protocol.BleState
import com.dphonor.roadbook.core.state.VehicleStateCache
import com.dphonor.roadbook.data.automation.AutomationSettings
import com.dphonor.roadbook.feature.ble.BleControllerProvider
import com.dphonor.roadbook.feature.ble.BleLiveController
import com.dphonor.roadbook.feature.ble.BleLiveUi
import com.dphonor.roadbook.feature.ble.BleMode
import com.dphonor.roadbook.protocol.real.CloudStatusBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

/**
 * 前台常驻服务：保活 BLE 会话，承载守护判定循环（阶段 2）。
 *
 * 与 UI 共用 [BleControllerProvider] 的同一个 [BleLiveController]，避免双 GATT 所有者。
 * 相比原「保活空壳」，本服务新增 500ms 守护 tick 循环：
 *  - RSSI 来自 [BleLiveController]（底层即 LegacyBleCoordinator 的 rssi 流）；
 *  - 车况来自 [CloudStatusBridge]（云端车况拉取，经 [VehicleStateCache] 统一写者合并，
 *    字段级新鲜度），首页与守护读同一份状态；
 *  - 每 tick 调 [GuardEngine.tick] 跑判定循环，输出决策供阶段 3 执行；
 *  - 服务重建后 10s 静默（不自动锁/解锁）；锁车被门/尾箱/引擎盖拦截时
 *    发普通通知提示原因与 3min 补锁窗口（同原因 60s 去重）。
 *
 * 生命周期：START_STICKY + [GuardWatchdogJobService.schedule] 15min 看门狗接入。
 * 「服务不死、采集可停」：服务在 App 运行时常驻，仅由 [ACTION_STOP] 手动停止；
 * 采集在 tick 内按 BLE 连接态门控（非 Ready 不推样本，连续 2s 非 Ready 清一次波形）。
 * Wave 2 采样节奏由 [SamplingPolicy] 每 5s 决策：临时下车/手动停采/充电停采 → 停采，
 * 息屏且未直连 → 稀疏扫描，其余正常采集；只在模式变化时下发控制器。
 * 临时下车按官方 TEMP_AWAY 语义：GuardEngine 只拦自动锁车/熄火，自动解锁照常判定；
 * 手动/自动解锁成功后清除 pausedUntil（BLE 侧在 BleLiveController.run 的 UNLOCK 回执里做）。
 * widget 的 6 个动作分发（UNLOCK/LOCK/FLASH/FIND/TRUNK/AC）原样保留。
 *
 * 已知重复（收敛冲刺处理）：features/ble 的 BleLiveController.presenceLoop 曾是
 * 第二套自动化循环；现已收敛为近/远场状态展示，不再自动发帧。
 * 自动化判定唯一由本服务 GuardEngine 驱动，开关唯一事实源为 AutomationSettings
 * （prefs("guard")），UI 打开开关即拉起本服务（开关 = 生效）；App 进入 shell 时也会
 * 无条件拉起一次，保证服务常驻、采集随连接态启停。
 */
class BydControlService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null
    private var tickJob: Job? = null
    /** 服务启动时刻：前 10s 为重启静默期，避免重建瞬间误判自动锁/解锁。 */
    @Volatile
    private var startedAt = 0L
    /** 门态拦截通知去重：同一原因 60s 内只发一条。 */
    private val lockBlockedNoticeAt = HashMap<String, Long>()
    private lateinit var controller: BleLiveController
    /** 当前连续「无新鲜采样」的起始时刻（0L = 刚有样本）；用于 10s 后清波形。 */
    private var noSampleSince = 0L
    /** 上次因链路中断调用 [RssiBus.resetLink] 的时刻（去重，避免每 tick 重复清空）。 */
    private var lastLinkResetAt = 0L

    /** 最近一次真实 RSSI（广播/ GATT），用于广播稀疏时的官方 advFallback 保持。 */
    private var lastRssi = Int.MIN_VALUE
    private var lastRssiAt = 0L

    /** 最近一次采样策略决策（每 5s 评估一次，tick 内复用）。 */
    private var samplingDecision = SamplingDecision(SamplingMode.ACTIVE, "")
    /** 上次下发的采样模式：只在变化时调用控制器，避免重复触发扫描重启。 */
    private var lastSamplingMode: SamplingMode? = null

    // ---- ROADMAP F3：WiFi/定时停采状态（SamplingSuppressor）----
    /** 当前停采抑制状态（true = samplingEnabled 已关）。 */
    private var samplingSuppressed = false
    /** 最近一次停采状态切换时刻（防抖计时起点；0=从未切换）。 */
    private var samplingSuppressSwitchAt = 0L

    /** 传感器（口袋/光照/运动）：官方 PocketSense + MotionTracker 的输入。 */
    private var sensorManager: SensorManager? = null
    private var sensorListener: SensorEventListener? = null
    @Volatile
    private var proximityCovered = false
    @Volatile
    private var lightLux = Float.NaN
    private val motionPending = AtomicBoolean(false)

    /** 守护引擎：纯逻辑判定（阈值/滞回照 qinl，自动化默认 OFF）。 */
    private lateinit var guardEngine: GuardEngine

    /** 动作反馈记录（用户回查/诊断）。 */
    private lateinit var guardFeedback: ActionFeedback

    /** 自动化动作执行器（拦截链 → 发帧 → 复核 → 记录）。 */
    private lateinit var actionExecutor: GuardActionExecutor

    /** 车况单写者：云端/ BLE 都写入 [VehicleStateCache]，首页与守护共用同一份真相。 */
    private val vehicleState get() = VehicleStateCache.state.value

    /** 守护持久化（开关/策略），与看门狗同源。 */
    private lateinit var guardStore: KeyValueStore

    /** ROADMAP F6：多信标引擎（注册表空 → 空转，不参与判定/抑制）。 */
    private val beaconEngine = BeaconEngine()

    /** ROADMAP F11：充电阈值提醒最近发送时刻（当日去重）。 */
    private var chargeNotifyLastAt = 0L

    /** E5 code=29 退避状态机（内存态随服务进程生命周期，见 CloudBackoff）。 */
    private val cloudBackoff = CloudBackoff()

    /** qinl 空壳退避状态机（轮询未就绪/空壳，60s ×2 至 5min，见 EmptyShellBackoff）。 */
    private val emptyShellBackoff = EmptyShellBackoff()

    /** ROADMAP F4：备车调度器（数据层决策 + Worker 轮询，服务侧只保留 lastActionAt 供诊断）。 */
    private val prepScheduler = PrepScheduler

    /** 最近一次 tick 判定（阶段 3 执行 / 阶段 4 自检消费）。 */
    @Volatile
    var lastTick: GuardEngine.Tick? = null
        private set

    /** 上次各链动作时刻（冷却防重复触发，秒级）。 */
    private val chainLastAt = HashMap<GuardActionGate.Chain, Long>()

    override fun onCreate() {
        super.onCreate()
        startedAt = System.currentTimeMillis()
        createChannel()
        controller = BleControllerProvider.get(this)
        guardStore = PrefsKeyValueStore(getSharedPreferences("guard", MODE_PRIVATE))
        guardEngine = GuardEngine(guardStore)
        guardFeedback = ActionFeedback(guardStore)
        actionExecutor = GuardActionExecutor(
            scope = scope,
            sceneGuard = guardEngine.sceneGuard(),
            feedback = guardFeedback,
            sender = ServiceSender(controller, this),
            snapshotProvider = { VehicleStateCache.state.value },
            refreshSnapshot = { refreshCloudVehicle(System.currentTimeMillis()) },
            // ROADMAP F2：锁车链终态 FAILED → guard_alert 高优告警；成功/解锁 → 撤销已有告警。
            // 只通知不发指令：告警链不触发任何补锁/重发动作，不绕过防误触确认。
            onLockChainFinished = { ok, detail ->
                if (ok) {
                    GuardNotification.cancelIfActive(this)
                } else {
                    GuardNotification.notifyLockFailed(this, System.currentTimeMillis(), detail)
                }
            },
        )
        try {
            startForeground(NOTIF_ID, buildNotification("正在准备车控通道…"))
        } catch (t: Throwable) {
            // Android 14+ connectedDevice 类型的前台服务缺蓝牙权限时会抛 SecurityException；
            // 不能把异常留在 onCreate 里（会做成启动崩溃），直接停服等下次权限就绪再拉起。
            Log.w("BydControlService", "startForeground 失败，服务停止: ${t.message}")
            stopSelf()
            return
        }

        // 看门狗：15min 检查守护存活，被回收时拉起。
        GuardWatchdogJobService.schedule(this)

        // ROADMAP F3：WiFi/定时停采在服务创建时评估一次初始状态（进程重启不丢语义）。
        applySamplingSuppress(System.currentTimeMillis(), evaluateSamplingSuppress())

        // ROADMAP F4：备车每日检查任务（JobScheduler 幂等调度；手动模式 Worker 内自跳过）。
        runCatching { PrepWorker.schedule(this) }

        observeJob = scope.launch {
            controller.ui.collectLatest { ui -> notify(ui) }
        }
        if (controller.hasKeyNow) {
            if (controller.mode.value != BleMode.REAL) controller.setMode(BleMode.REAL)
            controller.connect()
        }
        startSensors()
        startGuardLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_COMMAND) {
            handleCommand(intent.getStringExtra(EXTRA_ACTION).orEmpty())
        }
        return START_STICKY
    }

    private fun handleCommand(raw: String) {
        val (action, label) = when (raw) {
            "UNLOCK" -> ActionId.UNLOCK to "解锁"
            "LOCK" -> ActionId.LOCK to "锁车"
            "FLASH" -> ActionId.FLASH to "闪灯"
            "FIND" -> ActionId.FIND to "寻车"
            "TRUNK" -> ActionId.TRUNK_OPEN to "开后备箱"
            "AC_ON" -> ActionId.AC_ON to "开空调"
            "AC_OFF" -> ActionId.AC_OFF to "关空调"
            else -> return
        }
        if (controller.mode.value != BleMode.REAL) controller.setMode(BleMode.REAL)
        controller.run(action, label)
    }

    /** 500ms 守护判定循环。阶段 2 只编排不发帧；阶段 3 按决策执行动作。 */
    private fun startGuardLoop() {
        tickJob?.cancel()
        tickJob = scope.launch {
            var lastCloudRefresh = 0L
            var lastSamplingEvalAt = 0L
            while (isActive) {
                delay(TICK_MS)
                val now = System.currentTimeMillis()
                // 车况：E5 分场景节流拉取云端车况并合并（单写者，字段级新鲜度）。
                // 充电 60s / BLE 连接且推送新鲜 30min / 其余 10min（RefreshPolicy 纯类，单测覆盖）。
                // E5 code=29 退避 + qinl 空壳退避（2026-12-06）：29 后 30min；空壳（轮询
                // 未就绪过渡态）60s ×2 至 5min。两者与场景档并存，取更短者生效——
                // online=true 或 BLE 重连/推送帧到达即解除（车醒了数据会恢复）。
                val cloudIntervalMs = if (cloudBackoff.isBackedOff(now) ||
                    emptyShellBackoff.isBackedOff(now)
                ) {
                    // feat(wake)：唤醒节流（fetch 内 300s 档）比退避积极；两者并存取更短者。
                    minOf(
                        RefreshPolicy.intervalMs(
                            charging = vehicleState.charging.value == true,
                            bleConnected = controller.ui.value.isReady,
                            lastPushAt = VehicleStateCache.lastPushAt,
                            now = now,
                        ),
                        RefreshPolicy.CONNECTED_FRESH_MS,
                        // 空壳退避档（60s~5min）通常比 30min/10min 乐观。
                        if (emptyShellBackoff.isBackedOff(now)) {
                            emptyShellBackoff.backoffMs
                        } else {
                            Long.MAX_VALUE
                        },
                    )
                } else {
                    RefreshPolicy.intervalMs(
                        charging = vehicleState.charging.value == true,
                        bleConnected = controller.ui.value.isReady,
                        lastPushAt = VehicleStateCache.lastPushAt,
                        now = now,
                    )
                }
                if (now - lastCloudRefresh > cloudIntervalMs) {
                    lastCloudRefresh = now
                    refreshCloudVehicle(now)
                }
                // 退避解除监听：online=true（云端观测到车在线）或 BLE Ready（车端直连）。
                // 车醒了数据会恢复，下一轮 tick 即按正常节拍拉取。
                if (vehicleState.online.value == true) {
                    if (cloudBackoff.onCloudOnline(now)) {
                        Log.i("BydControlService", "车辆已在线，解除 code=29 退避")
                    }
                    if (emptyShellBackoff.isBackedOff(now)) {
                        emptyShellBackoff.clear()
                        Log.i("BydControlService", "车辆已在线，解除空壳退避")
                    }
                } else if (controller.ui.value.isReady) {
                    if (cloudBackoff.onBleAwake(now)) {
                        Log.i("BydControlService", "BLE 已直连，解除 code=29 退避")
                    }
                    if (emptyShellBackoff.isBackedOff(now)) {
                        emptyShellBackoff.clear()
                        Log.i("BydControlService", "BLE 已直连，解除空壳退避")
                    }
                }
                val ui = controller.ui.value
                val connected = ui.connection
                val ready = connected is BleState.Ready
                val snapshot = vehicleState
                // 采样策略：每 5s 评估一次（避免 500ms tick 反复读 prefs），
                // 只在模式变化时下发控制器（避免重复触发扫描重启）。
                if (now - lastSamplingEvalAt >= SAMPLING_EVAL_MS) {
                    lastSamplingEvalAt = now
                    updateSampling(now, snapshot, ready)
                    // E5 订阅节拍自适应：随采样模式/前台状态切换（模式变化才发订阅帧）。
                    updateSubscribeInterval(now, ready)
                }
                // ROADMAP F3：WiFi/定时停采链每 tick 判定（带 5min 防抖）。
                // 命中 → setSamplingEnabled(false)；退出 → 恢复 true。
                // **绝不禁锁车**：samplingEnabled 只影响扫描采样，GuardEngine 判定链不动
                // （停采期间 rssi=MIN_VALUE 进引擎，判定/复核/云兜底按既有时钟独立运作）。
                applySamplingSuppress(now, evaluateSamplingSuppress())
                val paused = samplingDecision.mode == SamplingMode.PAUSED
                // 采样门控改为“样本新鲜度”：广播扫描在未连接时也会产出 RSSI，
                // 只有超过 SAMPLE_FRESH_MS 没有新样本才当作断采（不能按连接态门控）。
                // 停采期间 ui.rssi 可能仍是停采前的缓存值，必须强制按无样本处理。
                val fresh = !paused && ui.rssi != Int.MIN_VALUE &&
                    now - controller.rssiAt.value <= SAMPLE_FRESH_MS
                if (fresh) {
                    lastRssi = ui.rssi
                    lastRssiAt = controller.rssiAt.value
                }
                // 官方 advFallback：广播稀疏/口袋遮挡时，45s 内用最后样本保持判定；
                // 波形只画真实样本（RssiBus 不推保持值）。停采时禁止保持。
                val holding = !paused && !fresh && lastRssiAt > 0 &&
                    now - lastRssiAt <= DECISION_HOLD_MS
                val rssi = when {
                    paused -> Int.MIN_VALUE
                    fresh -> ui.rssi
                    holding -> lastRssi
                    else -> Int.MIN_VALUE
                }
                if (fresh) {
                    noSampleSince = 0L
                } else if (noSampleSince == 0L) {
                    noSampleSince = now
                }
                // 连续无真实样本 ≥10s：清一次波形/判定并标记采集中断（同一次中断只清一次）。
                val noSample = !fresh && now - noSampleSince >= NO_SAMPLE_RESET_MS
                // lastLinkResetAt 仅当早于本次中断起点时才清：一次中断只 reset 一次。
                if (noSample && lastLinkResetAt < noSampleSince) {
                    lastLinkResetAt = now
                    RssiBus.resetLink()
                }
                val env = readEnv(snapshot, now).copy(rssiStale = holding)
                val tick = try {
                    guardEngine.tick(now, rssi, snapshot, env)
                } catch (t: Throwable) {
                    // 判定循环异常不中断守护：吞掉并继续，避免看门狗拉起后反复崩溃。
                    continue
                }
                lastTick = tick
                // 锁车被门/尾箱/引擎盖拦截：普通通知提示原因与 3min 补锁窗口（60s 同原因去重）。
                maybeNotifyLockBlocked(tick, now)
                // 波形面板（官方版 BLE3 对齐）：在场/决策与内部原因分开写给 RssiBus。
                // 主状态只展示「在场 + 最近动作」；judgment 里的 raw/judged/融合等
                // 诊断语言只留给详情，不再直接塞进三格状态条。
                RssiBus.setJudgment(tick.judgment.ifBlank { "--" })
                RssiBus.setPresence(
                    zone = tick.zone.name,
                    decision = if (tick.decision == GuardEngine.Decision.NONE) "" else tick.decision.name,
                    blockReason = tick.blockReason,
                    now = now,
                )
                RssiBus.lastConnState = when {
                    paused -> "停采：${samplingDecision.reason}"
                    noSample -> "采集中断"
                    ready -> "已直连"
                    fresh -> "扫描中"
                    holding -> "信号保持（广播稀疏）"
                    connected is BleState.Connecting ||
                        connected is BleState.Scanning ||
                        connected is BleState.Authenticating -> "连接中"
                    connected is BleState.Degraded -> "连接异常"
                    else -> "未运行"
                }
                // 阶段 3：按决策执行对应自动化链（开关关闭时决策恒为 NONE/PAUSED，不会触发）。
                // 停采期间不派发任何链：否则 GuardEngine 的“失联 5min 云兜底”会把
                // 主动停采误当成失联证据而发动作。
                if (!paused) dispatchDecision(tick, snapshot, now, rssi)
                // ROADMAP F6：多信标 RSSI 分发 + 抑制增强（任一信标近场 → 停采）。
                // 只影响采样，绝不禁锁车（与 WiFi/定时停采同一语义）。
                applyBeaconDispatch()
                // ROADMAP F11：充电阈值提醒（只通知不发指令）。
                maybeNotifyChargeThreshold(snapshot, now)
            }
        }
    }

    /** 把守护决策映射到自动化链并执行（带冷却，防每 tick 重复触发）。 */
    private fun dispatchDecision(
        tick: GuardEngine.Tick,
        snapshot: com.dphonor.roadbook.core.model.VehicleSnapshot,
        now: Long,
        rssi: Int,
    ) {
        val chain = chainOf(tick.decision) ?: return
        val sw = guardEngine.switches()
        // 再核对一次开关（双保险：判定循环已短路，此处兜底）。
        if (!switchEnabled(chain, sw)) return
        val last = chainLastAt[chain]
        if (last != null && now - last < ACTION_COOLDOWN_MS) return
        chainLastAt[chain] = now
        // 走近解锁一旦发生，立刻取消本轮锁车复核，避免“解锁后又被复核锁回”。
        if (chain == GuardActionGate.Chain.APPROACH_UNLOCK) {
            guardEngine.reportUnlock()
        } else if (chain == GuardActionGate.Chain.LEAVE_LOCK ||
            chain == GuardActionGate.Chain.LOCK_RECHECK ||
            chain == GuardActionGate.Chain.CLOUD_FALLBACK_LOCK ||
            chain == GuardActionGate.Chain.LOCK_CLOSE_WINDOWS ||
            chain == GuardActionGate.Chain.LOCK_FLAMEOUT
        ) {
            // P0-3 修复接线：锁车族链派发后必须调用 reportLockOk，锁定复核计时起点，
            // 使 LOCK_RECHECK 分支的 lastLockAt 刷新逻辑真正生效（原代码只在单测里调用）。
            guardEngine.reportLockOk(now)
        }
        val env = readEnv(snapshot, now)
        actionExecutor.execute(
            chain = chain,
            snapshot = snapshot,
            now = now,
            lastRssi = rssi,
            charging = env.charging,
            // 通知栏临时暂停当前无入口；TEMP_AWAY 只压制锁车族，不能复用 tempPaused（它会拦解锁）。
            tempPaused = env.tempPaused,
            tempPark = sw.tempPark || env.tempAwayActive,
            cloudFallback = chain == GuardActionGate.Chain.CLOUD_FALLBACK_LOCK,
            outsidePresence = tick.zone == PresenceState.Zone.OUTSIDE ||
                tick.zone == PresenceState.Zone.LEAVING,
        )
    }

    /** 决策 → 自动化链。 */
    private fun chainOf(decision: GuardEngine.Decision): GuardActionGate.Chain? = when (decision) {
        GuardEngine.Decision.NONE, GuardEngine.Decision.PAUSED -> null
        GuardEngine.Decision.UNLOCK -> GuardActionGate.Chain.APPROACH_UNLOCK
        GuardEngine.Decision.LOCK -> GuardActionGate.Chain.LEAVE_LOCK
        GuardEngine.Decision.CLOUD_LOCK -> GuardActionGate.Chain.CLOUD_FALLBACK_LOCK
        GuardEngine.Decision.LOCK_RECHECK -> GuardActionGate.Chain.LOCK_RECHECK
        GuardEngine.Decision.LOCK_CLOSE_WINDOWS -> GuardActionGate.Chain.LOCK_CLOSE_WINDOWS
        GuardEngine.Decision.LOCK_FLAMEOUT -> GuardActionGate.Chain.LOCK_FLAMEOUT
    }

    /**
     * ROADMAP F6：多信标接线。
     *  - RSSI 分发：BeaconEngine 按注册表匹配 MAC（未注册直接忽略）；
     *  - 抑制增强：任一注册信标近场 → 强制停采（samplingEnabled=false），
     *    与 WiFi/定时停采共用「只停采样，绝不禁锁车」语义；注册表为空时完全空转。
     */
    private fun applyBeaconDispatch() {
        runCatching {
            val now = System.currentTimeMillis()
            val mac = controller.boundMac.value
            val rssi = controller.ui.value.rssi
            if (mac.isNotBlank() && rssi != Int.MIN_VALUE) {
                beaconEngine.sample(mac, rssi)
            }
            val near = beaconEngine.anyNear()
            if (near != samplingSuppressed) {
                // BeaconEngine 的近场抑制与 SamplingSuppressor 同一开关；状态变化时下发。
                samplingSuppressed = near
                samplingSuppressSwitchAt = now
                controller.setSamplingEnabled(!near)
            }
        }
    }

    /**
     * ROADMAP F11：充电阈值提醒（只通知，不下发指令）。
     * 判定走 data 层 ChargePrefs.shouldNotify（开关默认关、当日去重、只在充电中）。
     */
    private fun maybeNotifyChargeThreshold(
        snapshot: com.dphonor.roadbook.core.model.VehicleSnapshot,
        now: Long,
    ) {
        runCatching {
            val should = com.dphonor.roadbook.data.charge.ChargePrefs.shouldNotify(
                enabled = com.dphonor.roadbook.data.charge.ChargePrefs.notifyEnabled(this),
                thresholdPercent = com.dphonor.roadbook.data.charge.ChargePrefs.thresholdPercent(this),
                batteryPercent = snapshot.batteryPercent.value,
                charging = snapshot.charging.value,
                lastNotifiedAt = chargeNotifyLastAt,
                nowAt = now,
            )
            if (should) {
                chargeNotifyLastAt = now
                ChargeNotification.notifyThresholdReached(this, now)
            }
        }
    }
    /** 链所需开关（总开关 + 链专属开关）。 */
    private fun switchEnabled(chain: GuardActionGate.Chain, sw: GuardEngine.Switches): Boolean = when (chain) {
        GuardActionGate.Chain.APPROACH_UNLOCK -> sw.autoUnlock
        GuardActionGate.Chain.LEAVE_LOCK, GuardActionGate.Chain.LOCK_RECHECK -> sw.autoLock
        GuardActionGate.Chain.LOCK_CLOSE_WINDOWS -> sw.autoLock && sw.autoCloseWindowsOnLock
        GuardActionGate.Chain.LOCK_FLAMEOUT -> sw.autoLock && sw.flameoutOnLock
        GuardActionGate.Chain.CLOUD_FALLBACK_LOCK -> sw.autoLock && sw.cloudFallback
    }

    /** 拉取云端车况并合并进单写者。 */
    private suspend fun refreshCloudVehicle(now: Long) {
        // feat(wake)：后台兜底拉取 = 静默口径，唤醒节流走 300s 背景档（force=false 默认）。
        val v = withContext(Dispatchers.IO) { CloudStatusBridge.fetch(this@BydControlService) }
        if (v == null) return
        // E5 code=29 语义刷新（2026-12-06）：占位空结果（全 unknown/无 rawJson）= 车辆休眠
        // 正常态，不是失败——触发 30min 退避，不写缓存（applyPatch 空补丁本身 no-op）。
        if (com.dphonor.bydguard.watch.WatchVehicleFetcher.isNoDataResult(v)) {
            // qinl 空壳语义：占位（29 休眠 / 轮询未就绪过渡态）统一走空壳退避
            // （60s ×2 至 5min），并触发 code=29 的 30min 退避——两者 Service tick
            // 取更短者生效（唤醒节流 5min 比 30min 乐观，先试唤醒）。
            emptyShellBackoff.onEmpty(now)
            cloudBackoff.onNoData(now)
            Log.i("BydControlService", "云端无车况数据(空壳)，空壳退避 ${emptyShellBackoff.backoffMs / 1000}s / 29 退避 30min")
            return
        }
        emptyShellBackoff.onRealData()
        VehicleStateCache.applyPatch(CloudStatusBridge.toPatch(v, now))
    }

    /**
     * 装配守护引擎的传感器/环境输入（TEMP_AWAY 从 AutomationSettings 持久化读，进程重启不丢）。
     *
     * 旧的 “pausedUntil → tempPaused → 全部自动动作 PAUSED” 链路已移除：
     * 通知栏临时暂停语义保留参数但当前无入口，恒为 false；
     * pausedUntil 只映射为 tempAwayActive（只拦自动锁车/熄火，不拦自动解锁）。
     * 停采仍由 SamplingPolicy 读同一 pausedUntil 决定。
     */
    private fun readEnv(snapshot: com.dphonor.roadbook.core.model.VehicleSnapshot, now: Long): GuardEngine.Env {
        val ui = controller.ui.value
        val pausedUntil = AutomationSettings.pausedUntil(this)
        return GuardEngine.Env(
            motionEvent = motionPending.getAndSet(false),
            proximityCovered = proximityCovered,
            lightLux = lightLux,
            charging = snapshot.charging.value == true,
            tempPaused = false,
            tempAwayActive = pausedUntil > now,
            connected = ui.isReady,
            seatOccupied = null,
            // 服务重启静默 10s：重建瞬间传感器/车况可能尚未稳定，自动锁/解锁先不动。
            quietUntil = if (startedAt > 0L) startedAt + RESTART_QUIET_MS else 0L,
        )
    }

    /**
     * ROADMAP F3：装配停采判定输入（SSID prefs / 定时窗 prefs / 当前 SSID / 分钟数）。
     * 每 tick 一次（prefs 读取为内存缓存 SharedPreferences，读取代价小）。
     */
    private fun evaluateSamplingSuppress(): Boolean {
        val now = System.currentTimeMillis()
        val calendar = java.util.Calendar.getInstance().apply { timeInMillis = now }
        val minuteOfDay = calendar.get(java.util.Calendar.HOUR_OF_DAY) * 60 +
            calendar.get(java.util.Calendar.MINUTE)
        return SamplingSuppressor.shouldSuppress(
            SamplingSuppressor.Input(
                wifiSsid = SamplingSuppressor.currentSsid(this),
                minuteOfDay = minuteOfDay,
                ssidsRaw = SamplingSuppressor.wifiSsids(this),
                startMin = SamplingSuppressor.startMinute(this),
                endMin = SamplingSuppressor.endMinute(this),
            ),
        )
    }

    /**
     * ROADMAP F3：应用停采抑制（带 5min 防抖）。
     * samplingEnabled 只影响扫描采样（SamplingPolicy 与本链共用同一 controller 开关，
     * 两者任一要求停采即停采；恢复由各自状态机独立控制，互不抢写——本链只在
     * 「自身状态变化」时下发，避免与 SamplingPolicy 的模式下发互相覆盖）。
     */
    private fun applySamplingSuppress(now: Long, suppressedNow: Boolean) {
        val (target, switchAt) = SamplingSuppressor.debounced(
            now = now,
            suppressedNow = suppressedNow,
            current = samplingSuppressed,
            lastSwitchAt = samplingSuppressSwitchAt,
        )
        if (target == samplingSuppressed && switchAt == samplingSuppressSwitchAt) return
        val changed = target != samplingSuppressed
        samplingSuppressed = target
        if (changed) {
            samplingSuppressSwitchAt = switchAt
            runCatching {
                controller.setSamplingEnabled(!target)
            }
        }
    }

    /**
     * E5 订阅节拍自适应（只发订阅帧，不触发车控）：
     * - 停采场景（SamplingPolicy PAUSED）→ PAUSED（60s 慢推，不退订）；
     * - 屏幕亮（前台活跃）→ ACTIVE（5s，官方「实时」节奏）；
     * - 其余（息屏未直连/离场）→ BACKGROUND（30s 兜底）。
     * 模式变化才发订阅帧：setIntervalMode 内部按模式去重，同模式重复调用是 no-op。
     */
    private fun updateSubscribeInterval(now: Long, ready: Boolean) {
        val screenOn = getSystemService(PowerManager::class.java)?.isInteractive == true
        val mode = when {
            samplingDecision.mode == SamplingMode.PAUSED -> SubscribeIntervalMode.PAUSED
            screenOn -> SubscribeIntervalMode.ACTIVE
            else -> SubscribeIntervalMode.BACKGROUND
        }
        runCatching { controller.setIntervalMode(mode) }
    }
    /**
     * 采样策略：每 5s 评估一次，只在模式变化时下发控制器。
     *
     * 停采时同时清空本地 RSSI 保持缓存，恢复采样后不会把停采前的旧样本
     * 当作新样本继续参与保持判定。
     */
    private fun updateSampling(
        now: Long,
        snapshot: com.dphonor.roadbook.core.model.VehicleSnapshot,
        ready: Boolean,
    ) {
        val decision = SamplingPolicy.decide(
            SamplingInput(
                tempAway = AutomationSettings.pausedUntil(this) > now,
                manualPaused = AutomationSettings.samplingManualPaused(this),
                charging = snapshot.charging.value == true,
                chargingPause = AutomationSettings.samplingPauseCharging(this),
                screenOn = getSystemService(PowerManager::class.java)?.isInteractive == true,
                connected = ready,
            ),
        )
        samplingDecision = decision
        // ROADMAP F3：WiFi/定时停采抑制激活时不覆盖停采（两者语义一致：都是停采）。
        if (samplingSuppressed && decision.mode != SamplingMode.PAUSED) {
            // 抑制期 SamplingPolicy 的 ACTIVE/SPARSE 不下发：保持 samplingEnabled=false，
            // 只记录决策供状态行展示；退出抑制后下一轮评估自然恢复下发。
            samplingDecision = decision
            return
        }
        if (decision.mode == lastSamplingMode) return
        lastSamplingMode = decision.mode
        when (decision.mode) {
            SamplingMode.PAUSED -> {
                // 停采：本地立即视为无样本，旧 RSSI 不再参与 holding/判定。
                lastRssi = Int.MIN_VALUE
                lastRssiAt = 0L
                controller.setSamplingEnabled(false)
            }
            SamplingMode.SPARSE -> {
                controller.setSamplingEnabled(true)
                controller.setSparseScan(true)
            }
            SamplingMode.ACTIVE -> {
                controller.setSamplingEnabled(true)
                controller.setSparseScan(false)
            }
        }
    }

    /**
     * 注册口袋/光照/运动传感器（官方 PocketSense + MotionTracker 的输入）。
     * 距离遮挡用 maximumRange×0.6 判定；有计步器用计步器，否则用加速度峰值当运动事件。
     */
    private fun startSensors() {
        if (sensorListener != null) return
        val sm = getSystemService(SensorManager::class.java) ?: return
        sensorManager = sm
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                when (event.sensor.type) {
                    Sensor.TYPE_PROXIMITY -> {
                        val max = event.sensor.maximumRange
                        val v = event.values.firstOrNull() ?: return
                        proximityCovered = v < max * 0.6f
                    }
                    Sensor.TYPE_LIGHT -> {
                        lightLux = event.values.firstOrNull() ?: return
                    }
                    Sensor.TYPE_STEP_DETECTOR -> motionPending.set(true)
                    Sensor.TYPE_ACCELEROMETER -> {
                        val x = event.values.getOrNull(0) ?: 0f
                        val y = event.values.getOrNull(1) ?: 0f
                        val z = event.values.getOrNull(2) ?: 0f
                        if (sqrt(x * x + y * y + z * z) > 12.5f) motionPending.set(true)
                    }
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        sm.getDefaultSensor(Sensor.TYPE_PROXIMITY)?.let {
            sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
        sm.getDefaultSensor(Sensor.TYPE_LIGHT)?.let {
            sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
        val step = sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)
            ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        step?.let { sm.registerListener(listener, it, SensorManager.SENSOR_DELAY_NORMAL) }
        sensorListener = listener
    }

    private fun stopSensors() {
        sensorManager?.let { sm ->
            sensorListener?.let { sm.unregisterListener(it) }
        }
        sensorManager = null
        sensorListener = null
    }

    override fun onDestroy() {
        // 审计 #17：生命周期清理顺序 = 先取消循环 Job → 再同步回收资源 → 最后 scope.cancel()。
        // 原实现把 controller.disconnect 塞进 scope.launch：下面 scope.cancel() 之后该协程
        // 会被取消，GATT 断链/停扫描变成「听天由命」；改为 runBlocking + 短超时同步执行，
        // 保证服务销毁前 BLE 资源一定释放（超时 2s 防止 JNI 卡死拖垮系统销毁流程）。
        tickJob?.cancel()
        observeJob?.cancel()
        stopSensors()
        guardEngine.reset()
        RssiBus.resetLink()
        runBlocking {
            withTimeoutOrNull(2_000L) { controller.disconnect() }
        }
        // 审计 #17：scope.cancel() 必须放最后——先同步清理依赖协程的资源，再关协程域。
        scope.cancel()
        super.onDestroy()
    }

    /** 守护自检导出文本（阶段 4：供设置页导出，不碰 UI）。 */
    fun guardDiagnosticsText(): String {
        val d = guardEngine.diagnostics()
        val sw = guardEngine.switches()
        val sb = StringBuilder()
        sb.appendLine("== BYD 控车守护自检 ==")
        sb.appendLine("样本数: ${d.sampleCount}")
        sb.appendLine("最近判定: ${d.lastJudgment}")
        sb.appendLine("在场判定: ${d.lastZone}")
        sb.appendLine("融合区域: ${d.lastFusion}")
        sb.appendLine("拦截原因: ${d.lastBlockReason.ifEmpty { "（无）" }}")
        sb.appendLine("最近决策: ${d.lastDecision}")
        sb.appendLine("最近 tick: ${d.lastTickAt}")
        val rearm = guardEngine.lockRecoveryState()
        sb.appendLine(
            "补锁布防: " + when {
                rearm.active -> "${rearm.reason}（剩余 ${rearm.remainingMs}ms）"
                rearm.expired -> "本轮已超时"
                else -> "（无）"
            },
        )
        sb.appendLine("-- 开关 --")
        sb.appendLine("走近解锁: ${sw.autoUnlock}")
        sb.appendLine("离开锁车: ${sw.autoLock}")
        sb.appendLine("锁车熄火: ${sw.flameoutOnLock}")
        sb.appendLine("锁车关窗: ${sw.autoCloseWindowsOnLock}")
        sb.appendLine("云端兜底: ${sw.cloudFallback}")
        sb.appendLine("充电暂停: ${sw.pauseWhenCharging}")
        sb.appendLine("临时下车(开关): ${sw.tempPark}")
        sb.appendLine("TEMP_AWAY: ${AutomationSettings.isTempAwayActive(this)}")
        sb.appendLine("洗车模式: ${sw.washMode}")
        sb.append("-- 动作反馈 --")
        sb.append("\n")
        sb.append(guardFeedback.exportText())
        return sb.toString()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun notify(ui: BleLiveUi) {
        val conn = ui.connection
        val state = when (conn) {
            is BleState.Ready -> "已直连 · ${if (ui.rssi == Int.MIN_VALUE) "--" else "${ui.rssi} dBm"}"
            is BleState.Connecting, is BleState.Scanning, is BleState.Authenticating -> "正在连接车辆…"
            is BleState.Degraded -> "连接异常：${conn.error.userMessage}"
            else -> if (ui.hasKey) "待命 · 等待车辆" else "未授权车钥匙"
        }
        val text = if (ui.mode == BleMode.REAL) state else "演示模式 · 后台未启用车控"
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIF_ID, buildNotification(text))
    }

    private fun buildNotification(text: String): Notification {
        val pending = openAppPendingIntent()
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("BYD 控车")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(pending)
            .setOngoing(true)
            .build()
    }

    /** 门态拦截原因 → 用户文案；非门态原因返回 null。 */
    private fun lockBlockedReasonText(reason: String): String? = when (reason) {
        SceneGuard.BlockReason.DOOR_OPEN.label -> "车门未关"
        SceneGuard.BlockReason.TRUNK_OPEN.label -> "后备箱未关"
        SceneGuard.BlockReason.HOOD_OPEN.label -> "引擎盖未关"
        else -> null
    }

    /**
     * 锁车被门/尾箱/引擎盖拦截时发一条普通通知（独立通知 ID，不覆盖前台常驻通知）。
     * 同一原因 60s 内只发一次，避免 500ms tick 反复刷屏。
     */
    private fun maybeNotifyLockBlocked(tick: GuardEngine.Tick, now: Long) {
        if (tick.decision != GuardEngine.Decision.NONE) return
        val reason = lockBlockedReasonText(tick.blockReason) ?: return
        val last = lockBlockedNoticeAt[reason]
        if (last != null && now - last < LOCK_BLOCKED_NOTICE_GAP_MS) return
        lockBlockedNoticeAt[reason] = now
        try {
            getSystemService(NotificationManager::class.java)
                .notify(LOCK_BLOCKED_NOTIF_ID, buildLockBlockedNotification(reason))
        } catch (t: Throwable) {
            // 通知权限被收回时不能打断守护循环。
            Log.w("BydControlService", "自动锁车拦截通知失败: ${t.message}")
        }
    }

    private fun buildLockBlockedNotification(reason: String): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("自动锁车被拦截")
            .setContentText("$reason，3 分钟内关好后会补锁")
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentIntent(openAppPendingIntent())
            .setAutoCancel(true)
            .build()
    }

    /** 点击通知回到 App 的车控页（与前台通知共用同一个入口）。 */
    private fun openAppPendingIntent(): PendingIntent {
        val open = packageManager.getLaunchIntentForPackage(packageName) ?: Intent()
        open.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        open.putExtra("tab", "BLE")
        return PendingIntent.getActivity(
            this, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "车控后台",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "保持蓝牙钥匙会话与走近/离开自动化"
            setShowBadge(false)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        private const val CHANNEL_ID = "byd_control_bg"
        private const val NOTIF_ID = 4101
        /** 自动锁车被门态拦截的普通通知（独立 ID，避免覆盖前台常驻通知）。 */
        private const val LOCK_BLOCKED_NOTIF_ID = 4102
        /** 同一门态原因的通知最小间隔（防 tick 刷屏）。 */
        private const val LOCK_BLOCKED_NOTICE_GAP_MS = 60_000L
        /** 服务重启静默期：启动后 10s 内不执行自动锁/解锁。 */
        private const val RESTART_QUIET_MS = 10_000L
        private const val ACTION_STOP = "com.dphonor.roadbook.action.STOP_BG"
        private const val ACTION_COMMAND = "com.dphonor.roadbook.action.COMMAND"
        private const val EXTRA_ACTION = "action"

        /** 守护 tick 周期。 */
        const val TICK_MS = 500L
        /** 采样策略评估间隔（避免每 500ms tick 读 prefs）。 */
        private const val SAMPLING_EVAL_MS = 5_000L
        /**
         * E5：云端车况拉取间隔已改为 RefreshPolicy 分场景动态计算
         * （充电 60s / BLE 连接且推送新鲜 30min / 其余 10min，见 RefreshPolicy.kt）。
         * 动作后的复核由 GuardActionExecutor 主动刷新，不受节流影响。
         */
        /** 同一自动化链动作冷却，防每 tick 重复触发。 */
        private const val ACTION_COOLDOWN_MS = 20_000L
        /** 采样新鲜度：超过该时长没有新 RSSI 视为断采（扫描广播稀疏时留足窗口）。 */
        private const val SAMPLE_FRESH_MS = 3_000L
        /** 官方 advFallback：超过新鲜期后仍用最后样本保持判定（覆盖 ~30s 广播间隔）。 */
        private const val DECISION_HOLD_MS = 45_000L
        /** 连续无新鲜样本达到该时长即清一次波形（采集中断展示）。 */
        private const val NO_SAMPLE_RESET_MS = 10_000L

        fun start(context: Context) {
            val intent = Intent(context, BydControlService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        /** 桌面组件等外部入口：拉起服务并下发一个动作。 */
        fun command(context: Context, action: String) {
            val intent = Intent(context, BydControlService::class.java).apply {
                this.action = ACTION_COMMAND
                putExtra(EXTRA_ACTION, action)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, BydControlService::class.java))
        }
    }
}
