package com.dphonor.roadbook.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.runtime.ActionFeedback
import com.dphonor.roadbook.core.runtime.GuardActionGate
import com.dphonor.roadbook.core.runtime.GuardEngine
import com.dphonor.roadbook.core.runtime.KeyValueStore
import com.dphonor.roadbook.core.runtime.presence.RssiBus
import com.dphonor.roadbook.core.protocol.BleState
import com.dphonor.roadbook.data.automation.AutomationSettings
import com.dphonor.roadbook.data.repository.DefaultVehicleRepository
import com.dphonor.roadbook.feature.ble.BleControllerProvider
import com.dphonor.roadbook.feature.ble.BleLiveController
import com.dphonor.roadbook.feature.ble.BleLiveUi
import com.dphonor.roadbook.feature.ble.BleMode
import com.dphonor.roadbook.protocol.real.CloudStatusBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 前台常驻服务：保活 BLE 会话，承载守护判定循环（阶段 2）。
 *
 * 与 UI 共用 [BleControllerProvider] 的同一个 [BleLiveController]，避免双 GATT 所有者。
 * 相比原「保活空壳」，本服务新增 500ms 守护 tick 循环：
 *  - RSSI 来自 [BleLiveController]（底层即 LegacyBleCoordinator 的 rssi 流）；
 *  - 车况来自 [CloudStatusBridge]（云端 0x3D 车况拉取，经 [DefaultVehicleRepository]
 *    单写者合并，字段级新鲜度），VehicleStatusFrameParser 0x3D 帧字段未标定前以云端为主源；
 *  - 每 tick 调 [GuardEngine.tick] 跑判定循环，输出决策供阶段 3 执行。
 *
 * 生命周期：START_STICKY + [GuardWatchdogJobService.schedule] 15min 看门狗接入。
 * widget 的 6 个动作分发（UNLOCK/LOCK/FLASH/FIND/TRUNK/AC）原样保留。
 *
 * 已知重复（收敛冲刺处理）：features/ble 的 BleLiveController.presenceLoop 曾是
 * 第二套自动化循环；现已收敛为近/远场状态展示，不再自动发帧。
 * 自动化判定唯一由本服务 GuardEngine 驱动，开关唯一事实源为 AutomationSettings
 * （prefs("guard")），UI 打开开关即拉起本服务（开关 = 生效）。
 */
class BydControlService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null
    private var tickJob: Job? = null
    private lateinit var controller: BleLiveController
    /** 上次「开关全关自检」时刻（避免每 tick 读 prefs）。 */
    private var lastAutoOffCheck = 0L

    /** 守护引擎：纯逻辑判定（阈值/滞回照 qinl，自动化默认 OFF）。 */
    private lateinit var guardEngine: GuardEngine

    /** 动作反馈记录（用户回查/诊断）。 */
    private lateinit var guardFeedback: ActionFeedback

    /** 自动化动作执行器（拦截链 → 发帧 → 复核 → 记录）。 */
    private lateinit var actionExecutor: GuardActionExecutor

    /** 车况单写者：云端车况合并，字段级新鲜度。 */
    private val vehicleRepo = DefaultVehicleRepository()

    /** 守护持久化（开关/策略），与看门狗同源。 */
    private lateinit var guardStore: KeyValueStore

    /** 最近一次 tick 判定（阶段 3 执行 / 阶段 4 自检消费）。 */
    @Volatile
    var lastTick: GuardEngine.Tick? = null
        private set

    /** 上次各链动作时刻（冷却防重复触发，秒级）。 */
    private val chainLastAt = HashMap<GuardActionGate.Chain, Long>()

    override fun onCreate() {
        super.onCreate()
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
        )
        startForeground(NOTIF_ID, buildNotification("正在准备车控通道…"))

        // 看门狗：15min 检查守护存活，被回收时拉起。
        GuardWatchdogJobService.schedule(this)

        observeJob = scope.launch {
            controller.ui.collectLatest { ui -> notify(ui) }
        }
        if (controller.ui.value.hasKey) {
            if (controller.mode.value != BleMode.REAL) controller.setMode(BleMode.REAL)
            controller.connect()
        }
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
            while (isActive) {
                delay(TICK_MS)
                val now = System.currentTimeMillis()
                // 车况：节流拉取云端车况并合并（单写者，字段级新鲜度）。
                if (now - lastCloudRefresh > CLOUD_REFRESH_MS) {
                    lastCloudRefresh = now
                    refreshCloudVehicle(now)
                }
                val rssi = controller.ui.value.rssi
                val snapshot = vehicleRepo.snapshot.value
                val env = readEnv(snapshot, now)
                val tick = try {
                    guardEngine.tick(now, rssi, snapshot, env)
                } catch (t: Throwable) {
                    // 判定循环异常不中断守护：吞掉并继续，避免看门狗拉起后反复崩溃。
                    continue
                }
                lastTick = tick
                // 波形面板（官方版 BLE3 对齐）：判定文案 + 连接状态同步给 RssiBus，
                // 蓝牙页三栏状态条直接消费。
                RssiBus.setJudgment(
                    when (tick.decision) {
                        GuardEngine.Decision.UNLOCK -> "解锁"
                        GuardEngine.Decision.LOCK -> "锁车"
                        GuardEngine.Decision.LOCK_RECHECK -> "复核"
                        GuardEngine.Decision.LOCK_CLOSE_WINDOWS -> "锁车+关窗"
                        GuardEngine.Decision.LOCK_FLAMEOUT -> "锁车+熄火"
                        GuardEngine.Decision.PAUSED -> "暂停"
                        else -> tick.judgment.ifBlank { "--" }
                    }
                )
                RssiBus.lastConnState = when (controller.ui.value.connection) {
                    is BleState.Ready -> "已直连"
                    is BleState.Connecting, is BleState.Scanning, is BleState.Authenticating -> "连接中"
                    is BleState.Degraded -> "连接异常"
                    else -> "未运行"
                }
                // 阶段 3：按决策执行对应自动化链（开关关闭时决策恒为 NONE/PAUSED，不会触发）。
                dispatchDecision(tick, snapshot, now, rssi)
                // 「开关 = 生效」自检（收敛冲刺 P0-3）：自动化开关全关且用户未显式开
                // 后台常驻 → 服务自停，不留无职责前台通知。
                if (now - lastAutoOffCheck > AUTO_OFF_CHECK_MS) {
                    lastAutoOffCheck = now
                    val sw = guardEngine.switches()
                    val bgKeep = AutomationSettings.prefs(this@BydControlService)
                        .getBoolean(AutomationSettings.BG_SERVICE_KEY, false)
                    if (!AutomationSettings.shouldRunService(sw) && !bgKeep) {
                        stopSelf()
                        return@launch
                    }
                }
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
        val env = readEnv(snapshot, now)
        actionExecutor.execute(
            chain = chain,
            snapshot = snapshot,
            now = now,
            lastRssi = rssi,
            charging = env.charging,
            tempPaused = env.tempPaused,
            tempPark = sw.tempPark,
            cloudFallback = chain == GuardActionGate.Chain.CLOUD_FALLBACK_LOCK,
        )
    }

    /** 决策 → 自动化链。 */
    private fun chainOf(decision: GuardEngine.Decision): GuardActionGate.Chain? = when (decision) {
        GuardEngine.Decision.NONE, GuardEngine.Decision.PAUSED -> null
        GuardEngine.Decision.UNLOCK -> GuardActionGate.Chain.APPROACH_UNLOCK
        GuardEngine.Decision.LOCK -> GuardActionGate.Chain.LEAVE_LOCK
        GuardEngine.Decision.LOCK_RECHECK -> GuardActionGate.Chain.LOCK_RECHECK
        GuardEngine.Decision.LOCK_CLOSE_WINDOWS -> GuardActionGate.Chain.LOCK_CLOSE_WINDOWS
        GuardEngine.Decision.LOCK_FLAMEOUT -> GuardActionGate.Chain.LOCK_FLAMEOUT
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
        val v = withContext(Dispatchers.IO) { CloudStatusBridge.fetch(this@BydControlService) }
        if (v != null) {
            vehicleRepo.apply(CloudStatusBridge.toPatch(v, now))
        }
    }

    /** 装配守护引擎的传感器/环境输入（暂停状态从 AutomationSettings 持久化读，进程重启不丢）。 */
    private fun readEnv(snapshot: com.dphonor.roadbook.core.model.VehicleSnapshot, now: Long): GuardEngine.Env {
        val ui = controller.ui.value
        val pausedUntil = AutomationSettings.pausedUntil(this)
        return GuardEngine.Env(
            motionEvent = false,
            proximityCovered = false,
            lightLux = Float.NaN,
            charging = snapshot.charging.value == true,
            tempPaused = pausedUntil > now,
            connected = ui.isReady,
            seatOccupied = null,
        )
    }

    override fun onDestroy() {
        tickJob?.cancel()
        observeJob?.cancel()
        scope.launch { controller.disconnect() }
        guardEngine.reset()
        RssiBus.resetLink()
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
        sb.appendLine("-- 开关 --")
        sb.appendLine("走近解锁: ${sw.autoUnlock}")
        sb.appendLine("离开锁车: ${sw.autoLock}")
        sb.appendLine("锁车熄火: ${sw.flameoutOnLock}")
        sb.appendLine("锁车关窗: ${sw.autoCloseWindowsOnLock}")
        sb.appendLine("云端兜底: ${sw.cloudFallback}")
        sb.appendLine("充电暂停: ${sw.pauseWhenCharging}")
        sb.appendLine("临时下车: ${sw.tempPark}")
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
        val open = packageManager.getLaunchIntentForPackage(packageName) ?: Intent()
        open.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        open.putExtra("tab", "BLE")
        val pending = PendingIntent.getActivity(
            this, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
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
        private const val ACTION_STOP = "com.dphonor.roadbook.action.STOP_BG"
        private const val ACTION_COMMAND = "com.dphonor.roadbook.action.COMMAND"
        private const val EXTRA_ACTION = "action"

        /** 守护 tick 周期。 */
        const val TICK_MS = 500L
        /** 云端车况拉取节流间隔。 */
        private const val CLOUD_REFRESH_MS = 10_000L
        /** 同一自动化链动作冷却，防每 tick 重复触发。 */
        private const val ACTION_COOLDOWN_MS = 20_000L
        /** 开关全关自检节流（服务自停检查每 5s 一次）。 */
        private const val AUTO_OFF_CHECK_MS = 5_000L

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
