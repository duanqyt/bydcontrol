package com.dphonor.roadbook.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dphonor.roadbook.designsystem.components.actions.SectionHeader
import com.dphonor.roadbook.designsystem.components.actions.StatusPill
import com.dphonor.roadbook.designsystem.components.actions.StatusTone
import com.dphonor.roadbook.designsystem.components.feedback.EmptyState
import com.dphonor.roadbook.designsystem.components.feedback.ResultRibbon
import com.dphonor.roadbook.designsystem.components.feedback.ResultRibbonTone
import com.dphonor.roadbook.designsystem.components.forms.SliderRow
import com.dphonor.roadbook.designsystem.components.forms.SwitchRow
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.designsystem.theme.RoadbookTypeScale
import kotlin.math.roundToInt
import com.dphonor.roadbook.feature.ble.BleLiveController
import com.dphonor.roadbook.service.BydControlService

private const val INITIAL_HEALTH_MASK = 0b1100

/** 脱敏诊断：不含 DK/VIN/令牌，只保留可定位问题的状态与最近日志。 */
private fun buildDiagnostics(
    context: android.content.Context,
    ble: BleLiveController?,
): String {
    val ui = ble?.ui?.value
    val version = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull() ?: "?"
    val mac = ble?.boundMac?.value.orEmpty()
    val maskedMac = if (mac.length >= 8) mac.take(5) + "…" + mac.takeLast(2) else mac
    return buildString {
        appendLine("BYD控车 诊断")
        appendLine("版本: $version")
        appendLine("钥匙: ${if (ui?.hasKey == true) "已授权 ${ui.keyMasked}" else "未授权"}")
        appendLine("车机MAC: ${maskedMac.ifBlank { "未绑定" }}")
        appendLine("模式: ${ui?.mode}")
        appendLine("状态: ${ui?.connStateRaw} / auth=${ui?.authDetail.orEmpty()}")
        appendLine("RSSI: ${ui?.rssi?.takeIf { it != Int.MIN_VALUE } ?: "--"}")
        appendLine("最近日志:")
        ui?.log?.take(10)?.forEach { appendLine("  ${it.at} ${it.text}") }
    }
}

/**
 * B3 settings skeleton with local-only state.
 *
 * 收敛冲刺整改（P0-2 / P1）：
 * - 「自动化」整组删除——走近解锁/离开锁车/锁车复核唯一入口在「蓝牙 → 存在感场景」，
 *   本页只留一行跳转入口（[onGoBle]）。
 * - 「后台常驻」保留但改名，副标题说明自动化开关位置；开关写 guard prefs 的
 *   bg_service_enabled（AutomationSettings.BG_SERVICE_KEY），BootReceiver 读同一键。
 * - 跟随系统主题 / 操作确认：接线到 prefs("ui") 的 follow_system_theme / confirm_actions，
 *   MainActivity 与 HomeScreen 消费同一键。
 * - 常驻扫描：只读真实状态行（随后台常驻启停、息屏自动稀疏）；快速连接未接入，灰显。
 * - 音效：无实现，已删除。
 */
@Composable
fun SettingsScreen(
    ble: BleLiveController? = null,
    onGoBle: () -> Unit = {},
) {
    val colors = RoadbookTheme.colors
    val focusManager = LocalFocusManager.current
    val context = LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val prefs = context.getSharedPreferences("roadbook_ble", android.content.Context.MODE_PRIVATE)
    val uiPrefs = context.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE)

    var query by rememberSaveable { mutableStateOf("") }
    var hint by rememberSaveable { mutableStateOf("") }
    var healthMask by rememberSaveable { mutableIntStateOf(INITIAL_HEALTH_MASK) }
    var background by rememberSaveable {
        mutableStateOf(
            com.dphonor.roadbook.data.automation.AutomationSettings.prefs(context)
                .getBoolean(com.dphonor.roadbook.data.automation.AutomationSettings.BG_SERVICE_KEY, false)
        )
    }
    val bleUi = ble?.ui?.collectAsStateWithLifecycle()?.value

    val packageInfo = remember {
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }.getOrNull()
    }
    val versionName = packageInfo?.versionName ?: "--"
    val versionCode = if (android.os.Build.VERSION.SDK_INT >= 28) {
        packageInfo?.longVersionCode ?: 0L
    } else {
        @Suppress("DEPRECATION")
        packageInfo?.versionCode?.toLong() ?: 0L
    }

    LaunchedEffect(bleUi?.hasKey) {
        var mask = 0
        val adapter = (context.getSystemService(android.content.Context.BLUETOOTH_SERVICE)
            as? android.bluetooth.BluetoothManager)?.adapter
        val blePerm = if (android.os.Build.VERSION.SDK_INT >= 31) {
            context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED &&
                context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        } else {
            context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        if (blePerm && adapter?.isEnabled == true) mask = mask or 1
        val nm = context.getSystemService(android.app.NotificationManager::class.java)
        if (nm?.areNotificationsEnabled() == true) mask = mask or 2
        if (bleUi?.hasKey == true) mask = mask or 8
        healthMask = mask
    }

    // P1 接线：主题/确认走 prefs("ui")，MainActivity/HomeScreen 消费同一键。
    var followSystemTheme by rememberSaveable {
        mutableStateOf(uiPrefs.getBoolean("follow_system_theme", true))
    }
    var confirmActions by rememberSaveable {
        mutableStateOf(uiPrefs.getBoolean("confirm_actions", true))
    }
    var chargingPause by rememberSaveable {
        mutableStateOf(
            com.dphonor.roadbook.data.automation.AutomationSettings
                .samplingPauseCharging(context)
        )
    }
    var manualSamplingPause by rememberSaveable {
        mutableStateOf(
            com.dphonor.roadbook.data.automation.AutomationSettings
                .samplingManualPaused(context)
        )
    }

    val healthTitles = listOf(
        stringResource(R.string.settings_health_bluetooth),
        stringResource(R.string.settings_health_notification),
        stringResource(R.string.settings_health_battery),
        stringResource(R.string.settings_health_key)
    )

    val dailyEntries = listOf(
        SettingsEntry.Toggle(
            title = stringResource(R.string.settings_daily_background),
            subtitle = stringResource(R.string.settings_daily_background_subtitle),
            checked = background,
            onCheckedChange = { on ->
                background = on
                // 后台常驻只管"保持蓝牙钥匙会话"；自动化开关（含自动拉起服务）
                // 在蓝牙页存在感场景里写 guard prefs。
                com.dphonor.roadbook.data.automation.AutomationSettings.prefs(context)
                    .edit()
                    .putBoolean(
                        com.dphonor.roadbook.data.automation.AutomationSettings.BG_SERVICE_KEY,
                        on,
                    )
                    .apply()
                // 官方语义“服务不死、采集可停”：关闭只取消开机自启/后台保活，
                // 不在当前会话里杀服务，否则蓝牙页波形会立刻断采。
                if (on) BydControlService.start(context)
            }
        ),
        SettingsEntry.Toggle(
            title = stringResource(R.string.settings_daily_pause_charging),
            subtitle = stringResource(R.string.settings_daily_pause_charging_subtitle),
            checked = chargingPause,
            onCheckedChange = { on ->
                chargingPause = on
                com.dphonor.roadbook.data.automation.AutomationSettings
                    .setSamplingPauseCharging(context, on)
            }
        ),
        SettingsEntry.Toggle(
            title = stringResource(R.string.settings_daily_pause_sampling),
            subtitle = stringResource(R.string.settings_daily_pause_sampling_subtitle),
            checked = manualSamplingPause,
            onCheckedChange = { on ->
                manualSamplingPause = on
                com.dphonor.roadbook.data.automation.AutomationSettings
                    .setSamplingManualPaused(context, on)
            }
        ),
        SettingsEntry.Toggle(
            title = stringResource(R.string.settings_daily_theme),
            checked = followSystemTheme,
            onCheckedChange = {
                followSystemTheme = it
                uiPrefs.edit().putBoolean("follow_system_theme", it).apply()
            }
        ),
        SettingsEntry.Toggle(
            title = stringResource(R.string.settings_daily_confirm),
            checked = confirmActions,
            onCheckedChange = {
                confirmActions = it
                uiPrefs.edit().putBoolean("confirm_actions", it).apply()
            }
        ),
        SettingsEntry.Action(
            title = stringResource(R.string.settings_automation_entry),
            value = stringResource(R.string.settings_automation_entry_value),
            onClick = onGoBle,
        ),
    )

    // P1-29：诊断复制提示带字数插值；onClick 非 composable，改为组合期取完整模板后手动插值。
    val diagCopiedTemplate = androidx.compose.ui.platform.LocalContext.current
        .getString(R.string.settings_diag_copied)

    // 高级：常驻扫描是真实状态行（随后台常驻启停，息屏自动稀疏采样），快速连接才是未接入。
    // 不再给「常驻扫描」灰显假开关——GAP 报告 P1-8：功能实际已在跑，灰显会误导用户以为没开。
    val advancedEntries = listOf(
        SettingsEntry.ReadOnly(
            title = stringResource(R.string.settings_advanced_scan),
            value = stringResource(
                if (background) R.string.settings_advanced_scan_value_on
                else R.string.settings_advanced_scan_value_off
            )
        ),
        SettingsEntry.Toggle(
            title = stringResource(R.string.settings_advanced_fast_connect),
            subtitle = stringResource(R.string.settings_advanced_not_wired),
            checked = false,
            enabled = false,
            onCheckedChange = {}
        ),
        SettingsEntry.Action(
            title = stringResource(R.string.settings_diagnostics_export),
            onClick = {
                val text = buildDiagnostics(context, ble)
                clipboard.setText(androidx.compose.ui.text.AnnotatedString(text))
                hint = diagCopiedTemplate.format(text.length)
                focusManager.clearFocus()
            }
        )
    )

    val aboutEntries = listOf(
        SettingsEntry.ReadOnly(
            title = stringResource(R.string.settings_about_version_label),
            value = versionName
        ),
        SettingsEntry.ReadOnly(
            title = stringResource(R.string.settings_about_build_label),
            value = "v${versionCode}"
        ),
        SettingsEntry.ReadOnly(
            title = stringResource(R.string.settings_about_doc),
            value = stringResource(R.string.settings_about_doc_value)
        )
    )

    val filteredDaily = dailyEntries.filterByQuery(query)
    val filteredAdvanced = advancedEntries.filterByQuery(query)
    val filteredAbout = aboutEntries.filterByQuery(query)
    val hasMatches = filteredDaily.isNotEmpty() ||
        filteredAdvanced.isNotEmpty() ||
        filteredAbout.isNotEmpty()

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = colors.bg,
        contentColor = colors.text
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = RoadbookTheme.Size.contentMaxWidth)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        start = RoadbookTheme.Spacing.lg,
                        top = RoadbookTheme.Spacing.lg,
                        end = RoadbookTheme.Spacing.lg,
                        bottom = if (hint.isEmpty()) {
                            RoadbookTheme.Spacing.xxl
                        } else {
                            RoadbookTheme.Spacing.xxxl + RoadbookTheme.Spacing.lg
                        }
                    )
            ) {
                StatusPill(
                    text = stringResource(R.string.settings_demo_notice),
                    tone = StatusTone.Neutral
                )

                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.md))

                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = RoadbookTheme.Size.touchMin),
                    label = { Text(text = stringResource(R.string.settings_search_label)) },
                    placeholder = {
                        Text(text = stringResource(R.string.settings_search_placeholder))
                    },
                    singleLine = true,
                    shape = MaterialTheme.shapes.small,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = { focusManager.clearFocus() }
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = colors.text,
                        unfocusedTextColor = colors.text,
                        focusedContainerColor = colors.surface,
                        unfocusedContainerColor = colors.surface,
                        cursorColor = colors.accent,
                        focusedBorderColor = colors.accent,
                        unfocusedBorderColor = colors.lineStrong,
                        focusedLabelColor = colors.accent,
                        unfocusedLabelColor = colors.textMuted,
                        focusedPlaceholderColor = colors.textMuted,
                        unfocusedPlaceholderColor = colors.textMuted
                    )
                )

                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xl))

                HealthCheckCard(
                    titles = healthTitles,
                    healthMask = healthMask,
                    onAction = { index, wasHealthy, message ->
                        if (!wasHealthy) {
                            healthMask = healthMask or (1 shl index)
                        }
                        hint = message
                        focusManager.clearFocus()
                    }
                )

                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.lg))

                if (hasMatches) {
                    SettingsGroupSection(
                        title = stringResource(R.string.settings_section_daily),
                        entries = filteredDaily
                    )
                    SettingsGroupSection(
                        title = stringResource(R.string.settings_section_advanced),
                        entries = filteredAdvanced
                    )
                    // F8 高级调参（T042）：8 旋钮组——阈值实时生效，其余待引擎接入。
                    if (query.isBlank()) {
                        AdvancedTuningSection(
                            onHint = { hint = it }
                        )
                    }
                    SettingsGroupSection(
                        title = stringResource(R.string.settings_section_about),
                        entries = filteredAbout
                    )
                } else {
                    EmptyState(
                        title = stringResource(R.string.settings_search_empty_title),
                        message = stringResource(R.string.settings_search_empty_message),
                        actionLabel = stringResource(R.string.settings_search_clear),
                        onAction = { query = "" },
                        compact = true
                    )
                }

                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xl))
            }

            ResultRibbon(
                text = hint,
                tone = ResultRibbonTone.Info,
                visible = hint.isNotEmpty(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .widthIn(max = RoadbookTheme.Size.contentMaxWidth)
                    .padding(horizontal = RoadbookTheme.Spacing.lg)
                    .padding(bottom = RoadbookTheme.Spacing.lg)
            )
        }
    }
}

    /**
     * One searchable row model. Search filters only on [title], so a query never
     * matches helper copy or a value by accident.
     */
    private sealed interface SettingsEntry {
        val title: String

        data class Toggle(
            override val title: String,
            val checked: Boolean,
            val onCheckedChange: (Boolean) -> Unit,
            val subtitle: String? = null,
            val enabled: Boolean = true,
        ) : SettingsEntry

        data class Action(
            override val title: String,
            val onClick: () -> Unit,
            val value: String? = null,
        ) : SettingsEntry

        data class ReadOnly(
            override val title: String,
            val value: String
        ) : SettingsEntry
    }

private fun List<SettingsEntry>.filterByQuery(query: String): List<SettingsEntry> {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return this
    return filter { entry -> entry.title.contains(trimmed, ignoreCase = true) }
}
@Composable
private fun HealthCheckCard(
    titles: List<String>,
    healthMask: Int,
    onAction: (index: Int, wasHealthy: Boolean, message: String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(title = stringResource(R.string.settings_health_section))
        Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
        SettingsSurface {
            Column {
                titles.forEachIndexed { index, title ->
                    if (index > 0) {
                        HorizontalDivider(color = RoadbookTheme.colors.line)
                    }
                    HealthRow(
                        title = title,
                        healthy = healthMask and (1 shl index) != 0,
                        onAction = { wasHealthy, message ->
                            onAction(index, wasHealthy, message)
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun HealthRow(
    title: String,
    healthy: Boolean,
    onAction: (wasHealthy: Boolean, message: String) -> Unit
) {
    val colors = RoadbookTheme.colors
    val statusColor = if (healthy) colors.success else colors.warning
    val statusLabel = stringResource(
        if (healthy) R.string.settings_health_ok else R.string.settings_health_pending
    )
    val resolvedHint = stringResource(R.string.settings_health_hint_resolved, title)
    val healthyHint = stringResource(R.string.settings_health_hint_ok, title)
    val actionDescription = stringResource(
        R.string.settings_health_action_description,
        title
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RoadbookTheme.Size.touchMin)
            .padding(
                start = RoadbookTheme.Spacing.lg,
                end = RoadbookTheme.Spacing.sm,
                top = RoadbookTheme.Spacing.sm,
                bottom = RoadbookTheme.Spacing.sm
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(RoadbookTheme.Spacing.sm)
                .background(color = statusColor, shape = CircleShape)
        )
        Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.md))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = RoadbookTypeScale.bodyStrong,
                color = colors.text
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
            Text(
                text = statusLabel,
                style = RoadbookTypeScale.caption,
                color = statusColor
            )
        }
        Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
        TextButton(
            onClick = {
                onAction(healthy, if (healthy) healthyHint else resolvedHint)
            },
            modifier = Modifier
                .heightIn(min = RoadbookTheme.Size.touchMin)
                .semantics { contentDescription = actionDescription },
            contentPadding = PaddingValues(horizontal = RoadbookTheme.Spacing.sm)
        ) {
            Text(
                text = stringResource(R.string.settings_health_action),
                style = MaterialTheme.typography.labelLarge,
                color = colors.link
            )
        }
    }
}

@Composable
private fun SettingsGroupSection(
    title: String,
    entries: List<SettingsEntry>
) {
    if (entries.isEmpty()) return

    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(title = title)
        Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
        SettingsSurface {
            Column {
                entries.forEachIndexed { index, entry ->
                    if (index > 0) {
                        HorizontalDivider(color = RoadbookTheme.colors.line)
                    }
                    SettingsEntryRow(entry = entry)
                }
            }
        }
        Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.lg))
    }
}

@Composable
private fun SettingsEntryRow(entry: SettingsEntry) {
    when (entry) {
        is SettingsEntry.Toggle -> SwitchRow(
            title = entry.title,
            subtitle = entry.subtitle,
            checked = entry.checked,
            enabled = entry.enabled,
            onCheckedChange = entry.onCheckedChange
        )

        is SettingsEntry.Action -> SettingsActionRow(entry = entry)
        is SettingsEntry.ReadOnly -> SettingsReadOnlyRow(entry = entry)
    }
}

@Composable
private fun SettingsActionRow(entry: SettingsEntry.Action) {
    val colors = RoadbookTheme.colors

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RoadbookTheme.Size.touchMin)
            .clickable(onClick = entry.onClick)
            .padding(                horizontal = RoadbookTheme.Spacing.lg,
                vertical = RoadbookTheme.Spacing.md
            )
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = entry.title,
            style = RoadbookTypeScale.bodyStrong,
            color = colors.text,
            modifier = Modifier.weight(1f)
        )
        entry.value?.let {
            Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.md))
            Text(
                text = it,
                style = RoadbookTypeScale.body,
                color = colors.link,
                textAlign = TextAlign.End
            )
        }
    }
}

@Composable
private fun SettingsReadOnlyRow(entry: SettingsEntry.ReadOnly) {
    val colors = RoadbookTheme.colors

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = RoadbookTheme.Size.touchMin)
            .padding(
                horizontal = RoadbookTheme.Spacing.lg,
                vertical = RoadbookTheme.Spacing.md
            )
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = entry.title,
            style = RoadbookTypeScale.bodyStrong,
            color = colors.text,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.md))
        Text(
            text = entry.value,
            style = RoadbookTypeScale.body,
            color = colors.textMuted,
            textAlign = TextAlign.End
        )
    }
}

/**
 * F8 高级调参（ROADMAP T042）：8 旋钮组。
 *
 * 数据源：
 *  - 进入/离开阈值：AutomationSettings（guard prefs，**已接引擎**，GuardEngine 每 tick 读取）；
 *  - 口袋补偿/接近滞回/离开滞回/解锁冷却/锁车冷却/复核上限：AdvancedTuningPrefs
 *    （独立 prefs，**仅存待接**——GuardEngine 对应参数仍是编译期常量）。
 *
 * 交互：全部滑杆 + 当前值显示；「恢复默认」一键回 GuardEngine 现行常量与官方阈值。
 */
@Composable
private fun AdvancedTuningSection(
    onHint: (String) -> Unit,
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val colors = RoadbookTheme.colors
    val automation = com.dphonor.roadbook.data.automation.AutomationSettings

    // 阈值：guard prefs 唯一事实源；进入 -100..-40，离开须比进入低至少 4dB（滞回死区）。
    var enterDb by rememberSaveable {
        mutableStateOf(automation.enterThreshold(appContext))
    }
    var leaveDb by rememberSaveable {
        mutableStateOf(automation.leaveThreshold(appContext))
    }
    // 高级 prefs（6 项）。
    var pocketOn by rememberSaveable {
        mutableStateOf(AdvancedTuningPrefs.pocketCompensation(appContext))
    }
    var approachHysteresisMs by rememberSaveable {
        mutableStateOf(AdvancedTuningPrefs.approachHysteresisMs(appContext))
    }
    var leaveHysteresisMs by rememberSaveable {
        mutableStateOf(AdvancedTuningPrefs.leaveHysteresisMs(appContext))
    }
    var unlockCooldownS by rememberSaveable {
        mutableStateOf(AdvancedTuningPrefs.autoUnlockCooldownS(appContext))
    }
    var lockCooldownS by rememberSaveable {
        mutableStateOf(AdvancedTuningPrefs.autoLockCooldownS(appContext))
    }
    var recheckMax by rememberSaveable {
        mutableStateOf(AdvancedTuningPrefs.recheckMax(appContext))
    }

    val enterDbUnit = stringResource(R.string.settings_tuning_enter_db_unit)
    val leaveDbUnit = stringResource(R.string.settings_tuning_leave_db_unit)
    val approachUnit = stringResource(R.string.settings_tuning_approach_hysteresis_unit)
    val leaveUnit = stringResource(R.string.settings_tuning_leave_hysteresis_unit)
    val cooldownUnit = stringResource(R.string.settings_tuning_unlock_cooldown_unit)
    val recheckUnit = stringResource(R.string.settings_tuning_recheck_max_unit)
    val savedHint = stringResource(R.string.settings_tuning_saved)
    val resetDoneHint = stringResource(R.string.settings_tuning_reset_done)

    Column(modifier = Modifier.fillMaxWidth()) {
        SectionHeader(title = stringResource(R.string.settings_tuning_section))
        Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
        SettingsSurface {
            Column {
                Text(
                    text = stringResource(R.string.settings_tuning_hint),
                    style = RoadbookTypeScale.caption,
                    color = colors.textMuted,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = RoadbookTheme.Spacing.lg,
                            vertical = RoadbookTheme.Spacing.sm
                        )
                )

                // 1-2 进入/离开阈值（已接引擎）。
                SliderRow(
                    title = stringResource(R.string.settings_tuning_enter_db),
                    value = enterDb.toFloat(),
                    range = -100f..-40f,
                    unit = enterDbUnit,
                    onChange = { value ->
                        val next = value.roundToInt()
                        enterDb = next
                        if (automation.setThresholds(appContext, next, leaveDb)) {
                            onHint(savedHint)
                        } else {
                            // 校验失败回滚到合法值（enter >= leave + 4）。
                            enterDb = automation.enterThreshold(appContext)
                        }
                    }
                )
                SliderRow(
                    title = stringResource(R.string.settings_tuning_leave_db),
                    value = leaveDb.toFloat(),
                    range = -100f..-40f,
                    unit = leaveDbUnit,
                    onChange = { value ->
                        val next = value.roundToInt()
                        leaveDb = next
                        if (automation.setThresholds(appContext, enterDb, next)) {
                            onHint(savedHint)
                        } else {
                            leaveDb = automation.leaveThreshold(appContext)
                        }
                    }
                )

                // 3 口袋补偿开关（待接）。
                SwitchRow(
                    title = stringResource(R.string.settings_tuning_pocket),
                    subtitle = stringResource(R.string.settings_tuning_pocket_subtitle),
                    checked = pocketOn,
                    onCheckedChange = { on ->
                        pocketOn = on
                        AdvancedTuningPrefs.setPocketCompensation(appContext, on)
                        onHint(savedHint)
                    }
                )

                // 4-8 滑杆组（待接）。
                SliderRow(
                    title = stringResource(R.string.settings_tuning_approach_hysteresis),
                    value = approachHysteresisMs.toFloat(),
                    range = AdvancedTuningPrefs.APPROACH_HYSTERESIS_MIN_MS.toFloat()
                        ..AdvancedTuningPrefs.APPROACH_HYSTERESIS_MAX_MS.toFloat(),
                    unit = approachUnit,
                    onChange = { value ->
                        approachHysteresisMs = value.roundToInt()
                        AdvancedTuningPrefs.setApproachHysteresisMs(appContext, value.roundToInt())
                    }
                )
                SliderRow(
                    title = stringResource(R.string.settings_tuning_leave_hysteresis),
                    value = leaveHysteresisMs.toFloat(),
                    range = AdvancedTuningPrefs.LEAVE_HYSTERESIS_MIN_MS.toFloat()
                        ..AdvancedTuningPrefs.LEAVE_HYSTERESIS_MAX_MS.toFloat(),
                    unit = leaveUnit,
                    onChange = { value ->
                        leaveHysteresisMs = value.roundToInt()
                        AdvancedTuningPrefs.setLeaveHysteresisMs(appContext, value.roundToInt())
                    }
                )
                SliderRow(
                    title = stringResource(R.string.settings_tuning_unlock_cooldown),
                    value = unlockCooldownS.toFloat(),
                    range = AdvancedTuningPrefs.COOLDOWN_MIN_S.toFloat()
                        ..AdvancedTuningPrefs.COOLDOWN_MAX_S.toFloat(),
                    unit = cooldownUnit,
                    onChange = { value ->
                        unlockCooldownS = value.roundToInt()
                        AdvancedTuningPrefs.setAutoUnlockCooldownS(appContext, value.roundToInt())
                    }
                )
                SliderRow(
                    title = stringResource(R.string.settings_tuning_lock_cooldown),
                    value = lockCooldownS.toFloat(),
                    range = AdvancedTuningPrefs.COOLDOWN_MIN_S.toFloat()
                        ..AdvancedTuningPrefs.COOLDOWN_MAX_S.toFloat(),
                    unit = cooldownUnit,
                    onChange = { value ->
                        lockCooldownS = value.roundToInt()
                        AdvancedTuningPrefs.setAutoLockCooldownS(appContext, value.roundToInt())
                    }
                )
                SliderRow(
                    title = stringResource(R.string.settings_tuning_recheck_max),
                    value = recheckMax.toFloat(),
                    range = AdvancedTuningPrefs.RECHECK_MIN.toFloat()..AdvancedTuningPrefs.RECHECK_MAX.toFloat(),
                    unit = recheckUnit,
                    onChange = { value ->
                        recheckMax = value.roundToInt()
                        AdvancedTuningPrefs.setRecheckMax(appContext, value.roundToInt())
                    }
                )

                // 恢复默认：guard 阈值回官方 -70/-80，高级 prefs 清键回常量。
                TextButton(
                    onClick = {
                        automation.setThresholds(appContext, automation.ENTER_THRESHOLD_DB, automation.LEAVE_THRESHOLD_DB)
                        AdvancedTuningPrefs.resetAdvanced(appContext)
                        enterDb = automation.enterThreshold(appContext)
                        leaveDb = automation.leaveThreshold(appContext)
                        pocketOn = AdvancedTuningPrefs.DEFAULT_POCKET_COMPENSATION
                        approachHysteresisMs = AdvancedTuningPrefs.DEFAULT_APPROACH_HYSTERESIS_MS
                        leaveHysteresisMs = AdvancedTuningPrefs.DEFAULT_LEAVE_HYSTERESIS_MS
                        unlockCooldownS = AdvancedTuningPrefs.DEFAULT_UNLOCK_COOLDOWN_S
                        lockCooldownS = AdvancedTuningPrefs.DEFAULT_LOCK_COOLDOWN_S
                        recheckMax = AdvancedTuningPrefs.DEFAULT_RECHECK_MAX
                        onHint(resetDoneHint)
                    },
                    modifier = Modifier.padding(RoadbookTheme.Spacing.md)
                ) {
                    Text(stringResource(R.string.settings_tuning_reset))
                }
            }
        }
        Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.lg))
    }
}

@Composable
private fun SettingsSurface(content: @Composable () -> Unit) {
    val colors = RoadbookTheme.colors

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.surface,
        contentColor = colors.text,
        content = content
    )
}

@Preview(name = "Settings · full", widthDp = 390, heightDp = 1400, showBackground = true)
@Composable
private fun SettingsScreenFullPreview() {
    RoadbookTheme(darkTheme = false) {
        SettingsScreen()
    }
}

@Preview(name = "Settings · light", widthDp = 390, heightDp = 900, showBackground = true)
@Composable
private fun SettingsScreenLightPreview() {
    RoadbookTheme(darkTheme = false) {
        SettingsScreen()
    }
}

@Preview(name = "Settings · dark", widthDp = 390, heightDp = 900, showBackground = true)
@Composable
private fun SettingsScreenDarkPreview() {
    RoadbookTheme(darkTheme = true) {
        SettingsScreen()
    }
}
