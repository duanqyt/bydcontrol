package com.dphonor.roadbook.shell

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.dphonor.roadbook.R
import com.dphonor.roadbook.core.runtime.LockReview
import com.dphonor.roadbook.designsystem.components.actions.RoadbookIcon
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

/** 顶栏/底栏的横向留白，对应 qinl 顶栏与底栏的内边距。 */
private val BarInset = 0.dp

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
 * settings page. Feature content is provided by placeholder screens until the
 * individual feature tasks land.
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
    // 顶栏与页面背景融合（无玻璃）；底栏为白/黑实色 + 顶部细分割线（qinl 底栏样式）。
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
                GlassBarContainer(topPadding = 0.dp, isTop = false) {
                    NavigationBar(
                        modifier = Modifier.zIndex(1f),
                        containerColor = androidx.compose.ui.graphics.Color.Transparent,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = selectedTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { selectedTab = tab },
                                icon = {
                                    Icon(
                                        painter = painterResource(tab.iconRes),
                                        contentDescription = stringResource(tab.shortLabelRes),
                                        modifier = Modifier.clearAndSetSemantics {},
                                        tint = if (selected) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                },
                                label = { Text(text = stringResource(tab.titleRes)) },
                                modifier = Modifier.heightIn(min = RoadbookTheme.Size.touchMin)
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding).clipToBounds()) {
            if (settingsOpen) {
                SettingsScreen(ble = bleController)
            } else {
                when (selectedTab) {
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
    }
    }
}

/**
 * 顶栏/底栏容器：qinl **无玻璃**。
 *
 * - 顶栏（[isTop]=true）：与页面背景融合，透明容器，仅承担栏高与内边距，
 *   不画玻璃高光、发丝描边与阴影，标题文字直接落在页面底色上。
 * - 底栏（[isTop]=false）：白/黑实色底（跟随主题 surface），顶部一条细分割线，
 *   照 qinl 底栏样式；导航图标选中态用主按钮黑、未选中态用次要灰。
 */
@Composable
private fun GlassBarContainer(
    modifier: Modifier = Modifier,
    topPadding: Dp = 0.dp,
    bottomPadding: Dp = 0.dp,
    isTop: Boolean = true,
    content: @Composable () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    if (isTop) {
        // 顶栏融入页面背景：透明、无描边、无阴影。
        Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = BarInset)
                .padding(top = topPadding, bottom = bottomPadding)
        ) {
            content()
        }
        return
    }

    // 底栏：实色底 + 顶部细分割线（1dp，outlineVariant）。
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = BarInset)
            .padding(top = topPadding, bottom = bottomPadding)
            .background(cs.surface)
            .border(1.dp, cs.outlineVariant, BottomBarBorderShape)
    ) {
        content()
    }
}

/** 底栏顶部分割线形状：上边两点圆角、下边直角，避免分割线超出圆角。 */
private val BottomBarBorderShape = RoundedCornerShape(
    topStart = 0.dp,
    topEnd = 0.dp,
    bottomStart = RoadbookTheme.Radius.card,
    bottomEnd = RoadbookTheme.Radius.card
)

