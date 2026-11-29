package com.dphonor.roadbook.feature.ble

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.protocol.BleState
import com.dphonor.roadbook.designsystem.components.actions.StatusPill
import com.dphonor.roadbook.designsystem.components.actions.StatusTone
import com.dphonor.roadbook.designsystem.components.feedback.BottomSheet
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.protocol.real.LegacyBleCoordinator

/**
 * 真实 BLE 直连卡片：连接、钥匙导入、六个高频遥控动作与操作日志。
 *
 * @param onLockConfirmed 锁车链 Confirmed 后触发，传入动作下发时刻（毫秒），
 *   供调用方做云端锁车复核；传 null 时跳过复核。
 */
@Composable
fun BleLiveCard(
    controller: BleLiveController,
    modifier: Modifier = Modifier,
    onLockConfirmed: ((Long) -> Unit)? = null,
) {
    val ui by controller.ui.collectAsStateWithLifecycle()
    val boundMac by controller.boundMac.collectAsStateWithLifecycle()
    val rssiHistory by controller.rssiHistory.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showKeySheet by remember { mutableStateOf(false) }
    var showScanSheet by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants.values.any { it }) controller.connect()
    }

    fun connectWithPermission() {
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            )
        }
        val missing = needed.filter {
            context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) controller.connect() else permissionLauncher.launch(missing.toTypedArray())
    }

    val colors = RoadbookTheme.colors
    val statusText = when (val s = ui.connection) {
        is BleState.Ready -> stringResource(R.string.ble_state_ready)
        is BleState.Connecting, is BleState.Authenticating, is BleState.Scanning ->
            stringResource(R.string.ble_state_connecting)
        is BleState.Degraded -> stringResource(R.string.ble_state_degraded)
        else -> stringResource(R.string.ble_state_idle)
    }
    val statusTone = when (ui.connection) {
        is BleState.Ready -> StatusTone.Success
        is BleState.Connecting, is BleState.Authenticating, is BleState.Scanning -> StatusTone.Info
        is BleState.Degraded -> StatusTone.Danger
        else -> StatusTone.Neutral
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, colors.line)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(RoadbookTheme.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.ble_real_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                StatusPill(text = statusText, tone = statusTone)
            }

            Text(
                text = if (ui.hasKey) {
                    stringResource(R.string.ble_key_ready, ui.keyMasked, ui.keyNumber)
                } else {
                    stringResource(R.string.ble_key_none)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (ui.hasKey) colors.textSecondary else colors.warning
            )

            Text(
                text = if (boundMac.isBlank()) {
                    stringResource(R.string.ble_mac_none)
                } else {
                    stringResource(R.string.ble_mac_ready, boundMac)
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (boundMac.isBlank()) colors.textMuted else colors.textSecondary
            )

            Row(horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)) {
                Button(
                    onClick = {
                        if (ui.isReady) controller.disconnect() else connectWithPermission()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = RoadbookTheme.Size.touchMin)
                ) {
                    Text(
                        text = stringResource(
                            if (ui.isReady) R.string.ble_action_disconnect
                            else R.string.ble_action_connect
                        )
                    )
                }
                OutlinedButton(
                    onClick = { showKeySheet = true },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = RoadbookTheme.Size.touchMin)
                ) {
                    Text(text = stringResource(R.string.ble_action_import_key))
                }
            }

            if (ui.connection is BleState.Degraded) {
                OutlinedButton(
                    onClick = { controller.retryAuth() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = RoadbookTheme.Size.touchMin)
                ) {
                    Text(text = stringResource(R.string.ble_action_retry_auth))
                }
            }

            OutlinedButton(
                onClick = { showScanSheet = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = RoadbookTheme.Size.touchMin)
            ) {
                Text(text = stringResource(R.string.ble_action_scan))
            }

            OutlinedButton(
                onClick = { controller.lockChain(onLockConfirmed) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = RoadbookTheme.Size.touchMin)
            ) {
                Text(text = "锁车并关窗")
            }

            Row(horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)) {
                ActionButton(stringResource(R.string.ble_action_unlock), Modifier.weight(1f)) {
                    controller.run(ActionId.UNLOCK, "解锁")
                }
                ActionButton(stringResource(R.string.ble_action_lock), Modifier.weight(1f)) {
                    controller.run(ActionId.LOCK, "锁车")
                }
                ActionButton(stringResource(R.string.ble_action_trunk), Modifier.weight(1f)) {
                    controller.run(ActionId.TRUNK_OPEN, "开后备箱")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)) {
                ActionButton(stringResource(R.string.ble_action_flash), Modifier.weight(1f)) {
                    controller.run(ActionId.FLASH, "闪灯")
                }
                ActionButton(stringResource(R.string.ble_action_find), Modifier.weight(1f)) {
                    controller.run(ActionId.FIND, "寻车")
                }
                ActionButton(stringResource(R.string.ble_action_ac_on), Modifier.weight(1f)) {
                    controller.run(ActionId.AC_ON, "开空调")
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)) {
                ActionButton("关后备箱", Modifier.weight(1f)) {
                    controller.run(ActionId.TRUNK_CLOSE, "关后备箱")
                }
                ActionButton("关车窗", Modifier.weight(1f)) {
                    controller.run(ActionId.WINDOWS_CLOSE, "关车窗")
                }
            }

            if (ui.rssi != Int.MIN_VALUE) {
                Text(
                    text = stringResource(R.string.ble_rssi_value, ui.rssi),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textMuted
                )
                RssiSparkline(values = rssiHistory, modifier = Modifier.fillMaxWidth())
            }
            ui.busyAction?.let { busy ->
                Text(
                    text = busy,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.accent
                )
            }
            if (ui.authDetail.isNotBlank()) {
                Text(
                    text = ui.authDetail,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Text(
                text = stringResource(R.string.ble_log_title),
                style = MaterialTheme.typography.titleMedium
            )
            if (ui.log.isEmpty()) {
                Text(
                    text = stringResource(R.string.ble_log_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted
                )
            } else {
                ui.log.take(5).forEach { entry ->
                    Row {
                        Text(
                            text = entry.at,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted
                        )
                        Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
                        Text(
                            text = entry.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (entry.error) colors.danger else colors.textSecondary
                        )
                    }
                }
            }
        }
    }

    if (showKeySheet) {
        KeyImportSheet(
            onClose = { showKeySheet = false },
            onConfirm = { dk, keyNo ->
                if (controller.importKey(dk, keyNo)) showKeySheet = false
            }
        )
    }

    if (showScanSheet) {
        ScanVehicleSheet(
            controller = controller,
            onClose = { showScanSheet = false },
            onPick = { mac ->
                controller.bindMac(mac)
                showScanSheet = false
            }
        )
    }
}

@Composable
private fun RssiSparkline(values: List<Int>, modifier: Modifier = Modifier) {
    val color = RoadbookTheme.colors.accent
    Canvas(modifier = modifier.height(48.dp)) {
        if (values.size < 2) return@Canvas
        val min = -100f
        val max = -40f
        val step = size.width / (values.size - 1)
        var previous: Offset? = null
        values.forEachIndexed { index, value ->
            val ratio = ((value - min) / (max - min)).coerceIn(0f, 1f)
            val point = Offset(index * step, size.height * (1f - ratio))
            previous?.let { start ->
                drawLine(color = color, start = start, end = point, strokeWidth = 3f)
            }
            previous = point
        }
    }
}

@Composable
private fun ActionButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = RoadbookTheme.Size.touchMin)
    ) {
        Text(text = label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
private fun ScanVehicleSheet(
    controller: BleLiveController,
    onClose: () -> Unit,
    onPick: (String) -> Unit,
) {
    var candidates by remember {
        mutableStateOf<List<LegacyBleCoordinator.BleCandidate>>(emptyList())
    }
    var scanning by remember { mutableStateOf(true) }
    var round by remember { mutableStateOf(0) }

    LaunchedEffect(round) {
        scanning = true
        candidates = controller.scanVehicles()
        scanning = false
    }

    BottomSheet(
        title = stringResource(R.string.ble_scan_title),
        onClose = onClose,
        closeLabel = stringResource(R.string.ble_common_cancel)
    ) {
        Text(
            text = stringResource(R.string.ble_scan_hint),
            style = MaterialTheme.typography.bodySmall,
            color = RoadbookTheme.colors.textMuted
        )
        if (scanning) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(modifier = Modifier.width(20.dp))
                Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
                Text(text = stringResource(R.string.ble_scan_running))
            }
        } else if (candidates.isEmpty()) {
            Text(text = stringResource(R.string.ble_scan_empty))
        }
        candidates.forEach { candidate ->
            OutlinedButton(
                onClick = { onPick(candidate.mac) },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = RoadbookTheme.Size.touchMin)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = if (candidate.isByd) "BYD · ${candidate.name}" else candidate.name,
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        text = "${candidate.mac} · ${candidate.rssi} dBm",
                        style = MaterialTheme.typography.bodySmall,
                        color = RoadbookTheme.colors.textMuted
                    )
                }
            }
        }
        OutlinedButton(
            onClick = { round += 1 },
            enabled = !scanning,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = RoadbookTheme.Size.touchMin)
        ) {
            Text(text = stringResource(R.string.ble_scan_rescan))
        }
    }
}

@Composable
private fun KeyImportSheet(
    onClose: () -> Unit,
    onConfirm: (String, String) -> Unit,
) {
    var dk by remember { mutableStateOf("") }
    var keyNo by remember { mutableStateOf("0") }

    BottomSheet(
        title = stringResource(R.string.ble_key_dialog_title),
        onClose = onClose,
        closeLabel = stringResource(R.string.ble_common_cancel)
    ) {
        Text(
            text = stringResource(R.string.ble_key_dialog_note),
            style = MaterialTheme.typography.bodySmall,
            color = RoadbookTheme.colors.textMuted
        )
        OutlinedTextField(
            value = dk,
            onValueChange = { dk = it.trim() },
            label = { Text(stringResource(R.string.ble_key_dialog_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = keyNo,
            onValueChange = { keyNo = it.filter(Char::isDigit).take(3) },
            label = { Text(stringResource(R.string.ble_key_no_hint)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = { onConfirm(dk, keyNo) },
            enabled = dk.length >= 16,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = RoadbookTheme.Size.touchMin)
        ) {
            Text(text = stringResource(R.string.ble_common_confirm))
        }
    }
}
