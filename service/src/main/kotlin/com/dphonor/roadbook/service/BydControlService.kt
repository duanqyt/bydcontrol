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
import com.dphonor.roadbook.core.runtime.GuardEngine
import com.dphonor.roadbook.core.runtime.KeyValueStore
import com.dphonor.roadbook.core.runtime.presence.RssiBus
import com.dphonor.roadbook.core.protocol.BleState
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
 * 已知重复（KDoc 标注，接线冲刺统一处理）：
 *  features/ble 的 [BleLiveController.presenceLoop] 是 UI 侧的自动化循环，与本服务守护
 *  并存。两者当前都读同一份 RSSI/车况、各自跑判定。阶段 3 前不做合并——本服务自动化
 *  默认 OFF，不改变用户可见行为；接线冲刺时建议以本服务 GuardEngine 为唯一守护判定源，
 *  BleLiveController.presenceLoop 收敛为纯 UI 展示/手动触发，避免双循环抢动作。
 */
class BydControlService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null
    private var tickJob: Job? = null
    private lateinit var controller: BleLiveController

    /** 守护引擎：纯逻辑判定（阈值/滞回照 qinl，自动化默认 OFF）。 */
    private lateinit var guardEngine: GuardEngine

    /** 车况单写者：云端车况合并，字段级新鲜度。 */
    private val vehicleRepo = DefaultVehicleRepository()

    /** 守护持久化（开关/策略），与看门狗同源。 */
    private lateinit var guardStore: KeyValueStore

    /** 最近一次 tick 判定（阶段 3 执行 / 阶段 4 自检消费）。 */
    @Volatile
    var lastTick: GuardEngine.Tick? = null
        private set

    override fun onCreate() {
        super.onCreate()
        createChannel()
        controller = BleControllerProvider.get(this)
        guardStore = PrefsKeyValueStore(getSharedPreferences("guard", MODE_PRIVATE))
        guardEngine = GuardEngine(guardStore)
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
                try {
                    lastTick = guardEngine.tick(now, rssi, snapshot, env)
                } catch (t: Throwable) {
                    // 判定循环异常不中断守护：吞掉并继续，避免看门狗拉起后反复崩溃。
                }
            }
        }
    }

    /** 拉取云端车况并合并进单写者。 */
    private suspend fun refreshCloudVehicle(now: Long) {
        val v = withContext(Dispatchers.IO) { CloudStatusBridge.fetch(this@BydControlService) }
        if (v != null) {
            vehicleRepo.apply(CloudStatusBridge.toPatch(v, now))
        }
    }

    /** 装配守护引擎的传感器/环境输入（阶段 2：车况/充电/连接/暂停已接线，运动/距离待阶段 3）。 */
    private fun readEnv(snapshot: com.dphonor.roadbook.core.model.VehicleSnapshot, now: Long): GuardEngine.Env {
        val ui = controller.ui.value
        val pausedUntil = controller.automation.value.pausedUntil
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
