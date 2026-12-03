package com.dphonor.roadbook

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.remember
import com.dphonor.bydguard.watch.WatchQrService
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.shell.AppShell
import com.dphonor.roadbook.shell.AppTab
import org.json.JSONObject
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Debug-only entry points for smoke tests:
        // adb shell am start -n com.dphonor.roadbook/.MainActivity --es tab BLE
        // adb shell am start -n com.dphonor.roadbook/.MainActivity --ez settings true
        val initialTab = intent.getStringExtra("tab")
            ?.let { name -> runCatching { AppTab.valueOf(name) }.getOrNull() }
            ?: AppTab.VEHICLE
        val openSettings = intent.getBooleanExtra("settings", false)

        if (BuildConfig.DEBUG && intent.getBooleanExtra("qrprobe", false)) {
            startQrProbe()
        }
        if (BuildConfig.DEBUG && intent.getBooleanExtra("bleprobe", false)) {
            startBleProbe()
        }
        if (BuildConfig.DEBUG && intent.getBooleanExtra("cloudprobe", false)) {
            startCloudProbe()
        }

        setContent {
            // 跟随系统主题（P1-6 接线）：设置页写 prefs("ui").follow_system_theme，
            // 关闭时锁定浅色。默认跟随系统。
            val followSystem = remember {
                getSharedPreferences("ui", MODE_PRIVATE)
                    .getBoolean("follow_system_theme", true)
            }
            RoadbookTheme(darkTheme = if (followSystem) androidx.compose.foundation.isSystemInDarkTheme() else false) {
                AppShell(initialTab = initialTab, openSettings = openSettings)
            }
        }
    }

    /** 无人值守联调入口：把扫码通道的阶段/载荷写到外部文件，供 adb 读取。 */
    private fun startQrProbe() {        val out = File(getExternalFilesDir(null), "qr_probe.txt")
        out.writeText("START\n")
        WatchQrService.start(applicationContext, object : WatchQrService.QrCallback {
            override fun onPhase(phase: String?, msg: String?) {
                out.appendText("PHASE ${phase.orEmpty()} ${msg.orEmpty()}\n")
            }

            override fun onQrPayload(payload: String?) {
                out.appendText("PAYLOAD ${payload.orEmpty()}\n")
            }

            override fun onDone(ok: Boolean, detail: String?) {
                out.appendText("DONE $ok ${detail.orEmpty()}\n")
            }
        })
    }

    /** 无人值守联调入口：只做连接+认证，不发任何控车帧。 */
    private fun startBleProbe() {
        val out = File(getExternalFilesDir(null), "ble_probe.txt")
        out.writeText("START\n")
        val coordinator = com.dphonor.roadbook.protocol.real.LegacyBleCoordinator(applicationContext)
        Thread({
            val result = kotlinx.coroutines.runBlocking {
                coordinator.connect(com.dphonor.roadbook.core.protocol.ConnectReason.TEST)
            }
            out.appendText("CONNECT ${result.isSuccess} ${result.exceptionOrNull()?.message.orEmpty()}\n")
            repeat(20) {
                Thread.sleep(1000)
                out.appendText(
                    "STATE ${coordinator.connState.value} " +
                        "auth=${coordinator.authDetail.value} rssi=${coordinator.rssi.value}\n"
                )
            }
            coordinator.disconnect()
            out.appendText("END\n")
        }, "ble-probe").start()
    }

    /** 云端探针：支持从文件 seed 会话（模拟器标定用），只拉车况，不发任何控车指令。 */
    private fun startCloudProbe() {
        val out = File(getExternalFilesDir(null), "cloud_probe.txt")
        val prefs = getSharedPreferences("guard", MODE_PRIVATE)
        // --ez rawdump true：把 P_RT_REQ/P_RT_RES×3/P_STATUS_NOW 解密全文落盘，用于录制真实响应 fixture。
        val rawdump = intent.getBooleanExtra("rawdump", false)
        // 模拟器标定：如果 external files 有 seed_session.json（真机拉的 guard 会话），先导入。
        // 守卫：prefs 已有非空 ble_watch_session 时跳过导入，避免覆盖刚扫码拿到的新会话
        // （reinstall 不丢 prefs，但若先跑过扫码再带 seed 启动，seed 会覆盖新会话导致 FETCH 失败）。
        val seed = File(getExternalFilesDir(null), "seed_session.json")
        // ROADMAP S1：判断与落盘都要过 SecretPrefs（旧明文自动迁移，密文解密）。
        val hasSession = com.dphonor.bydguard.watch.SecretPrefs.getStringDecrypted(
            prefs, applicationContext, "ble_watch_session",
        ).isNotBlank()
        if (seed.exists() && !hasSession) {
            runCatching {
                val s = JSONObject(seed.readText())
                val e = prefs.edit()
                e.putString(
                    "ble_watch_session",
                    com.dphonor.bydguard.watch.SecretPrefs.encryptForStore(
                        applicationContext, s.optString("ble_watch_session"),
                    ),
                )
                e.putString("ble_watch_vin", s.optString("ble_watch_vin"))
                e.apply()
                out.appendText("SEEDED vin=${s.optString("ble_watch_vin")}\n")
            }
        } else if (seed.exists() && hasSession) {
            out.appendText("SKIP_SEED prefs 已有 ble_watch_session\n")
        }
        out.writeText("START\n")
        val vin = prefs.getString("ble_watch_vin", "").orEmpty()
        out.appendText("VIN $vin\n")
        // ROADMAP S1：诊断输出只打解密后的前 60 字符（本身就是脱敏诊断，非落盘）。
        out.appendText(
            "SESSION ${com.dphonor.bydguard.watch.SecretPrefs.getStringDecrypted(
                prefs, applicationContext, "ble_watch_session",
            ).take(60)}\n"
        )
        val channel = com.dphonor.roadbook.protocol.real.CloudControlChannel(
            prefs, vin, appContext = applicationContext,
        )
        Thread({
            val login = kotlinx.coroutines.runBlocking { channel.login() }
            out.appendText("LOGIN ${login.isSuccess} ${login.exceptionOrNull()?.message.orEmpty()}\n")
            if (login.isSuccess) {
                if (rawdump) {
                    // 录制真实响应 fixture：写解密后的 P_RT_REQ/P_RT_RES×3/P_STATUS_NOW 全文。
                    val dumpErr = runCatching {
                        kotlinx.coroutines.runBlocking {
                            channel.dumpRawStatus(
                                vin,
                                File(getExternalFilesDir(null), "cloud_status_raw.json"),
                            )
                        }
                    }.exceptionOrNull()
                    if (dumpErr != null) out.appendText("DUMP_ERR ${dumpErr}\n")
                }
                // 真实车况：走 qinl 移植的 WatchVehicleFetcher（字段名原版逆向，不猜）
                val status = com.dphonor.roadbook.protocol.real.CloudStatusBridge.fetch(applicationContext)
                if (status == null) {
                    out.appendText("FETCH null（会话失效或云端未就绪）\n")
                } else {
                    out.appendText("SOC=${status.soc} known=${status.isSocKnown} range=${status.rangeKm} totalKm=${status.totalKm}\n")
                    out.appendText("LOCKED=${status.isDoorLocked} known=${status.isDoorLockKnown} windows=${status.isWindowClosed} known=${status.isWindowKnown}\n")
                    out.appendText("TRUNK=${status.isTrunkOpen} CHARGING=${status.isCharging} AC=${status.isAcOn} temp=${status.inCarTemp}/${status.outCarTemp}\n")
                    out.appendText("POWER=${status.powerGear} ENGINE=${status.isEngineOn} ONLINE=${status.isOnline}\n")
                    out.appendText("TIRE=${status.tirePressure4.joinToString()} \n")
                    out.appendText("GEAR=${status.gear} SPEED=${status.speedKmh}\n")
                    val patch = com.dphonor.roadbook.protocol.real.CloudStatusBridge.toPatch(status)
                    out.appendText("PATCH ${patch.fields.size} fields\n")
                    patch.fields.forEach { (k, v) ->
                        out.appendText("  $k = ${v.value}\n")
                    }
                }
            }
            out.appendText("END\n")
        }, "cloud-probe").start()
    }
}
