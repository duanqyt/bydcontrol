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
import com.dphonor.roadbook.designsystem.components.glass.liquidGlass
import com.dphonor.roadbook.designsystem.theme.GlassRadius
import com.dphonor.roadbook.designsystem.theme.GlassThickness
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * The single, strongest action on a screen，玻璃化（Thick 档）。
 *
 * 整张卡片即点击目标。[loading] 在禁用点击时保持可读并以进度指示替代提示；
 * [enabled] 为 false 时全部子项切换到禁用 token 调色板。
 *
 * 玻璃纪律：主操作是页面最强动作，用 Thick 档保证标题/副标题对比度优先；
 * 左侧强调条与操作文字保留主色，玻璃不被中性底抹平，符合「仅主操作着色」原则。
 */
@Composable
fun PrimaryActionCard(
    title: String,
    subtitle: String,
    actionLabel: String,
    enabled: Boolean = true,
    loading: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    glass: Boolean = true
) {
    val colors = MaterialTheme.colorScheme
    val roadbookColors = RoadbookTheme.colors
    val clickable = enabled && !loading
    val emphasisColor = if (enabled) colors.primary else roadbookColors.disabled
    val titleColor = if (enabled) colors.onSurface else roadbookColors.disabled
    val subtitleColor = if (enabled) colors.onSurfaceVariant else roadbookColors.disabled
    val actionColor = if (enabled) colors.primary else roadbookColors.disabled
    // 玻璃态下禁用容器色保持透明（让玻璃材质本身呈现层级），避免 solid 灰块叠加在玻璃上错位；
    // 非玻璃态才用 surfaceSunken 实色底。此前 glass=true 且 disabled 时误用 surfaceSunken 当填充，
    // 导致截图出现灰色块叠加错位。
    val disabledContainerColor = if (glass) colors.surface.copy(alpha = 0f) else roadbookColors.surfaceSunken

    Card(
        onClick = onClick,
        modifier = if (glass) {
            modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = RoadbookTheme.Size.touchMin)
                .liquidGlass(
                    thickness = GlassThickness.Thick,
                    shape = RoundedCornerShape(GlassRadius.surface),
                    blur = false
                )
        } else {
            modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = RoadbookTheme.Size.touchMin)
        },
        enabled = clickable,
        shape = RoundedCornerShape(GlassRadius.surface),
        colors = CardDefaults.cardColors(
            containerColor = if (glass) colors.surface.copy(alpha = 0f) else colors.surface,
            contentColor = colors.onSurface,
            disabledContainerColor = if (loading && enabled) {
                colors.surface
            } else {
                disabledContainerColor
            },
            disabledContentColor = if (loading && enabled) {
                colors.onSurface
            } else {
                roadbookColors.disabled
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = if (glass) null else BorderStroke(1.dp, colors.outlineVariant)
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
                    text = "›",
                    style = MaterialTheme.typography.titleLarge,
                    color = actionColor
                )
            }
        }
    }
}
