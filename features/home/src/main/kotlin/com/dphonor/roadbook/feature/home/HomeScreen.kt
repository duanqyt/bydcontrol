package com.dphonor.roadbook.feature.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dphonor.roadbook.core.state.VehicleStateCache
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.runtime.ActionFeedback
import com.dphonor.roadbook.core.runtime.LockReview
import com.dphonor.roadbook.feature.ble.BleLiveController
import com.dphonor.roadbook.feature.home.refresher.CloudLockReviewer
import com.dphonor.roadbook.feature.home.refresher.VehicleStatusRefresher
import com.dphonor.roadbook.designsystem.components.actions.PrimaryActionCard
import com.dphonor.roadbook.designsystem.components.actions.QuickAction
import com.dphonor.roadbook.designsystem.components.actions.QuickActionGrid
import com.dphonor.roadbook.designsystem.components.actions.RoadbookIcon
import com.dphonor.roadbook.designsystem.components.actions.SectionHeader
import com.dphonor.roadbook.designsystem.components.actions.StatusTone
import com.dphonor.roadbook.designsystem.components.actions.ValueTile
import com.dphonor.roadbook.designsystem.components.feedback.ResultRibbon
import com.dphonor.roadbook.designsystem.components.feedback.ResultRibbonTone
import com.dphonor.roadbook.designsystem.components.forms.SwitchRow
import com.dphonor.roadbook.designsystem.components.glass.liquidGlass
import com.dphonor.roadbook.designsystem.theme.GlassRadius
import com.dphonor.roadbook.designsystem.theme.GlassThickness
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.round

private const val ACTION_LOCK = "lock"
private const val ACTION_TRUNK = "trunk"
private const val ACTION_FLASH = "flash"
private const val ACTION_WINDOWS = "windows"
private const val ACTION_AC = "ac"
private const val ACTION_FIND = "find"
private const val ACTION_START = "start"
private const val ACTION_FLAMEOUT = "flameout"
private const val ACTION_VENT = "vent"
private const val NOTICE_CLEAR_MS = 3_000L

/** 滚动边缘渐隐条高度（skill §6、原型 .scroll-edge）：顶栏下缘一条。 */
private val ScrollEdgeHeight = 32.dp

/** 滚动位移超过此值后渐隐条完全显现（有内容压近玻璃边时才出现）。 */
private val ScrollEdgeThreshold = 10.dp

/**
 * 滚动边缘渐隐条：页面底色 → 透明 的纵向渐变，24-32dp 高。
 *
 * 作用（skill §6 adaptivity、原型 .scroll-edge）：内容滚动靠近玻璃边时，先用一条渐隐条
 * 把内容「溶入」页面底色，避免内容直接顶到玻璃边，强化悬浮层与内容的空间分离（§16 Spatiality）。
 * 无内容压近时 alpha=0 不绘制，零开销。
 *
 * @param top true 为顶栏下缘（底色→透明，向下消隐）；false 为操作台上缘（透明→底色，向上消隐）。
 */
@Composable
private fun ScrollEdgeFade(
    scrollState: LazyListState,
    top: Boolean,
    modifier: Modifier = Modifier
) {
    val bg = MaterialTheme.colorScheme.background
    val scrolled = scrollState.firstVisibleItemScrollOffset > ScrollEdgeThreshold.value
    val alpha = if (scrolled) 1f else 0f

    Canvas(
        modifier = modifier
            .size(ScrollEdgeHeight)
            .alpha(alpha)
    ) {
        val brush = Brush.verticalGradient(
            colors = if (top) {
                listOf(bg.copy(alpha = 0.6f), bg.copy(alpha = 0f))
            } else {
                listOf(bg.copy(alpha = 0f), bg.copy(alpha = 0.6f))
            }
        )
        drawRect(brush = brush)
    }
}

/**
 * 车辆首页。
 *
 * 页面无参数：AppShell 拥有窗口壳与导航。数据来自 [VehicleStateCache]（写入点统一属接线冲刺），
 * 动作通过 [BleLiveController] 真实下发；控制器未连接时诚实提示，无演示模式入口。
 * 车况刷新走 [VehicleStatusRefresher]（阶段 2），进页自动拉取 + 手动刷新。
 *
 * @param onGoAuthorize 未授权时跳转账户页扫码引导（审计 V17 空态卡）。
 */
@Composable
fun HomeScreen(
    ble: BleLiveController? = null,
    onGoAuthorize: () -> Unit = {},
    actionFeedback: ActionFeedback? = null,
) {
    val snapshot by VehicleStateCache.state.collectAsStateWithLifecycle()
    val refreshUi by VehicleStatusRefresher.ui.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val appContext = LocalContext.current.applicationContext

    HomeContent(
        snapshot = snapshot,
        ble = ble,
        onGoAuthorize = onGoAuthorize,
        actionFeedback = actionFeedback,
        fetching = refreshUi.fetching,
        statusError = refreshUi.statusError,
        onRefresh = {
            scope.launch {
                VehicleStatusRefresher.refresh(appContext)
            }
        },
    )
}

@Composable
private fun HomeContent(
    snapshot: VehicleSnapshot,
    ble: BleLiveController? = null,
    onGoAuthorize: () -> Unit = {},
    actionFeedback: ActionFeedback? = null,
    fetching: Boolean = false,
    statusError: String? = null,
    onRefresh: () -> Unit = {},
) {
    var localNotice by remember { mutableStateOf<String?>(null) }
    // 二次确认目标：start=启动、flameout=熄火、windows=关车窗、trunk=开关后备箱、vent=透气
    var confirmAction by remember { mutableStateOf<String?>(null) }
    // 滚动状态：驱动顶栏下缘的滚动边缘渐隐（skill §6、原型 .scroll-edge）
    val scrollState = rememberLazyListState()
    val appContext = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()

    LaunchedEffect(localNotice) {
        if (localNotice == null) return@LaunchedEffect
        delay(NOTICE_CLEAR_MS)
        localNotice = null
    }

    // 进页 LaunchedEffect 拉取一次真实车况（阶段 2：真实车况上屏）
    LaunchedEffect(Unit) {
        VehicleStatusRefresher.refresh(appContext)
    }

    // 未授权时显示「去授权」引导条，点击跳账户页扫码
    val showAuthorize = statusError == VehicleStatusRefresher.ERR_NOT_AUTHORIZED

    // 预先在组合期解析文案，避免在非 @Composable 回调里调 stringResource
    val textAcOff = stringResource(R.string.home_notice_ac_off)
    val textVentBleHint = stringResource(R.string.home_notice_vent_ble_hint)
    val textVentDispatched = stringResource(R.string.home_notice_vent_dispatched)
    val textStartConfirmed = stringResource(R.string.home_notice_start_confirmed)
    val textStopDispatched = stringResource(R.string.home_notice_stop_dispatched)
    val textWindowsClosed = stringResource(R.string.home_notice_windows_closed)

    val perform: (String) -> Unit = { id ->
        val controller = ble
        if (controller == null) {
            localNotice = "未连接车辆"
        } else {
            when (id) {
                ACTION_LOCK -> {
                    val unlock = snapshot.locked.value == true
                    val action = if (unlock) LockReview.Action.UNLOCK else LockReview.Action.LOCK
                    val actionAt = System.currentTimeMillis()
                    controller.run(
                        if (unlock) ActionId.UNLOCK else ActionId.LOCK,
                        if (unlock) "解锁" else "锁车",
                    ) { result ->
                        when (result) {
                            is CommandResult.Confirmed -> {
                                VehicleStateCache.setLocked(!unlock)
                                // 锁车/解锁 Confirmed 后触发云端复核（阶段 3）：
                                // 拉新鲜车况，三态文案，拒绝旧缓存报成功。
                                scope.launch {
                                    val reviewResult = CloudLockReviewer.review(
                                        context = appContext,
                                        action = action,
                                        actionAt = actionAt,
                                        feedback = actionFeedback,
                                    )
                                    localNotice = reviewResult.label
                                }
                            }
                            is CommandResult.Failed ->
                                localNotice = "失败：${result.error.userMessage}"
                            else -> Unit
                        }
                    }
                }
                ACTION_TRUNK -> confirmAction = "trunk"
                ACTION_AC -> {
                    val turnOff = snapshot.ac.value?.on == true
                    controller.run(
                        if (turnOff) ActionId.AC_OFF else ActionId.AC_ON,
                        if (turnOff) "关空调" else "开空调",
                    ) { result ->
                        when (result) {
                            is CommandResult.Confirmed -> {
                                VehicleStateCache.setAc(!turnOff)
                                localNotice = if (turnOff) textAcOff else "空调已开"
                            }
                            is CommandResult.Failed ->
                                localNotice = "失败：${result.error.userMessage}"
                            else -> Unit
                        }
                    }
                }
                ACTION_FLASH -> controller.run(ActionId.FLASH, "闪灯") { result ->
                    localNotice = if (result is CommandResult.Failed) {
                        "失败：${result.error.userMessage}"
                    } else {
                        "闪灯已下发"
                    }
                }
                ACTION_WINDOWS -> confirmAction = "windows"
                ACTION_FIND -> controller.run(ActionId.FIND, "寻车") { result ->
                    localNotice = if (result is CommandResult.Failed) {
                        "失败：${result.error.userMessage}"
                    } else {
                        "寻车已下发"
                    }
                }
                ACTION_START -> confirmAction = "start"
                ACTION_FLAMEOUT -> confirmAction = "flameout"
                ACTION_VENT -> {
                    // 透气：BLE 通道无回执，仅「已下发」；BLE 模式下提示切云端（qinl VehicleScreen.kt:528-532）
                    val isBleMode = controller.mode.value == com.dphonor.roadbook.feature.ble.BleMode.DEMO
                    if (isBleMode) {
                        localNotice = textVentBleHint
                    } else {
                        controller.run(ActionId.WINDOWS_VENT, "透气") { result ->
                            localNotice = if (result is CommandResult.Failed) {
                                "失败：${result.error.userMessage}"
                            } else {
                                textVentDispatched
                            }
                        }
                    }
                }
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = RoadbookTheme.Size.contentMaxWidth)
                .fillMaxWidth(),
            state = scrollState,
            contentPadding = PaddingValues(
                start = RoadbookTheme.Spacing.lg,
                top = RoadbookTheme.Spacing.lg,
                end = RoadbookTheme.Spacing.lg,
                bottom = RoadbookTheme.Spacing.xxxl
            ),
            verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xl)
        ) {
            item(key = "notice") {
                ResultRibbon(
                    text = localNotice.orEmpty(),
                    tone = ResultRibbonTone.Info,
                    visible = localNotice != null
                )
            }
            item(key = "authorize") {
                // 未授权空态卡（审计 V17）：引导扫码授权，点击跳账户页
                if (showAuthorize) {
                    AuthorizeBanner(onClick = onGoAuthorize)
                }
            }
            item(key = "refresh") {
                // 手动刷新按钮：带旋转/加载动画 + fetching 态
                RefreshControl(
                    fetching = fetching,
                    onRefresh = onRefresh,
                )
            }
            item(key = "hero") { VehicleHero(snapshot = snapshot) }
            item(key = "primary") {
                PrimaryVehicleAction(
                    snapshot = snapshot,
                    onClick = { perform(ACTION_LOCK) }
                )
            }
            item(key = "quick") {
                QuickActions(
                    locked = snapshot.locked.value,
                    trunkOpen = snapshot.trunkOpen.value,
                    onAction = perform
                )
            }
            item(key = "climate") {
                ClimateCard(snapshot = snapshot, onToggleAc = { perform(ACTION_AC) })
            }
            item(key = "condition") { VehicleCondition(snapshot = snapshot) }
        }

        // 滚动边缘渐隐（skill §6、原型 .scroll-edge）：顶栏下缘一条，
        // 内容压近时显现，把内容溶入底色，避免直接顶到玻璃边，强化悬浮层与内容的空间分离。
        ScrollEdgeFade(
            scrollState = scrollState,
            top = true,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = RoadbookTheme.Size.contentMaxWidth)
                .fillMaxWidth()
                .padding(horizontal = RoadbookTheme.Spacing.lg)
        )
    }

    confirmAction?.let { kind ->
        val titleText = when (kind) {
            "start" -> stringResource(R.string.home_confirm_start_title)
            "flameout" -> stringResource(R.string.home_confirm_stop_title)
            "windows" -> stringResource(R.string.home_confirm_windows_title)
            "trunk" -> stringResource(R.string.home_confirm_trunk_title)
            else -> stringResource(R.string.home_confirm_default_title)
        }
        val bodyText = when (kind) {
            "start" -> stringResource(R.string.home_confirm_start_body)
            "flameout" -> stringResource(R.string.home_confirm_stop_body)
            "windows" -> stringResource(R.string.home_confirm_windows_body)
            "trunk" -> {
                val open = snapshot.trunkOpen.value == true
                if (open) stringResource(R.string.home_confirm_trunk_close_body)
                else stringResource(R.string.home_confirm_trunk_open_body)
            }
            else -> ""
        }
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmAction = null },
            title = { Text(titleText) },
            text = { Text(bodyText) },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        confirmAction = null
                        val controller = ble
                        if (controller == null) {
                            localNotice = "未连接车辆"
                            return@TextButton
                        }
                        when (kind) {
                            "start" -> controller.run(ActionId.ENGINE_START, "启动") { result ->
                                localNotice = when (result) {
                                    is CommandResult.Confirmed -> textStartConfirmed
                                    is CommandResult.Failed -> "失败：${result.error.userMessage}"
                                    else -> null
                                }
                            }
                            "flameout" -> controller.run(ActionId.ENGINE_STOP, "熄火") { result ->
                                localNotice = when (result) {
                                    is CommandResult.Confirmed -> textStopDispatched
                                    is CommandResult.Failed -> "失败：${result.error.userMessage}"
                                    else -> null
                                }
                            }
                            "windows" -> controller.run(ActionId.WINDOWS_CLOSE, "关车窗") { result ->
                                when (result) {
                                    is CommandResult.Confirmed -> {
                                        VehicleStateCache.setWindowsClosed()
                                        localNotice = textWindowsClosed
                                    }
                                    is CommandResult.Failed -> localNotice = "失败：${result.error.userMessage}"
                                    else -> Unit
                                }
                            }
                            "trunk" -> {
                                val open = snapshot.trunkOpen.value == true
                                controller.run(
                                    if (open) ActionId.TRUNK_CLOSE else ActionId.TRUNK_OPEN,
                                    if (open) "关后备箱" else "开后备箱",
                                ) { result ->
                                    when (result) {
                                        is CommandResult.Confirmed -> {
                                            VehicleStateCache.setTrunk(!open)
                                            localNotice = if (open) "后备箱已关" else "后备箱已开"
                                        }
                                        is CommandResult.Failed -> localNotice = "失败：${result.error.userMessage}"
                                        else -> Unit
                                    }
                                }
                            }
                        }
                    }
                ) { Text(stringResource(R.string.home_action_confirm)) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmAction = null }) {
                    Text(stringResource(R.string.home_action_cancel))
                }
            },
        )
    }
}

/**
 * 未授权空态卡（审计 V17）：真实会话未就绪时引导用户跳账户页扫码授权。
 */
@Composable
private fun AuthorizeBanner(onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(RoadbookTheme.Spacing.lg),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
        ) {
            Text(
                text = stringResource(R.string.home_authorize_hint),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            TextButton(onClick = onClick) {
                Text(stringResource(R.string.home_action_go_authorize))
            }
        }
    }
}

/**
 * 手动刷新控件：带旋转加载指示 + fetching 态。fetching 时显示进度条，否则显示「刷新车况」。
 */
@Composable
private fun RefreshControl(
    fetching: Boolean,
    onRefresh: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 40.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (fetching) {
            LinearProgressIndicator(
                modifier = Modifier
                    .weight(1f)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
            )
        } else {
            TextButton(
                onClick = onRefresh,
                modifier = Modifier.weight(1f)
            ) {
                Text(stringResource(R.string.home_action_refresh))
            }
        }
    }
}

@Composable
private fun VehicleHero(snapshot: VehicleSnapshot) {
    val colors = MaterialTheme.colorScheme
    val missing = stringResource(R.string.home_value_missing)
    val name = snapshot.name.value?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.home_unknown_vehicle)
    val plate = snapshot.plate.value?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.home_unknown_plate)
    val batteryPercent = snapshot.batteryPercent.value?.coerceIn(0, 100)
    val rangeKm = snapshot.evRangeKm.value?.coerceAtLeast(0)
    val locked = snapshot.locked.value
    val charging = snapshot.charging.value
    val trunkOpen = snapshot.trunkOpen.value
    val windowsKnown = snapshot.windowsOpen.values.any { it.value != null }
    val anyWindowOpen = snapshot.windowsOpen.values.any { it.value == true }
    val online = snapshot.online.value

    val onlineText = when (online) {
        true -> stringResource(R.string.home_online_online)
        false -> stringResource(R.string.home_online_offline)
        null -> missing
    }
    val lockTone = when (locked) {
        true -> StatusTone.Success
        false -> StatusTone.Info
        null -> StatusTone.Neutral
    }
    // chip 短标签 + 状态副文案（未知态仅「--」）
    val lockChipLabel = stringResource(R.string.home_chip_lock)
    val lockChipStatus = when (locked) {
        true -> stringResource(R.string.home_chip_lock_locked)
        false -> stringResource(R.string.home_chip_lock_unlocked)
        null -> stringResource(R.string.home_value_missing)
    }
    val windowTone = when {
        !windowsKnown -> StatusTone.Neutral
        anyWindowOpen -> StatusTone.Warning
        else -> StatusTone.Success
    }
    val windowChipLabel = stringResource(R.string.home_chip_windows)
    val windowChipStatus = when {
        !windowsKnown -> stringResource(R.string.home_value_missing)
        anyWindowOpen -> stringResource(R.string.home_chip_windows_open)
        else -> stringResource(R.string.home_chip_windows_closed)
    }
    val trunkTone = when (trunkOpen) {
        true -> StatusTone.Warning
        false -> StatusTone.Success
        null -> StatusTone.Neutral
    }
    val trunkChipLabel = stringResource(R.string.home_chip_trunk)
    val trunkChipStatus = when (trunkOpen) {
        true -> stringResource(R.string.home_chip_trunk_open)
        false -> stringResource(R.string.home_chip_trunk_closed)
        null -> stringResource(R.string.home_value_missing)
    }
    val chargingTone = when (charging) {
        true -> StatusTone.Info
        else -> StatusTone.Neutral
    }
    val chargingChipLabel = stringResource(R.string.home_chip_charging)
    val chargingChipStatus = when (charging) {
        true -> stringResource(R.string.home_chip_charging_on)
        false -> stringResource(R.string.home_chip_charging_off)
        null -> stringResource(R.string.home_value_missing)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = RoadbookTheme.Elevation.card),
        border = BorderStroke(1.dp, colors.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(RoadbookTheme.Spacing.xl),
            verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg)
        ) {
            // 第一行：车辆名 + 在线状态
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.headlineLarge,
                    color = colors.onSurface
                )
                PlateChip(plate = plate)
                Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
                OnlinePill(online = online, text = onlineText)
            }

            // 第二行：电量 / 续航大字读数
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xl),
                verticalAlignment = Alignment.Bottom
            ) {
                EnergyMetric(
                    label = stringResource(R.string.home_battery),
                    value = batteryPercent?.toString() ?: missing,
                    unit = stringResource(R.string.home_unit_percent),
                    modifier = Modifier.weight(1f)
                )
                EnergyMetric(
                    label = stringResource(R.string.home_range),
                    value = rangeKm?.toString() ?: missing,
                    unit = stringResource(R.string.home_unit_kilometers),
                    modifier = Modifier.weight(1f)
                )
            }

            // 第三行：锁 / 窗 / 尾箱 / 充电 状态 chip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
            ) {
                StatusChip(
                    icon = RoadbookIcon.Lock,
                    label = lockChipLabel,
                    status = lockChipStatus,
                    tone = lockTone,
                    modifier = Modifier.weight(1f)
                )
                StatusChip(
                    icon = RoadbookIcon.Windows,
                    label = windowChipLabel,
                    status = windowChipStatus,
                    tone = windowTone,
                    modifier = Modifier.weight(1f)
                )
                StatusChip(
                    icon = RoadbookIcon.Trunk,
                    label = trunkChipLabel,
                    status = trunkChipStatus,
                    tone = trunkTone,
                    modifier = Modifier.weight(1f)
                )
                StatusChip(
                    icon = RoadbookIcon.Bolt,
                    label = chargingChipLabel,
                    status = chargingChipStatus,
                    tone = chargingTone,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/**
 * 在线状态 pill：已知态显示在线/离线，未知显示「--」，不放假状态。
 */
@Composable
private fun OnlinePill(online: Boolean?, text: String) {
    val roadbookColors = RoadbookTheme.colors
    val accent = when (online) {
        true -> roadbookColors.success
        false -> roadbookColors.textSecondary
        null -> roadbookColors.textMuted
    }
    val content = when (online) {
        true -> roadbookColors.success
        false -> roadbookColors.textSecondary
        null -> roadbookColors.textMuted
    }

    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = content,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = RoadbookTheme.Spacing.sm,
                vertical = RoadbookTheme.Spacing.xs
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xs)
        ) {
            Box(
                modifier = Modifier
                    .size(RoadbookTheme.Spacing.xs)
                    .background(accent, CircleShape)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = content
            )
        }
    }
}

/**
 * 状态 chip：图标 + 短标签 + 状态副文案（单行，溢出省略，禁止折行）。
 *
 * 短标签（锁车/车窗/尾门/充电）承载类别，副文案承载状态（已锁/未锁/开/关/充电中…）。
 * 未知态副文案仅「--」，语义色仅在已知态，未知态中性灰。
 */
@Composable
private fun StatusChip(
    icon: Int,
    label: String,
    status: String,
    tone: StatusTone,
    modifier: Modifier = Modifier
) {
    val roadbookColors = RoadbookTheme.colors
    val accent = when (tone) {
        StatusTone.Neutral -> roadbookColors.textMuted
        StatusTone.Info -> roadbookColors.info
        StatusTone.Success -> roadbookColors.success
        StatusTone.Warning -> roadbookColors.warning
        StatusTone.Danger -> roadbookColors.danger
        StatusTone.Stale -> roadbookColors.textMuted
    }
    val content = when (tone) {
        StatusTone.Neutral -> roadbookColors.textSecondary
        StatusTone.Info -> roadbookColors.info
        StatusTone.Success -> roadbookColors.success
        StatusTone.Warning -> roadbookColors.warning
        StatusTone.Danger -> roadbookColors.danger
        StatusTone.Stale -> roadbookColors.textSecondary
    }

    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = content,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = RoadbookTheme.Spacing.sm,
                    vertical = RoadbookTheme.Spacing.xs
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xs)
        ) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(RoadbookTheme.Spacing.md)
            )
            // 短标签 + 状态副文案在同一行内，单行不折行，溢出省略
            Text(
                text = "$label $status",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = content,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PlateChip(plate: String) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = RoadbookTheme.colors.textMuted,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Text(
            text = plate,
            modifier = Modifier.padding(
                horizontal = RoadbookTheme.Spacing.sm,
                vertical = RoadbookTheme.Spacing.xs
            ),
            style = MaterialTheme.typography.labelSmall,
            color = RoadbookTheme.colors.textMuted
        )
    }
}

@Composable
private fun EnergyMetric(
    label: String,
    value: String,
    unit: String,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val enlargedText = LocalDensity.current.fontScale > 1.4f
    val valueStyle = if (enlargedText) {
        MaterialTheme.typography.titleLarge
    } else {
        MaterialTheme.typography.displayMedium
    }

    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = RoadbookTheme.colors.textMuted
        )
        Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                style = valueStyle,
                color = colors.onSurface
            )
            Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.xs))
            Text(
                text = unit,
                modifier = Modifier.padding(bottom = RoadbookTheme.Spacing.xs),
                style = MaterialTheme.typography.labelLarge,
                color = RoadbookTheme.colors.textSecondary
            )
        }
    }
}

@Composable
private fun PrimaryVehicleAction(snapshot: VehicleSnapshot, onClick: () -> Unit) {
    val locked = snapshot.locked.value
    val titleRes = when (locked) {
        true -> R.string.home_primary_title_locked
        false -> R.string.home_primary_title_unlocked
        null -> R.string.home_primary_title_unknown
    }
    val subtitleRes = when (locked) {
        true -> R.string.home_primary_subtitle_locked
        false -> R.string.home_primary_subtitle_unlocked
        null -> R.string.home_primary_subtitle_unknown
    }
    val actionRes = when (locked) {
        true -> R.string.home_action_unlock
        false -> R.string.home_action_lock
        null -> R.string.home_action_unavailable
    }

    PrimaryActionCard(
        title = stringResource(titleRes),
        subtitle = stringResource(subtitleRes),
        actionLabel = stringResource(actionRes),
        enabled = locked != null,
        onClick = onClick
    )
}

@Composable
private fun QuickActions(
    locked: Boolean?,
    trunkOpen: Boolean?,
    onAction: (String) -> Unit
) {
    val unlockLabel = stringResource(R.string.home_action_unlock)
    val lockLabel = stringResource(R.string.home_action_lock)
    val lockedIcon = if (locked == true) RoadbookIcon.Unlock else RoadbookIcon.Lock
    val items = listOf(
        QuickAction(
            id = ACTION_LOCK,
            label = if (locked == true) unlockLabel else lockLabel,
            enabled = locked != null,
            iconRes = lockedIcon
        ),
        QuickAction(
            id = ACTION_TRUNK,
            label = if (trunkOpen == true) "关后备箱" else stringResource(R.string.home_action_trunk),
            iconRes = RoadbookIcon.Trunk
        ),
        QuickAction(id = ACTION_FLASH, label = stringResource(R.string.home_action_flash), iconRes = RoadbookIcon.Bolt),
        QuickAction(id = ACTION_WINDOWS, label = stringResource(R.string.home_action_windows), iconRes = RoadbookIcon.Windows),
        QuickAction(id = ACTION_AC, label = stringResource(R.string.home_action_ac), iconRes = RoadbookIcon.Snow),
        QuickAction(id = ACTION_FIND, label = stringResource(R.string.home_action_find), iconRes = RoadbookIcon.Pin),
        QuickAction(
            id = ACTION_START,
            label = stringResource(R.string.home_action_start),
            iconRes = RoadbookIcon.Power
        ),
        // 熄火 tile：标注通道，VPDREMOTEPOWER 未实车验证，绝不把受理当成功
        QuickAction(
            id = ACTION_FLAMEOUT,
            label = stringResource(R.string.home_action_flameout),
            iconRes = RoadbookIcon.Power
        ),
        QuickAction(
            id = ACTION_VENT,
            label = stringResource(R.string.home_action_vent),
            iconRes = RoadbookIcon.Windows
        ),
    )

    Column(verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)) {
        SectionHeader(title = stringResource(R.string.home_quick_section))
        QuickActionGrid(
            items = items,
            onAction = { action -> onAction(action.id) }
        )
    }
}

@Composable
private fun ClimateCard(snapshot: VehicleSnapshot, onToggleAc: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val acState = snapshot.ac.value
    val target = acState?.targetC
    val inside = acState?.insideC ?: snapshot.insideTempC.value
    val outside = acState?.outsideC ?: snapshot.outsideTempC.value
    val isOn = acState?.on == true
    val missing = stringResource(R.string.home_value_missing)
    val targetText = formatTemperature(target).ifBlank { missing }
    val subtitle = stringResource(
        if (isOn) R.string.home_climate_running else R.string.home_climate_off,
        targetText
    )

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.surface,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant)
    ) {
        Column {
            SwitchRow(
                title = stringResource(R.string.home_climate_title),
                subtitle = subtitle,
                checked = isOn,
                enabled = acState?.on != null,
                onCheckedChange = { onToggleAc() }
            )
            HorizontalDivider(color = colors.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = RoadbookTheme.Spacing.lg,
                        vertical = RoadbookTheme.Spacing.md
                    ),
                horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
            ) {
                ClimateMetric(
                    label = stringResource(R.string.home_climate_target),
                    value = target,
                    missing = missing,
                    modifier = Modifier.weight(1f)
                )
                ClimateMetric(
                    label = stringResource(R.string.home_climate_inside),
                    value = inside,
                    missing = missing,
                    modifier = Modifier.weight(1f)
                )
                ClimateMetric(
                    label = stringResource(R.string.home_climate_outside),
                    value = outside,
                    missing = missing,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun ClimateMetric(
    label: String,
    value: Double?,
    missing: String,
    modifier: Modifier = Modifier
) {
    val valueText = if (value == null) {
        missing
    } else {
        stringResource(R.string.home_temperature_value, formatTemperature(value))
    }
    val valueStyle = if (LocalDensity.current.fontScale > 1.4f) {
        MaterialTheme.typography.titleMedium
    } else {
        MaterialTheme.typography.titleLarge
    }

    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = RoadbookTheme.colors.textMuted
        )
        Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
        Text(
            text = valueText,
            style = valueStyle,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun VehicleCondition(snapshot: VehicleSnapshot) {
    val missing = stringResource(R.string.home_value_missing)
    val tireUnit = stringResource(R.string.home_unit_kilopascals)
    val temperatureUnit = stringResource(R.string.home_unit_celsius)
    val metrics = listOf(
        ConditionMetric(
            label = stringResource(R.string.home_tire_front_left),
            value = snapshot.tireKpa.getOrNull(0)?.value?.toString() ?: missing,
            unit = tireUnit
        ),
        ConditionMetric(
            label = stringResource(R.string.home_tire_front_right),
            value = snapshot.tireKpa.getOrNull(1)?.value?.toString() ?: missing,
            unit = tireUnit
        ),
        ConditionMetric(
            label = stringResource(R.string.home_tire_rear_left),
            value = snapshot.tireKpa.getOrNull(2)?.value?.toString() ?: missing,
            unit = tireUnit
        ),
        ConditionMetric(
            label = stringResource(R.string.home_tire_rear_right),
            value = snapshot.tireKpa.getOrNull(3)?.value?.toString() ?: missing,
            unit = tireUnit
        ),
        ConditionMetric(
            label = stringResource(R.string.home_total_mileage),
            value = snapshot.totalMileageKm.value?.toString() ?: missing,
            unit = stringResource(R.string.home_unit_kilometers)
        ),
        ConditionMetric(
            label = stringResource(R.string.home_inside_temperature),
            value = temperatureText(snapshot.insideTempC.value, missing),
            unit = temperatureUnit
        ),
        ConditionMetric(
            label = stringResource(R.string.home_outside_temperature),
            value = temperatureText(snapshot.outsideTempC.value, missing),
            unit = temperatureUnit
        )
    )

    Column(verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)) {
        SectionHeader(title = stringResource(R.string.home_condition_section))
        Column(verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)) {
            metrics.chunked(2).forEach { rowMetrics ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
                ) {
                    rowMetrics.forEach { metric ->
                        ValueTile(
                            label = metric.label,
                            value = metric.value,
                            unit = metric.unit,
                            stale = snapshot.stale,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        )
                    }
                    if (rowMetrics.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

private data class ConditionMetric(
    val label: String,
    val value: String,
    val unit: String
)

private fun temperatureText(value: Double?, missing: String): String {
    val formatted = formatTemperature(value)
    return formatted.ifBlank { missing }
}

private fun formatTemperature(value: Double?): String {
    if (value == null || !value.isFinite()) return ""
    val rounded = round(value * 10.0) / 10.0
    return if (rounded % 1.0 == 0.0) {
        rounded.toInt().toString()
    } else {
        rounded.toString()
    }
}

@Preview(
    name = "Home · 浅色",
    group = "Home",
    showBackground = true,
    widthDp = 390,
    heightDp = 844,
    locale = "zh-rCN"
)
@Composable
private fun HomeScreenLightPreview() {
    RoadbookTheme(darkTheme = false) {
        HomeContent(snapshot = VehicleStateCache.state.collectAsState().value)
    }
}

@Preview(
    name = "Home · 深色",
    group = "Home",
    showBackground = true,
    widthDp = 390,
    heightDp = 844,
    locale = "zh-rCN"
)
@Composable
private fun HomeScreenDarkPreview() {
    RoadbookTheme(darkTheme = true) {
        HomeContent(snapshot = VehicleStateCache.state.collectAsState().value)
    }
}

