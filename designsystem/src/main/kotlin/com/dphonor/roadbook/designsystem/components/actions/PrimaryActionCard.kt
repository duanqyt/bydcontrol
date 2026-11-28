package com.dphonor.roadbook.designsystem.components.actions

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * The single, strongest action on a screen.
 *
 * The whole card is the touch target. [loading] keeps the card readable while
 * disabling the click and replacing the affordance with a progress indicator;
 * [enabled] false switches every child to the disabled token palette.
 */
@Composable
fun PrimaryActionCard(
    title: String,
    subtitle: String,
    actionLabel: String,
    enabled: Boolean = true,
    loading: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val roadbookColors = RoadbookTheme.colors
    val clickable = enabled && !loading
    val emphasisColor = if (enabled) colors.primary else roadbookColors.disabled
    val titleColor = if (enabled) colors.onSurface else roadbookColors.disabled
    val subtitleColor = if (enabled) colors.onSurfaceVariant else roadbookColors.disabled
    val actionColor = if (enabled) colors.primary else roadbookColors.disabled

    Card(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = RoadbookTheme.Size.touchMin),
        enabled = clickable,
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = colors.surface,
            contentColor = colors.onSurface,
            disabledContainerColor = if (loading && enabled) {
                colors.surface
            } else {
                roadbookColors.surfaceSunken
            },
            disabledContentColor = if (loading && enabled) {
                colors.onSurface
            } else {
                roadbookColors.disabled
            }
        ),
        elevation = CardDefaults.cardElevation(
            defaultElevation = if (enabled) RoadbookTheme.Elevation.card else RoadbookTheme.Elevation.none
        ),
        border = BorderStroke(
            width = 1.dp,
            color = when {
                loading && enabled -> colors.primary.copy(alpha = 0.55f)
                enabled -> colors.primary.copy(alpha = 0.45f)
                else -> roadbookColors.line
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = RoadbookTheme.Spacing.lg,
                    vertical = RoadbookTheme.Spacing.lg
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(RoadbookTheme.Spacing.xs)
                    .height(RoadbookTheme.Size.iconLg)
                    .background(
                        color = emphasisColor,
                        shape = RoundedCornerShape(RoadbookTheme.Radius.pill)
                    )
            )
            Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.md))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = titleColor
                )
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyLarge,
                    color = subtitleColor
                )
            }
            Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.md))
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(RoadbookTheme.Size.iconMd),
                    color = actionColor,
                    strokeWidth = 2.dp
                )
                Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = actionColor,
                    textAlign = TextAlign.End
                )
            } else {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = actionColor,
                    textAlign = TextAlign.End
                )
                Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.xs))
                Text(
                    text = "\u203A",
                    style = MaterialTheme.typography.titleLarge,
                    color = actionColor
                )
            }
        }
    }
}
