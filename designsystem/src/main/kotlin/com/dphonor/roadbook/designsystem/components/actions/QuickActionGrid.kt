package com.dphonor.roadbook.designsystem.components.actions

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * Two-column shortcut grid. Tiles share the row height so wrapped labels keep
 * the grid aligned; callers keep the number of items small (the home surface
 * uses ten at most).
 */
@Composable
fun QuickActionGrid(
    items: List<QuickAction>,
    onAction: (QuickAction) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
    ) {
        items.chunked(2).forEach { rowItems ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
            ) {
                rowItems.forEach { action ->
                    QuickActionTile(
                        action = action,
                        onAction = onAction,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
                if (rowItems.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun QuickActionTile(
    action: QuickAction,
    onAction: (QuickAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val roadbookColors = RoadbookTheme.colors
    val containerColor = when {
        !action.enabled -> roadbookColors.surfaceSunken
        action.danger -> colors.errorContainer
        else -> colors.surface
    }
    val contentColor = when {
        !action.enabled -> roadbookColors.disabled
        action.danger -> colors.error
        else -> colors.onSurface
    }
    val borderColor = when {
        !action.enabled -> roadbookColors.line
        action.danger -> colors.error.copy(alpha = 0.4f)
        else -> roadbookColors.line
    }
    val markerColor = when {
        !action.enabled -> roadbookColors.disabled
        action.danger -> colors.error
        else -> colors.primary
    }

    Surface(
        onClick = { onAction(action) },
        modifier = modifier,
        enabled = action.enabled,
        shape = MaterialTheme.shapes.medium,
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(
                    horizontal = RoadbookTheme.Spacing.lg,
                    vertical = RoadbookTheme.Spacing.md
                )
                .defaultMinSize(minHeight = RoadbookTheme.Size.touchMin),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(RoadbookTheme.Size.iconMd),
                contentAlignment = Alignment.Center
            ) {
                if (action.danger) {
                    Text(
                        text = "!",
                        style = MaterialTheme.typography.labelLarge,
                        color = markerColor
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(RoadbookTheme.Spacing.sm)
                            .background(markerColor, CircleShape)
                    )
                }
            }
            Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
            Text(
                text = action.label,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                color = contentColor
            )
        }
    }
}
