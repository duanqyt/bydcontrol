package com.dphonor.roadbook.feature.ble

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.components.actions.SectionHeader
import com.dphonor.roadbook.designsystem.components.actions.StatusPill
import com.dphonor.roadbook.designsystem.components.actions.StatusTone
import com.dphonor.roadbook.designsystem.components.actions.ValueTile
import com.dphonor.roadbook.designsystem.components.feedback.BottomSheet
import com.dphonor.roadbook.designsystem.components.feedback.ResultRibbon
import com.dphonor.roadbook.designsystem.components.feedback.ResultRibbonTone
import com.dphonor.roadbook.designsystem.components.forms.SegmentedControl
import com.dphonor.roadbook.designsystem.components.forms.SliderRow
import com.dphonor.roadbook.designsystem.components.forms.SwitchRow
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * BLE 页面：真实直连卡片与存在感场景配置。
 *
 * 页面自包含：不持有仓库、不直接触碰 GATT 通道，由 shell 作为标签托管。
 * 顶部展示真实 BLE 直连卡片，下方为存在感（走近/离开/暂停）场景的开关与阈值配置，
 * 自动动作配置通过 [BleLiveController] 下发给控制器。
 */
@Composable
fun BleScreen(controller: BleLiveController? = null, onLockConfirmed: ((Long) -> Unit)? = null) {
    var selectedScene by remember { mutableStateOf(BleScene.Approach) }

    val context = androidx.compose.ui.platform.LocalContext.current
    val appContext = context.applicationContext

    androidx.compose.runtime.LaunchedEffect(Unit) { controller?.refreshKey() }

    var cloudOnly by remember { mutableStateOf(false) }
    var pauseWifi by remember { mutableStateOf(false) }
    var pauseSchedule by remember { mutableStateOf(false) }
    var pauseCharging by remember { mutableStateOf(false) }
    var tempParkNoticeVisible by remember { mutableStateOf(false) }

    // 自动化开关：唯一事实源 AutomationSettings（guard prefs），打开即拉起服务。
    val automation by com.dphonor.roadbook.data.automation.AutomationSettings.switches
        .collectAsStateWithLifecycle()

    // 临时下车截止时刻：跟随 guard prefs 变化（暂停 / 恢复 / 解锁成功自动取消）。
    var tempAwayUntil by remember {
        mutableStateOf(com.dphonor.roadbook.data.automation.AutomationSettings.pausedUntil(appContext))
    }
    LaunchedEffect(Unit) {
        com.dphonor.roadbook.data.automation.AutomationSettings.changes.collect {
            val until = com.dphonor.roadbook.data.automation.AutomationSettings
                .pausedUntil(appContext)
            tempAwayUntil = until
            // 解锁成功自动取消后，同步收起“已开启”提示，避免状态自相矛盾。
            if (until <= System.currentTimeMillis()) tempParkNoticeVisible = false
        }
    }

    // 「开关 = 生效」：写开关 + 同步 bg_service_enabled；服务由 AppShell/设置页拉起，
    // 开关只决定自动动作是否生效，不再决定服务与采样是否运行（官方“服务不死、采集可停”）。
    fun applySwitch(key: String, on: Boolean) {
        com.dphonor.roadbook.data.automation.AutomationSettings.setSwitch(appContext, key, on)
    }

    var approachUnlock by remember { mutableStateOf(automation.autoUnlock) }
    var leaveAutoLock by remember { mutableStateOf(automation.autoLock) }
    androidx.compose.runtime.LaunchedEffect(automation) {
        approachUnlock = automation.autoUnlock
        leaveAutoLock = automation.autoLock
    }

    val colors = RoadbookTheme.colors

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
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
                    .padding(horizontal = RoadbookTheme.Spacing.lg)
                    .padding(
                        top = RoadbookTheme.Spacing.lg,
                        bottom = RoadbookTheme.Spacing.xxl
                    ),
                verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg)
            ) {
                // 真实蓝牙直连卡片：波形面板（对齐官方版 BLE3）
                if (controller != null) {
                    BleLiveCard(controller = controller, onLockConfirmed = onLockConfirmed)
                }

                // 功能页签（对齐官方版六页签）：阈值 / 走近 / 离开 / 抑制 / 临停 / 信标
                Column(verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xs)) {
                    Text(
                        text = stringResource(R.string.ble_scene_section_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = stringResource(R.string.ble_scene_section_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted
                    )
                }
                FeatureTabs(
                    selected = selectedScene,
                    onSelect = {
                        selectedScene = it
                        tempParkNoticeVisible = false
                    }
                )

                when (selectedScene) {
                    BleScene.Wave -> WaveTuneCard(controller = controller)

                    BleScene.Approach -> ApproachScene(
                        approachUnlock = approachUnlock,
                        onApproachUnlockChange = {
                            approachUnlock = it
                            applySwitch(
                                com.dphonor.roadbook.core.runtime.GuardEngine.SwitchKeys.AUTO_UNLOCK,
                                it,
                            )
                        },
                        cloudOnly = cloudOnly,
                        onCloudOnlyChange = { cloudOnly = it },
                    )

                    BleScene.Leave -> LeaveScene(
                        autoLock = leaveAutoLock,
                        onAutoLockChange = {
                            leaveAutoLock = it
                            applySwitch(
                                com.dphonor.roadbook.core.runtime.GuardEngine.SwitchKeys.AUTO_LOCK,
                                it,
                            )
                        },
                    )

                    BleScene.Suppress -> SuppressionScene()
                    BleScene.Beacon -> BeaconManageCard()
                    BleScene.Prep -> PrepCard(
                        controller = controller,
                    )
                    BleScene.Charge -> ChargeCard()
                    BleScene.Backup -> BackupCard()
                    BleScene.Pause -> PauseScene(
                        pauseWifi = pauseWifi,
                        onPauseWifiChange = { pauseWifi = it },
                        pauseSchedule = pauseSchedule,
                        onPauseScheduleChange = { pauseSchedule = it },
                        pauseCharging = pauseCharging,
                        onPauseChargingChange = { pauseCharging = it },
                        pausedUntil = tempAwayUntil,
                        onTempPark = {
                            // 官方 TEMP_AWAY：固定最长 60 分钟，只拦自动锁车/熄火。
                            controller?.pauseAutomation(60)
                            tempParkNoticeVisible = true
                        },
                        onResumeAutomation = {
                            controller?.resumeAutomation()
                            tempParkNoticeVisible = false
                        },
                    )
                }

                if (selectedScene == BleScene.Pause) {
                    ResultRibbon(
                        text = stringResource(R.string.ble_temp_park_notice),
                        tone = ResultRibbonTone.Info,
                        visible = tempParkNoticeVisible
                    )
                }
            }
        }
    }
}

/** 抑制页签：口袋静默/场景抑制未接入（灰显占位）。 */
@Composable
private fun SuppressionScene() {
    BleSettingsGroup {
        Column(modifier = Modifier.padding(RoadbookTheme.Spacing.lg)) {
            Text(
                text = stringResource(R.string.ble_tab_suppress),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
            Text(
                text = stringResource(R.string.ble_scene_suppress_description),
                style = MaterialTheme.typography.bodyMedium,
                color = RoadbookTheme.colors.textMuted
            )
        }
    }
}

/** 信标页签：信标扫描未接入（灰显占位）。 */
@Composable
private fun BeaconScene() {
    BleSettingsGroup {
        Column(modifier = Modifier.padding(RoadbookTheme.Spacing.lg)) {
            Text(
                text = stringResource(R.string.ble_tab_beacon),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
            Text(
                text = stringResource(R.string.ble_scene_beacon_description),
                style = MaterialTheme.typography.bodyMedium,
                color = RoadbookTheme.colors.textMuted
            )
        }
    }
}

// ================= ROADMAP F4：备车卡 =================

/** 备车设置卡：模式（手动/计划/季节）+ 时刻/季节阈值/空调参数 + 手动立即备车。 */
@Composable
private fun PrepCard(controller: BleLiveController?) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val appContext = context.applicationContext
    val colors = RoadbookTheme.colors
    val settings = com.dphonor.roadbook.data.prep.PrepPrefs

    var mode by remember {
        mutableStateOf(settings.mode(appContext).name)
    }
    var scheduleHour by remember { mutableStateOf(8) }
    var scheduleMinute by remember { mutableStateOf(0) }
    var seasonStart by remember { mutableStateOf(settings.seasonStartMinute(appContext)) }
    var seasonEnd by remember { mutableStateOf(settings.seasonEndMinute(appContext)) }
    var seasonThreshold by remember { mutableStateOf(settings.seasonThreshold(appContext)) }
    var acOn by remember { mutableStateOf(settings.acOn(appContext)) }
    var acTemp by remember { mutableStateOf(settings.acTempC(appContext)) }
    var acMinutes by remember { mutableStateOf(settings.acMinutes(appContext)) }
    var hint by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val s = settings.snapshot(appContext)
        mode = s.mode.name
        scheduleHour = s.scheduleMin / 60
        scheduleMinute = s.scheduleMin % 60
        seasonStart = s.seasonStartMin
        seasonEnd = s.seasonEndMin
        seasonThreshold = s.seasonThresholdC
        acOn = s.acOn
        acTemp = s.acTempC
        acMinutes = s.acMinutes
    }

    fun persistSchedule() {
        val min = (scheduleHour * 60 + scheduleMinute)
            .coerceIn(0, com.dphonor.roadbook.data.prep.PrepPrefs.MINUTES_PER_DAY - 1)
        settings.writeScheduleMinute(appContext, min)
    }

    BleSettingsGroup {
        Column(modifier = Modifier.padding(RoadbookTheme.Spacing.lg)) {
            Text(
                text = stringResource(R.string.ble_prep_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
            Text(
                text = stringResource(R.string.ble_prep_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.md))

            // 分段选项 label 与 stringResource 在组合期解析（onSelect 回调里不能用 @Composable）。
            val manualLabel = stringResource(R.string.ble_prep_mode_manual)
            val scheduleLabel = stringResource(R.string.ble_prep_mode_schedule)
            val seasonalLabel = stringResource(R.string.ble_prep_mode_seasonal)
            com.dphonor.roadbook.designsystem.components.forms.SegmentedControl(
                options = listOf(manualLabel, scheduleLabel, seasonalLabel),
                selected = when (mode) {
                    com.dphonor.roadbook.data.prep.PrepMode.SCHEDULE.name -> scheduleLabel
                    com.dphonor.roadbook.data.prep.PrepMode.SEASONAL.name -> seasonalLabel
                    else -> manualLabel
                },
                onSelect = { label ->
                    mode = when (label) {
                        scheduleLabel -> com.dphonor.roadbook.data.prep.PrepMode.SCHEDULE.name
                        seasonalLabel -> com.dphonor.roadbook.data.prep.PrepMode.SEASONAL.name
                        else -> com.dphonor.roadbook.data.prep.PrepMode.MANUAL.name
                    }
                    settings.writeMode(
                        appContext,
                        com.dphonor.roadbook.data.prep.PrepMode.valueOf(mode),
                    )
                },
            )

            if (mode == com.dphonor.roadbook.data.prep.PrepMode.SCHEDULE.name) {
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.md))
                Text(
                    text = stringResource(R.string.ble_prep_schedule_time),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.link,
                )
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = scheduleHour.toString(),
                        onValueChange = {
                            scheduleHour = (it.filter(Char::isDigit).take(2).toIntOrNull() ?: 0)
                                .coerceIn(0, 23)
                            persistSchedule()
                        },
                        textStyle = MaterialTheme.typography.bodyLarge,
                        singleLine = true,
                        modifier = Modifier.width(72.dp),
                    )
                    Text(text = ":", modifier = Modifier.padding(horizontal = 4.dp))
                    OutlinedTextField(
                        value = scheduleMinute.toString(),
                        onValueChange = {
                            scheduleMinute = (it.filter(Char::isDigit).take(2).toIntOrNull() ?: 0)
                                .coerceIn(0, 59)
                            persistSchedule()
                        },
                        textStyle = MaterialTheme.typography.bodyLarge,
                        singleLine = true,
                        modifier = Modifier.width(72.dp),
                    )
                }
            }

            if (mode == com.dphonor.roadbook.data.prep.PrepMode.SEASONAL.name) {
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.md))
                Text(
                    text = stringResource(R.string.ble_prep_season_threshold),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.link,
                )
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.ble_prep_season_window) + " " +
                            stringResource(
                                R.string.ble_prep_time_format,
                                seasonStart / 60,
                                seasonStart % 60,
                            ) + " ~ " + stringResource(
                                R.string.ble_prep_time_format,
                                seasonEnd / 60,
                                seasonEnd % 60,
                            ),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
                com.dphonor.roadbook.designsystem.components.forms.SliderRow(
                    title = stringResource(R.string.ble_prep_season_threshold),
                    value = seasonThreshold.toFloat(),
                    range = -20f..20f,
                    unit = stringResource(R.string.ble_prep_unit_c),
                    onChange = {
                        seasonThreshold = it.toInt()
                        settings.writeSeasonThreshold(appContext, seasonThreshold)
                    },
                )
            }

            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.md))
            com.dphonor.roadbook.designsystem.components.forms.SwitchRow(
                title = stringResource(R.string.ble_prep_ac_on),
                subtitle = stringResource(R.string.ble_prep_hint),
                checked = acOn,
                onCheckedChange = {
                    acOn = it
                    settings.writeAcOn(appContext, it)
                },
            )
            GroupDivider()
            com.dphonor.roadbook.designsystem.components.forms.SliderRow(
                title = stringResource(R.string.ble_prep_ac_temp),
                value = acTemp.toFloat(),
                range = 17f..33f,
                unit = stringResource(R.string.ble_prep_unit_c),
                onChange = {
                    acTemp = it.toInt()
                    settings.writeAcTempC(appContext, acTemp)
                },
            )
            GroupDivider()
            com.dphonor.roadbook.designsystem.components.forms.SliderRow(
                title = stringResource(R.string.ble_prep_ac_minutes),
                value = acMinutes.toFloat(),
                range = 10f..30f,
                unit = stringResource(R.string.ble_prep_unit_min),
                onChange = {
                    acMinutes = it.toInt()
                    settings.writeAcMinutes(appContext, acMinutes)
                },
            )
            GroupDivider()

            Box(modifier = Modifier.fillMaxWidth().padding(RoadbookTheme.Spacing.lg)) {
                com.dphonor.roadbook.designsystem.components.actions.QuietButton(
                    label = stringResource(R.string.ble_prep_run_now),
                    onClick = {
                        // 手动模式仅 UI 触发：经 service 的 ACTION_COMMAND 入口下发 AC_ON
                        //（app applicationId 固定 com.dphonor.roadbook，与 service 同包名）。
                        val intent = android.content.Intent("com.dphonor.roadbook.action.COMMAND")
                        intent.setPackage(appContext.packageName)
                        intent.putExtra("action", "AC_ON")
                        runCatching {
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                                appContext.startForegroundService(intent)
                            } else {
                                appContext.startService(intent)
                            }
                            hint = "ble_prep_run_sent"
                        }.onFailure { hint = "" }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (hint.isNotBlank()) {
                Text(
                    text = stringResource(
                        if (hint == "ble_prep_run_sent") R.string.ble_prep_run_sent
                        else R.string.ble_prep_saved,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.success,
                )
            }
        }
    }
}

// ================= ROADMAP F6：信标管理卡 =================

/** 信标管理卡：添加/删除/阈值调整（最多 4 个），保存走 BeaconRegistry。 */
@Composable
private fun BeaconManageCard() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val appContext = context.applicationContext
    val colors = RoadbookTheme.colors
    val registry = com.dphonor.roadbook.data.beacon.BeaconRegistry

    var beacons by remember { mutableStateOf(registry.load(appContext)) }
    var macText by remember { mutableStateOf("") }
    var nameText by remember { mutableStateOf("") }
    var enterText by remember { mutableStateOf("-70") }
    var leaveText by remember { mutableStateOf("-80") }
    var hint by remember { mutableStateOf("") }
    var hintError by remember { mutableStateOf(false) }

    fun persist(next: List<com.dphonor.roadbook.data.beacon.BeaconRegistry.Beacon>) {
        if (registry.save(appContext, next)) {
            beacons = next
            hint = ""
            hintError = false
        } else {
            hint = appContext.getString(R.string.ble_beacon_invalid)
            hintError = true
        }
    }

    BleSettingsGroup {
        Column(modifier = Modifier.padding(RoadbookTheme.Spacing.lg)) {
            Text(
                text = stringResource(R.string.ble_beacon_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
            Text(
                text = stringResource(R.string.ble_beacon_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.md))

            if (beacons.isEmpty()) {
                Text(
                    text = stringResource(R.string.ble_beacon_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMuted,
                )
            } else {
                beacons.forEach { beacon ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (beacon.name.isBlank()) beacon.normalizedMac else beacon.name,
                                style = MaterialTheme.typography.bodyLarge,
                            )
                            Text(
                                text = beacon.normalizedMac + " · " +
                                    stringResource(R.string.ble_tune_enter) + " " + beacon.enterDb +
                                    " / " + stringResource(R.string.ble_tune_leave) + " " + beacon.leaveDb,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted,
                            )
                        }
                        com.dphonor.roadbook.designsystem.components.actions.QuietButton(
                            label = stringResource(R.string.ble_beacon_delete),
                            onClick = { persist(registry.remove(beacons, beacon.mac)) },
                            modifier = Modifier.width(88.dp),
                            danger = true,
                        )
                    }
                    Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
                }
            }

            if (beacons.size < com.dphonor.roadbook.data.beacon.BeaconRegistry.MAX_BEACONS) {
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.md))
                OutlinedTextField(
                    value = macText,
                    onValueChange = { macText = it.uppercase().take(17) },
                    label = { Text(stringResource(R.string.ble_beacon_mac_hint)) },
                    textStyle = MaterialTheme.typography.bodyLarge,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
                OutlinedTextField(
                    value = nameText,
                    onValueChange = { nameText = it.take(24) },
                    label = { Text(stringResource(R.string.ble_beacon_name_hint)) },
                    textStyle = MaterialTheme.typography.bodyLarge,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.ble_beacon_enter),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = enterText,
                        onValueChange = { enterText = it.filter { c -> c.isDigit() || c == '-' }.take(4) },
                        textStyle = MaterialTheme.typography.bodyLarge,
                        singleLine = true,
                        modifier = Modifier.width(96.dp),
                    )
                    Text(
                        text = stringResource(R.string.ble_unit_dbm),
                        color = colors.textMuted,
                        modifier = Modifier.padding(start = RoadbookTheme.Spacing.sm),
                    )
                }
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.ble_beacon_leave),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = leaveText,
                        onValueChange = { leaveText = it.filter { c -> c.isDigit() || c == '-' }.take(4) },
                        textStyle = MaterialTheme.typography.bodyLarge,
                        singleLine = true,
                        modifier = Modifier.width(96.dp),
                    )
                    Text(
                        text = stringResource(R.string.ble_unit_dbm),
                        color = colors.textMuted,
                        modifier = Modifier.padding(start = RoadbookTheme.Spacing.sm),
                    )
                }
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.md))
                com.dphonor.roadbook.designsystem.components.actions.QuietButton(
                    label = stringResource(R.string.ble_beacon_add),
                    onClick = {
                        val enter = enterText.toIntOrNull()
                        val leave = leaveText.toIntOrNull()
                        val next = registry.add(
                            beacons,
                            com.dphonor.roadbook.data.beacon.BeaconRegistry.Beacon(
                                mac = macText,
                                name = nameText,
                                enterDb = enter ?: -70,
                                leaveDb = leave ?: -80,
                                enabled = true,
                            ),
                        )
                        if (next == null) {
                            hint = appContext.getString(
                                if (beacons.size >= com.dphonor.roadbook.data.beacon.BeaconRegistry.MAX_BEACONS) {
                                    R.string.ble_beacon_full
                                } else {
                                    R.string.ble_beacon_invalid
                                },
                            )
                            hintError = true
                        } else {
                            persist(next)
                            hint = appContext.getString(R.string.ble_beacon_saved, next.size)
                            hintError = false
                            macText = ""
                            nameText = ""
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (hint.isNotBlank()) {
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (hintError) colors.danger else colors.success,
                )
            }
        }
    }
}

// ================= ROADMAP F11：充电设置卡 =================

/** 充电设置卡：电量阈值提醒（只通知不发指令）。云端启停开关默认关，仅提示。 */
@Composable
private fun ChargeCard() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val appContext = context.applicationContext
    val colors = RoadbookTheme.colors
    val settings = com.dphonor.roadbook.data.charge.ChargePrefs

    var notifyOn by remember { mutableStateOf(settings.notifyEnabled(appContext)) }
    var threshold by remember { mutableStateOf(settings.thresholdPercent(appContext)) }
    var hint by remember { mutableStateOf("") }

    BleSettingsGroup {
        Column(modifier = Modifier.padding(RoadbookTheme.Spacing.lg)) {
            Text(
                text = stringResource(R.string.ble_charge_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
            Text(
                text = stringResource(R.string.ble_charge_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.md))
            com.dphonor.roadbook.designsystem.components.forms.SwitchRow(
                title = stringResource(R.string.ble_charge_notify),
                subtitle = stringResource(R.string.ble_charge_hint),
                checked = notifyOn,
                onCheckedChange = {
                    notifyOn = it
                    settings.writeNotifyEnabled(appContext, it)
                    hint = ""
                },
            )
            GroupDivider()
            com.dphonor.roadbook.designsystem.components.forms.SliderRow(
                title = stringResource(R.string.ble_charge_threshold),
                value = threshold.toFloat(),
                range = 10f..100f,
                unit = stringResource(R.string.ble_charge_unit_percent),
                onChange = {
                    threshold = it.toInt()
                    settings.writeThresholdPercent(appContext, threshold)
                    hint = appContext.getString(R.string.ble_charge_saved, threshold)
                },
            )
            if (hint.isNotBlank()) {
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.success,
                )
            }
        }
    }
}

// ================= ROADMAP F11：备份/恢复卡 =================

/** 备份/恢复卡：JSON 剪贴板/SAF 双路（白名单导出，敏感字段绝不入包）。 */
@Composable
private fun BackupCard() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val colors = RoadbookTheme.colors
    var message by remember { mutableStateOf("") }
    var pendingExportJson by remember { mutableStateOf("") }

    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
        as? android.content.ClipboardManager

    val exportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: android.net.Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val ok = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { out ->
                out.write(pendingExportJson.toByteArray(Charsets.UTF_8))
            } ?: error("无法打开目标文件")
        }
        message = ok.fold(
            onSuccess = {
                context.getString(R.string.ble_backup_done_export, pendingExportJson.length)
            },
            onFailure = { context.getString(R.string.ble_backup_failed, it.message ?: "SAF") },
        )
    }

    val importLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri: android.net.Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val text = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                input.readBytes().toString(Charsets.UTF_8)
            } ?: error("无法打开文件")
        }
        text.fold(
            onSuccess = { json ->
                val (count, rejected) = com.dphonor.roadbook.data.backup.BackupExporter.restore(context, json)
                message = context.getString(R.string.ble_backup_done_restore, count, rejected.size)
            },
            onFailure = {
                message = context.getString(R.string.ble_backup_failed, it.message ?: "SAF")
            },
        )
    }

    BleSettingsGroup {
        Column(modifier = Modifier.padding(RoadbookTheme.Spacing.lg)) {
            Text(
                text = stringResource(R.string.ble_backup_title),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
            Text(
                text = stringResource(R.string.ble_backup_hint),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.md))

            com.dphonor.roadbook.designsystem.components.actions.QuietButton(
                label = stringResource(R.string.ble_backup_export_clip),
                onClick = {
                    val (json, skipped) = com.dphonor.roadbook.data.backup.BackupExporter.export(context)
                    clipboard?.setPrimaryClip(
                        android.content.ClipData.newPlainText("byd_backup", json),
                    )
                    message = context.getString(R.string.ble_backup_done_export, skipped.size)
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
            com.dphonor.roadbook.designsystem.components.actions.QuietButton(
                label = stringResource(R.string.ble_backup_export_saf),
                onClick = {
                    val (json, skipped) = com.dphonor.roadbook.data.backup.BackupExporter.export(context)
                    pendingExportJson = json
                    message = context.getString(R.string.ble_backup_done_export, skipped.size)
                    exportLauncher.launch("byd-backup-${System.currentTimeMillis()}.json")
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
            com.dphonor.roadbook.designsystem.components.actions.QuietButton(
                label = stringResource(R.string.ble_backup_import_clip),
                onClick = {
                    val clip = clipboard?.primaryClip?.getItemAt(0)?.text?.toString()
                    if (clip.isNullOrBlank()) {
                        message = context.getString(R.string.ble_backup_failed, "剪贴板为空")
                    } else {
                        val (count, rejected) =
                            com.dphonor.roadbook.data.backup.BackupExporter.restore(context, clip)
                        message = context.getString(R.string.ble_backup_done_restore, count, rejected.size)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
            com.dphonor.roadbook.designsystem.components.actions.QuietButton(
                label = stringResource(R.string.ble_backup_import_saf),
                onClick = {
                    importLauncher.launch(arrayOf("application/json", "text/plain"))
                },
                modifier = Modifier.fillMaxWidth(),
            )

            if (message.isNotBlank()) {
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.text,
                )
            }
        }
    }
}

@Composable
private fun ApproachScene(
    approachUnlock: Boolean,
    onApproachUnlockChange: (Boolean) -> Unit,
    cloudOnly: Boolean,
    onCloudOnlyChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    BleSettingsGroup(modifier = modifier) {
        SwitchRow(
            title = stringResource(R.string.ble_approach_unlock_title),
            subtitle = stringResource(R.string.ble_approach_unlock_subtitle),
            checked = approachUnlock,
            onCheckedChange = onApproachUnlockChange
        )
        GroupDivider()
        SwitchRow(
            title = stringResource(R.string.ble_cloud_only_title),
            subtitle = stringResource(R.string.ble_not_wired_subtitle),
            checked = false,
            enabled = false,
            onCheckedChange = {}
        )
        GroupDivider()
        SwitchRow(
            title = stringResource(R.string.ble_power_mode_title),
            subtitle = stringResource(R.string.ble_power_mode_p1),
            checked = false,
            enabled = false,
            onCheckedChange = {}
        )
    }
}

@Composable
private fun LeaveScene(
    autoLock: Boolean,
    onAutoLockChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = RoadbookTheme.colors

    BleSettingsGroup(modifier = modifier) {
        SwitchRow(
            title = stringResource(R.string.ble_leave_autolock_title),
            subtitle = stringResource(R.string.ble_leave_autolock_subtitle),
            checked = autoLock,
            onCheckedChange = onAutoLockChange
        )
        GroupDivider()
        // WiFi 补锁未接入（P1-10）：与其他灰显开关统一写法——checked=false、enabled=false、
        // 回调置空，杜绝「看起来可写」的半假入口。
        SwitchRow(
            title = stringResource(R.string.ble_wifi_relock_title),
            subtitle = stringResource(R.string.ble_not_wired_subtitle),
            checked = false,
            enabled = false,
            onCheckedChange = {}
        )
        GroupDivider()
        // 锁车链只读行：与 lockChain 实际行为一致（锁车→关窗，不含熄火）。
        ReadOnlyRow(
            label = stringResource(R.string.ble_lock_chain_title),
            value = stringResource(R.string.ble_lock_chain_value)
        )
        GroupDivider()
        // 锁车复核：固定 15s 窗口（唯一参数），只读展示。
        ReadOnlyRow(
            label = stringResource(R.string.ble_lock_check_title),
            value = stringResource(R.string.ble_lock_check_value)
        )
        Text(
            text = stringResource(R.string.ble_lock_check_caption),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = RoadbookTheme.Spacing.lg)
                .padding(bottom = RoadbookTheme.Spacing.md)
        )
    }
}

@Composable
private fun PauseScene(
    pauseWifi: Boolean,
    onPauseWifiChange: (Boolean) -> Unit,
    pauseSchedule: Boolean,
    onPauseScheduleChange: (Boolean) -> Unit,
    pauseCharging: Boolean,
    onPauseChargingChange: (Boolean) -> Unit,
    pausedUntil: Long,
    onTempPark: () -> Unit,
    onResumeAutomation: () -> Unit,
    modifier: Modifier = Modifier
) {
    BleSettingsGroup(modifier = modifier) {
        SwitchRow(
            title = stringResource(R.string.ble_pause_wifi_title),
            subtitle = stringResource(R.string.ble_not_wired_subtitle),
            checked = false,
            enabled = false,
            onCheckedChange = {}
        )
        GroupDivider()
        SwitchRow(
            title = stringResource(R.string.ble_pause_time_title),
            subtitle = stringResource(R.string.ble_not_wired_subtitle),
            checked = false,
            enabled = false,
            onCheckedChange = {}
        )
        GroupDivider()
        SwitchRow(
            title = stringResource(R.string.ble_pause_charge_title),
            subtitle = stringResource(R.string.ble_not_wired_subtitle),
            checked = false,
            enabled = false,
            onCheckedChange = {}
        )
        GroupDivider()
        // 临时下车：官方 TEMP_AWAY，最长 60 分钟，只拦自动锁车/熄火、不拦自动解锁；
        // 手动控制不受影响。窗口内显示「恢复自动化」。
        val pausedNow = pausedUntil > System.currentTimeMillis()
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(RoadbookTheme.Spacing.lg)
        ) {
            com.dphonor.roadbook.designsystem.components.actions.QuietButton(
                label = stringResource(
                    if (pausedNow) R.string.ble_resume_automation_action
                    else R.string.ble_temp_park_action
                ),
                onClick = if (pausedNow) onResumeAutomation else onTempPark,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun BleSettingsGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = RoadbookTheme.colors

    // v3：去掉 1dp 描边卡片框（审计：边框太丑），只保留 surface 底 + 圆角，
    // 与首页卡片视觉语言一致。
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(content = content)
    }
}

@Composable
private fun GroupDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = RoadbookTheme.Spacing.lg),
        color = RoadbookTheme.colors.line
    )
}

@Composable
private fun ReadOnlyRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val colors = RoadbookTheme.colors

    Row(
        modifier = modifier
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
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.text,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.md))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyLarge,
            color = colors.textSecondary,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f)
        )
    }
}

private enum class BleScene(
    @StringRes val labelRes: Int,
    @StringRes val descriptionRes: Int
) {
    Wave(
        labelRes = R.string.ble_tab_wave,
        descriptionRes = R.string.ble_scene_wave_description
    ),
    Approach(
        labelRes = R.string.ble_scene_approach,
        descriptionRes = R.string.ble_scene_approach_description
    ),
    Leave(
        labelRes = R.string.ble_scene_leave,
        descriptionRes = R.string.ble_scene_leave_description
    ),
    Prep(
        labelRes = R.string.ble_prep_title,
        descriptionRes = R.string.ble_prep_hint
    ),
    Beacon(
        labelRes = R.string.ble_tab_beacon,
        descriptionRes = R.string.ble_scene_beacon_description
    ),
    Charge(
        labelRes = R.string.ble_charge_title,
        descriptionRes = R.string.ble_charge_hint
    ),
    Backup(
        labelRes = R.string.ble_backup_title,
        descriptionRes = R.string.ble_backup_hint
    ),
    Suppress(
        labelRes = R.string.ble_tab_suppress,
        descriptionRes = R.string.ble_scene_suppress_description
    ),
    Pause(
        labelRes = R.string.ble_scene_pause,
        descriptionRes = R.string.ble_scene_pause_description
    ),
}

/**
 * 功能页签（对齐官方版六页签 + ROADMAP F4/F11 新卡）：
 * 阈值 / 走近 / 离开 / 备车 / 信标 / 充电 / 备份 / 抑制 / 临停。
 * 9 个横向胶囊，每行 3 个；每个至少 48dp 高，保证可点。
 */
@Composable
private fun FeatureTabs(
    selected: BleScene,
    onSelect: (BleScene) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)) {
        BleScene.entries.chunked(3).forEach { rowScenes ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
            ) {
                rowScenes.forEach { scene ->
                    TabPill(
                        scene = scene,
                        selected = scene == selected,
                        onClick = { onSelect(scene) },
                        modifier = Modifier.weight(1f)
                    )
                }
                // 最后一行不足 3 个时补空占位，保持每行等宽。
                repeat(3 - rowScenes.size) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun TabPill(
    scene: BleScene,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = RoadbookTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(RoadbookTheme.Radius.pill),
        color = if (selected) colors.accent else colors.surface,
        contentColor = if (selected) colors.onAccent else colors.textSecondary,
        border = if (selected) null else BorderStroke(1.dp, colors.line),
        modifier = modifier.heightIn(min = RoadbookTheme.Size.touchMin)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = RoadbookTheme.Size.touchMin)
                .padding(horizontal = RoadbookTheme.Spacing.xs),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(scene.labelRes),
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.Center,
                maxLines = 1
            )
        }
    }
}

/**
 * 波形调整卡（对齐官方版「波形调整」）：阈值（进入/离开，与波形阈值线同一份 guard prefs）
 * + 信号平滑度（只读 0.2 + 重置按钮）。
 */
@Composable
private fun WaveTuneCard(controller: BleLiveController?) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val appContext = context.applicationContext
    val colors = RoadbookTheme.colors
    val settings = com.dphonor.roadbook.data.automation.AutomationSettings

    // 阈值唯一事实源：AutomationSettings.enterThreshold/leaveThreshold（guard prefs）。
    // controller 已暴露 automation 时同步跟随（波形拖动改阈值后立即回流）。
    val automation = controller?.automation?.collectAsStateWithLifecycle()?.value
    var enterText by remember { mutableStateOf(settings.enterThreshold(appContext).toString()) }
    var leaveText by remember { mutableStateOf(settings.leaveThreshold(appContext).toString()) }
    var smoothText by remember { mutableStateOf("0.2") }
    var hint by remember { mutableStateOf("") }
    var hintError by remember { mutableStateOf(false) }
    // ROADMAP U3：提示文案全部资源化。stringResource 在组合期解析，把 4 条提示一次取好，
    // saveThresholds / 重置按钮（重组上下文外）只读保存好的值。
    val invalidText = stringResource(R.string.ble_tune_threshold_invalid)
    val savedTemplate = stringResource(R.string.ble_tune_threshold_saved)
    val hysteresisText = stringResource(R.string.ble_tune_threshold_invalid_hysteresis)
    val smoothResetText = stringResource(R.string.ble_tune_smooth_reset)

    LaunchedEffect(automation) {
        automation?.let {
            enterText = it.enterThreshold.toString()
            leaveText = it.leaveThreshold.toString()
        }
    }

    fun saveThresholds() {
        val enter = enterText.toIntOrNull()
        val leave = leaveText.toIntOrNull()
        if (enter == null || leave == null) {
            hint = invalidText
            hintError = true
            return
        }
        if (settings.setThresholds(appContext, enter, leave)) {
            hint = savedTemplate.format(enter, leave)
            hintError = false
        } else {
            hint = hysteresisText
            hintError = true
        }
    }

    BleSettingsGroup {
        Column(modifier = Modifier.padding(RoadbookTheme.Spacing.lg)) {
            Text(
                text = stringResource(R.string.ble_wave_tune_title),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.md))
            Text(
                text = stringResource(R.string.ble_wave_tune_threshold),
                style = MaterialTheme.typography.labelLarge,
                color = colors.link
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)) {
                Text(
                    text = stringResource(R.string.ble_tune_enter),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = enterText,
                    onValueChange = {
                        enterText = it.filter { c -> c.isDigit() || c == '-' }.take(4)
                        saveThresholds()
                    },
                    textStyle = MaterialTheme.typography.bodyLarge,
                    singleLine = true,
                    modifier = Modifier.width(96.dp)
                )
                Text(text = stringResource(R.string.ble_unit_dbm), style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
            }
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)) {
                Text(
                    text = stringResource(R.string.ble_tune_leave),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = leaveText,
                    onValueChange = {
                        leaveText = it.filter { c -> c.isDigit() || c == '-' }.take(4)
                        saveThresholds()
                    },
                    textStyle = MaterialTheme.typography.bodyLarge,
                    singleLine = true,
                    modifier = Modifier.width(96.dp)
                )
                Text(text = stringResource(R.string.ble_unit_dbm), style = MaterialTheme.typography.bodySmall, color = colors.textMuted)
            }
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.md))
            Text(
                text = stringResource(R.string.ble_wave_tune_signal),
                style = MaterialTheme.typography.labelLarge,
                color = colors.link
            )
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)) {
                Text(
                    text = stringResource(R.string.ble_tune_smooth),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = smoothText,
                    onValueChange = { smoothText = it },
                    enabled = false,
                    textStyle = MaterialTheme.typography.bodyLarge,
                    singleLine = true,
                    modifier = Modifier.width(96.dp)
                )
                com.dphonor.roadbook.designsystem.components.actions.QuietButton(
                    label = stringResource(R.string.ble_tune_reset),
                    onClick = {
                        smoothText = "0.2"
                        hint = smoothResetText
                        hintError = false
                    },
                    modifier = Modifier.width(88.dp)
                )
            }
            if (hint.isNotBlank()) {
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
                Text(
                    text = hint,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (hintError) colors.danger else colors.success
                )
            }
        }
    }
}
