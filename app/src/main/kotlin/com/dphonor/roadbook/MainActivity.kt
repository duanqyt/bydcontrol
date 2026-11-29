package com.dphonor.roadbook

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.dphonor.bydguard.watch.WatchQrService
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.shell.AppShell
import com.dphonor.roadbook.shell.AppTab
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

        setContent {
            RoadbookTheme {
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
}
