package com.dphonor.roadbook.designsystem.components.actions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * Roadbook top bar. Text actions replace an icon dependency: "返回" appears
 * only when [back] is supplied, and "设置" is always available on the right.
 * The title wraps, so a long vehicle or page name increases bar height instead
 * of truncating.
 */
@Composable
fun AppBar(
    title: String,
    onSettings: () -> Unit,
    back: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme

    Surface(
        modifier = modifier.fillMaxWidth(),
        color = colors.surface,
        contentColor = colors.onSurface
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = RoadbookTheme.Size.topBarHeight)
                    .padding(horizontal = RoadbookTheme.Spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (back != null) {
                    AppBarTextAction(
                        label = "返回",
                        onClick = back
                    )
                }
                Text(
                    text = title,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = RoadbookTheme.Spacing.sm)
                        .semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface
                )
                AppBarTextAction(
                    label = "设置",
                    onClick = onSettings
                )
            }
            HorizontalDivider(
                thickness = 1.dp,
                color = colors.outlineVariant
            )
        }
    }
}

@Composable
private fun AppBarTextAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    TextButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(
            minWidth = RoadbookTheme.Size.touchMin,
            minHeight = RoadbookTheme.Size.touchMin
        ),
        contentPadding = PaddingValues(horizontal = RoadbookTheme.Spacing.sm)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
    }
}
