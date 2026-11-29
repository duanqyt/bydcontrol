package com.dphonor.roadbook.feature.account

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dphonor.roadbook.designsystem.components.actions.SectionHeader
import com.dphonor.roadbook.designsystem.components.actions.StatusPill
import com.dphonor.roadbook.designsystem.components.actions.StatusTone
import com.dphonor.roadbook.designsystem.components.actions.ValueTile
import com.dphonor.roadbook.designsystem.components.feedback.BottomSheet
import com.dphonor.roadbook.designsystem.components.feedback.ResultRibbon
import com.dphonor.roadbook.designsystem.components.feedback.ResultRibbonTone
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.designsystem.theme.RoadbookTypeScale
import com.dphonor.roadbook.feature.ble.BleLiveController
import com.dphonor.roadbook.feature.ble.BleLogEntry
import kotlinx.coroutines.delay

private const val IdleProgress = -1
private const val StepDelayMillis = 450L
private const val QrModuleCount = 25
private const val QrQuietModules = 2

private enum class DemoAccountCheck(@StringRes val labelRes: Int) {
    ACCOUNT(R.string.account_test_step_account),
    IDENTITY(R.string.account_test_step_identity),
    VIN(R.string.account_test_step_vin),
    BLE_KEY(R.string.account_test_step_ble_key)
}

private enum class CheckVisualState {
    Pending,
    Running,
    Passed
}

private data class DemoLogEntry(
    @StringRes val timeRes: Int,
    @StringRes val actionRes: Int,
    @StringRes val channelRes: Int,
    @StringRes val resultRes: Int
)

private val DemoOperationLogs = listOf(
    DemoLogEntry(
        timeRes = R.string.account_log_time_unlock,
        actionRes = R.string.account_log_action_unlock,
        channelRes = R.string.account_log_channel_ble,
        resultRes = R.string.account_log_result_success
    ),
    DemoLogEntry(
        timeRes = R.string.account_log_time_lock,
        actionRes = R.string.account_log_action_lock,
        channelRes = R.string.account_log_channel_ble,
        resultRes = R.string.account_log_result_success
    ),
    DemoLogEntry(
        timeRes = R.string.account_log_time_vehicle,
        actionRes = R.string.account_log_action_vehicle,
        channelRes = R.string.account_log_channel_cloud,
        resultRes = R.string.account_log_result_success
    )
)

/**
 * Account destination: demo key status, credential test fields and a short
 * local operation log. The screen owns only local demo state and never talks
 * to BLE, cloud or a real account.
 */
@Composable
fun AccountScreen(
    keyProvisioner: KeyProvisioningController? = null,
    ble: BleLiveController? = null,
) {
    var keyAuthorized by rememberSaveable { mutableStateOf(true) }
    var showScanSheet by rememberSaveable { mutableStateOf(false) }
    var showRemoveDialog by rememberSaveable { mutableStateOf(false) }
    var accountId by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var testRun by rememberSaveable { mutableIntStateOf(0) }
    var passedChecks by rememberSaveable { mutableIntStateOf(IdleProgress) }

    val keyUi = keyProvisioner?.ui?.collectAsStateWithLifecycle()?.value
    val bleUi = ble?.ui?.collectAsStateWithLifecycle()?.value

    LaunchedEffect(keyProvisioner) {
        keyProvisioner?.refresh()
        if (keyProvisioner != null) keyAuthorized = keyProvisioner.ui.value.hasKey
    }
    LaunchedEffect(keyUi?.hasKey) {
        keyUi?.let { keyAuthorized = it.hasKey }
    }

    val totalChecks = DemoAccountCheck.entries.size

    LaunchedEffect(testRun) {
        if (testRun == 0) return@LaunchedEffect
        passedChecks = 0
        DemoAccountCheck.entries.forEachIndexed { index, _ ->
            delay(StepDelayMillis)
            passedChecks = index + 1
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AccountContent(
            keyAuthorized = keyAuthorized,
            keyMasked = keyUi?.keyMasked.orEmpty(),
            boundMac = keyUi?.boundMac.orEmpty(),
            logs = bleUi?.log.orEmpty(),
            accountId = accountId,
            onAccountIdChange = { accountId = it },
            password = password,
            onPasswordChange = { password = it },
            pin = pin,
            onPinChange = { candidate ->
                if (candidate.length <= 6 && candidate.all(Char::isDigit)) {
                    pin = candidate
                }
            },
            passedChecks = passedChecks,
            onScanKey = { showScanSheet = true },
            onRemoveKey = { showRemoveDialog = true },
            onSaveAndTest = {
                if (passedChecks !in 0 until totalChecks) {
                    passedChecks = 0
                    testRun += 1
                }
            }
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
    accountId: String,
    onAccountIdChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    pin: String,
    onPinChange: (String) -> Unit,
    passedChecks: Int,
    onScanKey: () -> Unit,
    onRemoveKey: () -> Unit,
    onSaveAndTest: () -> Unit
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
                AccountLoginCard(
                    accountId = accountId,
                    onAccountIdChange = onAccountIdChange,
                    password = password,
                    onPasswordChange = onPasswordChange,
                    pin = pin,
                    onPinChange = onPinChange,
                    passedChecks = passedChecks,
                    onSaveAndTest = onSaveAndTest
                )
                OperationLogCard(logs = logs)
            }
        }
    }
}

@Composable
private fun AccountHeader() {
    val colors = MaterialTheme.colorScheme

    Column(verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)) {
        StatusPill(
            text = stringResource(R.string.account_demo_notice),
            tone = StatusTone.Warning
        )
        Text(
            text = stringResource(R.string.account_page_title),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.displayMedium,
            color = colors.onBackground
        )
    }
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
    val colors = MaterialTheme.colorScheme
    val roadbookColors = RoadbookTheme.colors

    AccountCard {
        SectionHeader(title = stringResource(R.string.account_key_section))
        StatusPill(
            text = stringResource(
                if (keyAuthorized) {
                    R.string.account_key_status_authorized
                } else {
                    R.string.account_key_status_unauthorized
                }
            ),
            tone = if (keyAuthorized) StatusTone.Success else StatusTone.Warning
        )
        if (keyMasked.isNotBlank()) {
            Text(
                text = "DK $keyMasked" + if (boundMac.isNotBlank()) " · 车机 $boundMac" else "",
                style = RoadbookTypeScale.mono,
                color = roadbookColors.textSecondary
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
        ) {
            ValueTile(
                label = stringResource(R.string.account_key_family_label),
                value = stringResource(R.string.account_key_family_value),
                modifier = Modifier.weight(0.8f)
            )
            ValueTile(
                label = stringResource(R.string.account_key_vehicle_label),
                value = stringResource(R.string.account_key_vehicle_value),
                modifier = Modifier.weight(1.6f)
            )
        }
        Text(
            text = stringResource(R.string.account_key_note),
            style = MaterialTheme.typography.bodySmall,
            color = roadbookColors.textMuted
        )
        Button(
            onClick = onScanKey,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = RoadbookTheme.Size.touchMin)
        ) {
            Text(
                text = stringResource(R.string.account_key_scan),
                style = MaterialTheme.typography.labelLarge
            )
        }
        TextButton(
            onClick = onRemoveKey,
            enabled = keyAuthorized,
            modifier = Modifier
                .align(Alignment.End)
                .heightIn(min = RoadbookTheme.Size.touchMin),
            colors = ButtonDefaults.textButtonColors(contentColor = colors.error)
        ) {
            Text(
                text = stringResource(R.string.account_key_remove),
                style = MaterialTheme.typography.labelLarge
            )
        }
    }
}

@Composable
private fun AccountLoginCard(
    accountId: String,
    onAccountIdChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    pin: String,
    onPinChange: (String) -> Unit,
    passedChecks: Int,
    onSaveAndTest: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val totalChecks = DemoAccountCheck.entries.size
    val running = passedChecks in 0 until totalChecks

    AccountCard {
        SectionHeader(title = stringResource(R.string.account_login_section))
        Text(
            text = stringResource(R.string.account_login_note),
            style = MaterialTheme.typography.bodySmall,
            color = RoadbookTheme.colors.textMuted
        )
        OutlinedTextField(
            value = accountId,
            onValueChange = onAccountIdChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.account_identifier_label)) },
            placeholder = { Text(stringResource(R.string.account_identifier_placeholder)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Next
            )
        )
        OutlinedTextField(
            value = password,
            onValueChange = onPasswordChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.account_password_label)) },
            placeholder = { Text(stringResource(R.string.account_password_placeholder)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Next
            )
        )
        OutlinedTextField(
            value = pin,
            onValueChange = onPinChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.account_pin_label)) },
            placeholder = { Text(stringResource(R.string.account_pin_placeholder)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.NumberPassword,
                imeAction = ImeAction.Done
            )
        )
        OutlinedButton(
            onClick = onSaveAndTest,
            enabled = !running,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = RoadbookTheme.Size.touchMin)
        ) {
            Text(
                text = stringResource(
                    if (running) R.string.account_test_running else R.string.account_save_test
                ),
                style = MaterialTheme.typography.labelLarge
            )
        }
        if (passedChecks >= 0) {
            AccountTestProgress(passedChecks = passedChecks)
        }
        if (passedChecks >= totalChecks) {
            ResultRibbon(
                text = stringResource(R.string.account_test_complete, totalChecks),
                tone = ResultRibbonTone.Success
            )
        }
    }
}

@Composable
private fun AccountTestProgress(passedChecks: Int) {
    val colors = MaterialTheme.colorScheme
    val roadbookColors = RoadbookTheme.colors
    val totalChecks = DemoAccountCheck.entries.size
    val completed = passedChecks.coerceIn(0, totalChecks)
    val running = completed < totalChecks

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
    ) {
        Text(
            text = stringResource(
                R.string.account_test_progress,
                completed,
                totalChecks
            ),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.onSurface
        )
        LinearProgressIndicator(
            progress = { completed.toFloat() / totalChecks.toFloat() },
            modifier = Modifier.fillMaxWidth(),
            color = colors.primary,
            trackColor = roadbookColors.surfaceSunken
        )
        DemoAccountCheck.entries.forEachIndexed { index, check ->
            val visualState = when {
                index < completed -> CheckVisualState.Passed
                index == completed && running -> CheckVisualState.Running
                else -> CheckVisualState.Pending
            }
            AccountCheckRow(
                label = stringResource(check.labelRes),
                visualState = visualState
            )
        }
    }
}

@Composable
private fun AccountCheckRow(
    label: String,
    visualState: CheckVisualState
) {
    val roadbookColors = RoadbookTheme.colors

    val statusText = stringResource(
        when (visualState) {
            CheckVisualState.Passed -> R.string.account_test_status_passed
            CheckVisualState.Running -> R.string.account_test_status_running
            CheckVisualState.Pending -> R.string.account_test_status_pending
        }
    )
    val statusColor = when (visualState) {
        CheckVisualState.Passed -> roadbookColors.success
        CheckVisualState.Running -> MaterialTheme.colorScheme.primary
        CheckVisualState.Pending -> roadbookColors.textMuted
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(RoadbookTheme.Size.iconMd),
            contentAlignment = Alignment.Center
        ) {
            when (visualState) {
                CheckVisualState.Passed -> Box(
                    modifier = Modifier
                        .size(RoadbookTheme.Spacing.sm)
                        .background(roadbookColors.success, CircleShape)
                        .clearAndSetSemantics {}
                )

                CheckVisualState.Running -> CircularProgressIndicator(
                    modifier = Modifier
                        .fillMaxSize()
                        .clearAndSetSemantics {},
                    color = MaterialTheme.colorScheme.primary,
                    strokeWidth = 2.dp
                )

                CheckVisualState.Pending -> Box(
                    modifier = Modifier
                        .size(RoadbookTheme.Spacing.sm)
                        .background(roadbookColors.lineStrong, CircleShape)
                        .clearAndSetSemantics {}
                )
            }
        }
        Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.sm))
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = statusText,
            style = MaterialTheme.typography.bodySmall,
            color = statusColor
        )
    }
}

@Composable
private fun OperationLogCard(logs: List<BleLogEntry> = emptyList()) {
    val roadbookColors = RoadbookTheme.colors

    AccountCard {
        SectionHeader(title = stringResource(R.string.account_log_section))
        Text(
            text = stringResource(R.string.account_log_note),
            style = MaterialTheme.typography.bodySmall,
            color = roadbookColors.textMuted
        )
        Column(modifier = Modifier.fillMaxWidth()) {
            if (logs.isNotEmpty()) {
                logs.take(8).forEachIndexed { index, entry ->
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
private fun OperationLogRow(entry: DemoLogEntry) {
    val colors = MaterialTheme.colorScheme
    val roadbookColors = RoadbookTheme.colors

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = RoadbookTheme.Spacing.md)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = stringResource(entry.timeRes),
            style = RoadbookTypeScale.mono,
            color = roadbookColors.textMuted
        )
        Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.md))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xs)
        ) {
            Text(
                text = stringResource(entry.actionRes),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.onSurface
            )
            Text(
                text = stringResource(entry.channelRes),
                style = MaterialTheme.typography.bodySmall,
                color = roadbookColors.textMuted
            )
        }
        Text(
            text = stringResource(entry.resultRes),
            style = MaterialTheme.typography.labelLarge,
            color = roadbookColors.success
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
                Button(
                    onClick = { controller.retry() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = RoadbookTheme.Size.touchMin)
                ) {
                    Text(text = "重新出码")
                }
            }

            QrStage.IDLE -> Unit
        }

        Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.lg))
        OutlinedButton(
            onClick = onClose,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = RoadbookTheme.Size.touchMin)
        ) {
            Text(text = stringResource(R.string.account_close))
        }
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
        Button(
            onClick = onClose,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = RoadbookTheme.Size.touchMin)
        ) {
            Text(
                text = stringResource(R.string.account_close),
                style = MaterialTheme.typography.labelLarge
            )
        }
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
