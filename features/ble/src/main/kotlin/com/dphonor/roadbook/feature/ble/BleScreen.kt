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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
 * BLE presence page for the demo build.
 *
 * The page is intentionally self-contained: it owns no repository, touches no
 * GATT channel and exposes no parameters so the shell can host it as a tab.
 * Every switch and threshold is local demo state, while the visible status is
 * pinned to "demo / disconnected / uncalibrated" so it can never be mistaken
 * for a live vehicle report.
 */
@Composable
fun BleScreen(controller: BleLiveController? = null) {
    var selectedScene by remember { mutableStateOf(BleScene.Approach) }
    var showSignalDiagnosis by remember { mutableStateOf(false) }
    val fallbackMode = remember { kotlinx.coroutines.flow.MutableStateFlow(BleMode.DEMO) }
    val mode by (controller?.mode ?: fallbackMode)
        .collectAsStateWithLifecycle()
    val realMode = controller != null && mode == BleMode.REAL

    androidx.compose.runtime.LaunchedEffect(Unit) { controller?.refreshKey() }

    var approachUnlock by remember { mutableStateOf(false) }
    var cloudOnly by remember { mutableStateOf(false) }
    var cloudFallback by remember { mutableStateOf(false) }

    var leaveAutoLock by remember { mutableStateOf(false) }
    var wifiRelock by remember { mutableStateOf(false) }
    var lockCheckSeconds by remember { mutableStateOf(10f) }

    var pauseWifi by remember { mutableStateOf(false) }
    var pauseSchedule by remember { mutableStateOf(false) }
    var pauseCharging by remember { mutableStateOf(false) }
    var tempParkNoticeVisible by remember { mutableStateOf(false) }

    var enterThreshold by remember { mutableStateOf(-65f) }
    var leaveThreshold by remember { mutableStateOf(-80f) }

    androidx.compose.runtime.LaunchedEffect(controller) {
        controller?.automation?.collect { config ->
            approachUnlock = config.approachUnlock
            leaveAutoLock = config.leaveLock
            enterThreshold = config.enterThreshold.toFloat()
            leaveThreshold = config.leaveThreshold.toFloat()
        }
    }

    val colors = RoadbookTheme.colors
    val sceneLabels = BleScene.entries.map { stringResource(it.labelRes) }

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
                if (controller != null) {
                    val demoLabel = stringResource(R.string.ble_mode_demo)
                    val realLabel = stringResource(R.string.ble_mode_real)
                    Column(
                        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
                    ) {
                        SectionHeader(title = stringResource(R.string.ble_mode_section))
                        SegmentedControl(
                            options = listOf(demoLabel, realLabel),
                            selected = if (mode == BleMode.REAL) realLabel else demoLabel,
                            onSelect = { label ->
                                controller?.setMode(
                                    if (label == realLabel) BleMode.REAL else BleMode.DEMO
                                )
                            }
                        )
                    }
                }

                if (realMode && controller != null) {
                    BleLiveCard(controller = controller)
                }

                if (!realMode) DemoBanner()

                if (!realMode) {
                    ConnectionStatusCard(
                        onOpenDiagnosis = { showSignalDiagnosis = true }
                    )
                }

                Column(
                    verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
                ) {
                    SectionHeader(title = stringResource(R.string.ble_scene_section))
                    SegmentedControl(
                        options = sceneLabels,
                        selected = stringResource(selectedScene.labelRes),
                        onSelect = { label ->
                            val index = sceneLabels.indexOf(label)
                            if (index >= 0) {
                                selectedScene = BleScene.entries[index]
                                tempParkNoticeVisible = false
                            }
                        }
                    )
                    Text(
                        text = stringResource(selectedScene.descriptionRes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textMuted,
                        modifier = Modifier.padding(horizontal = RoadbookTheme.Spacing.xs)
                    )
                }

                when (selectedScene) {
                    BleScene.Approach -> ApproachScene(
                        approachUnlock = approachUnlock,
                        onApproachUnlockChange = {
                            approachUnlock = it
                            controller?.updateAutomation { config ->
                                config.copy(approachUnlock = it)
                            }
                        },
                        cloudOnly = cloudOnly,
                        onCloudOnlyChange = { cloudOnly = it },
                        cloudFallback = cloudFallback,
                        onCloudFallbackChange = { cloudFallback = it }
                    )

                    BleScene.Leave -> LeaveScene(
                        autoLock = leaveAutoLock,
                        onAutoLockChange = {
                            leaveAutoLock = it
                            controller?.updateAutomation { config -> config.copy(leaveLock = it) }
                        },
                        wifiRelock = wifiRelock,
                        onWifiRelockChange = { wifiRelock = it },
                        lockCheckSeconds = lockCheckSeconds,
                        onLockCheckSecondsChange = { lockCheckSeconds = it }
                    )

                    BleScene.Pause -> PauseScene(
                        pauseWifi = pauseWifi,
                        onPauseWifiChange = { pauseWifi = it },
                        pauseSchedule = pauseSchedule,
                        onPauseScheduleChange = { pauseSchedule = it },
                        pauseCharging = pauseCharging,
                        onPauseChargingChange = { pauseCharging = it },
                        onTempPark = {
                            tempParkNoticeVisible = true
                            controller?.pauseAutomation(30)
                        }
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

    if (showSignalDiagnosis) {
        BottomSheet(
            title = stringResource(R.string.ble_diagnose_title),
            onClose = { showSignalDiagnosis = false },
            closeLabel = stringResource(R.string.ble_sheet_close)
        ) {
            Text(
                text = stringResource(R.string.ble_diagnose_description),
                style = MaterialTheme.typography.bodyMedium,
                color = RoadbookTheme.colors.textSecondary
            )
            SliderRow(
                title = stringResource(R.string.ble_threshold_enter),
                value = enterThreshold,
                range = ENTER_THRESHOLD_RANGE,
                unit = stringResource(R.string.ble_unit_dbm),
                onChange = { next ->
                    enterThreshold = next
                    if (leaveThreshold > next - THRESHOLD_HYSTERESIS) {
                        leaveThreshold = (next - THRESHOLD_HYSTERESIS)
                            .coerceIn(LEAVE_THRESHOLD_RANGE)
                    }
                    controller?.updateAutomation { config ->
                        config.copy(
                            enterThreshold = enterThreshold.toInt(),
                            leaveThreshold = leaveThreshold.toInt(),
                        )
                    }
                }
            )
            SliderRow(
                title = stringResource(R.string.ble_threshold_leave),
                value = leaveThreshold,
                range = LEAVE_THRESHOLD_RANGE,
                unit = stringResource(R.string.ble_unit_dbm),
                onChange = { next ->
                    leaveThreshold = next
                    if (enterThreshold < next + THRESHOLD_HYSTERESIS) {
                        enterThreshold = (next + THRESHOLD_HYSTERESIS)
                            .coerceIn(ENTER_THRESHOLD_RANGE)
                    }
                    controller?.updateAutomation { config ->
                        config.copy(
                            enterThreshold = enterThreshold.toInt(),
                            leaveThreshold = leaveThreshold.toInt(),
                        )
                    }
                }
            )
        }
    }
}

@Composable
private fun DemoBanner(modifier: Modifier = Modifier) {
    val colors = RoadbookTheme.colors

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.warningSoft,
        contentColor = colors.warning,
        border = BorderStroke(1.dp, colors.warning.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = RoadbookTheme.Spacing.lg,
                    vertical = RoadbookTheme.Spacing.md
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(RoadbookTheme.Spacing.sm)
                    .background(colors.warning, CircleShape)
            )
            Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
            Text(
                text = stringResource(R.string.ble_demo_banner),
                style = MaterialTheme.typography.bodyLarge,
                color = colors.warning,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun ConnectionStatusCard(
    onOpenDiagnosis: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = RoadbookTheme.colors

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
            Text(
                text = stringResource(R.string.ble_status_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            StatusPill(
                text = stringResource(R.string.ble_status_demo_disconnected),
                tone = StatusTone.Warning
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
            ) {
                ValueTile(
                    label = stringResource(R.string.ble_signal_label),
                    value = stringResource(R.string.ble_signal_unknown),
                    modifier = Modifier.weight(1f)
                )
                ValueTile(
                    label = stringResource(R.string.ble_decision_label),
                    value = stringResource(R.string.ble_decision_uncalibrated),
                    modifier = Modifier.weight(1f)
                )
            }
            Button(
                onClick = onOpenDiagnosis,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = RoadbookTheme.Size.touchMin)
            ) {
                Text(
                    text = stringResource(R.string.ble_diagnose_action),
                    style = MaterialTheme.typography.labelLarge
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
    cloudFallback: Boolean,
    onCloudFallbackChange: (Boolean) -> Unit,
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
            subtitle = stringResource(R.string.ble_cloud_only_subtitle),
            checked = cloudOnly,
            onCheckedChange = onCloudOnlyChange
        )
        GroupDivider()
        SwitchRow(
            title = stringResource(R.string.ble_cloud_fallback_title),
            subtitle = stringResource(R.string.ble_cloud_fallback_subtitle),
            checked = cloudFallback,
            onCheckedChange = onCloudFallbackChange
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
    wifiRelock: Boolean,
    onWifiRelockChange: (Boolean) -> Unit,
    lockCheckSeconds: Float,
    onLockCheckSecondsChange: (Float) -> Unit,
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
        SwitchRow(
            title = stringResource(R.string.ble_wifi_relock_title),
            subtitle = stringResource(R.string.ble_wifi_relock_subtitle),
            checked = wifiRelock,
            onCheckedChange = onWifiRelockChange
        )
        GroupDivider()
        ReadOnlyRow(
            label = stringResource(R.string.ble_lock_chain_title),
            value = stringResource(R.string.ble_lock_chain_value)
        )
        GroupDivider()
        SliderRow(
            title = stringResource(R.string.ble_lock_check_title),
            value = lockCheckSeconds,
            range = LOCK_CHECK_RANGE,
            unit = stringResource(R.string.ble_lock_check_unit),
            onChange = onLockCheckSecondsChange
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
    onTempPark: () -> Unit,
    modifier: Modifier = Modifier
) {
    BleSettingsGroup(modifier = modifier) {
        SwitchRow(
            title = stringResource(R.string.ble_pause_wifi_title),
            subtitle = stringResource(R.string.ble_pause_wifi_subtitle),
            checked = pauseWifi,
            onCheckedChange = onPauseWifiChange
        )
        GroupDivider()
        SwitchRow(
            title = stringResource(R.string.ble_pause_time_title),
            subtitle = stringResource(R.string.ble_pause_time_subtitle),
            checked = pauseSchedule,
            onCheckedChange = onPauseScheduleChange
        )
        GroupDivider()
        SwitchRow(
            title = stringResource(R.string.ble_pause_charge_title),
            subtitle = stringResource(R.string.ble_pause_charge_subtitle),
            checked = pauseCharging,
            onCheckedChange = onPauseChargingChange
        )
        GroupDivider()
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(RoadbookTheme.Spacing.lg)
        ) {
            OutlinedButton(
                onClick = onTempPark,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = RoadbookTheme.Size.touchMin)
            ) {
                Text(
                    text = stringResource(R.string.ble_temp_park_action),
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@Composable
private fun BleSettingsGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = RoadbookTheme.colors

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, colors.line)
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
    Approach(
        labelRes = R.string.ble_scene_approach,
        descriptionRes = R.string.ble_scene_approach_description
    ),
    Leave(
        labelRes = R.string.ble_scene_leave,
        descriptionRes = R.string.ble_scene_leave_description
    ),
    Pause(
        labelRes = R.string.ble_scene_pause,
        descriptionRes = R.string.ble_scene_pause_description
    )
}

private const val THRESHOLD_HYSTERESIS = 5f
private val ENTER_THRESHOLD_RANGE = -85f..-45f
private val LEAVE_THRESHOLD_RANGE = -100f..-60f
private val LOCK_CHECK_RANGE = 3f..30f
