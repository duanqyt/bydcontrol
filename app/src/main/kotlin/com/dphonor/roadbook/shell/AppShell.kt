package com.dphonor.roadbook.shell

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.zIndex
import com.dphonor.roadbook.R
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.feature.account.AccountScreen
import com.dphonor.roadbook.feature.account.KeyProvisioningController
import com.dphonor.roadbook.feature.ble.BleControllerProvider
import com.dphonor.roadbook.feature.ble.BleLiveController
import com.dphonor.roadbook.feature.ble.BleScreen
import com.dphonor.roadbook.feature.home.HomeScreen
import com.dphonor.roadbook.feature.settings.SettingsScreen
import com.dphonor.roadbook.feature.trips.TripsScreen

/**
 * The four primary destinations. Settings is intentionally not part of this
 * enum because it is pushed on top of the selected destination.
 */
enum class AppTab(
    @StringRes val titleRes: Int,
    @StringRes val shortLabelRes: Int,
    @StringRes val subtitleRes: Int
) {
    VEHICLE(
        titleRes = R.string.tab_vehicle,
        shortLabelRes = R.string.tab_vehicle_short,
        subtitleRes = R.string.vehicle_placeholder_subtitle
    ),
    BLE(
        titleRes = R.string.tab_ble,
        shortLabelRes = R.string.tab_ble_short,
        subtitleRes = R.string.ble_placeholder_subtitle
    ),
    TRIPS(
        titleRes = R.string.tab_trips,
        shortLabelRes = R.string.tab_trips_short,
        subtitleRes = R.string.trips_placeholder_subtitle
    ),
    ACCOUNT(
        titleRes = R.string.tab_account,
        shortLabelRes = R.string.tab_account_short,
        subtitleRes = R.string.account_placeholder_subtitle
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

    Scaffold(
        topBar = {
            if (settingsOpen) {
                TopAppBar(
                    title = { Text(text = stringResource(R.string.settings_title)) },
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
        },
        bottomBar = {
            if (!settingsOpen) {
                NavigationBar(modifier = Modifier.zIndex(1f)) {
                    AppTab.entries.forEach { tab ->
                        NavigationBarItem(
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab },
                            icon = {
                                Text(
                                    text = stringResource(tab.shortLabelRes),
                                    style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.clearAndSetSemantics {}
                                )
                            },
                            label = { Text(text = stringResource(tab.titleRes)) },
                            modifier = Modifier.heightIn(min = RoadbookTheme.Size.touchMin)
                        )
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

