package com.dphonor.roadbook.designsystem.components.feedback

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.designsystem.theme.RoadbookTypeScale

/**
 * Semantic tones for [ResultRibbon]. Success resolves to the Roadbook green
 * success pair; error resolves to the Material3 error pair; stale uses the
 * warning pair because it is an age/uncertainty signal, not a failure.
 */
enum class ResultRibbonTone {
    Neutral,
    Info,
    Success,
    Warning,
    Error,
    Stale
}

/** Short alias for call sites that prefer `ResultTone`. */
typealias ResultTone = ResultRibbonTone

/**
 * The action result ribbon from BLUEPRINT §4.7.
 *
 * It deliberately does not collapse "sent but not confirmed" into success:
 * callers pass the exact status text and choose [ResultRibbonTone.Success] only
 * after confirmation. The ribbon animates in and out and is a polite live
 * region so a changed result is announced without interrupting the user.
 */
@Composable
fun ResultRibbon(
    text: String,
    tone: ResultRibbonTone = ResultRibbonTone.Info,
    visible: Boolean = true,
    modifier: Modifier = Modifier
) {
    val palette = ribbonPalette(tone)

    AnimatedVisibility(
        visible = visible,
        modifier = modifier.fillMaxWidth(),
        enter = fadeIn(animationSpec = tween(RoadbookTheme.Motion.fast)) +
            slideInVertically(
                animationSpec = tween(RoadbookTheme.Motion.normal),
                initialOffsetY = { height -> -height / 2 }
            ),
        exit = fadeOut(animationSpec = tween(RoadbookTheme.Motion.fast)) +
            slideOutVertically(
                animationSpec = tween(RoadbookTheme.Motion.fast),
                targetOffsetY = { height -> -height / 2 }
            )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    liveRegion = LiveRegionMode.Polite
                },
            shape = MaterialTheme.shapes.medium,
            color = palette.container,
            contentColor = palette.content,
            border = BorderStroke(1.dp, palette.content.copy(alpha = 0.35f))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = RoadbookTheme.Size.touchMin)
                    .padding(
                        horizontal = RoadbookTheme.Spacing.lg,
                        vertical = RoadbookTheme.Spacing.md
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(RoadbookTheme.Spacing.sm)
                        .background(
                            color = palette.content,
                            shape = CircleShape
                        )
                )
                Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
                Text(
                    text = text,
                    style = RoadbookTypeScale.bodyStrong,
                    color = palette.content,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

private data class RibbonPalette(
    val container: Color,
    val content: Color
)

@Composable
private fun ribbonPalette(tone: ResultRibbonTone): RibbonPalette {
    val colors = RoadbookTheme.colors
    return when (tone) {
        ResultRibbonTone.Neutral -> RibbonPalette(
            container = colors.surfaceAlt,
            content = colors.textSecondary
        )

        ResultRibbonTone.Info -> RibbonPalette(
            container = colors.infoSoft,
            content = colors.info
        )

        ResultRibbonTone.Success -> RibbonPalette(
            container = colors.successSoft,
            content = colors.success
        )

        ResultRibbonTone.Warning -> RibbonPalette(
            container = colors.warningSoft,
            content = colors.warning
        )

        ResultRibbonTone.Error -> RibbonPalette(
            container = MaterialTheme.colorScheme.errorContainer,
            content = MaterialTheme.colorScheme.error
        )

        ResultRibbonTone.Stale -> RibbonPalette(
            container = colors.warningSoft,
            content = colors.warning
        )
    }
}
