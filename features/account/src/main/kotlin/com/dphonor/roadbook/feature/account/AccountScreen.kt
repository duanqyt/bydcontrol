package com.dphonor.roadbook.feature.account

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dphonor.roadbook.designsystem.components.actions.FilterChipRow
import com.dphonor.roadbook.designsystem.components.actions.PrimaryButton
import com.dphonor.roadbook.designsystem.components.actions.SectionHeader
import com.dphonor.roadbook.designsystem.components.actions.StatusPill
import com.dphonor.roadbook.designsystem.components.actions.StatusTone
import com.dphonor.roadbook.designsystem.components.feedback.BottomSheet
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.designsystem.theme.RoadbookTypeScale
import com.dphonor.roadbook.feature.ble.BleLiveController
import com.dphonor.roadbook.feature.ble.BleLogEntry
import kotlinx.coroutines.delay

private const val QrModuleCount = 25
private const val QrQuietModules = 2
private const val QrExpireMillis = 110_000L

/**
 * Account destination: real key status.
 *
 * Key state comes from [KeyProvisioningController]; the page reports whether a
 * key is provisioned on this device and lists real BLE operation logs.
 */
@Composable
fun AccountScreen(
    keyProvisioner: KeyProvisioningController? = null,
    ble: BleLiveController? = null,
) {
    var keyAuthorized by rememberSaveable { mutableStateOf(false) }
    var showScanSheet by rememberSaveable { mutableStateOf(false) }
    var showRemoveDialog by rememberSaveable { mutableStateOf(false) }

    val keyUi = keyProvisioner?.ui?.collectAsStateWithLifecycle()?.value
    val bleUi = ble?.ui?.collectAsStateWithLifecycle()?.value

    LaunchedEffect(keyProvisioner) {
        keyProvisioner?.refresh()
        if (keyProvisioner != null) keyAuthorized = keyProvisioner.ui.value.hasKey
    }
    LaunchedEffect(keyUi?.hasKey) {
        keyUi?.let { keyAuthorized = it.hasKey }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AccountContent(
            keyAuthorized = keyAuthorized,
            keyMasked = keyUi?.keyMasked.orEmpty(),
            boundMac = keyUi?.boundMac.orEmpty(),
            logs = bleUi?.log.orEmpty(),
            onScanKey = { showScanSheet = true },
            onRemoveKey = { showRemoveDialog = true }
        )

        if (showScanSheet) {
            if (keyProvisioner != null) {
                RealScanSheet(
                    controller = keyProvisioner,
                    onClose = {
                        keyProvisioner.reset()
                        showScanSheet = false
                    }
                )
            } else {
                AccountScanSheet(onClose = { showScanSheet = false })
            }
        }

        if (showRemoveDialog) {
            RemoveKeyDialog(
                onConfirm = {
                    keyProvisioner?.revoke()
                    keyAuthorized = false
                    showRemoveDialog = false
                },
                onDismiss = { showRemoveDialog = false }
            )
        }
    }
}

@Composable
private fun AccountContent(
    keyAuthorized: Boolean,
    keyMasked: String,
    boundMac: String,
    logs: List<BleLogEntry>,
    onScanKey: () -> Unit,
    onRemoveKey: () -> Unit
) {
    val colors = MaterialTheme.colorScheme

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = colors.background,
        contentColor = colors.onBackground
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = RoadbookTheme.Size.contentMaxWidth)
                    .fillMaxWidth()
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = RoadbookTheme.Spacing.lg)
                    .padding(
                        top = RoadbookTheme.Spacing.lg,
                        bottom = RoadbookTheme.Spacing.xxl
                    ),
                verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg)
            ) {
                AccountHeader()
                AccountKeyCard(
                    keyAuthorized = keyAuthorized,
                    keyMasked = keyMasked,
                    boundMac = boundMac,
                    onScanKey = onScanKey,
                    onRemoveKey = onRemoveKey
                )
                OperationLogCard(logs = logs)
            }
        }
    }
}

@Composable
private fun AccountHeader() {
    val colors = MaterialTheme.colorScheme

    Text(
        text = stringResource(R.string.account_page_title),
        modifier = Modifier.semantics { heading() },
        style = MaterialTheme.typography.displayMedium,
        color = colors.onBackground
    )
}

@Composable
private fun AccountCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = MaterialTheme.colorScheme

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, RoadbookTheme.colors.line),
        shadowElevation = RoadbookTheme.Elevation.card
    ) {
        Column(
            modifier = Modifier.padding(RoadbookTheme.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md),
            content = content
        )
    }
}

@Composable
private fun AccountKeyCard(
    keyAuthorized: Boolean,
    keyMasked: String,
    boundMac: String,
    onScanKey: () -> Unit,
    onRemoveKey: () -> Unit
) {
    val roadbookColors = RoadbookTheme.colors

    AccountCard {
        // 标题行：左上淡橙黄圆底锁图标 + 标题 20sp 粗，右侧灰状态胶囊
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconCircle(iconRes = com.dphonor.roadbook.designsystem.R.drawable.ic_lock)
            Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.md))
            Text(
                text = stringResource(R.string.account_key_section),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                color = roadbookColors.text,
                modifier = Modifier.weight(1f)
            )
            StatusPill(
                text = stringResource(
                    if (keyAuthorized) {
                        R.string.account_key_status_authorized
                    } else {
                        R.string.account_key_status_unauthorized
                    }
                ),
                tone = if (keyAuthorized) StatusTone.Success else StatusTone.Neutral
            )
        }
        if (keyMasked.isNotBlank()) {
            Text(
                text = "DK $keyMasked" + if (boundMac.isNotBlank()) " · 车机 $boundMac" else "",
                style = RoadbookTypeScale.mono,
                color = roadbookColors.textSecondary
            )
        }
        // 键值行：左标签灰，右值黑粗
        KeyValueRow(
            label = stringResource(R.string.account_key_family_label),
            value = stringResource(R.string.account_key_family_value)
        )
        KeyValueRow(
            label = stringResource(R.string.account_key_vehicle_label),
            value = if (boundMac.isNotBlank()) boundMac else stringResource(R.string.account_key_vehicle_value)
        )
        Text(
            text = stringResource(R.string.account_key_note),
            style = MaterialTheme.typography.bodySmall,
            color = roadbookColors.textMuted
        )
        // 黑色主按钮：扫码授权钥匙
        PrimaryButton(
            label = stringResource(R.string.account_key_scan),
            onClick = onScanKey
        )
        // 移除授权：灰字次要样式
        TextButton(
            onClick = onRemoveKey,
            enabled = keyAuthorized,
            modifier = Modifier
                .align(Alignment.End)
                .heightIn(min = RoadbookTheme.Size.touchMin),
            contentPadding = PaddingValues(horizontal = RoadbookTheme.Spacing.sm),
            colors = ButtonDefaults.textButtonColors(contentColor = roadbookColors.textSecondary)
        ) {
            Text(
                text = stringResource(R.string.account_key_remove),
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}

/** 淡橙黄圆底图标：ic 放 40dp 淡黄圆底（#FBF0DC）中，对齐 qinl 钥匙授权卡。 */
@Composable
private fun IconCircle(
    @androidx.annotation.DrawableRes iconRes: Int,
    modifier: Modifier = Modifier
) {
    val roadbookColors = RoadbookTheme.colors
    Box(
        modifier = modifier
            .size(40.dp)
            .background(roadbookColors.iconDecor, CircleShape)
            .padding(8.dp),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            modifier = Modifier.size(RoadbookTheme.Size.iconLg),
            tint = roadbookColors.text
        )
    }
}

/** 键值行：左标签灰，右值黑粗。 */
@Composable
private fun KeyValueRow(label: String, value: String) {
    val roadbookColors = RoadbookTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = RoadbookTheme.Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = roadbookColors.textMuted
        )
        Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
        Text(
            text = value,
            style = RoadbookTypeScale.bodyStrong,
            color = roadbookColors.text
        )
    }
}

@Composable
private fun OperationLogCard(logs: List<BleLogEntry> = emptyList()) {
    val roadbookColors = RoadbookTheme.colors
    // 日志过滤状态：全部 / 蓝牙 / 云端 / 未执行
    var selectedFilter by rememberSaveable { mutableStateOf("全部") }

    val filteredLogs = remember(logs, selectedFilter) {
        when (selectedFilter) {
            "未执行" -> logs.filter { it.error }
            "蓝牙" -> logs.filter { it.text.contains("蓝牙") }
            "云端" -> logs.filter { it.text.contains("云端") }
            else -> logs
        }
    }

    AccountCard {
        // 标题行：淡橙黄圆底日志图标 + 标题，右侧灰胶囊「最近 200 条」
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconCircle(iconRes = R.drawable.ic_log)
            Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.md))
            Text(
                text = stringResource(R.string.account_log_section),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                color = roadbookColors.text,
                modifier = Modifier.weight(1f)
            )
            StatusPill(
                text = stringResource(R.string.account_log_pill),
                tone = StatusTone.Neutral
            )
        }
        Text(
            text = stringResource(R.string.account_log_note),
            style = MaterialTheme.typography.bodySmall,
            color = roadbookColors.textMuted
        )
        FilterChipRow(
            options = listOf("全部", "蓝牙", "云端", "未执行"),
            selected = selectedFilter,
            onSelect = { selectedFilter = it }
        )
        Column(modifier = Modifier.fillMaxWidth()) {
            if (filteredLogs.isNotEmpty()) {
                filteredLogs.take(8).forEachIndexed { index, entry ->
                    if (index > 0) HorizontalDivider(color = roadbookColors.line)
                    RealLogRow(entry = entry)
                }
            } else {
                Text(
                    text = "暂无真实操作记录",
                    style = MaterialTheme.typography.bodySmall,
                    color = roadbookColors.textMuted,
                    modifier = Modifier.padding(vertical = RoadbookTheme.Spacing.md)
                )
            }
        }
    }
}

@Composable
private fun RealLogRow(entry: BleLogEntry) {
    val roadbookColors = RoadbookTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = RoadbookTheme.Spacing.sm)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = entry.at,
            style = RoadbookTypeScale.mono,
            color = roadbookColors.textMuted
        )
        Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.md))
        Text(
            text = entry.text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (entry.error) roadbookColors.danger else roadbookColors.textSecondary,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun RealScanSheet(
    controller: KeyProvisioningController,
    onClose: () -> Unit,
) {
    val ui by controller.ui.collectAsStateWithLifecycle()
    val qr = remember(ui.payload) { ui.payload?.let { renderQr(it) } }
    val colors = RoadbookTheme.colors

    LaunchedEffect(Unit) { controller.start() }

    // WAITING 态超过 110s 未确认：二维码过期，自动切 ERROR 提示重新出码。
    LaunchedEffect(ui.stage) {
        if (ui.stage != QrStage.WAITING) return@LaunchedEffect
        delay(QrExpireMillis)
        controller.expireQr()
    }

    BottomSheet(
        title = "扫码授权车钥匙",
        onClose = onClose,
        closeLabel = stringResource(R.string.account_close)
    ) {
        Text(
            text = "用比亚迪官方 App 扫描下方二维码，并在手机上点「确认」。授权成功后钥匙会自动写入本机。",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary
        )
        Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.lg))

        when (ui.stage) {
            QrStage.PREPARING -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp))
                    Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.sm))
                    Text(text = ui.message.ifBlank { "正在准备加密通道…" })
                }
            }

            QrStage.WAITING -> {
                if (qr != null) {
                    Image(
                        bitmap = qr,
                        contentDescription = "车钥匙授权二维码",
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .size(220.dp),
                        contentScale = ContentScale.Fit
                    )
                }
                Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.sm))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.sm))
                    Text(
                        text = ui.message.ifBlank { "等待官方 App 确认…" },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted
                    )
                }
            }

            QrStage.SUCCESS -> {
                Text(
                    text = "钥匙已授权",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.success
                )
                Text(
                    text = "DK ${ui.keyMasked}" +
                        if (ui.boundMac.isNotBlank()) " · 车机 ${ui.boundMac}" else "",
                    style = RoadbookTypeScale.mono,
                    color = colors.textSecondary
                )
                Text(
                    text = "回到「蓝牙」页切到真实模式，点「连接车辆」即可。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMuted
                )
            }

            QrStage.ERROR -> {
                Text(
                    text = ui.message.ifBlank { "扫码授权失败" },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.danger
                )
                PrimaryButton(
                    label = "重新出码",
                    onClick = { controller.retry() }
                )
            }

            QrStage.IDLE -> Unit
        }

        Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.lg))
        PrimaryButton(
            label = stringResource(R.string.account_close),
            onClick = onClose
        )
    }
}

@Composable
private fun AccountScanSheet(onClose: () -> Unit) {
    val roadbookColors = RoadbookTheme.colors

    BottomSheet(
        title = stringResource(R.string.account_scan_sheet_title),
        onClose = onClose,
        closeLabel = stringResource(R.string.account_close)
    ) {
        Text(
            text = stringResource(R.string.account_scan_intro),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.lg))
        DemoQrSquare(
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .size(200.dp)
        )
        Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.sm))
        Text(
            text = stringResource(R.string.account_qr_caption),
            modifier = Modifier.align(Alignment.CenterHorizontally),
            style = MaterialTheme.typography.bodySmall,
            color = roadbookColors.textMuted
        )
        Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.xl))
        SectionHeader(title = stringResource(R.string.account_scan_steps_title))
        Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.sm))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = roadbookColors.surfaceAlt,
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            Column(
                modifier = Modifier.padding(RoadbookTheme.Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
            ) {
                ScanStep(
                    number = 1,
                    text = stringResource(R.string.account_scan_step_1)
                )
                ScanStep(
                    number = 2,
                    text = stringResource(R.string.account_scan_step_2)
                )
                ScanStep(
                    number = 3,
                    text = stringResource(R.string.account_scan_step_3)
                )
            }
        }
        Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.xl))
        PrimaryButton(
            label = stringResource(R.string.account_close),
            onClick = onClose
        )
    }
}

@Composable
private fun ScanStep(number: Int, text: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md),
        verticalAlignment = Alignment.Top
    ) {
        Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer
        ) {
            Text(
                text = number.toString(),
                modifier = Modifier.padding(
                    horizontal = RoadbookTheme.Spacing.sm,
                    vertical = RoadbookTheme.Spacing.xs
                ),
                style = MaterialTheme.typography.labelLarge
            )
        }
        Text(
            text = text,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun DemoQrSquare(modifier: Modifier = Modifier) {
    val foreground = MaterialTheme.colorScheme.onSurface
    val background = MaterialTheme.colorScheme.surface
    val borderColor = RoadbookTheme.colors.line
    val description = stringResource(R.string.account_qr_description)

    Surface(
        modifier = modifier.semantics { contentDescription = description },
        shape = MaterialTheme.shapes.medium,
        color = background,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val modulesWithQuietZone = QrModuleCount + QrQuietModules * 2
            val cell = size.minDimension / modulesWithQuietZone
            val qrExtent = cell * QrModuleCount
            val qrOrigin = Offset(
                x = (size.width - qrExtent) / 2f,
                y = (size.height - qrExtent) / 2f
            )

            drawRect(color = background)

            for (row in 0 until QrModuleCount) {
                for (column in 0 until QrModuleCount) {
                    if (
                        !isFinderOrAlignmentArea(row, column) &&
                        isDemoQrModule(row, column)
                    ) {
                        drawRect(
                            color = foreground,
                            topLeft = Offset(
                                x = qrOrigin.x + column * cell,
                                y = qrOrigin.y + row * cell
                            ),
                            size = Size(cell, cell)
                        )
                    }
                }
            }

            drawQrFinder(
                origin = qrOrigin,
                cell = cell,
                column = 0,
                row = 0,
                foreground = foreground,
                background = background
            )
            drawQrFinder(
                origin = qrOrigin,
                cell = cell,
                column = QrModuleCount - 7,
                row = 0,
                foreground = foreground,
                background = background
            )
            drawQrFinder(
                origin = qrOrigin,
                cell = cell,
                column = 0,
                row = QrModuleCount - 7,
                foreground = foreground,
                background = background
            )
            drawQrAlignment(
                origin = qrOrigin,
                cell = cell,
                column = QrModuleCount - 7,
                row = QrModuleCount - 7,
                foreground = foreground,
                background = background
            )
        }
    }
}

private fun isFinderOrAlignmentArea(row: Int, column: Int): Boolean {
    val topLeftFinder = row < 8 && column < 8
    val topRightFinder = row < 8 && column >= QrModuleCount - 8
    val bottomLeftFinder = row >= QrModuleCount - 8 && column < 8
    val bottomRightAlignment = row in 16..22 && column in 16..22
    return topLeftFinder || topRightFinder || bottomLeftFinder || bottomRightAlignment
}

private fun isDemoQrModule(row: Int, column: Int): Boolean {
    val mixed = row * 37 + column * 19 + row * column * 7 + (row xor column) * 11 + 17
    return mixed % 13 < 6
}

private fun DrawScope.drawQrFinder(
    origin: Offset,
    cell: Float,
    column: Int,
    row: Int,
    foreground: Color,
    background: Color
) {
    val topLeft = Offset(
        x = origin.x + column * cell,
        y = origin.y + row * cell
    )
    drawRect(
        color = foreground,
        topLeft = topLeft,
        size = Size(cell * 7f, cell * 7f)
    )
    drawRect(
        color = background,
        topLeft = Offset(x = topLeft.x + cell, y = topLeft.y + cell),
        size = Size(cell * 5f, cell * 5f)
    )
    drawRect(
        color = foreground,
        topLeft = Offset(x = topLeft.x + cell * 2f, y = topLeft.y + cell * 2f),
        size = Size(cell * 3f, cell * 3f)
    )
}

private fun DrawScope.drawQrAlignment(
    origin: Offset,
    cell: Float,
    column: Int,
    row: Int,
    foreground: Color,
    background: Color
) {
    val topLeft = Offset(
        x = origin.x + column * cell,
        y = origin.y + row * cell
    )
    drawRect(
        color = foreground,
        topLeft = topLeft,
        size = Size(cell * 5f, cell * 5f)
    )
    drawRect(
        color = background,
        topLeft = Offset(x = topLeft.x + cell, y = topLeft.y + cell),
        size = Size(cell * 3f, cell * 3f)
    )
    drawRect(
        color = foreground,
        topLeft = Offset(x = topLeft.x + cell * 2f, y = topLeft.y + cell * 2f),
        size = Size(cell, cell)
    )
}

@Composable
private fun RemoveKeyDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(text = stringResource(R.string.account_remove_dialog_title))
        },
        text = {
            Text(text = stringResource(R.string.account_remove_dialog_message))
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                )
            ) {
                Text(text = stringResource(R.string.account_remove_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(R.string.account_dialog_cancel))
            }
        }
    )
}

@Preview(name = "Account · Light", showBackground = true, widthDp = 390, heightDp = 1400)
@Composable
private fun AccountScreenLightPreview() {
    RoadbookTheme(darkTheme = false) {
        AccountScreen()
    }
}

@Preview(name = "Account · Dark", showBackground = true, widthDp = 390, heightDp = 1400)
@Composable
private fun AccountScreenDarkPreview() {
    RoadbookTheme(darkTheme = true) {
        AccountScreen()
    }
}
