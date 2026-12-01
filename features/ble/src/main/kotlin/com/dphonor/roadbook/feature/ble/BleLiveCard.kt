package com.dphonor.roadbook.feature.ble

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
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

    // 波形数据：RssiBus 快照 + 每 500ms 刷新一次重组。
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(500)
            tick++
        }
    }
    val points = remember(tick) { RssiBus.snapshotPoints() }
    val events = remember(tick) { RssiBus.snapshotEvents() }
    val judgment = remember(tick) { RssiBus.lastJudgment }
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
    val statusText = when (ui.connection) {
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

    // 空图提示：链路仍在（直连/连接中）等采样，否则说明采集已停。
    val collecting = ui.isReady || ui.isWorking ||
        RssiBus.lastConnState == "已直连" || RssiBus.lastConnState == "扫描中"
    val emptyWaveText = stringResource(
        if (collecting) R.string.ble_wave_waiting_sample else R.string.ble_wave_collect_stopped
    )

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
            // 标题行：蓝牙信号波形 + BLE · MAC
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.ble_wave_title),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (boundMac.isBlank()) {
                        stringResource(R.string.ble_wave_no_device)
                    } else {
                        stringResource(R.string.ble_wave_device, boundMac)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.link
                )
            }

            // 波形图
            WaveChart(
                points = points,
                events = events,
                enterDb = enterDb,
                leaveDb = leaveDb,
                windowMs = windowMs,
                viewEndShiftMs = viewEndShiftMs,
                now = now,
                emptyText = emptyWaveText,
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
                    .height(210.dp)
            )

            // 图例行
            LegendRow()

            // 手势提示
            Text(
                text = stringResource(R.string.ble_wave_gesture_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted
            )

            // 三栏状态条
            Surface(
                shape = MaterialTheme.shapes.small,
                color = colors.surfaceAlt
            ) {
                Row(modifier = Modifier.fillMaxWidth().padding(vertical = RoadbookTheme.Spacing.md)) {
                    StatusCell(
                        label = statusText,
                        modifier = Modifier.weight(1f)
                    )
                    VerticalDivider()
                    StatusCell(
                        label = if (ui.rssi == Int.MIN_VALUE) "--" else "${ui.rssi}",
                        isBlue = true,
                        modifier = Modifier.weight(1f)
                    )
                    VerticalDivider()
                    StatusCell(
                        label = judgment,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // 按钮行：重新连接（主）/ 停止采集（次）
            Row(horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)) {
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
                    label = if (ui.isWorking) stringResource(R.string.ble_action_stop_scan)
                    else stringResource(R.string.ble_action_scan),
                    onClick = { showScanSheet = true },
                    modifier = Modifier.weight(1f)
                )
            }

            if (ui.connection is BleState.Degraded) {
                QuietButton(
                    label = stringResource(R.string.ble_action_retry_auth),
                    danger = true,
                    onClick = { controller.retryAuth() },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
            ) {
                QuietButton(
                    label = stringResource(R.string.ble_action_import_key),
                    onClick = { showKeySheet = true },
                    modifier = Modifier.weight(1f)
                )
                QuietButton(
                    label = stringResource(R.string.ble_mac_action),
                    onClick = { showScanSheet = true },
                    modifier = Modifier.weight(1f)
                )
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

/** 图例行：采样点（淡蓝点）/ 判定曲线（蓝线）/ 进入阈值（绿线）/ 离开阈值（橙虚线）。 */
@Composable
private fun LegendRow() {
    val colors = RoadbookTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg)) {
        LegendItem(color = colors.chart2.copy(alpha = 0.45f), label = stringResource(R.string.ble_legend_sample), dashed = false, dot = true)
        LegendItem(color = colors.accent, label = stringResource(R.string.ble_legend_judged), dashed = false)
        LegendItem(color = colors.success, label = stringResource(R.string.ble_legend_enter), dashed = false)
        LegendItem(color = colors.funcTrunk, label = stringResource(R.string.ble_legend_leave), dashed = true)
    }
}

@Composable
private fun LegendItem(color: Color, label: String, dashed: Boolean, dot: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(modifier = Modifier.size(width = 16.dp, height = 4.dp)) {
            if (dot) {
                drawCircle(color = color, radius = size.minDimension / 2, center = Offset(size.width / 2, size.height / 2))
            } else {
                drawLine(
                    color = color,
                    start = Offset(0f, size.height / 2),
                    end = Offset(size.width, size.height / 2),
                    strokeWidth = 3f,
                    pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(6f, 4f)) else null,
                )
            }
        }
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = RoadbookTheme.colors.textSecondary)
    }
}

/** 三栏状态条的一栏：大字 + 居中。 */
@Composable
private fun StatusCell(label: String, modifier: Modifier = Modifier, isBlue: Boolean = false) {
    val colors = RoadbookTheme.colors
    Text(
        text = label,
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
        color = if (isBlue) colors.link else colors.text,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
    )
}

@Composable
private fun VerticalDivider() {
    val colors = RoadbookTheme.colors
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(28.dp)
            .padding(vertical = 2.dp)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawLine(color = colors.line, start = Offset(0f, 0f), end = Offset(0f, size.height), strokeWidth = 1f)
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
    val axisStyle = TextStyle(fontSize = 9.sp, color = colors.textMuted)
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

    // 阈值线 y 位置的命中判定需要图表几何；用 Box 包一层记下绘制区域。
    var chartTopPx by remember { mutableStateOf(0f) }
    var chartBottomPx by remember { mutableStateOf(0f) }
    val minRssi = -100f
    val maxRssi = -40f

    Canvas(
        modifier = modifier
            .pointerInput(Unit) {
                // 双击还原
                detectTapGestures(onDoubleTap = { onReset() })
            }
            .pointerInput(Unit) {
                // 双指缩放窗口（15s ~ 10min）
                detectTransformGestures { _, _, zoom, _ ->
                    if (zoom != 1f) {
                        val newWindow = (windowMsLatest / zoom).toLong()
                            .coerceIn(WINDOW_CHOICES.first(), WINDOW_CHOICES.last())
                        onWindowChange(newWindow)
                    }
                }
            }
            .pointerInput(Unit) {
                // 长按拖动：先判定目标（阈值线 / 平移），再拖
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
        val chartTop = 16.dp.toPx()
        val chartBottom = size.height - 18.dp.toPx()
        val chartLeft = 30.dp.toPx()
        val chartRight = size.width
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

        // 网格与纵轴标签：-100/-80/-60/-40
        listOf(-100, -80, -60, -40).forEach { level ->
            val y = rssiToY(level.toFloat())
            drawLine(color = colors.line, start = Offset(chartLeft, y), end = Offset(chartRight, y), strokeWidth = 1f)
            drawText(textMeasurer = textMeasurer, text = level.toString(), style = axisStyle, topLeft = Offset(0f, y - 8f))
        }
        // 横向网格（时间 4 等分）
        repeat(4) { i ->
            val x = chartLeft + chartWidth * (i + 1) / 5
            drawLine(color = colors.line.copy(alpha = 0.4f), start = Offset(x, chartTop), end = Offset(x, chartBottom), strokeWidth = 1f)
        }

        // 进入阈值：绿实线
        drawLine(
            color = colors.success,
            start = Offset(chartLeft, rssiToY(enterDb.toFloat())),
            end = Offset(chartRight, rssiToY(enterDb.toFloat())),
            strokeWidth = 2f,
        )
        // 离开阈值：橙虚线
        drawLine(
            color = colors.funcTrunk,
            start = Offset(chartLeft, rssiToY(leaveDb.toFloat())),
            end = Offset(chartRight, rssiToY(leaveDb.toFloat())),
            strokeWidth = 2f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f)),
        )

        // 空态：窗口内没有采样时在图中央给出提示（等待采样 / 采集已停止）。
        if (inView.isEmpty()) {
            val layout = textMeasurer.measure(
                AnnotatedString(emptyText),
                style = axisStyle.copy(fontSize = 11.sp),
            )
            drawText(
                layout,
                topLeft = Offset(
                    chartLeft + (chartWidth - layout.size.width) / 2f,
                    chartTop + (chartHeight - layout.size.height) / 2f,
                ),
            )
        }

        // 事件竖线
        events.filter { it.first in viewStart..viewEnd }.forEach { (ts, type) ->
            val x = timeToX(ts)
            val lineColor = when (type) {
                RssiBus.EVENT_UNLOCK -> colors.success
                RssiBus.EVENT_LOCK -> colors.funcTrunk
                RssiBus.EVENT_APPROACH -> colors.accent
                else -> colors.textMuted.copy(alpha = 0.5f)
            }
            drawLine(color = lineColor, start = Offset(x, chartTop), end = Offset(x, chartBottom), strokeWidth = 1.5f)
        }

        // 双线：原始（淡蓝）+ 判定（蓝）
        if (inView.size >= 2) {
            fun drawSeries(selector: (RssiBus.Pt) -> Int, color: Color, width: Float) {
                val path = Path()
                var started = false
                inView.forEach { pt ->
                    val x = timeToX(pt.ts)
                    val y = rssiToY(selector(pt).toFloat())
                    if (!started) { path.moveTo(x, y); started = true } else path.lineTo(x, y)
                }
                drawPath(path, color = color, style = Stroke(width))
            }
            drawSeries({ it.raw }, colors.chart2.copy(alpha = 0.4f), 2f)
            drawSeries({ it.judged }, colors.accent, 2.5f)
        }
        // 最新采样点（窗口内只有一个点时也能看到）
        inView.lastOrNull()?.let { last ->
            drawCircle(color = colors.accent, radius = 3.dp.toPx(), center = Offset(timeToX(last.ts), rssiToY(last.judged.toFloat())))
        }

        // 时间刻度：窗口起点/中点/终点
        listOf(viewStart, viewStart + windowMs / 2, viewEnd).forEach { ts ->
            drawText(textMeasurer = textMeasurer, text = timeFormatter.format(Date(ts)), style = axisStyle,
                topLeft = Offset(
                    (timeToX(ts) - 24f).coerceIn(chartLeft, chartRight - 48f),
                    chartBottom + 4f
                )
            )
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
                label = if (candidate.isByd) "BYD · ${candidate.name}" else candidate.name,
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
