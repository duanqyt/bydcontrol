package com.dphonor.roadbook.shell

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.dphonor.roadbook.R
import com.dphonor.roadbook.core.runtime.LockReview
import com.dphonor.roadbook.designsystem.components.actions.RoadbookIcon
import com.dphonor.roadbook.designsystem.components.glass.liquidGlass
import com.dphonor.roadbook.designsystem.theme.GlassThickness
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.feature.account.AccountScreen
import com.dphonor.roadbook.feature.account.KeyProvisioningController
import com.dphonor.roadbook.feature.ble.BleControllerProvider
import com.dphonor.roadbook.feature.ble.BleLiveController
import com.dphonor.roadbook.feature.ble.BleScreen
import com.dphonor.roadbook.feature.home.HomeScreen
import com.dphonor.roadbook.feature.home.refresher.CloudLockReviewer
import com.dphonor.roadbook.feature.settings.SettingsScreen
import com.dphonor.roadbook.feature.trips.TripsScreen
import com.dphonor.roadbook.runtime.AppRuntime
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 悬浮底栏左右外边距（参考商店风格：不贴边悬浮胶囊）。 */
private val FloatingBarInset = 16.dp

/** 底栏总高度（胶囊条本体）。 */
private val FloatingBarHeight = 68.dp

/** 底栏下方（手势区之上）预留间距。 */
private val FloatingBarBottomGap = 8.dp

/** 拖动选择时白色手指气泡直径。 */
private val DragBubbleSize = 44.dp

/**
 * The four primary destinations. Settings is intentionally not part of this
 * enum because it is pushed on top of the selected destination.
 */
enum class AppTab(
    @StringRes val titleRes: Int,
    @StringRes val shortLabelRes: Int,
    @StringRes val subtitleRes: Int,
    @DrawableRes val iconRes: Int
) {
    VEHICLE(
        titleRes = R.string.tab_vehicle,
        shortLabelRes = R.string.tab_vehicle_short,
        subtitleRes = R.string.vehicle_placeholder_subtitle,
        iconRes = RoadbookIcon.Car
    ),
    BLE(
        titleRes = R.string.tab_ble,
        shortLabelRes = R.string.tab_ble_short,
        subtitleRes = R.string.ble_placeholder_subtitle,
        iconRes = RoadbookIcon.Bluetooth
    ),
    TRIPS(
        titleRes = R.string.tab_trips,
        shortLabelRes = R.string.tab_trips_short,
        subtitleRes = R.string.trips_placeholder_subtitle,
        iconRes = RoadbookIcon.Trips
    ),
    ACCOUNT(
        titleRes = R.string.tab_account,
        shortLabelRes = R.string.tab_account_short,
        subtitleRes = R.string.account_placeholder_subtitle,
        iconRes = RoadbookIcon.Person
    )
}

/**
 * Single-activity application shell: top bar, four primary tabs and a pushed
 * settings page.
 *
 * 商店风格交互（本轮按参考录屏分析落地）：
 * - 悬浮胶囊底栏：左右 16dp 边距、28dp 圆角、柔和投影，不贴边。
 * - 底栏支持「按住拖动选择」：白色手指气泡跟随水平拖动，途经图标仅背景亮起，
 *   目标位图标提前进入预选中态（蓝 + 白胶囊），松手提交选中。
 * - Tab 内容切换为交叉淡入（400ms），对齐录屏测得约 1s 渐变（取移动端规范上限）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppShell(
    initialTab: AppTab = AppTab.VEHICLE,
    openSettings: Boolean = false
) {
    var selectedTab by rememberSaveable { mutableStateOf(initialTab) }
    var settingsOpen by rememberSaveable { mutableStateOf(openSettings) }
    val appContext = LocalContext.current.applicationContext
    // 应用运行时装配：构造 TripRecorder/ActionFeedback，注入刷新器与行程页数据源（一次性）。
    val appRuntime = remember { AppRuntime.get(appContext) }
    val bleController = BleControllerProvider.get(appContext)
    val keyProvisioner = remember { KeyProvisioningController(appContext) }
    val shellScope = rememberCoroutineScope()

    BackHandler(enabled = settingsOpen) {
        settingsOpen = false
    }

    // 背景为冷浅灰蓝（暗色为石墨黑），纯色，无环境光斑。
    // 底栏为悬浮白胶囊（跟随主题 surface），页面切换用 AnimatedContent 交叉淡入。
    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            topBar = {
                GlassBarContainer(bottomPadding = 0.dp, isTop = true) {
                    if (settingsOpen) {
                        TopAppBar(
                            title = { Text(text = stringResource(R.string.settings_title)) },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = androidx.compose.ui.graphics.Color.Transparent,
                                titleContentColor = MaterialTheme.colorScheme.onSurface,
                                navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                                actionIconContentColor = MaterialTheme.colorScheme.onSurface
                            ),
                            navigationIcon = {
                                TextButton(
                                    onClick = { settingsOpen = false },
                                    modifier = Modifier.heightIn(min = RoadbookTheme.Size.touchMin),
                                    contentPadding = PaddingValues(horizontal = RoadbookTheme.Spacing.md)
                                ) {
                                    Text(text = stringResource(R.string.action_back))
                                }
                            }
                        )
                    } else {
                        TopAppBar(
                            title = { Text(text = stringResource(R.string.app_name)) },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = androidx.compose.ui.graphics.Color.Transparent,
                                titleContentColor = MaterialTheme.colorScheme.onSurface,
                                navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                                actionIconContentColor = MaterialTheme.colorScheme.onSurface
                            ),
                            actions = {
                                TextButton(
                                    onClick = { settingsOpen = true },
                                    modifier = Modifier.heightIn(min = RoadbookTheme.Size.touchMin),
                                    contentPadding = PaddingValues(horizontal = RoadbookTheme.Spacing.md)
                                ) {
                                    Text(text = stringResource(R.string.action_settings))
                                }
                            }
                        )
                    }
                }
            },
            bottomBar = {
                if (!settingsOpen) {
                    StoreBottomBar(
                        selectedTab = selectedTab,
                        onSelect = { selectedTab = it }
                    )
                }
            }
        ) { innerPadding ->
            Box(modifier = Modifier.padding(innerPadding).clipToBounds()) {
                AnimatedContent(
                    targetState = selectedTab,
                    transitionSpec = {
                        // 页面切换：220ms 交叉淡入（400ms 偏慢拖手感，220ms 是「快而不闪」的甜点）。
                        fadeIn(tween(220)) togetherWith fadeOut(tween(180))
                    },
                    label = "tabCrossfade"
                ) { tab ->
                    Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
                        when (tab) {
                            AppTab.VEHICLE -> HomeScreen(
                                ble = bleController,
                                onGoAuthorize = { selectedTab = AppTab.ACCOUNT },
                                actionFeedback = appRuntime.actionFeedback,
                                onGoSettings = { settingsOpen = true },
                            )
                            AppTab.BLE -> BleScreen(
                                controller = bleController,
                                onLockConfirmed = { actionAt ->
                                    // 锁车链 Confirmed 后触发云端复核（阶段 3），三态文案经 ActionFeedback 记录。
                                    shellScope.launch {
                                        CloudLockReviewer.review(
                                            context = appContext,
                                            action = LockReview.Action.LOCK,
                                            actionAt = actionAt,
                                            feedback = appRuntime.actionFeedback,
                                        )
                                    }
                                },
                            )
                            AppTab.TRIPS -> TripsScreen()
                            AppTab.ACCOUNT -> AccountScreen(
                                keyProvisioner = keyProvisioner,
                                ble = bleController,
                            )
                        }
                    }
                }
                if (settingsOpen) {
                    SettingsScreen(ble = bleController)
                }
            }
        }
    }
}

/**
 * 商店风格悬浮玻璃底栏 + 按住拖动选择。
 *
 * 交互还原（录屏分析 + Liquid Glass 光学模型）：
 * 1. 按住任意 tab 后水平拖动：玻璃液滴跟随手指 x 坐标（clamp 在栏内），
 *    材质 = GlassTokens.Regular（半透明填充 + 顶部高光渐变 + 左上 rim-light 弧 + 双层描边）。
 * 2. 途经图标：仅淡色背景亮起，图标/文字不变色。
 * 3. 拖动目标位（手指当前所指 tab）：图标/文字提前变蓝 + 胶囊底（预选中态）。
 * 4. 松手：提交选中，液滴淡出；页面交叉淡入到新 tab。
 * 5. 单击（无拖动）等价于直接选中。
 */
@Composable
private fun StoreBottomBar(
    selectedTab: AppTab,
    onSelect: (AppTab) -> Unit
) {
    val colors = RoadbookTheme.colors
    val cs = MaterialTheme.colorScheme

    // 拖动状态：barPx = 胶囊条像素宽；dragX = 手指相对胶囊条左缘的 x（px），null = 未拖动。
    var barWidthPx by remember { mutableStateOf(0) }
    var dragX by remember { mutableStateOf<Float?>(null) }

    val tabs = AppTab.entries
    val tabWidthPx = if (barWidthPx > 0) barWidthPx.toFloat() / tabs.size else 0f
    val dragIndex: Int? = dragX?.let { x ->
        if (tabWidthPx > 0f) ((x / tabWidthPx).toInt()).coerceIn(0, tabs.size - 1) else null
    }
    // 预选中目标：拖动中 = 手指所在 tab；静止 = 当前选中。
    val highlightTab = dragIndex ?: selectedTab

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = FloatingBarInset)
            .padding(bottom = FloatingBarBottomGap)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .height(FloatingBarHeight)
                .onSizeChanged { barWidthPx = it.width }
                // 玻璃底栏 v3（BYD 色系）：Regular 档（57% 填充，通透）+ 阴影浮起 +
                // 发丝级顶边高光（1px、峰值 alpha 0x66）——高光只做「受光暗示」，
                // 不再横贯整条顶边（v2 的 1.5px/0xB8 白条是塑料感来源）。
                .shadow(
                    elevation = 16.dp,
                    shape = RoundedCornerShape(RoadbookTheme.Radius.bar),
                    ambientColor = Color(0x14000000),
                    spotColor = Color(0x1F141416)
                )
                .liquidGlass(
                    thickness = GlassThickness.Regular,
                    shape = RoundedCornerShape(RoadbookTheme.Radius.bar)
                )
                .drawBehind {
                    // 全周发丝分隔线 + 顶边 1px 淡高光：受光暗示而非装饰条。
                    val radius = RoadbookTheme.Radius.bar.toPx()
                    val outline = RoundedCornerShape(radius)
                        .createOutline(size, layoutDirection, this)
                    drawOutline(outline, Color(0x24000000), style = Stroke(width = 1f))
                    val topHighlight = Brush.horizontalGradient(
                        colors = listOf(
                            Color(0x00FFFFFF),
                            Color(0x66FFFFFF),
                            Color(0x00FFFFFF)
                        )
                    )
                    drawRoundRect(
                        brush = topHighlight,
                        topLeft = Offset(0f, 0f),
                        size = Size(size.width, 1f),
                        cornerRadius = CornerRadius(radius, radius)
                    )
                }
                .pointerInput(tabs.size) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            dragX = offset.x.coerceIn(0f, size.width.toFloat())
                        },
                        onDragEnd = {
                            dragIndex?.let { idx -> onSelect(tabs[idx]) }
                            dragX = null
                        },
                        onDragCancel = { dragX = null },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            dragX = change.position.x.coerceIn(0f, size.width.toFloat())
                        }
                    )
                },
            shape = RoundedCornerShape(RoadbookTheme.Radius.bar),
            color = Color.Transparent,
            contentColor = cs.onSurface
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Tab 行：图标 + 文字，选中/预选中 = 蓝 + 胶囊底。
                Row {
                    tabs.forEach { tab ->
                        val isHighlighted = tab == highlightTab
                        val isSelected = tab == selectedTab
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            StoreTabItem(
                                tab = tab,
                                highlighted = isHighlighted,
                                selected = isSelected,
                                onClick = { onSelect(tab) },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }

                // 拖动中的玻璃液滴：弹簧跟随手指（damping 0.8 / stiffness 900，
                // 液体的「追手感」——快速拖动时液滴轻微滞后再追上，松手弹性归位）。
                // 真玻璃规格：玻璃填充 + 镜面高光描边（上下亮/左右暗方向性）+ 外发光淡投影，
                // 与 home indicator（纯深灰实心）拉开材质差异。
                val bubbleX = dragX
                val bubbleTarget = bubbleX ?: -1f
                val springX by animateFloatAsState(
                    targetValue = bubbleTarget,
                    animationSpec = spring(
                        dampingRatio = 0.8f,
                        stiffness = 900f
                    ),
                    label = "bubbleSpring"
                )
                if (bubbleX != null) {
                    Box(
                        modifier = Modifier
                            .offset {
                                IntOffset(
                                    x = (springX - DragBubbleSize.toPx() / 2).roundToInt(),
                                    y = ((FloatingBarHeight - DragBubbleSize) / 2).roundToPx()
                                )
                            }
                            .size(DragBubbleSize)
                            .shadow(
                                elevation = 8.dp,
                                shape = CircleShape,
                                ambientColor = Color(0x1A000000),
                                spotColor = Color(0x1F141416)
                            )
                            .liquidGlass(
                                thickness = GlassThickness.Regular,
                                shape = CircleShape
                            )
                            .drawBehind {
                                // 液滴专属方向性描边：顶缘高亮（受光）、底缘暗（背光），
                                // 左右过渡，玻璃厚度感的核心。
                                drawCircle(
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            Color(0xCCFFFFFF),  // 顶缘高光 80%
                                            Color(0x33FFFFFF),  // 中段淡
                                            Color(0x1A000000)   // 底缘暗 10%
                                        ),
                                        startY = 0f,
                                        endY = size.height
                                    ),
                                    radius = size.minDimension / 2f,
                                    style = Stroke(width = 2.dp.toPx())
                                )
                            }
                    )
                }
            }
        }
    }
}

/** 单个 tab 项：图标 + 文字；highlighted = 拖动目标位预选中态。 */
@Composable
private fun StoreTabItem(
    tab: AppTab,
    highlighted: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = RoadbookTheme.colors
    val tint = if (highlighted) colors.accent else colors.textSecondary
    Box(
        modifier = modifier
            .clickableNoRipple(onClick),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(RoadbookTheme.Radius.md),
                color = if (highlighted) colors.accentSoft else Color.Transparent
            ) {
                Icon(
                    painter = painterResource(tab.iconRes),
                    contentDescription = stringResource(tab.shortLabelRes),
                    modifier = Modifier
                        .padding(horizontal = RoadbookTheme.Spacing.lg, vertical = RoadbookTheme.Spacing.xs)
                        .size(RoadbookTheme.Size.iconLg)
                        .clearAndSetSemantics {},
                    tint = tint
                )
            }
            Text(
                text = stringResource(tab.titleRes),
                style = MaterialTheme.typography.labelMedium,
                color = tint
            )
        }
    }
}

/** 去除 Material 涟漪的点击修饰（商店风格里用背景胶囊代替涟漪反馈）。 */
private fun Modifier.clickableNoRipple(onClick: () -> Unit): Modifier =
    this.then(
        Modifier.clickable(
            interactionSource = MutableInteractionSource(),
            indication = null,
            onClick = onClick
        )
    )

/** 兼容旧引用：顶栏容器（本轮保留透明顶栏逻辑）。 */
@Composable
private fun GlassBarContainer(
    modifier: Modifier = Modifier,
    topPadding: Dp = 0.dp,
    bottomPadding: Dp = 0.dp,
    isTop: Boolean = true,
    content: @Composable () -> Unit
) {
    if (isTop) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(top = topPadding, bottom = bottomPadding)
        ) {
            content()
        }
    }
}