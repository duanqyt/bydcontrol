package com.dphonor.roadbook.designsystem.components.actions

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * Compact label/value tile for metrics such as tyre pressure or temperature.
 *
 * A blank value becomes "--" (the product's missing-data marker). [stale]
 * mutes the reading, strengthens the border and adds the literal "过期"
 * marker so freshness is not encoded by color alone.
 */
@Composable
fun ValueTile(
    label: String,
    value: String,
    unit: String? = null,
    stale: Boolean = false,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val roadbookColors = RoadbookTheme.colors
    val labelColor = if (stale) roadbookColors.textSecondary else colors.onSurfaceVariant
    val valueColor = if (stale) roadbookColors.textSecondary else colors.onSurface

    Surface(
        modifier = modifier.semantics(mergeDescendants = true) {},
        shape = MaterialTheme.shapes.medium,
        color = if (stale) roadbookColors.surfaceSunken else colors.surface,
        contentColor = valueColor,
        border = BorderStroke(
            width = 1.dp,
            color = if (stale) roadbookColors.lineStrong else roadbookColors.line
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = RoadbookTheme.Spacing.lg,
                    vertical = RoadbookTheme.Spacing.lg
                ),
            verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xs)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = label,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = labelColor
                )
                if (stale) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(RoadbookTheme.Spacing.xs)
                                .background(colors.tertiary, CircleShape)
                        )
                        Text(
                            text = "过期",
                            style = MaterialTheme.typography.bodySmall,
                            color = labelColor
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    text = value.ifBlank { "--" },
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.titleLarge,
                    color = valueColor
                )
                if (!unit.isNullOrBlank()) {
                    Text(
                        text = unit,
                        modifier = Modifier.padding(start = RoadbookTheme.Spacing.xs),
                        style = MaterialTheme.typography.bodySmall,
                        color = labelColor
                    )
                }
            }
        }
    }
}
