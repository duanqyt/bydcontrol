package com.dphonor.roadbook.designsystem.components.actions

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
 * Semantic tones for [StatusPill]. The tone changes both the container and the
 * leading dot; the accompanying text remains the primary status signal.
 */
enum class StatusTone {
    Neutral,
    Info,
    Success,
    Warning,
    Danger,
    Stale
}

/**
 * Compact status capsule for vehicle state, channel state and freshness.
 *
 * The pill is informational, not clickable, so it uses a compact height while
 * still allowing its text to wrap inside a constrained width.
 */
@Composable
fun StatusPill(
    text: String,
    tone: StatusTone,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val roadbookColors = RoadbookTheme.colors

    val containerColor = when (tone) {
        StatusTone.Neutral -> roadbookColors.surfaceSunken
        StatusTone.Info -> roadbookColors.infoSoft
        StatusTone.Success -> roadbookColors.successSoft
        StatusTone.Warning -> roadbookColors.warningSoft
        StatusTone.Danger -> colors.errorContainer
        StatusTone.Stale -> roadbookColors.surfaceSunken
    }
    val contentColor = when (tone) {
        StatusTone.Neutral -> roadbookColors.textSecondary
        StatusTone.Info -> roadbookColors.info
        StatusTone.Success -> roadbookColors.success
        StatusTone.Warning -> colors.onSurface
        StatusTone.Danger -> colors.error
        StatusTone.Stale -> roadbookColors.textSecondary
    }
    val accentColor = when (tone) {
        StatusTone.Neutral -> roadbookColors.textMuted
        StatusTone.Info -> roadbookColors.info
        StatusTone.Success -> roadbookColors.success
        StatusTone.Warning -> roadbookColors.warning
        StatusTone.Danger -> colors.error
        StatusTone.Stale -> roadbookColors.textMuted
    }
    val borderColor = when (tone) {
        StatusTone.Neutral -> roadbookColors.line
        StatusTone.Info -> roadbookColors.info.copy(alpha = 0.35f)
        StatusTone.Success -> roadbookColors.success.copy(alpha = 0.35f)
        StatusTone.Warning -> roadbookColors.warning.copy(alpha = 0.35f)
        StatusTone.Danger -> colors.error.copy(alpha = 0.35f)
        StatusTone.Stale -> roadbookColors.lineStrong
    }

    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = RoadbookTheme.Spacing.md,
                vertical = RoadbookTheme.Spacing.sm
            ),
            horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(RoadbookTheme.Spacing.sm)
                    .background(accentColor, CircleShape)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor
            )
        }
    }
}
