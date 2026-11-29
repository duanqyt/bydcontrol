package com.dphonor.roadbook.shell

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.dphonor.roadbook.R
import com.dphonor.roadbook.designsystem.components.actions.RoadbookIcon
import com.dphonor.roadbook.designsystem.components.glass.liquidGlass
import com.dphonor.roadbook.designsystem.theme.GlassRadius
import com.dphonor.roadbook.designsystem.theme.GlassThickness
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.feature.account.AccountScreen
import com.dphonor.roadbook.feature.account.KeyProvisioningController
import com.dphonor.roadbook.feature.ble.BleControllerProvider
import com.dphonor.roadbook.feature.ble.BleLiveController
import com.dphonor.roadbook.feature.ble.BleScreen
import com.dphonor.roadbook.feature.home.HomeScreen
import com.dphonor.roadbook.feature.settings.SettingsScreen
import com.dphonor.roadbook.feature.trips.TripsScreen

/** 顶栏/底栏玻璃层的横向留白，对应 HTML 顶栏与操作台的 12px 内边距。 */
private val GlassBarInset = 12.dp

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
    val bleController = BleControllerProvider.get(appContext)
    val keyProvisioner = remember { KeyProvisioningController(appContext) }

    BackHandler(enabled = settingsOpen) {
        settingsOpen = false
    }

    // 背景回到纯净品牌底（暖纸白/石墨黑），无环境光斑（去演示化）。
    // 顶栏/底栏玻璃为静态绘制材质（填充+高光+描边+阴影），叠加在内容之上。
    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            topBar = {
            GlassBarContainer(bottomPadding = 0.dp) {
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
                GlassBarContainer(topPadding = 0.dp) {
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
                    AppTab.VEHICLE -> HomeScreen(ble = bleController)
                    AppTab.BLE -> BleScreen(controller = bleController)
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
 * 悬浮玻璃栏容器：用于顶栏与底部导航，Regular 档玻璃、左右内缩。
 *
 * 玻璃纪律：顶栏/底栏是悬浮在内容之上的功能层，使用 Regular 档玻璃。
 * [topPadding]/[bottomPadding] 由 Scaffold 的栏高度决定，左右内缩对应 HTML 顶栏/操作台的 12px 内边距。
 * 栏本身不承载内容底色，由玻璃材质与发丝描边承担边缘分离。
 */
@Composable
private fun GlassBarContainer(
    modifier: Modifier = Modifier,
    topPadding: Dp = 0.dp,
    bottomPadding: Dp = 0.dp,
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = GlassBarInset)
            .padding(top = topPadding, bottom = bottomPadding)
            .liquidGlass(
                thickness = GlassThickness.Regular,
                shape = RoundedCornerShape(GlassRadius.component)
            )
    ) {
        content()
    }
}

