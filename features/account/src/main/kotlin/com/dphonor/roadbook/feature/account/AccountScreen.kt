package com.dphonor.roadbook.feature.account

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dphonor.roadbook.data.key.KeyLifecyclePrefs
import com.dphonor.roadbook.data.key.LifecycleState
import com.dphonor.roadbook.designsystem.components.actions.FilterChipRow
import com.dphonor.roadbook.designsystem.components.actions.PrimaryButton
import com.dphonor.roadbook.designsystem.components.actions.QuietButton
import com.dphonor.roadbook.designsystem.components.actions.SectionHeader
import com.dphonor.roadbook.designsystem.components.actions.StatusPill
import com.dphonor.roadbook.designsystem.components.actions.StatusTone
import com.dphonor.roadbook.designsystem.components.feedback.BottomSheet
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.designsystem.theme.RoadbookTypeScale
import com.dphonor.roadbook.core.log.CommandLogEntry
import com.dphonor.roadbook.core.log.CommandLogProvider
import com.dphonor.roadbook.core.log.CommandLogStore
import com.dphonor.roadbook.core.log.LogActor
import com.dphonor.roadbook.core.log.LogChannel
import com.dphonor.roadbook.core.log.LogOutcome
import com.dphonor.roadbook.core.log.LogPhase
import com.dphonor.roadbook.protocol.real.DiCloudChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val QrExpireMillis = 110_000L

/**
 * Account destination: real key status.
 *
 * Key state comes from [KeyProvisioningController]; the page reports whether a
 * key is provisioned on this device and lists real BLE operation logs.
 */
@Composable
fun AccountScreen(
    keyProvisioner: KeyProvisioningController,
    commandLog: CommandLogStore = CommandLogProvider.store,
) {
    var keyAuthorized by rememberSaveable { mutableStateOf(false) }
    var showScanSheet by rememberSaveable { mutableStateOf(false) }
    var showRemoveDialog by rememberSaveable { mutableStateOf(false) }
    var showDiStatus by rememberSaveable { mutableStateOf(false) }
    var reauthorizeTick by rememberSaveable { mutableStateOf(0) }  // 重授权计数器：递增时重新出码

    val keyUi by keyProvisioner.ui.collectAsStateWithLifecycle()
    val logUi by commandLog.entries.collectAsStateWithLifecycle()

    LaunchedEffect(keyProvisioner) {
        keyProvisioner.refresh()
        keyAuthorized = keyProvisioner.ui.value.hasKey
    }
    LaunchedEffect(keyUi?.hasKey) {
        keyUi?.let { keyAuthorized = it.hasKey }
    }
    // F5：重授权触发——撤销旧钥匙（revoke）后立即走扫码授权链（start）。
    LaunchedEffect(reauthorizeTick) {
        if (reauthorizeTick > 0) {
            keyProvisioner.revoke()
            keyAuthorized = false
            keyProvisioner.start()  // start 内部走 provisioner.createQr（复用既有扫码授权链）
        }
    }

    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    // F1：登录会话管理器（含冷启动回读）；restore 失败一律回到未登录态，不硬造成功假象。
    val diSessionManager = remember(appContext) { DiSessionManager(appContext) }
    var diSession by remember { mutableStateOf<DiSession?>(null) }
    LaunchedEffect(diSessionManager) { diSession = diSessionManager.restore() }
    val diConfigured = diSession != null

    // F5：生命周期状态（data/key/KeyLifecyclePrefs，本机估算口径）
    val keyLifecycle = remember(appContext) { KeyLifecyclePrefs(appContext) }
    var lifecycleTick by rememberSaveable { mutableStateOf(0) }  // 导入/授权后手动刷新
    val lifecycleNow = remember(lifecycleTick, keyUi?.hasKey) { System.currentTimeMillis() }
    val lifecycleSnapshot = remember(lifecycleNow, keyUi?.hasKey, lifecycleTick) {
        keyLifecycle.snapshot(lifecycleNow)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AccountContent(
            keyAuthorized = keyAuthorized,
            keyMasked = keyUi?.keyMasked.orEmpty(),
            boundMac = keyUi?.boundMac.orEmpty(),
            logs = logUi,
            lifecycleState = lifecycleSnapshot.state,
            onScanKey = { showScanSheet = true },
            onRemoveKey = { showRemoveDialog = true },
            onRefreshKey = {
                // 临期刷新：撤销旧钥匙 + 立即走扫码授权链（生成新 DK 替换旧的）
                reauthorizeTick++
            },
            onExportKey = {
                // 换机导出：明文 JSON 由 SecretStore 加密后上剪贴板
                val bundlePlain = keyLifecycle.exportBundle(System.currentTimeMillis())
                if (bundlePlain != null) {
                    val cipher = runCatching {
                        com.dphonor.roadbook.data.security.SecretStore.encrypt(appContext, bundlePlain)
                    }.getOrNull()
                    if (cipher != null) {
                        val cm = appContext.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                            as? android.content.ClipboardManager
                        cm?.setPrimaryClip(
                            android.content.ClipData.newPlainText("byd_key_backup", cipher)
                        )
                    }
                }
                lifecycleTick++
            },
            onOpenDiStatus = { showDiStatus = true }
        )

        if (showScanSheet) {
            RealScanSheet(
                controller = keyProvisioner,
                onClose = {
                    keyProvisioner.reset()
                    showScanSheet = false
                }
            )
        }

        if (showDiStatus) {
            DiChannelStatusSheet(
                session = diSession,
                configured = diConfigured,
                sessionManager = diSessionManager,
                onSessionChanged = { diSession = it },
                onClose = { showDiStatus = false }
            )
        }

        if (showRemoveDialog) {
            RemoveKeyDialog(
                onConfirm = {
                    keyProvisioner.revoke()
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
    logs: List<CommandLogEntry>,
    lifecycleState: LifecycleState = LifecycleState.UNKNOWN,
    onScanKey: () -> Unit,
    onRemoveKey: () -> Unit,
    onRefreshKey: () -> Unit = {},
    onExportKey: () -> Unit = {},
    onOpenDiStatus: () -> Unit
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
                    )
                    // 悬浮底部 Tab 会遮挡滚动内容末尾（操作日志分段控件），
                    // 在常规底部间距之上再补 120dp 余量。
                    .padding(bottom = 120.dp),
                verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg)
            ) {
                AccountHeader()
                AccountKeyCard(
                    keyAuthorized = keyAuthorized,
                    keyMasked = keyMasked,
                    boundMac = boundMac,
                    lifecycleState = lifecycleState,
                    onScanKey = onScanKey,
                    onRemoveKey = onRemoveKey,
                    onRefreshKey = onRefreshKey,
                    onExportKey = onExportKey
                )
                DiChannelEntryCard(onOpen = onOpenDiStatus)
                OperationLogCard(logs = logs)
            }
        }
    }
}

/** 页内标题（P1-27）：与 Trips/Settings 统一为 SectionHeader 口径，避免与 AppShell 顶栏大标题层级重复；heading 语义由 SectionHeader 提供。 */
@Composable
private fun AccountHeader() {
    SectionHeader(title = stringResource(R.string.account_page_title))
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
    lifecycleState: LifecycleState = LifecycleState.UNKNOWN,
    onScanKey: () -> Unit,
    onRemoveKey: () -> Unit,
    onRefreshKey: () -> Unit = {},
    onExportKey: () -> Unit = {}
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
                // 钥匙值行（P1-22）：DK 掩码与车机地址用资源模板拼接，保持脱敏口径
                text = stringResource(R.string.account_key_value_template, keyMasked) +
                    if (boundMac.isNotBlank()) {
                        stringResource(R.string.account_key_bound_mac_template, boundMac)
                    } else {
                        ""
                    },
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
        // F5 生命周期状态行：仅授权后显示（无钥匙时无生命周期可言）
        if (keyAuthorized) {
            val lifecycleLabelRes = when (lifecycleState) {
                LifecycleState.NORMAL -> R.string.account_key_lifecycle_normal
                LifecycleState.EXPIRING -> R.string.account_key_lifecycle_expiring
                LifecycleState.EXPIRED -> R.string.account_key_lifecycle_expired
                LifecycleState.UNKNOWN -> R.string.account_key_lifecycle_unknown
            }
            val lifecycleTone = when (lifecycleState) {
                LifecycleState.NORMAL -> StatusTone.Success
                LifecycleState.EXPIRING -> StatusTone.Warning
                LifecycleState.EXPIRED -> StatusTone.Danger
                LifecycleState.UNKNOWN -> StatusTone.Neutral
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.account_key_lifecycle_label),
                    style = MaterialTheme.typography.bodyMedium,
                    color = roadbookColors.textMuted,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
                StatusPill(
                    text = stringResource(lifecycleLabelRes),
                    tone = lifecycleTone
                )
            }
        }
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
        if (keyAuthorized) {
            // F5 临期刷新入口：EXPIRING 或 EXPIRED 时可见（其他状态隐藏不提示）
            if (lifecycleState == LifecycleState.EXPIRING || lifecycleState == LifecycleState.EXPIRED) {
                PrimaryButton(
                    label = stringResource(R.string.account_key_refresh),
                    onClick = onRefreshKey
                )
            }
            // 次要操作行：换机导出 / 重授权 / 移除授权（灰字，行内横排）
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onExportKey,
                    contentPadding = PaddingValues(horizontal = RoadbookTheme.Spacing.sm),
                    colors = ButtonDefaults.textButtonColors(contentColor = roadbookColors.textSecondary)
                ) {
                    Text(
                        text = stringResource(R.string.account_key_export),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                TextButton(
                    onClick = {
                        // 重授权：撤销旧钥匙 → 立即走扫码授权链（reauthorizeTick 由外层 LaunchedEffect 接管）
                        onRefreshKey()
                    },
                    contentPadding = PaddingValues(horizontal = RoadbookTheme.Spacing.sm),
                    colors = ButtonDefaults.textButtonColors(contentColor = roadbookColors.textSecondary)
                ) {
                    Text(
                        text = stringResource(R.string.account_key_reauthorize),
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                TextButton(
                    onClick = onRemoveKey,
                    modifier = Modifier.heightIn(min = RoadbookTheme.Size.touchMin),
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

// 日志筛选（P1-25）：枚举只存 labelRes 与通道，UI 层 stringResource 解析；
// 选中态按枚举比较，避免用展示文案字符串当 key（文案改动不影响状态）。
private enum class LogFilter(val labelRes: Int, val channel: LogChannel?) {
    ALL(R.string.account_log_filter_all, null),
    BLE(R.string.account_log_filter_ble, LogChannel.BLE),
    CLOUD(R.string.account_log_filter_cloud, LogChannel.CLOUD)
}

@Composable
private fun OperationLogCard(logs: List<CommandLogEntry> = emptyList()) {
    val roadbookColors = RoadbookTheme.colors
    // 只按通道筛选：全部 / 蓝牙 / 云控；未执行是行内状态，不是分类。
    var selectedFilter by remember { mutableStateOf(LogFilter.ALL) }
    var openRequestId by remember { mutableStateOf("") }
    val filter = selectedFilter
    val filterLabels = LogFilter.entries.associateWith { stringResource(it.labelRes) }
    val orderedLogs = remember(logs) { logs.sortedByDescending { it.seq } }
    val counts = remember(orderedLogs, filterLabels) {
        LogFilter.entries.associate { option ->
            filterLabels.getValue(option) to if (option.channel == null) {
                orderedLogs.size
            } else {
                orderedLogs.count { it.channel == option.channel }
            }
        }
    }
    val filteredLogs = remember(orderedLogs, filter) {
        orderedLogs.filter { filter.channel == null || it.channel == filter.channel }
    }
    val visibleLogs = filteredLogs.take(8)
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.CHINA) }
    val emptyTextRes = when (filter) {
        LogFilter.ALL -> R.string.account_log_empty_all
        LogFilter.BLE -> R.string.account_log_empty_ble
        LogFilter.CLOUD -> R.string.account_log_empty_cloud
    }

    AccountCard {
        // 标题行：淡橙黄圆底日志图标 + 标题，右侧灰胶囊「本次运行」（日志是进程内内存流）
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
            options = filterLabels.values.toList(),
            selected = filterLabels[filter],
            onSelect = { label ->
                selectedFilter = LogFilter.entries.first { filterLabels[it] == label }
            },
            counts = counts
        )
        Column(modifier = Modifier.fillMaxWidth()) {
            if (visibleLogs.isEmpty()) {
                Text(
                    text = stringResource(emptyTextRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = roadbookColors.text.copy(alpha = 0.7f),
                    modifier = Modifier.padding(vertical = RoadbookTheme.Spacing.md)
                )
            } else {
                visibleLogs.forEachIndexed { index, entry ->
                    if (index > 0) HorizontalDivider(color = roadbookColors.line)
                    LogRow(
                        entry = entry,
                        time = timeFormat.format(Date(entry.at)),
                        onClick = { openRequestId = entry.requestId }
                    )
                }
                if (filteredLogs.size > visibleLogs.size) {
                    HorizontalDivider(color = roadbookColors.line)
                    Text(
                        text = stringResource(
                            R.string.account_log_recent,
                            visibleLogs.size,
                            filteredLogs.size
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = roadbookColors.text.copy(alpha = 0.62f),
                        modifier = Modifier.padding(top = RoadbookTheme.Spacing.sm)
                    )
                }
            }
        }
    }

    if (openRequestId.isNotBlank()) {
        LogChainSheet(
            requestId = openRequestId,
            logs = orderedLogs,
            onClose = { openRequestId = "" }
        )
    }
}

@Composable
private fun LogRow(
    entry: CommandLogEntry,
    time: String,
    onClick: () -> Unit
) {
    val colors = RoadbookTheme.colors
    val viewChain = stringResource(R.string.account_log_view_chain)
    val meta = logMetaText(entry)
    val metaColor = when (entry.outcome) {
        LogOutcome.BLOCKED -> colors.warning
        LogOutcome.FAILED -> colors.danger
        else -> colors.textMuted
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                onClickLabel = viewChain,
                role = Role.Button,
                onClick = onClick
            )
            .padding(vertical = RoadbookTheme.Spacing.sm, horizontal = 2.dp)
            .semantics(mergeDescendants = true) {}
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = String.format(Locale.CHINA, "#%04d", entry.seq),
                style = RoadbookTypeScale.mono,
                color = colors.text.copy(alpha = 0.7f)
            )
            Spacer(modifier = Modifier.size(7.dp))
            Text(
                text = time,
                style = RoadbookTypeScale.mono,
                color = colors.text.copy(alpha = 0.82f)
            )
            Spacer(modifier = Modifier.size(7.dp))
            LogChannelTag(entry.channel)
            Spacer(modifier = Modifier.weight(1f))
            LogOutcomeTag(entry.outcome)
        }
        Spacer(modifier = Modifier.size(3.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.text
            )
            if (entry.actor == LogActor.AUTOMATION || entry.actor == LogActor.FALLBACK) {
                Spacer(modifier = Modifier.size(6.dp))
                LogActorTag(entry.actor)
            }
        }
        if (meta.isNotBlank()) {
            Spacer(modifier = Modifier.size(1.dp))
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = if (entry.outcome == LogOutcome.BLOCKED || entry.outcome == LogOutcome.FAILED) {
                    metaColor
                } else {
                    colors.text.copy(alpha = 0.7f)
                }
            )
        }
    }
}

@Composable
private fun LogChainRow(entry: CommandLogEntry, time: String) {
    val colors = RoadbookTheme.colors
    val meta = logMetaText(entry)
    val metaColor = when (entry.outcome) {
        LogOutcome.BLOCKED -> colors.warning
        LogOutcome.FAILED -> colors.danger
        else -> colors.textMuted
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = RoadbookTheme.Spacing.sm)
            .semantics(mergeDescendants = true) {}
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = String.format(Locale.CHINA, "#%04d", entry.seq),
                style = RoadbookTypeScale.mono,
                color = colors.text.copy(alpha = 0.7f)
            )
            Spacer(modifier = Modifier.size(7.dp))
            Text(
                text = time,
                style = RoadbookTypeScale.mono,
                color = colors.text.copy(alpha = 0.82f)
            )
            Spacer(modifier = Modifier.size(7.dp))
            LogChannelTag(entry.channel)
            Spacer(modifier = Modifier.weight(1f))
            LogOutcomeTag(entry.outcome)
        }
        Spacer(modifier = Modifier.size(3.dp))
        Text(
            text = entry.title,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.text
        )
        if (meta.isNotBlank()) {
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = if (entry.outcome == LogOutcome.BLOCKED || entry.outcome == LogOutcome.FAILED) {
                    metaColor
                } else {
                    colors.text.copy(alpha = 0.7f)
                }
            )
        }
    }
}

@Composable
private fun LogChannelTag(channel: LogChannel) {
    val colors = RoadbookTheme.colors
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = colors.chipSoft,
        contentColor = colors.text
    ) {
        Text(
            text = stringResource(
                if (channel == LogChannel.CLOUD) {
                    R.string.account_log_channel_cloud
                } else {
                    R.string.account_log_channel_ble
                }
            ),
            style = RoadbookTypeScale.mono,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
        )
    }
}

@Composable
private fun LogOutcomeTag(outcome: LogOutcome) {
    val colors = RoadbookTheme.colors
    val labelRes: Int
    val foreground: Color
    val background: Color
    val dotColor: Color
    when (outcome) {
        LogOutcome.CONFIRMED -> {
            labelRes = R.string.account_log_status_confirmed
            foreground = colors.text
            background = colors.successSoft
            dotColor = colors.success
        }
        LogOutcome.SENT -> {
            labelRes = R.string.account_log_status_sent
            foreground = colors.text
            background = colors.chipSoft
            dotColor = colors.text
        }
        LogOutcome.FAILED -> {
            labelRes = R.string.account_log_status_failed
            foreground = colors.danger
            background = colors.dangerSoft
            dotColor = colors.danger
        }
        LogOutcome.BLOCKED -> {
            labelRes = R.string.account_log_status_blocked
            foreground = colors.warning
            background = colors.warningSoft
            dotColor = colors.warning
        }
        LogOutcome.EVENT -> {
            labelRes = R.string.account_log_status_event
            foreground = colors.text.copy(alpha = 0.75f)
            background = colors.surfaceSunken
            dotColor = colors.text
        }
    }

    Surface(
        shape = RoundedCornerShape(RoadbookTheme.Radius.pill),
        color = background,
        contentColor = foreground
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(4.dp)
                    .background(dotColor, RoundedCornerShape(RoadbookTheme.Radius.pill))
            )
            Spacer(modifier = Modifier.size(4.dp))
            Text(
                text = stringResource(labelRes),
                style = MaterialTheme.typography.labelSmall
            )
        }
    }
}

@Composable
private fun LogActorTag(actor: LogActor) {
    val colors = RoadbookTheme.colors
    Surface(
        shape = RoundedCornerShape(3.dp),
        color = colors.chipSoft,
        contentColor = colors.text.copy(alpha = 0.75f)
    ) {
        Text(
            text = stringResource(
                if (actor == LogActor.FALLBACK) {
                    R.string.account_log_actor_fallback
                } else {
                    R.string.account_log_actor_automation
                }
            ),
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 3.dp)
        )
    }
}

/** 日志行元信息（P1-26）：文案走资源，替代硬编码「未发出/已发出」，脱敏口径不变。 */
@Composable
private fun logMetaText(entry: CommandLogEntry): String {
    val notSent = stringResource(R.string.account_log_meta_not_sent)
    val sent = stringResource(R.string.account_log_meta_sent)
    val parts = buildList {
        entry.reasonCode?.let(::add)
        entry.evidence?.let(::add)
        if (entry.outcome == LogOutcome.BLOCKED) {
            add(if (entry.phase == LogPhase.REQUEST) notSent else sent)
        }
    }
    return parts.distinct().joinToString(" · ")
}

@Composable
private fun LogChainSheet(
    requestId: String,
    logs: List<CommandLogEntry>,
    onClose: () -> Unit
) {
    val colors = RoadbookTheme.colors
    val chain = remember(logs, requestId) {
        logs.filter { it.requestId == requestId }.sortedBy { it.seq }
    }
    val channelCount = remember(chain) { chain.map { it.channel }.distinct().size }
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.CHINA) }

    BottomSheet(
        title = stringResource(R.string.account_log_chain_title),
        onClose = onClose,
        closeLabel = stringResource(R.string.account_close)
    ) {
        Text(
            text = requestId,
            style = RoadbookTypeScale.mono,
            color = colors.text.copy(alpha = 0.75f)
        )
        Text(
            text = stringResource(R.string.account_log_chain_sub, chain.size, channelCount),
            style = MaterialTheme.typography.bodySmall,
            color = colors.text.copy(alpha = 0.7f)
        )
        Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.md))

        if (chain.isEmpty()) {
            Text(
                text = stringResource(R.string.account_log_empty_all),
                style = MaterialTheme.typography.bodySmall,
                color = colors.text.copy(alpha = 0.7f)
            )
        } else {
            chain.forEachIndexed { index, entry ->
                if (index > 0) HorizontalDivider(color = colors.line)
                LogChainRow(
                    entry = entry,
                    time = timeFormat.format(Date(entry.at))
                )
            }
        }

        Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.lg))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = colors.surfaceAlt
        ) {
            Text(
                text = stringResource(R.string.account_log_chain_note),
                style = MaterialTheme.typography.bodySmall,
                color = colors.text.copy(alpha = 0.78f),
                modifier = Modifier.padding(RoadbookTheme.Spacing.md)
            )
        }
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
    // RealScanSheet 文案（P1-21）：组合期解析资源，含等待/失败态的兜底文案
    val textTitle = stringResource(R.string.account_real_scan_title)
    val textNote = stringResource(R.string.account_real_scan_note)
    val textPreparing = stringResource(R.string.account_real_scan_preparing)
    val textWaiting = stringResource(R.string.account_real_scan_waiting)
    val textSuccess = stringResource(R.string.account_real_scan_success)
    val textSuccessNext = stringResource(R.string.account_real_scan_success_next)
    val textFailed = stringResource(R.string.account_real_scan_failed)
    val textRetry = stringResource(R.string.account_real_scan_retry)
    val textValueTemplate = stringResource(R.string.account_key_value_template)
    val textBoundMacTemplate = stringResource(R.string.account_key_bound_mac_template)
    // F5 状态机 message 现存枚举名（QrMessageRes），UI 层 stringResource 解析为中文
    val messageKeyWritten = stringResource(R.string.account_real_scan_success_key_written)
    val messagePreparing = stringResource(R.string.account_real_scan_preparing)
    val messageWaitingConfirm = stringResource(R.string.account_real_scan_waiting_confirm)
    val messageQrExpired = stringResource(R.string.account_real_scan_retry_hint)
    val messageRevoked = stringResource(R.string.account_key_revoked)
    val messageMap = mapOf(
        QrMessageRes.KEY_WRITTEN.name to messageKeyWritten,
        QrMessageRes.PREPARING.name to messagePreparing,
        QrMessageRes.WAIT_CONFIRM.name to messageWaitingConfirm,
        QrMessageRes.QR_EXPIRED.name to messageQrExpired,
        QrMessageRes.REVOKED.name to messageRevoked,
    )
    fun resolveMessage(raw: String): String = messageMap[raw] ?: raw

    LaunchedEffect(Unit) { controller.start() }

    // WAITING 态超过 110s 未确认：二维码过期，自动切 ERROR 提示重新出码。
    LaunchedEffect(ui.stage) {
        if (ui.stage != QrStage.WAITING) return@LaunchedEffect
        delay(QrExpireMillis)
        controller.expireQr()
    }

    BottomSheet(
        title = textTitle,
        onClose = onClose,
        closeLabel = stringResource(R.string.account_close)
    ) {
        Text(
            text = textNote,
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
                    Text(text = resolveMessage(ui.message).ifBlank { textPreparing })
                }
            }

            QrStage.WAITING -> {
                if (qr != null) {
                    Image(
                        bitmap = qr,
                        contentDescription = stringResource(R.string.account_qr_description),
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
                        text = resolveMessage(ui.message).ifBlank { textWaiting },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted
                    )
                }
            }

            QrStage.SUCCESS -> {
                Text(
                    text = textSuccess,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.success
                )
                Text(
                    // 成功值行（P1-21）：复用钥匙卡同款 DK/车机模板，口径一致
                    text = textValueTemplate.format(ui.keyMasked) +
                        if (ui.boundMac.isNotBlank()) textBoundMacTemplate.format(ui.boundMac) else "",
                    style = RoadbookTypeScale.mono,
                    color = colors.textSecondary
                )
                Text(
                    text = textSuccessNext,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMuted
                )
            }

            QrStage.ERROR -> {
                Text(
                    text = resolveMessage(ui.message).ifBlank { textFailed },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.danger
                )
                PrimaryButton(
                    label = textRetry,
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

/**
 * Di 官方账号通道入口（GAP P1-10 + ROADMAP F1）。
 *
 * DiCloudChannel 协议实现完整；F1 起状态页承接完整登录流：
 * 登录 → session 加密落盘（密码不落盘）→ 已登录态展示 + 登出。
 */
@Composable
private fun DiChannelEntryCard(onOpen: () -> Unit) {
    val roadbookColors = RoadbookTheme.colors

    AccountCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconCircle(iconRes = com.dphonor.roadbook.designsystem.R.drawable.ic_lock)
            Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.md))
            Text(
                text = stringResource(R.string.account_di_entry_title),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold),
                color = roadbookColors.text,
                modifier = Modifier.weight(1f)
            )
            StatusPill(
                text = stringResource(R.string.account_di_entry_pill),
                tone = StatusTone.Neutral
            )
        }
        Text(
            text = stringResource(R.string.account_di_entry_note),
            style = MaterialTheme.typography.bodySmall,
            color = roadbookColors.textMuted
        )
        QuietButton(label = stringResource(R.string.account_di_entry_action), onClick = onOpen)
    }
}

/**
 * Di 通道状态页（ROADMAP F1 完整登录流）。
 *
 * 未登录：账号/密码表单 → 登录（真实网络请求，Dispatchers.IO）→
 *   成功 session 加密落盘并显示已登录态；失败按 NETWORK/CREDENTIAL/CAPTCHA 展示可解释错误。
 * 已登录：账号 + 服务时间 + 登出按钮。
 * 冷启动回读由 [DiSessionManager.restore] 完成，解密失败按未登录处理。
 */
@Composable
private fun DiChannelStatusSheet(
    session: DiSession?,
    configured: Boolean,
    sessionManager: DiSessionManager,
    onSessionChanged: (DiSession?) -> Unit,
    onClose: () -> Unit,
) {
    val roadbookColors = RoadbookTheme.colors
    val scope = rememberCoroutineScope()
    var identifier by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var busy by rememberSaveable { mutableStateOf(false) }
    var errorText by rememberSaveable { mutableStateOf("") }
    // 组合期一次性解析错误文案；协程回调里直接用（@Composable 调用限制在 lambda 内不生效）。
    val textErrEmpty = stringResource(R.string.account_di_login_err_empty)
    val textErrNetwork = stringResource(R.string.account_di_login_err_network)
    val textErrCredential = stringResource(R.string.account_di_login_err_credential)
    val textErrCaptcha = stringResource(R.string.account_di_login_err_captcha)
    val textErrUnknown = stringResource(R.string.account_di_login_err_unknown)

    BottomSheet(
        title = stringResource(R.string.account_di_status_title),
        onClose = onClose,
        closeLabel = stringResource(R.string.account_close)
    ) {
        if (session == null) {
            // ---- 未登录：登录表单 ----
            Text(
                text = stringResource(R.string.account_di_status_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = roadbookColors.textSecondary
            )
            Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.md))
            KeyValueRow(
                label = stringResource(R.string.account_di_status_config),
                value = if (configured) {
                    stringResource(R.string.account_di_status_configured)
                } else {
                    stringResource(R.string.account_di_status_missing)
                }
            )
            Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.md))
            OutlinedTextField(
                value = identifier,
                onValueChange = { identifier = it },
                label = { Text(stringResource(R.string.account_di_login_identifier_label)) },
                singleLine = true,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.sm))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(stringResource(R.string.account_di_login_password_label)) },
                singleLine = true,
                enabled = !busy,
                visualTransformation = if (passwordVisible) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                trailingIcon = {
                    TextButton(
                        onClick = { passwordVisible = !passwordVisible },
                        contentPadding = PaddingValues(horizontal = RoadbookTheme.Spacing.sm),
                        colors = ButtonDefaults.textButtonColors(
                            contentColor = roadbookColors.textSecondary
                        )
                    ) {
                        Text(
                            text = stringResource(
                                if (passwordVisible) R.string.account_di_login_hide else R.string.account_di_login_show
                            ),
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )
            if (errorText.isNotBlank()) {
                Text(
                    text = errorText,
                    style = MaterialTheme.typography.bodySmall,
                    color = roadbookColors.danger
                )
            }
            Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.sm))
            Text(
                text = stringResource(R.string.account_di_status_note),
                style = MaterialTheme.typography.bodySmall,
                color = roadbookColors.textMuted
            )
            Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.lg))
            PrimaryButton(
                label = stringResource(R.string.account_di_login_action),
                onClick = {
                    if (identifier.isBlank() || password.isBlank()) {
                        errorText = textErrEmpty
                        return@PrimaryButton
                    }
                    errorText = ""
                    busy = true
                    scope.launch {
                        try {
                            val s = sessionManager.login(identifier, password)
                            password = ""  // 登录后立即清内存密码，不留残影
                            onSessionChanged(s)
                        } catch (e: DiLoginError) {
                            errorText = when (e.kind) {
                                DiLoginError.Kind.NETWORK -> textErrNetwork
                                DiLoginError.Kind.CREDENTIAL -> textErrCredential
                                DiLoginError.Kind.CAPTCHA -> textErrCaptcha
                            }
                        } catch (e: Exception) {
                            errorText = textErrUnknown
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy,
                loading = busy
            )
        } else {
            // ---- 已登录：账号 + 服务时间 + 登出 ----
            Text(
                text = stringResource(R.string.account_di_status_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = roadbookColors.textSecondary
            )
            Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.md))
            KeyValueRow(
                label = stringResource(R.string.account_di_status_login),
                value = stringResource(R.string.account_di_status_logged_in)
            )
            KeyValueRow(
                label = stringResource(R.string.account_di_logged_in_account_label),
                value = session.identifier
            )
            if (session.serviceTime.isNotBlank()) {
                KeyValueRow(
                    label = stringResource(R.string.account_di_logged_in_session_label),
                    value = formatDiServiceTime(session.serviceTime)
                )
            }
            Text(
                text = stringResource(R.string.account_di_status_note),
                style = MaterialTheme.typography.bodySmall,
                color = roadbookColors.textMuted
            )
            Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.lg))
            PrimaryButton(
                label = stringResource(R.string.account_di_logout_action),
                onClick = {
                    sessionManager.logout()
                    onSessionChanged(null)
                }
            )
        }

        Spacer(modifier = Modifier.size(RoadbookTheme.Spacing.md))
        QuietButton(label = stringResource(R.string.account_close), onClick = onClose)
    }
}

/** 登录响应 serviceTime（毫秒时间戳字符串）→ 本地时区 yyyy-MM-dd HH:mm:ss；非法值原样返回。 */
private fun formatDiServiceTime(raw: String): String = runCatching {
    val millis = raw.toLong()
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(Date(millis))
}.getOrDefault(raw)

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
    // Preview 无真机环境：KeyProvisioningController 需要 Context，Preview 下不构造，
    // 只预览 AccountContent 的静态骨架。
    RoadbookTheme(darkTheme = false) {
        AccountContent(
            keyAuthorized = false,
            keyMasked = "",
            boundMac = "",
            logs = emptyList(),
            onScanKey = {},
            onRemoveKey = {},
            onOpenDiStatus = {}
        )
    }
}

@Preview(name = "Account · Dark", showBackground = true, widthDp = 390, heightDp = 1400)
@Composable
private fun AccountScreenDarkPreview() {
    RoadbookTheme(darkTheme = true) {
        AccountContent(
            keyAuthorized = false,
            keyMasked = "",
            boundMac = "",
            logs = emptyList(),
            onScanKey = {},
            onRemoveKey = {},
            onOpenDiStatus = {}
        )
    }
}
