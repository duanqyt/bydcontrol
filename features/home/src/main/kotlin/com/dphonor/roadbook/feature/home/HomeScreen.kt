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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.dphonor.roadbook.core.demo.DemoGarage
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.feature.ble.BleLiveController
import com.dphonor.roadbook.feature.ble.BleMode
import com.dphonor.roadbook.designsystem.components.actions.PrimaryActionCard
import com.dphonor.roadbook.designsystem.components.actions.QuickAction
import com.dphonor.roadbook.designsystem.components.actions.QuickActionGrid
import com.dphonor.roadbook.designsystem.components.actions.SectionHeader
import com.dphonor.roadbook.designsystem.components.actions.StatusPill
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
import kotlin.math.round

private const val ACTION_LOCK = "lock"
private const val ACTION_TRUNK = "trunk"
private const val ACTION_FLASH = "flash"
private const val ACTION_WINDOWS = "windows"
private const val ACTION_AC = "ac"
private const val ACTION_FIND = "find"
private const val ACTION_START = "start"
private const val ACTION_FLAMEOUT = "flameout"
private const val NOTICE_CLEAR_MS = 3_000L

/** 悬浮操作台高度，用于给内容列预留底部空间，避免操作台遮挡最后一条内容。 */
private val HomeDockHeight = 88.dp

/** 滚动边缘渐隐条高度（skill §6、原型 .scroll-edge）：顶栏下缘与操作台上缘各一条。 */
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
 * Vehicle Home for the demo build.
 *
 * The page intentionally has no parameters: AppShell owns the window chrome and
 * navigation. All data comes from [DemoGarage], so this surface stays entirely
 * local to the demo.
 */
@Composable
fun HomeScreen(ble: BleLiveController? = null) {
    val snapshot by DemoGarage.state.collectAsStateWithLifecycle()
    val fallback = remember { kotlinx.coroutines.flow.MutableStateFlow(BleMode.DEMO) }
    val mode by (ble?.mode ?: fallback).collectAsStateWithLifecycle()
    HomeContent(
        snapshot = snapshot,
        real = ble != null && mode == BleMode.REAL,
        ble = ble,
    )
}

@Composable
private fun HomeContent(
    snapshot: VehicleSnapshot,
    real: Boolean = false,
    ble: BleLiveController? = null,
) {
    var localNotice by remember { mutableStateOf<String?>(null) }
    var confirmStart by remember { mutableStateOf<String?>(null) }
    // 滚动状态：驱动顶栏下缘 / 操作台上缘的滚动边缘渐隐（skill §6 adaptivity、原型 .scroll-edge）
    val scrollState = rememberLazyListState()

    LaunchedEffect(localNotice) {
        if (localNotice == null) return@LaunchedEffect
        delay(NOTICE_CLEAR_MS)
        localNotice = null
    }

    val perform: (String) -> Unit = { id ->
        val controller = ble
        if (!real || controller == null) {
            localNotice = "请先在下方切到「真实」模式"
        } else {
            when (id) {
                ACTION_LOCK -> {
                    val unlock = snapshot.locked.value == true
                    controller.run(
                        if (unlock) ActionId.UNLOCK else ActionId.LOCK,
                        if (unlock) "解锁" else "锁车",
                    ) { result ->
                        when (result) {
                            is CommandResult.Confirmed -> {
                                DemoGarage.setLocked(!unlock)
                                localNotice = if (unlock) "已解锁" else "已锁车"
                            }
                            is CommandResult.Failed ->
                                localNotice = "失败：${result.error.userMessage}"
                            else -> Unit
                        }
                    }
                }
                ACTION_TRUNK -> {
                    val open = snapshot.trunkOpen.value == true
                    controller.run(
                        if (open) ActionId.TRUNK_CLOSE else ActionId.TRUNK_OPEN,
                        if (open) "关后备箱" else "开后备箱",
                    ) { result ->
                        when (result) {
                            is CommandResult.Confirmed -> {
                                DemoGarage.setTrunk(!open)
                                localNotice = if (open) "后备箱已关" else "后备箱已开"
                            }
                            is CommandResult.Failed ->
                                localNotice = "失败：${result.error.userMessage}"
                            else -> Unit
                        }
                    }
                }
                ACTION_AC -> {
                    val turnOff = snapshot.ac.value?.on == true
                    controller.run(
                        if (turnOff) ActionId.AC_OFF else ActionId.AC_ON,
                        if (turnOff) "关空调" else "开空调",
                    ) { result ->
                        when (result) {
                            is CommandResult.Confirmed -> {
                                DemoGarage.setAc(!turnOff)
                                localNotice = if (turnOff) "空调已关" else "空调已开"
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
                ACTION_WINDOWS -> controller.run(ActionId.WINDOWS_CLOSE, "关车窗") { result ->
                    when (result) {
                        is CommandResult.Confirmed -> {
                            DemoGarage.setWindowsClosed()
                            localNotice = "车窗已关"
                        }
                        is CommandResult.Failed -> localNotice = "失败：${result.error.userMessage}"
                        else -> Unit
                    }
                }
                ACTION_FIND -> controller.run(ActionId.FIND, "寻车") { result ->
                    localNotice = if (result is CommandResult.Failed) {
                        "失败：${result.error.userMessage}"
                    } else {
                        "寻车已下发"
                    }
                }
                ACTION_START -> confirmStart = "start"
                ACTION_FLAMEOUT -> confirmStart = "flameout"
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
                bottom = RoadbookTheme.Spacing.xxxl + HomeDockHeight
            ),
            verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xl)
        ) {
            item(key = "demo-notice") {
                Column(verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)) {
                    ModeNotice(
                        real = real,
                        onToggle = {
                            ble?.setMode(if (real) BleMode.DEMO else BleMode.REAL)
                        }
                    )
                    ResultRibbon(
                        text = localNotice.orEmpty(),
                        tone = ResultRibbonTone.Info,
                        visible = localNotice != null
                    )
                }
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

        // 滚动边缘渐隐（skill §6、原型 .scroll-edge）：顶栏下缘与操作台上缘各一条，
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

        // 悬浮操作台：Thick 档玻璃，悬浮于内容之上。与顶栏共同构成同屏两层玻璃预算。
        VehicleActionDock(
            snapshot = snapshot,
            onLock = { perform(ACTION_LOCK) },
            onClimate = { perform(ACTION_AC) },
            onFind = { perform(ACTION_FIND) },
            onMain = { perform(ACTION_LOCK) }
        )

        ScrollEdgeFade(
            scrollState = scrollState,
            top = false,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = RoadbookTheme.Size.contentMaxWidth)
                .fillMaxWidth()
                .padding(horizontal = RoadbookTheme.Spacing.lg)
                .padding(bottom = HomeDockHeight + RoadbookTheme.Spacing.lg)
        )
    }

    confirmStart?.let { kind ->
        val isStart = kind == "start"
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmStart = null },
            title = { Text(if (isStart) "启动车辆？" else "熄火？") },
            text = {
                Text(
                    if (isStart) {
                        "会真实下发启动指令。请确认车辆处于 P 挡、周围安全。"
                    } else {
                        "会真实下发熄火指令，车辆将下电。"
                    }
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = {
                        confirmStart = null
                        ble?.run(
                            if (isStart) ActionId.ENGINE_START else ActionId.ENGINE_STOP,
                            if (isStart) "启动" else "熄火",
                        ) { result ->
                            localNotice = when (result) {
                                is CommandResult.Confirmed -> if (isStart) "已启动" else "已熄火"
                                is CommandResult.Failed -> "失败：${result.error.userMessage}"
                                else -> null
                            }
                        }
                    }
                ) { Text("确认") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmStart = null }) {
                    Text("取消")
                }
            },
        )
    }
}

/**
 * 首页悬浮操作台：Thick 档玻璃胶囊，承载最高频的遥控动作。
 *
 * 玻璃纪律：操作台悬浮在可交互内容之上，用 Thick 档——可读性优先于透光（skill §5），
 * 胶囊必须随时可见边界：填充 + 阴影 + 发丝描边三者齐备，避免与内容卡文字相撞（skill §16 Spatiality）。
 * 这是首页唯一与顶栏并列的悬浮功能层，同屏玻璃层数控制在 2 层内。
 * 快捷动作用 Thin 档内嵌、主操作用品牌主色实色按钮，状态语义色不被玻璃白化。
 */
@Composable
private fun BoxScope.VehicleActionDock(
    snapshot: VehicleSnapshot,
    onLock: () -> Unit,
    onClimate: () -> Unit,
    onFind: () -> Unit,
    onMain: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val locked = snapshot.locked.value
    // 主按钮显示下一步动作，与 Hero 的 lockText 逻辑一致：已锁→解锁，未锁→落锁，未知→解锁
    val mainLabel = stringResource(
        when (locked) {
            true -> R.string.home_action_unlock
            false -> R.string.home_action_lock_verb
            null -> R.string.home_action_unlock
        }
    )

    Box(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .padding(horizontal = RoadbookTheme.Spacing.lg)
            .padding(bottom = RoadbookTheme.Spacing.lg)
            .liquidGlass(
                thickness = GlassThickness.Thick,
                shape = RoundedCornerShape(GlassRadius.pill)
            )
            .height(HomeDockHeight)
            .padding(RoadbookTheme.Spacing.sm)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(HomeDockHeight - RoadbookTheme.Spacing.sm * 2),
            horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xs)
        ) {
            // 第一个 tile 固定「车门」，图标/语义随锁状态，与主按钮的下一步动作区分，避免文案重复
            DockAction(
                label = stringResource(R.string.home_dock_door),
                onClick = onLock
            )
            DockAction(
                label = stringResource(R.string.home_action_ac),
                onClick = onClimate
            )
            DockAction(
                label = stringResource(R.string.home_action_find),
                onClick = onFind
            )
            DockPrimaryAction(label = mainLabel, onClick = onMain)
        }
    }
}

@Composable
private fun RowScope.DockAction(label: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        modifier = Modifier
            .weight(1f)
            .heightIn(min = RoadbookTheme.Size.touchMin),
        shape = RoundedCornerShape(GlassRadius.control),
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.surface.copy(alpha = 0.25f),
            contentColor = colors.onSurface
        ),
        border = null
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1
        )
    }
}

@Composable
private fun RowScope.DockPrimaryAction(label: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        modifier = Modifier
            .weight(1.3f)
            .heightIn(min = RoadbookTheme.Size.touchMin),
        shape = RoundedCornerShape(GlassRadius.control),
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.primary,
            contentColor = colors.onPrimary
        ),
        border = null
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1
        )
    }
}

@Composable
private fun ModeNotice(real: Boolean, onToggle: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val roadbookColors = RoadbookTheme.colors
    val accent = if (real) roadbookColors.success else roadbookColors.warning
    val background = if (real) roadbookColors.successSoft else roadbookColors.warningSoft

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.small,
        color = background,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = RoadbookTheme.Spacing.lg, vertical = RoadbookTheme.Spacing.md),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(RoadbookTheme.Spacing.sm)
                    .background(accent, CircleShape)
            )
            Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xs)
            ) {
                Text(
                    text = if (real) "真实车控已开启" else stringResource(R.string.home_demo_mode),
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurface
                )
                Text(
                    text = if (real) {
                        "操作会真实下发到车辆；车况数值来自本机缓存。"
                    } else {
                        stringResource(R.string.home_demo_caption)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = roadbookColors.textSecondary
                )
            }
            androidx.compose.material3.TextButton(onClick = onToggle) {
                Text(text = if (real) "切回本机" else "切到真实")
            }
        }
    }
}

@Composable
private fun VehicleHero(snapshot: VehicleSnapshot) {
    val colors = MaterialTheme.colorScheme
    val roadbookColors = RoadbookTheme.colors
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

    val lockText = when (locked) {
        true -> stringResource(R.string.home_status_locked)
        false -> stringResource(R.string.home_status_unlocked)
        null -> stringResource(R.string.home_status_lock_unknown)
    }
    val lockTone = when (locked) {
        true -> StatusTone.Success
        false -> StatusTone.Info
        null -> StatusTone.Neutral
    }
    val windowText = when {
        !windowsKnown -> stringResource(R.string.home_status_windows_unknown)
        anyWindowOpen -> stringResource(R.string.home_status_windows_open)
        else -> stringResource(R.string.home_status_windows_closed)
    }
    val windowTone = when {
        !windowsKnown -> StatusTone.Neutral
        anyWindowOpen -> StatusTone.Warning
        else -> StatusTone.Success
    }
    val trunkText = when (trunkOpen) {
        true -> stringResource(R.string.home_status_trunk_open)
        false -> stringResource(R.string.home_status_trunk_closed)
        null -> stringResource(R.string.home_status_trunk_unknown)
    }
    val trunkTone = when (trunkOpen) {
        true -> StatusTone.Warning
        false -> StatusTone.Success
        null -> StatusTone.Neutral
    }
    val chargingText = when (charging) {
        true -> stringResource(R.string.home_status_charging)
        false -> stringResource(R.string.home_status_not_charging)
        null -> stringResource(R.string.home_status_charging_unknown)
    }
    val chargingTone = when (charging) {
        true -> StatusTone.Info
        else -> StatusTone.Neutral
    }

    val gridColor = colors.outlineVariant.copy(alpha = 0.22f)
    val glowColor = colors.primary.copy(alpha = 0.06f)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = RoadbookTheme.Elevation.card),
        border = BorderStroke(1.dp, colors.primary.copy(alpha = 0.28f))
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .drawBehind {
                    val step = RoadbookTheme.Spacing.xl.toPx()
                    val hairline = 1.dp.toPx()

                    var x = step
                    while (x < size.width) {
                        drawLine(
                            color = gridColor,
                            start = Offset(x, 0f),
                            end = Offset(x, size.height),
                            strokeWidth = hairline
                        )
                        x += step
                    }

                    var y = step
                    while (y < size.height) {
                        drawLine(
                            color = gridColor,
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = hairline
                        )
                        y += step
                    }

                    drawCircle(
                        color = glowColor,
                        radius = size.width * 0.55f,
                        center = Offset(size.width * 1.02f, size.height * 0.02f)
                    )
                }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(RoadbookTheme.Spacing.xl),
                verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xs)) {
                    Text(
                        text = stringResource(R.string.home_current_vehicle),
                        style = MaterialTheme.typography.bodySmall,
                        color = roadbookColors.textMuted
                    )
                    Text(
                        text = name,
                        style = MaterialTheme.typography.headlineLarge,
                        color = colors.onSurface
                    )
                    PlateChip(plate = plate)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg),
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

                BatteryRouteBar(percent = batteryPercent)

                Column(verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
                    ) {
                        StatusPill(
                            text = lockText,
                            tone = lockTone,
                            modifier = Modifier.weight(1f)
                        )
                        StatusPill(
                            text = windowText,
                            tone = windowTone,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
                    ) {
                        StatusPill(
                            text = trunkText,
                            tone = trunkTone,
                            modifier = Modifier.weight(1f)
                        )
                        StatusPill(
                            text = chargingText,
                            tone = chargingTone,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlateChip(plate: String) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Text(
            text = plate,
            modifier = Modifier.padding(
                horizontal = RoadbookTheme.Spacing.sm,
                vertical = RoadbookTheme.Spacing.xs
            ),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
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
private fun BatteryRouteBar(percent: Int?) {
    val trackColor = MaterialTheme.colorScheme.outlineVariant
    val fillColor = MaterialTheme.colorScheme.primary
    val safePercent = (percent ?: 0).coerceIn(0, 100)

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(RoadbookTheme.Spacing.lg)
    ) {
        val radius = size.height * 0.22f
        val centerY = size.height / 2f
        val startX = radius
        val endX = size.width - radius
        val stroke = radius * 2f

        drawLine(
            color = trackColor,
            start = Offset(startX, centerY),
            end = Offset(endX, centerY),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )

        if (safePercent > 0 && endX > startX) {
            val fillEnd = startX + (endX - startX) * (safePercent / 100f)
            drawLine(
                color = fillColor,
                start = Offset(startX, centerY),
                end = Offset(fillEnd, centerY),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
            drawCircle(
                color = fillColor,
                radius = radius * 0.8f,
                center = Offset(fillEnd, centerY)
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
    val items = listOf(
        QuickAction(
            id = ACTION_LOCK,
            label = if (locked == true) unlockLabel else lockLabel,
            enabled = locked != null
        ),
        QuickAction(
            id = ACTION_TRUNK,
            label = if (trunkOpen == true) "关后备箱" else stringResource(R.string.home_action_trunk)
        ),
        QuickAction(id = ACTION_FLASH, label = stringResource(R.string.home_action_flash)),
        QuickAction(id = ACTION_WINDOWS, label = stringResource(R.string.home_action_windows)),
        QuickAction(id = ACTION_AC, label = stringResource(R.string.home_action_ac)),
        QuickAction(id = ACTION_FIND, label = stringResource(R.string.home_action_find)),
        QuickAction(id = ACTION_START, label = "启动"),
        QuickAction(id = ACTION_FLAMEOUT, label = "熄火"),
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
        HomeContent(snapshot = DemoGarage.state.collectAsState().value)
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
        HomeContent(snapshot = DemoGarage.state.collectAsState().value)
    }
}

