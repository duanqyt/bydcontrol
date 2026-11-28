package com.dphonor.roadbook

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.shell.AppShell

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RoadbookTheme {
                AppShell()
            }
        }
    }
}
