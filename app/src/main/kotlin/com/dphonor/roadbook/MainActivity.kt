package com.dphonor.roadbook

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.shell.AppShell
import com.dphonor.roadbook.shell.AppTab

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Debug-only entry points for smoke tests:
        // adb shell am start -n com.dphonor.roadbook/.MainActivity --es tab BLE
        // adb shell am start -n com.dphonor.roadbook/.MainActivity --ez settings true
        val initialTab = intent.getStringExtra("tab")
            ?.let { name -> runCatching { AppTab.valueOf(name) }.getOrNull() }
            ?: AppTab.VEHICLE
        val openSettings = intent.getBooleanExtra("settings", false)

        setContent {
            RoadbookTheme {
                AppShell(initialTab = initialTab, openSettings = openSettings)
            }
        }
    }
}
