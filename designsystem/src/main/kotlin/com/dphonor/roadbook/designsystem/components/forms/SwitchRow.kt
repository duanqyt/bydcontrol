package com.dphonor.roadbook.designsystem.components.forms

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.designsystem.theme.RoadbookTypeScale

/**
 * A settings row with a title, optional supporting text and a Material3 switch.
 *
 * The whole row is the toggle target, so the touch area is never limited to the
 * switch itself. The switch is display-only because [toggleable] owns the
 * semantics and the click handling for the row.
 *
 * Variants: default, checked, unchecked, enabled and disabled. Text is allowed
 * to wrap without a line limit; the minimum row height follows the 48dp touch
 * token.
 */
@Composable
fun SwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = RoadbookTheme.colors

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = RoadbookTheme.Size.touchMin)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .padding(
                horizontal = RoadbookTheme.Spacing.lg,
                vertical = RoadbookTheme.Spacing.md
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = RoadbookTypeScale.bodyStrong,
                color = if (enabled) colors.text else colors.disabled,
                modifier = Modifier.fillMaxWidth()
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
                Text(
                    text = subtitle,
                    style = RoadbookTypeScale.body,
                    color = if (enabled) colors.textMuted else colors.disabled,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.md))

        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.onAccent,
                checkedTrackColor = colors.accent,
                checkedBorderColor = colors.accent,
                uncheckedThumbColor = colors.textMuted,
                uncheckedTrackColor = colors.surfaceSunken,
                uncheckedBorderColor = colors.lineStrong,
                disabledCheckedThumbColor = colors.surface,
                disabledCheckedTrackColor = colors.disabled,
                disabledCheckedBorderColor = colors.disabled,
                disabledUncheckedThumbColor = colors.surface,
                disabledUncheckedTrackColor = colors.surfaceSunken,
                disabledUncheckedBorderColor = colors.disabled
            )
        )
    }
}
