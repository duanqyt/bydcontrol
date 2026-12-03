package com.dphonor.roadbook.designsystem.components.forms

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import com.dphonor.roadbook.designsystem.R
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.designsystem.theme.RoadbookTypeScale
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A labelled slider with a tabular live value and optional unit.
 *
 * The value is clamped into [range] before it reaches Material3, and an empty,
 * reversed or non-finite range is rendered as an error instead of crashing the
 * slider. The control keeps a 48dp minimum touch height and the title/value row
 * may wrap at large font scales.
 *
 * Variants: default, enabled, disabled and error (invalid range/value or a
 * caller-supplied [errorText]). Error text uses the Material3 error color.
 */
@Composable
fun SliderRow(
    title: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    unit: String = "",
    enabled: Boolean = true,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    errorText: String? = null
) {
    val colors = RoadbookTheme.colors
    val rangeStart = minOf(range.start, range.endInclusive)
    val rangeEnd = maxOf(range.start, range.endInclusive)
    val rangeIsUsable = rangeStart.isFinite() && rangeEnd.isFinite() && rangeEnd > rangeStart
    val valueIsFinite = value.isFinite()
    val sliderRange = if (rangeIsUsable) rangeStart..rangeEnd else 0f..1f
    val sliderValue = when {
        !rangeIsUsable -> 0f
        !valueIsFinite -> rangeStart
        else -> value.coerceIn(rangeStart, rangeEnd)
    }
    val implicitError = when {
        !rangeIsUsable -> stringResource(R.string.ds_slider_invalid_range)
        !valueIsFinite -> stringResource(R.string.ds_slider_invalid_value)
        else -> null
    }
    val visibleError = errorText ?: implicitError
    val interactive = enabled && rangeIsUsable

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = RoadbookTheme.Spacing.lg,
                vertical = RoadbookTheme.Spacing.sm
            )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = RoadbookTypeScale.bodyStrong,
                color = if (enabled) colors.text else colors.disabled,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.md))
            Text(
                text = valueLabel(
                    value = sliderValue,
                    unit = unit,
                    isUsable = rangeIsUsable && valueIsFinite
                ),
                style = RoadbookTypeScale.bodyStrong,
                color = when {
                    !enabled -> colors.disabled
                    visibleError != null -> MaterialTheme.colorScheme.error
                    else -> colors.accent
                },
                textAlign = TextAlign.End
            )
        }

        Slider(
            value = sliderValue,
            onValueChange = { nextValue ->
                if (interactive) {
                    onChange(nextValue.coerceIn(rangeStart, rangeEnd))
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = RoadbookTheme.Size.touchMin),
            enabled = interactive,
            valueRange = sliderRange,
            colors = SliderDefaults.colors(
                thumbColor = colors.accent,
                activeTrackColor = colors.accent,
                activeTickColor = colors.onAccent,
                inactiveTrackColor = colors.line,
                inactiveTickColor = colors.lineStrong,
                disabledThumbColor = colors.disabled,
                disabledActiveTrackColor = colors.disabled,
                disabledActiveTickColor = colors.surface,
                disabledInactiveTrackColor = colors.surfaceSunken,
                disabledInactiveTickColor = colors.line
            )
        )

        if (visibleError != null) {
            Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
            Text(
                text = visibleError,
                style = RoadbookTypeScale.caption,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

private fun valueLabel(value: Float, unit: String, isUsable: Boolean): String {
    if (!isUsable) return "--"
    val rounded = value.roundToInt()
    val number = if (abs(value - rounded) < 0.05f) {
        rounded.toString()
    } else {
        String.format(Locale.getDefault(), "%.1f", value)
    }
    return if (unit.isBlank()) number else "$number $unit"
}
