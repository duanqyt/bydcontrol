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
import com.dphonor.roadbook.core.protocol.BleState
import com.dphonor.roadbook.feature.ble.BleControllerProvider
import com.dphonor.roadbook.feature.ble.BleLiveController
import com.dphonor.roadbook.feature.ble.BleLiveUi
import com.dphonor.roadbook.feature.ble.BleMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 前台常驻服务：保活 BLE 会话，让走近解锁/离开锁车在 App 退到后台后仍生效。
 * 与 UI 共用 [BleControllerProvider] 的同一个通道，避免双 GATT 所有者。
 */
class BydControlService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null
    private lateinit var controller: BleLiveController

    override fun onCreate() {
        super.onCreate()
        createChannel()
        controller = BleControllerProvider.get(this)
        startForeground(NOTIF_ID, buildNotification("正在准备车控通道…"))
        observeJob = scope.launch {
            controller.ui.collectLatest { ui -> notify(ui) }
        }
        if (controller.ui.value.hasKey) {
            if (controller.mode.value != BleMode.REAL) controller.setMode(BleMode.REAL)
            controller.connect()
        }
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

    override fun onDestroy() {
        observeJob?.cancel()
        scope.launch { controller.disconnect() }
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
