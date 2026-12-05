package com.dphonor.roadbook.feature.ble

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dphonor.roadbook.core.protocol.BleState
import com.dphonor.roadbook.core.runtime.presence.RssiBus
import com.dphonor.roadbook.designsystem.components.actions.PrimaryButton
import com.dphonor.roadbook.designsystem.components.actions.QuietButton
import com.dphonor.roadbook.designsystem.components.actions.StatusPill
import com.dphonor.roadbook.designsystem.components.actions.StatusTone
import com.dphonor.roadbook.designsystem.components.feedback.BottomSheet
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.protocol.real.LegacyBleCoordinator
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 对齐官方版 BLE3 面板的时间窗口刻度（ms）。 */
private val WINDOW_CHOICES = listOf(15_000L, 30_000L, 60_000L, 120_000L, 300_000L, 600_000L)

/**
 * 真实 BLE 直连卡片：蓝牙信号波形面板（对齐官方版 BLE3）。
 *
 * 完整结构：
 * - 标题行：蓝牙信号波形 + 右侧「BLE · MAC」
 * - 波形图：坐标网格 + dBm 刻度 + 时间刻度 + 双线（原始采样淡蓝 / 判定曲线蓝）+
 *   绿实线进入阈值 / 橙虚线离开阈值 + 事件竖线；支持双指缩放窗口、单指拖历史、双击还原、
 *   长按阈值线拖动改阈值。
 * - 图例行：采样点 / 判定曲线 / 进入阈值 / 离开阈值。
 * - 手势提示文字。
 * - 三栏状态条：连接状态 / 信号 dBm / 最近判定。
 * - 按钮行：重新连接（主）/ 停止采集（次）。
 * - 操作日志。
 */
@Composable
fun BleLiveCard(
    controller: BleLiveController,
    modifier: Modifier = Modifier,
    onLockConfirmed: ((Long) -> Unit)? = null,
) {
    val ui by controller.ui.collectAsStateWithLifecycle()
    val boundMac by controller.boundMac.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var showKeySheet by remember { mutableStateOf(false) }
    var showScanSheet by remember { mutableStateOf(false) }
    var logExpanded by remember { mutableStateOf(false) }

    // 波形数据：RssiBus 快照 + 每 500ms 刷新一次重组。
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(500)
            tick++
        }
    }
    val bus = remember(tick) { RssiBus.uiSnapshot() }
    val points = bus.points
    val events = bus.events
    // 时间轴右端跟随的真实时钟：随同一个 500ms tick 推进，无新采样时刻度也不冻结。
    val now = remember(tick) { System.currentTimeMillis() }

    // 阈值（长按拖动 / 参数区可调；写 guard prefs，服务端同步）。
    // 唯一事实源是 controller.automation（AutomationSettings），本地仅拖动期间暂存。
    val automation by controller.automation.collectAsStateWithLifecycle()
    var enterDb by remember { mutableStateOf(automation.enterThreshold) }
    var leaveDb by remember { mutableStateOf(automation.leaveThreshold) }
    var thresholdDirty by remember { mutableStateOf(false) }
    LaunchedEffect(automation) {
        enterDb = automation.enterThreshold
        leaveDb = automation.leaveThreshold
    }

    // 窗口缩放（15s ~ 10min）与历史拖动偏移。
    var windowMs by remember { mutableLongStateOf(120_000L) }
    var viewEndShiftMs by remember { mutableLongStateOf(0L) }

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
    // 一份快照派生全部展示值：连接/信号/在场/动作同一时刻取，避免三格互相矛盾。
    val panel = remember(ui, bus, now) {
        buildPanel(ui, bus, now, context)
    }
    val emptyWaveText = stringResource(R.string.ble_wave_no_sample)
    val windowEmptyText = stringResource(R.string.ble_wave_no_data_window)
    // 链路已断开且没有新样本时，不把旧曲线留在图上冒充实时。
    val visiblePoints = if (
        ui.isReady || ui.isWorking ||
        (bus.lastSampleAt > 0L && now - bus.lastSampleAt <= FRESH_TICK_MS)
    ) {
        points
    } else {
        emptyList()
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(RoadbookTheme.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
        ) {
            // 标题行：标题 + 连接状态胶囊；MAC 作为副标题，可点更换。
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.ble_wave_title),
                        style = MaterialTheme.typography.titleLarge
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { showScanSheet = true }
                    ) {
                        Text(
                            text = if (boundMac.isBlank()) {
                                stringResource(R.string.ble_wave_no_device)
                            } else {
                                stringResource(R.string.ble_wave_device, boundMac)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = colors.link,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (boundMac.isNotBlank()) {
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.ble_wave_change_mac),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.link
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.md))
                StatusPill(text = panel.connectionLabel, tone = panel.connectionTone)
            }

            // 波形图
            WaveChart(
                points = visiblePoints,
                events = events,
                enterDb = enterDb,
                leaveDb = leaveDb,
                windowMs = windowMs,
                viewEndShiftMs = viewEndShiftMs,
                now = now,
                emptyText = emptyWaveText,
                windowEmptyText = windowEmptyText,
                onWindowChange = { windowMs = it },
                onViewShiftChange = { viewEndShiftMs = it },
                onEnterDrag = {
                    enterDb = it.coerceIn(leaveDb + 4, -40)
                    thresholdDirty = true
                },
                onLeaveDrag = {
                    leaveDb = it.coerceIn(-100, enterDb - 4)
                    thresholdDirty = true
                },
                onThresholdCommit = {
                    // 拖动结束即落盘；失败时回读 automation 复位阈值线。
                    if (thresholdDirty) {
                        thresholdDirty = false
                        val current = controller.automation.value
                        if (enterDb != current.enterThreshold || leaveDb != current.leaveThreshold) {
                            if (!controller.setThresholds(enterDb, leaveDb)) {
                                enterDb = current.enterThreshold
                                leaveDb = current.leaveThreshold
                            }
                        }
                    }
                },
                onReset = {
                    windowMs = 120_000L
                    viewEndShiftMs = 0L
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
            )

            // 图例：2×2，360dp 下不再把“离开阈值”挤成竖排。
            LegendRow()

            // 手势提示压成一行，不再和状态区抢注意力。
            Text(
                text = stringResource(R.string.ble_wave_gesture_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // 三格状态：每格都有标题，值只来自同一份快照。
            Surface(
                shape = MaterialTheme.shapes.small,
                color = colors.surfaceAlt
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = RoadbookTheme.Spacing.md),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MetricCell(
                        label = stringResource(R.string.ble_metric_signal),
                        value = panel.signalText,
                        highlight = true,
                        modifier = Modifier.weight(1f)
                    )
                    VerticalDivider()
                    MetricCell(
                        label = stringResource(R.string.ble_metric_presence),
                        value = panel.presenceText,
                        modifier = Modifier.weight(1f)
                    )
                    VerticalDivider()
                    MetricCell(
                        label = stringResource(R.string.ble_metric_action),
                        value = panel.actionText,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (panel.hintText.isNotBlank()) {
                Text(
                    text = panel.hintText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (panel.hintWarning) colors.warning else colors.textSecondary
                )
            }

            // 第一排：连接主操作 + 扫描；两个按钮同高 56dp。
            Row(horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)) {
                PrimaryButton(
                    label = stringResource(
                        if (ui.isReady) R.string.ble_action_disconnect
                        else R.string.ble_action_reconnect
                    ),
                    onClick = {
                        if (ui.isReady) controller.disconnect() else connectWithPermission()
                    },
                    modifier = Modifier.weight(1f)
                )
                QuietButton(
                    label = stringResource(R.string.ble_action_scan),
                    onClick = { showScanSheet = true },
                    modifier = Modifier.weight(1f),
                    height = 56.dp
                )
            }

            if (ui.connection is BleState.Degraded) {
                QuietButton(
                    label = stringResource(R.string.ble_action_retry_auth),
                    danger = true,
                    onClick = { controller.retryAuth() },
                    modifier = Modifier.fillMaxWidth(),
                    height = 56.dp
                )
            }

            // 第二排：钥匙相关的次级操作；不再重复“绑定车机”。
            Row(horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)) {
                QuietButton(
                    label = stringResource(R.string.ble_action_import_key),
                    onClick = { showKeySheet = true },
                    modifier = Modifier.weight(1f)
                )
                QuietButton(
                    label = stringResource(R.string.ble_action_clear_key),
                    enabled = ui.hasKey,
                    onClick = { controller.clearKey() },
                    modifier = Modifier.weight(1f)
                )
            }

            Text(
                text = if (ui.hasKey) {
                    stringResource(R.string.ble_key_ready, ui.keyMasked, ui.keyNumber)
                } else {
                    stringResource(R.string.ble_key_none)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (ui.hasKey) colors.textSecondary else colors.warning
            )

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

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.ble_log_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                if (ui.log.size > 3) {
                    Text(
                        text = stringResource(
                            if (logExpanded) R.string.ble_log_collapse else R.string.ble_log_expand
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.link,
                        modifier = Modifier.clickable { logExpanded = !logExpanded }
                    )
                }
            }
            if (ui.log.isEmpty()) {
                Text(
                    text = stringResource(R.string.ble_log_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted
                )
            } else {
                ui.log.take(if (logExpanded) 20 else 3).forEach { entry ->
                    Row(verticalAlignment = Alignment.Top) {
                        Text(
                            text = entry.at,
                            style = TextStyle(fontSize = 11.sp, fontFeatureSettings = "tnum"),
                            color = colors.textMuted
                        )
                        Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.md))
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

/** 采样超过 3 秒没有新值，就不再展示旧 RSSI，避免“待连接 + -30”。 */
private const val FRESH_SAMPLE_MS = 3_000L

/** 守护 tick 超过 5 秒未更新，在场/动作结论视为过期。 */
private const val FRESH_TICK_MS = 5_000L

/** 波形卡一次派生的全部展示值。 */
private data class PanelUi(
    val connectionLabel: String,
    val connectionTone: StatusTone,
    val signalText: String,
    val presenceText: String,
    val actionText: String,
    val hintText: String,
    val hintWarning: Boolean,
)

/**
 * 把连接态、RSSI 新鲜度、在场/决策合成一份展示模型。
 *
 * 三条硬规则：
 * 1. 只有链路 Ready 且采样在 [FRESH_SAMPLE_MS] 内，才显示 dBm；
 * 2. 只有守护 tick 在 [FRESH_TICK_MS] 内，才显示在场/动作；
 * 3. 内部诊断原因只映射成人话，映射不到就不展示，绝不把 raw/judged 直接塞进 UI。
 */
private fun buildPanel(
    ui: BleLiveUi,
    bus: RssiBus.UiSnapshot,
    now: Long,
    context: Context,
): PanelUi {
    val ready = ui.connection is BleState.Ready
    val connecting = ui.connection is BleState.Connecting ||
        ui.connection is BleState.Authenticating ||
        ui.connection is BleState.Scanning
    val degraded = ui.connection is BleState.Degraded
    val rssiValue = if (ui.rssi != Int.MIN_VALUE) ui.rssi else bus.lastRawDbm
    val hasSample = ready && bus.lastSampleAt > 0L
    val sampleFresh = hasSample &&
        rssiValue != Int.MIN_VALUE &&
        now - bus.lastSampleAt <= FRESH_SAMPLE_MS
    val tickFresh = bus.lastTickAt > 0L && now - bus.lastTickAt <= FRESH_TICK_MS
    val valuesFresh = sampleFresh && tickFresh

    val connectionLabel: String
    val connectionTone: StatusTone
    when {
        degraded -> {
            connectionLabel = context.getString(R.string.ble_state_degraded)
            connectionTone = StatusTone.Danger
        }
        ready && hasSample && !sampleFresh -> {
            connectionLabel = context.getString(R.string.ble_state_stale)
            connectionTone = StatusTone.Warning
        }
        ready -> {
            connectionLabel = context.getString(R.string.ble_state_ready)
            connectionTone = StatusTone.Success
        }
        connecting -> {
            connectionLabel = context.getString(R.string.ble_state_connecting)
            connectionTone = StatusTone.Info
        }
        else -> {
            connectionLabel = context.getString(R.string.ble_state_idle)
            connectionTone = StatusTone.Neutral
        }
    }

    val signalText = if (sampleFresh) {
        context.getString(R.string.ble_rssi_value, rssiValue)
    } else {
        context.getString(R.string.ble_value_none)
    }
    val presenceText = if (valuesFresh) {
        zoneLabel(bus.lastZone, context)
    } else {
        context.getString(R.string.ble_value_none)
    }
    val blocked = valuesFresh && bus.lastBlockReason.isNotBlank()
    val actionText = when {
        !valuesFresh -> context.getString(R.string.ble_value_none)
        blocked -> context.getString(R.string.ble_action_blocked)
        else -> actionLabel(bus.lastDecision, context)
    }

    val hint = when {
        degraded -> context.getString(R.string.ble_help_degraded)
        ready && !hasSample -> context.getString(R.string.ble_wave_waiting_sample)
        ready && hasSample && !sampleFresh -> context.getString(
            R.string.ble_help_stale,
            ((now - bus.lastSampleAt).coerceAtLeast(0L) / 1000L).toInt()
        )
        connecting -> context.getString(R.string.ble_help_connecting)
        ready && sampleFresh && !tickFresh -> context.getString(R.string.ble_help_tick_stale)
        !ready && bus.lastSampleAt > 0L -> context.getString(R.string.ble_help_collect_stopped)
        !ready -> context.getString(R.string.ble_help_connect)
        else -> ""
    }
    val reason = if (valuesFresh) humanReason(bus.lastJudgment, context) else ""
    val paused = bus.lastDecision.equals("PAUSED", ignoreCase = true)
    val hintText = when {
        paused && reason.isNotBlank() -> reason
        blocked && reason.isNotBlank() -> reason
        blocked -> context.getString(R.string.ble_reason_blocked)
        reason.isNotBlank() && presenceText == context.getString(R.string.ble_zone_unknown) -> reason
        hint.isNotBlank() -> hint
        else -> ""
    }

    return PanelUi(
        connectionLabel = connectionLabel,
        connectionTone = connectionTone,
        signalText = signalText,
        presenceText = presenceText,
        actionText = actionText,
        hintText = hintText,
        hintWarning = degraded || (ready && hasSample && !sampleFresh) || blocked,
    )
}

private fun zoneLabel(zone: String, context: Context): String = when (zone.uppercase(Locale.ROOT)) {
    "IN_CAR" -> context.getString(R.string.ble_zone_in_car)
    "LEAVING" -> context.getString(R.string.ble_zone_leaving)
    "OUTSIDE" -> context.getString(R.string.ble_zone_outside)
    "UNKNOWN" -> context.getString(R.string.ble_zone_unknown)
    else -> context.getString(R.string.ble_value_none)
}

private fun actionLabel(decision: String, context: Context): String = when (decision.uppercase(Locale.ROOT)) {
    "UNLOCK" -> context.getString(R.string.ble_action_unlocked)
    "LOCK" -> context.getString(R.string.ble_action_locked)
    "CLOUD_LOCK" -> context.getString(R.string.ble_action_cloud_lock)
    "LOCK_RECHECK" -> context.getString(R.string.ble_action_recheck)
    "LOCK_CLOSE_WINDOWS" -> context.getString(R.string.ble_action_close_windows)
    "LOCK_FLAMEOUT" -> context.getString(R.string.ble_action_flameout)
    "PAUSED" -> context.getString(R.string.ble_action_paused)
    else -> context.getString(R.string.ble_value_none)
}

/** 只把已知的内部原因翻成人话；未知原因返回空串，交给通用提示。 */
private fun humanReason(reason: String, context: Context): String {
    val raw = reason.trim()
    return when {
        raw.contains("judged未知") -> context.getString(R.string.ble_reason_unknown)
        raw.contains("尖峰门") -> context.getString(R.string.ble_reason_spike)
        raw.contains("运动门拦截") -> context.getString(R.string.ble_reason_motion_block)
        raw.contains("融合") || raw.contains("证据") -> context.getString(R.string.ble_reason_insufficient)
        raw.contains("充电") -> context.getString(R.string.ble_reason_charging)
        raw.contains("洗车") -> context.getString(R.string.ble_reason_wash)
        raw.contains("临时暂停") -> context.getString(R.string.ble_reason_temp_pause)
        raw.contains("暂停") -> context.getString(R.string.ble_reason_paused)
        else -> ""
    }
}

/** 图例行：2×2 排布，避免 360dp 下最后一项被挤成竖排。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LegendRow() {
    val colors = RoadbookTheme.colors
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        maxItemsInEachRow = 2,
        horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xl),
        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
    ) {
        LegendItem(color = colors.chart2.copy(alpha = 0.55f), label = stringResource(R.string.ble_legend_sample), dashed = false, dot = true)
        LegendItem(color = colors.accent, label = stringResource(R.string.ble_legend_judged), dashed = false)
        LegendItem(color = colors.success, label = stringResource(R.string.ble_legend_enter), dashed = false)
        LegendItem(color = colors.funcTrunk, label = stringResource(R.string.ble_legend_leave), dashed = true)
    }
}

@Composable
private fun LegendItem(color: Color, label: String, dashed: Boolean, dot: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(modifier = Modifier.size(width = 20.dp, height = 8.dp)) {
            if (dot) {
                drawCircle(color = color, radius = 3.dp.toPx(), center = Offset(size.width / 2, size.height / 2))
            } else {
                drawLine(
                    color = color,
                    start = Offset(0f, size.height / 2),
                    end = Offset(size.width, size.height / 2),
                    strokeWidth = 2.dp.toPx(),
                    pathEffect = if (dashed) {
                        PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
                    } else {
                        null
                    },
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = RoadbookTheme.colors.textSecondary,
            maxLines = 1
        )
    }
}

/** 三格状态条的一格：小标题 + 粗体值。 */
@Composable
private fun MetricCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    highlight: Boolean = false,
) {
    val colors = RoadbookTheme.colors
    Column(
        modifier = modifier.padding(horizontal = RoadbookTheme.Spacing.xs),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMuted,
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = if (highlight) colors.link else colors.text,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun VerticalDivider() {
    val colors = RoadbookTheme.colors
    Box(modifier = Modifier.width(1.dp).height(40.dp)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawLine(
                color = colors.line,
                start = Offset(0f, 0f),
                end = Offset(0f, size.height),
                strokeWidth = 1.dp.toPx()
            )
        }
    }
}

/**
 * 蓝牙信号波形图（对齐官方版）：
 * 网格 + dBm 刻度（-40/-60/-80/-100）+ 时间刻度 + 双线 + 阈值线 + 事件竖线。
 * 手势：双指缩放窗口（15s~10min）、单指水平拖看历史、双击还原、长按阈值线上下拖改阈值。
 */
@Composable
private fun WaveChart(
    points: List<RssiBus.Pt>,
    events: List<Pair<Long, String>>,
    enterDb: Int,
    leaveDb: Int,
    windowMs: Long,
    viewEndShiftMs: Long,
    now: Long,
    emptyText: String,
    windowEmptyText: String,
    onWindowChange: (Long) -> Unit,
    onViewShiftChange: (Long) -> Unit,
    onEnterDrag: (Int) -> Unit,
    onLeaveDrag: (Int) -> Unit,
    onThresholdCommit: () -> Unit = {},
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RoadbookTheme.colors
    val textMeasurer = rememberTextMeasurer()
    // 11sp + 70% 正文色：比原 9sp/textMuted 更易读，浅色下对比度也够。
    val axisStyle = TextStyle(
        fontSize = 11.sp,
        color = colors.text.copy(alpha = 0.70f),
        fontWeight = FontWeight.Medium,
        fontFeatureSettings = "tnum",
    )
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.CHINA) }

    // 手势状态：长按拖动目标（进入/离开阈值线）。
    var dragTarget by remember { mutableStateOf<String?>(null) }

    // 手势 lambda 里读到的最新值：pointerInput 不随阈值/窗口变化重启，
    // 否则拖动过程中每次 onDrag 改阈值都会取消手势、拿不到 onDragEnd（松手不落盘）。
    val enterDbLatest by rememberUpdatedState(enterDb)
    val leaveDbLatest by rememberUpdatedState(leaveDb)
    val windowMsLatest by rememberUpdatedState(windowMs)
    val viewEndShiftLatest by rememberUpdatedState(viewEndShiftMs)

    // 视窗结束时刻：未拖动历史时跟随当前时钟（无新采样也持续前进），
    // 拖动历史时锚在最后采样点减去拖动偏移。
    val lastTs = points.lastOrNull()?.ts ?: 0L
    val anchorTs = if (lastTs > 0L) lastTs else now
    val viewEnd = if (viewEndShiftMs == 0L) maxOf(anchorTs, now) else anchorTs - viewEndShiftMs
    val viewStart = viewEnd - windowMs

    // 阈值线 y 位置的命中判定需要图表几何；在绘制时写回。
    var chartTopPx by remember { mutableStateOf(0f) }
    var chartBottomPx by remember { mutableStateOf(0f) }
    val minRssi = -100f
    val maxRssi = -40f

    Canvas(
        modifier = modifier
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { onReset() })
            }
            .pointerInput(Unit) {
                detectTransformGestures { _, _, zoom, _ ->
                    if (zoom != 1f) {
                        val newWindow = (windowMsLatest / zoom).toLong()
                            .coerceIn(WINDOW_CHOICES.first(), WINDOW_CHOICES.last())
                        onWindowChange(newWindow)
                    }
                }
            }
            .pointerInput(Unit) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { offset ->
                        val span = (chartBottomPx - chartTopPx).coerceAtLeast(1f)
                        val rssiAt = (chartBottomPx - offset.y) / span * (maxRssi - minRssi) + minRssi
                        dragTarget = when {
                            kotlin.math.abs(rssiAt - enterDbLatest) < 4f -> "enter"
                            kotlin.math.abs(rssiAt - leaveDbLatest) < 4f -> "leave"
                            else -> "pan"
                        }
                    },
                    onDragEnd = {
                        dragTarget = null
                        onThresholdCommit()
                    },
                    onDragCancel = { dragTarget = null },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        val span = (chartBottomPx - chartTopPx).coerceAtLeast(1f)
                        when (dragTarget) {
                            "enter" -> onEnterDrag(
                                ((chartBottomPx - change.position.y) / span * (maxRssi - minRssi) + minRssi).toInt()
                            )
                            "leave" -> onLeaveDrag(
                                ((chartBottomPx - change.position.y) / span * (maxRssi - minRssi) + minRssi).toInt()
                            )
                            else -> onViewShiftChange(
                                (viewEndShiftLatest + dragAmount.x * windowMsLatest / size.width).toLong().coerceAtLeast(0)
                            )
                        }
                    }
                )
            }
    ) {
        val chartTop = 20.dp.toPx()
        val chartBottom = size.height - 30.dp.toPx()
        val chartLeft = 42.dp.toPx()
        val chartRight = size.width - 12.dp.toPx()
        val chartWidth = chartRight - chartLeft
        val chartHeight = chartBottom - chartTop
        chartTopPx = chartTop
        chartBottomPx = chartBottom
        if (chartWidth <= 0f || chartHeight <= 0f) return@Canvas

        fun rssiToY(rssi: Float): Float =
            chartBottom - ((rssi - minRssi) / (maxRssi - minRssi)).coerceIn(0f, 1f) * chartHeight
        fun timeToX(at: Long): Float =
            chartLeft + ((at - viewStart).toFloat() / windowMs).coerceIn(0f, 1f) * chartWidth

        val inView = points.filter { it.ts in viewStart..viewEnd }
        val gridW = 1.dp.toPx()

        // 横向网格 + 纵轴标签：-100/-80/-60/-40
        listOf(-100, -80, -60, -40).forEach { level ->
            val y = rssiToY(level.toFloat())
            drawLine(
                color = colors.line,
                start = Offset(chartLeft, y),
                end = Offset(chartRight, y),
                strokeWidth = gridW
            )
            val layout = textMeasurer.measure(level.toString(), axisStyle)
            drawText(
                layout,
                topLeft = Offset(
                    0f,
                    (y - layout.size.height / 2f).coerceIn(0f, chartBottom - layout.size.height)
                )
            )
        }
        // 纵向网格（时间 4 等分）
        repeat(4) { i ->
            val x = chartLeft + chartWidth * (i + 1) / 5
            drawLine(
                color = colors.line.copy(alpha = 0.45f),
                start = Offset(x, chartTop),
                end = Offset(x, chartBottom),
                strokeWidth = gridW
            )
        }

        // 阈值位置先算好，稍后画在数据线之上，避免被判定曲线盖住。
        val enterY = rssiToY(enterDb.toFloat())
        val leaveY = rssiToY(leaveDb.toFloat())
        val thresholdW = 2.dp.toPx()

        // 空态分三种：完全没有采样 / 当前历史窗口没有采样 / 有采样不提示。
        val placeholder = when {
            points.isEmpty() -> emptyText
            inView.isEmpty() -> windowEmptyText
            else -> null
        }
        if (placeholder != null) {
            val layout = textMeasurer.measure(
                AnnotatedString(placeholder),
                style = axisStyle.copy(fontSize = 12.sp, color = colors.textSecondary),
            )
            drawText(
                layout,
                topLeft = Offset(
                    chartLeft + (chartWidth - layout.size.width) / 2f,
                    chartTop + (chartHeight - layout.size.height) / 2f,
                ),
            )
        }

        // 事件竖线：1dp，低于数据线，不抢主曲线。
        events.filter { it.first in viewStart..viewEnd }.forEach { (ts, type) ->
            val x = timeToX(ts)
            val lineColor = when (type) {
                RssiBus.EVENT_UNLOCK -> colors.success
                RssiBus.EVENT_LOCK -> colors.funcTrunk
                RssiBus.EVENT_APPROACH -> colors.accent
                else -> colors.textMuted.copy(alpha = 0.5f)
            }
            drawLine(
                color = lineColor,
                start = Offset(x, chartTop),
                end = Offset(x, chartBottom),
                strokeWidth = 1.dp.toPx()
            )
        }

        // 双线：原始（灰蓝）+ 判定（品牌色）；先画原始，判定压在上面。
        if (inView.size >= 2) {
            fun drawSeries(selector: (RssiBus.Pt) -> Int, color: Color, width: Float) {
                val path = Path()
                var started = false
                inView.forEach { pt ->
                    val x = timeToX(pt.ts)
                    val y = rssiToY(selector(pt).toFloat())
                    if (!started) {
                        path.moveTo(x, y)
                        started = true
                    } else {
                        path.lineTo(x, y)
                    }
                }
                drawPath(path, color = color, style = Stroke(width))
            }
            drawSeries({ it.raw }, colors.chart2.copy(alpha = 0.60f), 2.dp.toPx())
            drawSeries({ it.judged }, colors.accent, 3.dp.toPx())
        }

        // 阈值画在数据线之上：进入绿实线 / 离开橙虚线，始终可见。
        drawLine(
            color = colors.success,
            start = Offset(chartLeft, enterY),
            end = Offset(chartRight, enterY),
            strokeWidth = thresholdW
        )
        drawLine(
            color = colors.funcTrunk,
            start = Offset(chartLeft, leaveY),
            end = Offset(chartRight, leaveY),
            strokeWidth = thresholdW,
            pathEffect = PathEffect.dashPathEffect(
                floatArrayOf(5.dp.toPx(), 4.dp.toPx())
            )
        )

        // 最新采样点：白底光圈 + 品牌色圆点，单点窗口也能看见。
        inView.lastOrNull()?.let { last ->
            val center = Offset(timeToX(last.ts), rssiToY(last.judged.toFloat()))
            drawCircle(color = colors.surface, radius = 5.dp.toPx(), center = center)
            drawCircle(color = colors.accent, radius = 3.dp.toPx(), center = center)
        }

        // 阈值端点标签：进入在上、离开在下，两个阈值接近时也不会叠在一起。
        fun drawThresholdTag(y: Float, text: String, color: Color, above: Boolean) {
            val layout = textMeasurer.measure(
                AnnotatedString(text),
                style = axisStyle.copy(fontSize = 10.sp, color = color, fontWeight = FontWeight.SemiBold)
            )
            val padH = 4.dp.toPx()
            val padV = 2.dp.toPx()
            val w = layout.size.width + padH * 2
            val h = layout.size.height + padV * 2
            val left = chartRight - w - 2.dp.toPx()
            val top = if (above) {
                (y - h - 2.dp.toPx()).coerceIn(chartTop, chartBottom - h)
            } else {
                (y + 2.dp.toPx()).coerceIn(chartTop, chartBottom - h)
            }
            drawRoundRect(
                color = colors.surface.copy(alpha = 0.94f),
                topLeft = Offset(left, top),
                size = Size(w, h),
                cornerRadius = CornerRadius(4.dp.toPx())
            )
            drawText(layout, topLeft = Offset(left + padH, top + padV))
        }
        drawThresholdTag(enterY, enterDb.toString(), colors.success, above = true)
        drawThresholdTag(leaveY, leaveDb.toString(), colors.funcTrunk, above = false)

        // 时间刻度：起点左对齐、终点右对齐，标签宽度实测后钳制，不再被裁。
        val times = listOf(viewStart, viewStart + windowMs / 2, viewEnd)
        times.forEachIndexed { index, ts ->
            val layout = textMeasurer.measure(timeFormatter.format(Date(ts)), axisStyle)
            val x = when (index) {
                0 -> chartLeft
                2 -> chartRight - layout.size.width
                else -> timeToX(ts) - layout.size.width / 2f
            }.coerceIn(chartLeft, chartRight - layout.size.width)
            drawText(layout, topLeft = Offset(x, chartBottom + 6.dp.toPx()))
        }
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
            QuietButton(
                label = if (candidate.isByd) {
                    stringResource(R.string.ble_scan_candidate_byd, candidate.name)
                } else {
                    candidate.name
                },
                onClick = { onPick(candidate.mac) },
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = "${candidate.mac} · ${candidate.rssi} dBm",
                style = MaterialTheme.typography.bodySmall,
                color = RoadbookTheme.colors.textMuted,
                modifier = Modifier.padding(bottom = RoadbookTheme.Spacing.xs)
            )
        }
        QuietButton(
            label = stringResource(R.string.ble_scan_rescan),
            onClick = { round += 1 },
            enabled = !scanning,
            modifier = Modifier.fillMaxWidth()
        )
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
        PrimaryButton(
            label = stringResource(R.string.ble_common_confirm),
            onClick = { onConfirm(dk, keyNo) },
            enabled = dk.length >= 16
        )
    }
}
