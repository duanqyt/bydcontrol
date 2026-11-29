package com.dphonor.roadbook.designsystem.components.feedback

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.dphonor.roadbook.designsystem.components.glass.liquidGlass
import com.dphonor.roadbook.designsystem.theme.GlassRadius
import com.dphonor.roadbook.designsystem.theme.GlassThickness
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
 * The action result ribbon from BLUEPRINT §4.7，悬浮玻璃层（Thick 档）。
 *
 * 玻璃纪律：结果条承载状态语义，使用 Thick 档保证正文可读，并以语义 tint
 * 让成功/告警/错误色在玻璃上不被中性底白化。
 *
 * 它刻意不把「已下发但未确认」折叠为成功：调用方传入确切的状态文案，
 * 只有在确认后才选择 [ResultRibbonTone.Success]。结果条淡入淡出，
 * 是 polite live region，状态变化时朗读而不打断用户。
 */
@Composable
fun ResultRibbon(
    text: String,
    tone: ResultRibbonTone = ResultRibbonTone.Info,
    visible: Boolean = true,
    modifier: Modifier = Modifier,
    glass: Boolean = true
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
        val glassModifier = if (glass) {
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    liveRegion = LiveRegionMode.Polite
                }
                .liquidGlass(
                    thickness = GlassThickness.Thick,
                    shape = RoundedCornerShape(GlassRadius.component),
                    tint = palette.content
                )
        } else {
            Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    liveRegion = LiveRegionMode.Polite
                }
        }
        Surface(
            modifier = glassModifier,
            shape = RoundedCornerShape(GlassRadius.component),
            color = if (glass) palette.container.copy(alpha = 0f) else palette.container,
            contentColor = palette.content,
            border = null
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
