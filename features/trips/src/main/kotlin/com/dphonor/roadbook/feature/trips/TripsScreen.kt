package com.dphonor.roadbook.feature.trips

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.components.actions.SectionHeader
import com.dphonor.roadbook.designsystem.components.actions.StatusPill
import com.dphonor.roadbook.designsystem.components.actions.StatusTone
import com.dphonor.roadbook.designsystem.components.actions.ValueTile
import com.dphonor.roadbook.designsystem.components.feedback.EmptyState
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * Trips destination for the B3 demo slice.
 *
 * The screen intentionally owns a small, local fixture set: [DemoGarage][com.dphonor.roadbook.core.demo.DemoGarage]
 * exposes vehicle state only, while trip segmentation and cloud energy data are
 * later data-layer work. Clearing trips therefore only changes local UI state.
 */
@Composable
fun TripsScreen() {
    var tripsVisible by rememberSaveable { mutableStateOf(true) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = RoadbookTheme.Size.contentMaxWidth)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = RoadbookTheme.Spacing.xl,
                    vertical = RoadbookTheme.Spacing.lg
                ),
            verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg)
        ) {
            StatusPill(
                text = stringResource(R.string.trips_demo_notice),
                tone = StatusTone.Info
            )

            Column(
                verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xs)
            ) {
                Text(
                    text = stringResource(R.string.trips_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.semantics { heading() }
                )
                Text(
                    text = stringResource(R.string.trips_subtitle),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            TodaySummary()

            TodayTripSection(
                tripsVisible = tripsVisible,
                onClear = { tripsVisible = false },
                onRestore = { tripsVisible = true }
            )

            EnergyCard()

            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
        }
    }
}

@Composable
private fun TodaySummary() {
    Column(
        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
    ) {
        SectionHeader(title = stringResource(R.string.trips_today_stats))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
        ) {
            ValueTile(
                label = stringResource(R.string.trips_stat_total_distance),
                value = stringResource(R.string.trips_value_one_decimal, totalDistanceKm),
                unit = stringResource(R.string.trips_unit_km),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
            ValueTile(
                label = stringResource(R.string.trips_stat_hev_distance),
                value = stringResource(R.string.trips_value_one_decimal, hevDistanceKm),
                unit = stringResource(R.string.trips_unit_km),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
        ) {
            ValueTile(
                label = stringResource(R.string.trips_stat_ev_distance),
                value = stringResource(R.string.trips_value_one_decimal, evDistanceKm),
                unit = stringResource(R.string.trips_unit_km),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
            ValueTile(
                label = stringResource(R.string.trips_stat_energy),
                value = stringResource(R.string.trips_value_one_decimal, averageKwhPer100Km),
                unit = stringResource(R.string.trips_unit_kwh_per_100km),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            )
        }
    }
}

@Composable
private fun TodayTripSection(
    tripsVisible: Boolean,
    onClear: () -> Unit,
    onRestore: () -> Unit
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
    ) {
        SectionHeader(
            title = stringResource(R.string.trips_today_list),
            actionLabel = if (tripsVisible) {
                stringResource(R.string.trips_clear)
            } else {
                null
            },
            onAction = if (tripsVisible) onClear else null,
            modifier = Modifier.defaultMinSize(
                minHeight = RoadbookTheme.Size.touchMin
            )
        )

        if (tripsVisible) {
            Column(
                verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
            ) {
                demoTrips.forEach { trip ->
                    TripCard(trip = trip)
                }
            }
        } else {
            EmptyTripsCard(onRestore = onRestore)
        }
    }
}

@Composable
private fun TripCard(trip: DemoTrip) {
    val roadbookColors = RoadbookTheme.colors

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {},
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, roadbookColors.line)
    ) {
        Column(
            modifier = Modifier.padding(RoadbookTheme.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(RoadbookTheme.Spacing.sm)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xs)
                ) {
                    Text(
                        text = stringResource(
                            R.string.trips_date,
                            trip.month,
                            trip.day
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = roadbookColors.textMuted
                    )
                    Text(
                        text = stringResource(
                            R.string.trips_time_range,
                            stringResource(
                                R.string.trips_clock,
                                trip.startHour,
                                trip.startMinute
                            ),
                            stringResource(
                                R.string.trips_clock,
                                trip.endHour,
                                trip.endMinute
                            )
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            HorizontalDivider(
                thickness = 1.dp,
                color = roadbookColors.line
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
            ) {
                TripMetric(
                    label = stringResource(R.string.trips_metric_distance),
                    value = stringResource(
                        R.string.trips_value_one_decimal,
                        trip.distanceKm
                    ),
                    unit = stringResource(R.string.trips_unit_km),
                    modifier = Modifier.weight(1f)
                )
                TripMetric(
                    label = stringResource(R.string.trips_metric_duration),
                    value = stringResource(
                        R.string.trips_integer,
                        trip.durationMin
                    ),
                    unit = stringResource(R.string.trips_unit_minutes),
                    modifier = Modifier.weight(1f)
                )
                TripMetric(
                    label = stringResource(R.string.trips_metric_energy),
                    value = stringResource(
                        R.string.trips_value_one_decimal,
                        trip.energyAmount
                    ),
                    unit = stringResource(
                        when (trip.energyKind) {
                            EnergyKind.ELECTRIC -> R.string.trips_unit_kwh
                            EnergyKind.FUEL -> R.string.trips_unit_liters
                        }
                    ),
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun TripMetric(
    label: String,
    value: String,
    unit: String,
    modifier: Modifier = Modifier
) {
    val roadbookColors = RoadbookTheme.colors

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xs)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = roadbookColors.textMuted
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = unit,
            style = MaterialTheme.typography.bodySmall,
            color = roadbookColors.textMuted
        )
    }
}

@Composable
private fun EmptyTripsCard(onRestore: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, RoadbookTheme.colors.line)
    ) {
        EmptyState(
            title = stringResource(R.string.trips_empty_title),
            message = stringResource(R.string.trips_empty_message),
            actionLabel = stringResource(R.string.trips_empty_action),
            onAction = onRestore,
            compact = true
        )
    }
}

@Composable
private fun EnergyCard() {
    val colors = MaterialTheme.colorScheme
    val roadbookColors = RoadbookTheme.colors
    val chartDescription = stringResource(R.string.trips_energy_chart_description)
    val chartHeight = RoadbookTheme.Spacing.xxxl * 2f
    val maxBarValue = energyBars.maxOrNull() ?: 1.0
    val electricAverage = energyBars.average()

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.surface,
        border = BorderStroke(1.dp, roadbookColors.line)
    ) {
        Column(
            modifier = Modifier.padding(RoadbookTheme.Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg)
        ) {
            SectionHeader(title = stringResource(R.string.trips_energy_title))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.md)
            ) {
                EnergyMetric(
                    label = stringResource(R.string.trips_energy_electric),
                    value = stringResource(
                        R.string.trips_value_one_decimal,
                        electricAverage
                    ),
                    unit = stringResource(R.string.trips_unit_kwh_per_100km),
                    modifier = Modifier.weight(1f)
                )
                EnergyMetric(
                    label = stringResource(R.string.trips_energy_fuel),
                    value = stringResource(
                        R.string.trips_value_one_decimal,
                        NEAR_50KM_FUEL_L_PER_100KM
                    ),
                    unit = stringResource(R.string.trips_unit_l_per_100km),
                    modifier = Modifier.weight(1f)
                )
                EnergyMetric(
                    label = stringResource(R.string.trips_energy_average),
                    value = stringResource(
                        R.string.trips_value_one_decimal,
                        averageKwhPer100Km
                    ),
                    unit = stringResource(R.string.trips_unit_kwh_equivalent),
                    modifier = Modifier.weight(1f)
                )
            }

            HorizontalDivider(
                thickness = 1.dp,
                color = roadbookColors.line
            )

            Column(
                verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm),
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(
                        text = stringResource(R.string.trips_energy_chart_title),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = stringResource(R.string.trips_energy_chart_caption),
                        style = MaterialTheme.typography.bodySmall,
                        color = roadbookColors.textMuted
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(chartHeight)
                        .clearAndSetSemantics {
                            contentDescription = chartDescription
                        },
                    horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm),
                    verticalAlignment = Alignment.Bottom
                ) {
                    energyBars.forEach { value ->
                        val ratio = (value / maxBarValue).toFloat()
                        val barHeight = (chartHeight * ratio)
                            .coerceAtLeast(RoadbookTheme.Spacing.xs)
                        val barColor = if (value >= electricAverage) {
                            colors.tertiary
                        } else {
                            colors.primary
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(barHeight)
                                .background(barColor, MaterialTheme.shapes.small)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.lg)
                ) {
                    LegendItem(
                        color = colors.primary,
                        label = stringResource(R.string.trips_energy_below_average),
                        modifier = Modifier.weight(1f)
                    )
                    LegendItem(
                        color = colors.tertiary,
                        label = stringResource(R.string.trips_energy_above_average),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun EnergyMetric(
    label: String,
    value: String,
    unit: String,
    modifier: Modifier = Modifier
) {
    val roadbookColors = RoadbookTheme.colors

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xs)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = roadbookColors.textMuted
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = unit,
            style = MaterialTheme.typography.bodySmall,
            color = roadbookColors.textMuted
        )
    }
}

@Composable
private fun LegendItem(
    color: Color,
    label: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(RoadbookTheme.Spacing.sm)
                .background(color, CircleShape)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = RoadbookTheme.colors.textMuted
        )
    }
}

private enum class EnergyKind {
    ELECTRIC,
    FUEL
}

/**
 * Energy amount is kWh for electric trips and litres for fuel trips.
 */
private data class DemoTrip(
    val month: Int,
    val day: Int,
    val startHour: Int,
    val startMinute: Int,
    val endHour: Int,
    val endMinute: Int,
    val distanceKm: Double,
    val durationMin: Int,
    val energyAmount: Double,
    val energyKind: EnergyKind
)

private val demoTrips = listOf(
    DemoTrip(
        month = 11,
        day = 29,
        startHour = 8,
        startMinute = 12,
        endHour = 8,
        endMinute = 46,
        distanceKm = 18.4,
        durationMin = 34,
        energyAmount = 2.4,
        energyKind = EnergyKind.ELECTRIC
    ),
    DemoTrip(
        month = 11,
        day = 29,
        startHour = 10,
        startMinute = 5,
        endHour = 10,
        endMinute = 38,
        distanceKm = 24.6,
        durationMin = 33,
        energyAmount = 3.6,
        energyKind = EnergyKind.ELECTRIC
    ),
    DemoTrip(
        month = 11,
        day = 29,
        startHour = 14,
        startMinute = 20,
        endHour = 14,
        endMinute = 58,
        distanceKm = 12.8,
        durationMin = 38,
        energyAmount = 0.7,
        energyKind = EnergyKind.FUEL
    ),
    DemoTrip(
        month = 11,
        day = 29,
        startHour = 18,
        startMinute = 10,
        endHour = 18,
        endMinute = 52,
        distanceKm = 31.2,
        durationMin = 42,
        energyAmount = 4.8,
        energyKind = EnergyKind.ELECTRIC
    )
)

private val totalDistanceKm = demoTrips.sumOf { it.distanceKm }
private val hevDistanceKm = demoTrips
    .filter { it.energyKind == EnergyKind.FUEL }
    .sumOf { it.distanceKm }
private val evDistanceKm = totalDistanceKm - hevDistanceKm
private val evEnergyKwh = demoTrips
    .filter { it.energyKind == EnergyKind.ELECTRIC }
    .sumOf { it.energyAmount }
private val averageKwhPer100Km = if (evDistanceKm > 0.0) {
    evEnergyKwh / evDistanceKm * 100.0
} else {
    0.0
}

private val energyBars = listOf(9.8, 12.4, 15.6, 17.2, 16.1, 13.5)
private const val NEAR_50KM_FUEL_L_PER_100KM = 1.8

@Preview(
    name = "Trips light",
    showBackground = true,
    widthDp = 390,
    heightDp = 844
)
@Composable
private fun TripsScreenLightPreview() {
    RoadbookTheme(darkTheme = false) {
        TripsScreen()
    }
}

@Preview(
    name = "Trips dark",
    showBackground = true,
    widthDp = 390,
    heightDp = 844
)
@Composable
private fun TripsScreenDarkPreview() {
    RoadbookTheme(darkTheme = true) {
        TripsScreen()
    }
}
