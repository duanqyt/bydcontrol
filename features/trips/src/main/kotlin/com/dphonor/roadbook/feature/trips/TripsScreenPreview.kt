package com.dphonor.roadbook.feature.trips

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.tooling.preview.Preview
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * 行程页 @Preview：用 [FakeTripDataProvider] 注入内存假数据，验证「有数据」布局。
 * 仅预览用，生产路径不依赖本文件。
 */
@Preview(name = "Trips light", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_NO)
@Composable
private fun TripsScreenLightPreview() {
    RoadbookTheme(darkTheme = false) {
        CompositionLocalProvider(LocalTripsProvider provides previewTripsProvider()) {
            TripsScreen()
        }
    }
}

@Preview(name = "Trips dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun TripsScreenDarkPreview() {
    RoadbookTheme(darkTheme = true) {
        CompositionLocalProvider(LocalTripsProvider provides previewTripsProvider()) {
            TripsScreen()
        }
    }
}

@Preview(name = "Trips empty", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_NO)
@Composable
private fun TripsScreenEmptyPreview() {
    RoadbookTheme(darkTheme = false) {
        CompositionLocalProvider(LocalTripsProvider provides FakeTripDataProvider()) {
            TripsScreen()
        }
    }
}

/** 预览用数据源：构造一份总里程 + 一周分散的行程，覆盖各分区。 */
@Composable
private fun previewTripsProvider(): TripDataProvider =
    remember {
        val todayStart = TripAggregator.dayStartMs(System.currentTimeMillis())
        val day = 24L * 60 * 60 * 1000L
        val records = listOf(
            tripAt(todayStart + 8 * 3600_000L, 6.4f, 42),
            tripAt(todayStart + 18 * 3600_000L, 3.1f, 25),
            tripAt(todayStart - day + 10 * 3600_000L, 12.0f, 80),
            tripAt(todayStart - 2 * day + 9 * 3600_000L, 5.5f, 40),
            tripAt(todayStart - 3 * day + 11 * 3600_000L, 8.2f, 60),
            tripAt(todayStart - 5 * day + 14 * 3600_000L, 20.6f, 150),
        )
        FakeTripDataProvider(
            snapshot = VehicleSnapshot(totalMileageKm = Field(18426)),
            records = records,
        )
    }

private fun tripAt(endTs: Long, km: Float, durationMin: Long): TripRecord =
    TripRecord(
        startTs = endTs - durationMin * 60_000L,
        endTs = endTs,
        km = km,
        startTotalKm = 1000L,
        endTotalKm = 1000L + km.toLong(),
    )
