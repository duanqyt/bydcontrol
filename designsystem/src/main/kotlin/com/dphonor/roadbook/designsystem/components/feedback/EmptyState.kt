package com.dphonor.roadbook.designsystem.components.feedback

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.designsystem.theme.RoadbookTypeScale

/**
 * A centered empty state with a small self-drawn route mark, a wrapping title
 * and message, and an optional single action.
 *
 * The action only appears when [actionLabel] is supplied; it is disabled when
 * no [onAction] callback is available. The route mark is drawn from theme
 * colors, so it works in light and dark mode without an icon dependency.
 *
 * Variants: default and compact. Use compact inside a dense card or a bottom
 * sheet.
 */
@Composable
fun EmptyState(
    title: String,
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val colors = RoadbookTheme.colors
    val verticalPadding = if (compact) {
        RoadbookTheme.Spacing.lg
    } else {
        RoadbookTheme.Spacing.xxl
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = RoadbookTheme.Spacing.xl,
                vertical = verticalPadding
            ),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Canvas(modifier = Modifier.size(RoadbookTheme.Size.touchMin)) {
            drawCircle(
                color = colors.accentSoft,
                radius = size.minDimension / 2f
            )
            val strokeWidth = 2.dp.toPx()
            drawLine(
                color = colors.accent,
                start = Offset(size.width * 0.28f, size.height * 0.64f),
                end = Offset(size.width * 0.72f, size.height * 0.36f),
                strokeWidth = strokeWidth,
                cap = StrokeCap.Round
            )
            drawCircle(
                color = colors.accent,
                radius = 3.dp.toPx(),
                center = Offset(size.width * 0.28f, size.height * 0.64f)
            )
            drawCircle(
                color = colors.accent,
                radius = 2.dp.toPx(),
                center = Offset(size.width * 0.72f, size.height * 0.36f)
            )
        }

        Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.lg))

        Text(
            text = title,
            style = if (compact) {
                MaterialTheme.typography.titleMedium
            } else {
                MaterialTheme.typography.titleLarge
            },
            color = colors.text,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .semantics { heading() }
        )

        Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))

        Text(
            text = message,
            style = RoadbookTypeScale.body,
            color = colors.textMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )

        if (!actionLabel.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.lg))
            Button(
                onClick = { onAction?.invoke() },
                enabled = onAction != null,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = RoadbookTheme.Size.touchMin)
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}
