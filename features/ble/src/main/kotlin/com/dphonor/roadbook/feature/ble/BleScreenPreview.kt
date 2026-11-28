package com.dphonor.roadbook.feature.ble

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

@Preview(
    name = "BLE light",
    showBackground = true,
    widthDp = 390,
    heightDp = 900,
    uiMode = Configuration.UI_MODE_NIGHT_NO
)
@Composable
private fun BleScreenLightPreview() {
    RoadbookTheme(darkTheme = false) {
        BleScreen()
    }
}

@Preview(
    name = "BLE dark",
    showBackground = true,
    widthDp = 390,
    heightDp = 900,
    uiMode = Configuration.UI_MODE_NIGHT_YES
)
@Composable
private fun BleScreenDarkPreview() {
    RoadbookTheme(darkTheme = true) {
        BleScreen()
    }
}
