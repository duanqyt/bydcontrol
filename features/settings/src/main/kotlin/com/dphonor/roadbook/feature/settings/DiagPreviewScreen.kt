package com.dphonor.roadbook.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.core.log.CommandLogProvider
import com.dphonor.roadbook.data.diag.DiagBundle
import com.dphonor.roadbook.data.diag.DiagInputs
import com.dphonor.roadbook.data.diag.DiagnosticExporter
import com.dphonor.roadbook.feature.ble.BleLiveController

/**
 * 诊断包预览页（ROADMAP E4）。
 *
 * 展示将导出的内容清单（设备/BLE/云通道/自动化/最近错误，均脱敏），
 * 用户确认后走剪贴板或 SAF 文件两条导出路；文件写入 app 外部缓存 diag/，
 * 7 天后启动时由 [DiagnosticExporter.cleanupExpired] 清理。
 */
@Composable
fun DiagPreviewScreen(
    ble: BleLiveController?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    val exporter = remember { DiagnosticExporter(context) }

    var bundle by remember { mutableStateOf<DiagBundle?>(null) }
    var json by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var pendingExport by remember { mutableStateOf(false) }

    val safLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: android.net.Uri? ->
        if (uri == null) {
            message = "已取消导出"
            return@rememberLauncherForActivityResult
        }
        val written = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
            } ?: error("无法打开目标文件")
        }
        message = written.fold(
            onSuccess = { "诊断包已写入所选文件" },
            onFailure = { "写入失败：${it.message}" },
        )
        pendingExport = false
    }

    // 采集：BLE 连接态/RSSI/最近日志 + 命令日志 + 自动化开关快照。
    LaunchedEffect(Unit) {
        val ui = ble?.ui?.value
        val automation = ble?.automation?.value
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }.getOrNull()
        val commandLog = CommandLogProvider.store.entries.value
        val collected = exporter.collect(
            DiagInputs(
                device = DiagBundle.DeviceInfo(
                    model = android.os.Build.MODEL ?: "-",
                    androidVersion = android.os.Build.VERSION.RELEASE ?: "-",
                    sdkInt = android.os.Build.VERSION.SDK_INT,
                    appVersion = version?.versionName ?: "-",
                    appVersionCode = if (android.os.Build.VERSION.SDK_INT >= 28) {
                        version?.longVersionCode ?: 0L
                    } else {
                        @Suppress("DEPRECATION")
                        version?.versionCode?.toLong() ?: 0L
                    },
                ),
                bleState = ui?.connStateRaw ?: "IDLE",
                rssiLast = ui?.rssi,
                rssiSamples = ble?.rssiTimeline?.value?.map { it.at to it.rssi } ?: emptyList(),
                operationLog = ui?.log?.map { "${it.at} ${it.text}" } ?: emptyList(),
                hasKey = ui?.hasKey == true,
                cloudState = "READY",
                // session 有效期掩码：无法从 UI 层直接读会话字段值（脱敏铁律），
                // 用「是否有授权钥匙」近似会话存在性；真实字段位图由服务层后续接入。
                cloudValidityMask = if (ui?.hasKey == true) {
                    DiagBundle.CloudDiag.MASK_SIGN or DiagBundle.CloudDiag.MASK_ENCRY or
                        DiagBundle.CloudDiag.MASK_IMEI
                } else {
                    0
                },
                automation = DiagBundle.AutomationDiag(
                    autoUnlock = automation?.approachUnlock == true,
                    autoLock = automation?.leaveLock == true,
                    cloudFallback = automation?.cloudFallback == true,
                    pausedUntil = automation?.pausedUntil ?: 0L,
                ),
                commandLog = commandLog,
                nowAt = System.currentTimeMillis(),
            ),
        )
        bundle = collected
        json = com.dphonor.roadbook.data.diag.DiagJson.toJson(collected)
        // 导出前顺带清理过期文件（预览即触发一次限期删除检查）。
        exporter.cleanupExpired()
    }

    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("导出诊断包", style = MaterialTheme.typography.titleLarge)
            Text(
                "以下内容脱敏后导出：DK / token / session / VIN / 车牌 / MAC 均不入包" +
                    "（MAC 仅保留后 4 位）。文件保存在应用私有缓存目录 diag/，7 天后自动清理。",
                style = MaterialTheme.typography.bodyMedium,
            )

            Section("设备信息") {
                InfoLine("型号", bundle?.device?.model ?: "…")
                InfoLine("Android", bundle?.device?.let { "${it.androidVersion} (API ${it.sdkInt})" } ?: "…")
                InfoLine("App 版本", bundle?.device?.let { "${it.appVersion} (${it.appVersionCode})" } ?: "…")
            }
            Section("BLE") {
                InfoLine("连接态", bundle?.ble?.state ?: "…")
                InfoLine("RSSI", bundle?.ble?.rssiLast?.toString() ?: "--")
                InfoLine("RSSI 样本数", bundle?.ble?.rssiSamples?.size?.toString() ?: "0")
                InfoLine("操作日志（最近 20）", bundle?.ble?.operationLog?.size?.toString() ?: "0")
                InfoLine("已授权钥匙", if (bundle?.ble?.hasKey == true) "是" else "否")
            }
            Section("云通道") {
                InfoLine("状态", bundle?.cloud?.state ?: "…")
                InfoLine(
                    "session 有效期掩码",
                    bundle?.cloud?.validityMask?.let { "0b${Integer.toBinaryString(it)}" } ?: "…",
                )
            }
            Section("自动化开关快照") {
                InfoLine("走近解锁", if (bundle?.automation?.autoUnlock == true) "开" else "关")
                InfoLine("离开锁车", if (bundle?.automation?.autoLock == true) "开" else "关")
                InfoLine("云端兜底", if (bundle?.automation?.cloudFallback == true) "开" else "关")
                InfoLine("临时下车截止", bundle?.automation?.pausedUntil?.toString() ?: "0")
            }
            Section("最近错误（≤5）") {
                val errors = bundle?.recentErrors.orEmpty()
                if (errors.isEmpty()) {
                    InfoLine("状态", "无")
                } else {
                    errors.forEach { err ->
                        InfoLine("${err.outcome}/${err.reasonCode ?: "-"}", err.message)
                    }
                }
            }

            if (message.isNotEmpty()) {
                Text(message, style = MaterialTheme.typography.bodyMedium)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = {
                        val text = json
                        clipboard?.setPrimaryClip(
                            ClipData.newPlainText("byd_diag", text),
                        )
                        message = "诊断已复制到剪贴板（${text.length} 字）"
                    },
                ) { Text("复制到剪贴板") }
                OutlinedButton(
                    onClick = {
                        pendingExport = true
                        safLauncher.launch("byd-diag-${System.currentTimeMillis()}.json")
                    },
                ) { Text("保存到文件（SAF）") }
            }
            OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) {
                Text("返回")
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(4.dp))
        content()
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Text(
        text = "$label：$value",
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.fillMaxWidth(),
    )
}
