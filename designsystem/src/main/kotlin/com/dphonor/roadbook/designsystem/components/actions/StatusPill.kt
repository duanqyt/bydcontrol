package com.dphonor.roadbook.designsystem.components.actions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.components.glass.liquidGlass
import com.dphonor.roadbook.designsystem.theme.GlassRadius
import com.dphonor.roadbook.designsystem.theme.GlassThickness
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
 * Compact status capsule for vehicle state, channel state and freshness，玻璃化（Regular 档）。
 *
 * 玻璃纪律：状态胶囊承载状态语义，使用 Regular 档保证小号正文对比度；
 * 通过语义 tint 让色调底色在玻璃上保持，不被中性玻璃白化。
 * 该组件不可点击，采用紧凑高度，文本在受限宽度内允许换行。
 */
@Composable
fun StatusPill(
    text: String,
    tone: StatusTone,
    modifier: Modifier = Modifier,
    glass: Boolean = true
) {
    val colors = MaterialTheme.colorScheme
    val roadbookColors = RoadbookTheme.colors

    val accentColor: Color = when (tone) {
        StatusTone.Neutral -> roadbookColors.textMuted
        StatusTone.Info -> roadbookColors.info
        StatusTone.Success -> roadbookColors.success
        StatusTone.Warning -> roadbookColors.warning
        StatusTone.Danger -> colors.error
        StatusTone.Stale -> roadbookColors.textMuted
    }
    val contentColor = when (tone) {
        StatusTone.Neutral -> roadbookColors.textSecondary
        StatusTone.Info -> roadbookColors.info
        StatusTone.Success -> roadbookColors.success
        StatusTone.Warning -> roadbookColors.warning
        StatusTone.Danger -> colors.error
        StatusTone.Stale -> roadbookColors.textSecondary
    }

    Surface(
        modifier = if (glass) {
            modifier
                .liquidGlass(
                    thickness = GlassThickness.Regular,
                    shape = RoundedCornerShape(GlassRadius.control),
                    tint = accentColor,
                    blur = false
                )
        } else {
            modifier
        },
        color = if (glass) colors.surface.copy(alpha = 0f) else roadbookColors.surfaceSunken,
        contentColor = contentColor,
        border = null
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
