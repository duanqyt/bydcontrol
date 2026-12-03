package com.dphonor.roadbook.shell

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.R
import com.dphonor.roadbook.core.runtime.LockReview
import com.dphonor.roadbook.data.automation.AutomationSettings
import com.dphonor.roadbook.designsystem.components.actions.RoadbookIcon
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.feature.account.AccountScreen
import com.dphonor.roadbook.feature.account.KeyProvisioningController
import com.dphonor.roadbook.feature.ble.BleControllerProvider
import com.dphonor.roadbook.feature.ble.BleScreen
import com.dphonor.roadbook.feature.home.HomeScreen
import com.dphonor.roadbook.feature.home.refresher.CloudLockReviewer
import com.dphonor.roadbook.feature.settings.SettingsScreen
import com.dphonor.roadbook.feature.trips.TripsScreen
import com.dphonor.roadbook.runtime.AppRuntime
import com.dphonor.roadbook.service.BydControlService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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

    // 服务常驻 + 「开关 = 生效」：App 进入 shell 先无条件拉起一次服务
    // （覆盖冷启动、上次开关为开但本次没有 changes 事件的情况），随后自动化开关
    // 变化时按 shouldRunService 补拉（ble/settings 模块不依赖 service，启停在 app 层做）。
    // 服务不再因开关全关自停；采集由 BydControlService 的 tick 按连接门控（可停）。
    androidx.compose.runtime.LaunchedEffect(Unit) {
        // connectedDevice 类型的前台服务在 Android 14+ 要求 BLUETOOTH_CONNECT；
        // 权限未授予时先不拉起，等用户在蓝牙页授权后自动补启，避免 startForeground 崩溃。
        // 审计 #5 / ROADMAP S7：权限等待加 60s 超时——死循环会阻塞 changes.collect，
        // 权限始终不授予时开关变化将永远无人消费。超时后跳过本次拉起，
        // 服务启动交给后续 changes 事件或下次进 shell。
        kotlinx.coroutines.withTimeoutOrNull(60_000) {
            while (!hasBleConnectPermission(appContext)) {
                delay(1_000)
            }
        }
        if (hasBleConnectPermission(appContext)) {
            BydControlService.start(appContext)
        }
        AutomationSettings.changes.collect {
            val sw = AutomationSettings.readSwitches(appContext)
            if (AutomationSettings.shouldRunService(sw)) {
                BydControlService.start(appContext)
            }
        }
    }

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
                            )
                        }
                    }
                }
                if (settingsOpen) {
                    SettingsScreen(
                        ble = bleController,
                        onGoBle = {
                            settingsOpen = false
                            selectedTab = AppTab.BLE
                        },
                    )
                }
            }
        }
    }
}

/**
 * 底部导航栏（v3 重设计）：干净的悬浮白胶囊。
 *
 * 设计决定（2026-11 UI 大改，审计反馈「形成按钮丑爆了」）：
 * - **去掉玻璃液滴拖选**：旧版拖动时一个 44dp「玻璃液滴」跟随手指 + 弹簧物理，
 *   视觉上像 UI bug 而不是功能（液滴盖住图标、高光描边和底栏描边互相打架）。
 * - 底栏本体：纯白胶囊（surface）、柔和阴影、无描边无高光渐变。
 * - 选中态：图标变品牌蓝 + 蓝色小圆点指示；未选中灰。文字 labelMedium。
 * - 按住拖动切换 tab 的手势保留（无液滴，仅高亮跟随手指）。
 */
@Composable
private fun StoreBottomBar(
    selectedTab: AppTab,
    onSelect: (AppTab) -> Unit
) {
    val colors = RoadbookTheme.colors
    val cs = MaterialTheme.colorScheme

    var barWidthPx by remember { mutableIntStateOf(0) }
    var dragIndex by remember { mutableStateOf<Int?>(null) }

    val tabs = AppTab.entries
    val highlightTab = dragIndex?.let { tabs[it] } ?: selectedTab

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
                .shadow(
                    elevation = 14.dp,
                    shape = RoundedCornerShape(RoadbookTheme.Radius.bar),
                    ambientColor = Color(0x12000000),
                    spotColor = Color(0x1F000000)
                ),
            shape = RoundedCornerShape(RoadbookTheme.Radius.bar),
            color = cs.surface,
            contentColor = cs.onSurface
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(tabs.size) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                val tabWidth = size.width.toFloat() / tabs.size
                                dragIndex = (offset.x / tabWidth).toInt()
                                    .coerceIn(0, tabs.size - 1)
                            },
                            onDragEnd = {
                                dragIndex?.let { idx -> onSelect(tabs[idx]) }
                                dragIndex = null
                            },
                            onDragCancel = { dragIndex = null },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                val tabWidth = size.width.toFloat() / tabs.size
                                dragIndex = (change.position.x / tabWidth).toInt()
                                    .coerceIn(0, tabs.size - 1)
                            }
                        )
                    }
            ) {
                tabs.forEach { tab ->
                    val isHighlighted = tab == highlightTab
                    val isSelected = tab == selectedTab
                    StoreTabItem(
                        tab = tab,
                        highlighted = isHighlighted,
                        selected = isSelected,
                        onClick = { onSelect(tab) },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                    )
                }
            }
        }
    }
}

/** 单个 tab 项：图标 + 文字；selected = 蓝色 + 底部小圆点。 */
@Composable
private fun StoreTabItem(
    tab: AppTab,
    highlighted: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = RoadbookTheme.colors
    val tint = if (selected || highlighted) colors.accent else colors.textSecondary
    Box(
        modifier = modifier
            .clickableNoRipple(onClick),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Icon(
                painter = painterResource(tab.iconRes),
                contentDescription = stringResource(tab.shortLabelRes),
                modifier = Modifier
                    .size(RoadbookTheme.Size.iconLg)
                    .clearAndSetSemantics {},
                tint = tint
            )
            Text(
                text = stringResource(tab.titleRes),
                style = MaterialTheme.typography.labelMedium,
                color = tint
            )
            // 选中指示：品牌蓝小圆点（4dp），比胶囊底更轻。
            Box(
                modifier = Modifier
                    .size(4.dp)
                    .background(
                        color = if (selected) colors.accent else Color.Transparent,
                        shape = CircleShape
                    )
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

/** Android 14+ 的 connectedDevice 前台服务需要运行时蓝牙权限。 */
private fun hasBleConnectPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
        PackageManager.PERMISSION_GRANTED