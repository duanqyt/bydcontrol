package com.dphonor.roadbook.designsystem.components.actions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.semantics.semantics
import com.dphonor.roadbook.designsystem.components.glass.liquidGlass
import com.dphonor.roadbook.designsystem.theme.GlassRadius
import com.dphonor.roadbook.designsystem.theme.GlassThickness
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * Compact label/value tile for metrics such as tyre pressure or temperature，玻璃化（Thick 档）。
 *
 * 玻璃纪律：该 tile 承载关键读数（胎压、温度），用 Thick 档保证数字对比度优先；
 * 过期态用 warning 语义 tint 让「过期」信号在玻璃上不被白化，并保留字面「过期」标记，
 * 使新鲜度不只靠颜色表达。空值显示为 "--"（产品的缺失数据标记）。
 */
@Composable
fun ValueTile(
    label: String,
    value: String,
    unit: String? = null,
    stale: Boolean = false,
    modifier: Modifier = Modifier,
    glass: Boolean = true
) {
    val colors = MaterialTheme.colorScheme
    val roadbookColors = RoadbookTheme.colors
    val labelColor = if (stale) roadbookColors.textSecondary else colors.onSurfaceVariant
    val valueColor = if (stale) roadbookColors.textSecondary else colors.onSurface
    val tint: Color? = if (stale) roadbookColors.warning else null

    Surface(
        modifier = if (glass) {
            modifier
                .semantics(mergeDescendants = true) {}
                .liquidGlass(
                    thickness = GlassThickness.Thick,
                    shape = RoundedCornerShape(GlassRadius.control),
                    tint = tint,
                    blur = false
                )
        } else {
            modifier.semantics(mergeDescendants = true) {}
        },
        shape = RoundedCornerShape(GlassRadius.control),
        color = if (glass) colors.surface.copy(alpha = 0f) else (if (stale) roadbookColors.surfaceSunken else colors.surface),
        contentColor = valueColor,
        border = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = RoadbookTheme.Spacing.lg,
                    vertical = RoadbookTheme.Spacing.lg
                ),
            verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xs)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = label,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = labelColor
                )
                if (stale) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(RoadbookTheme.Spacing.xs)
                                .background(colors.tertiary, CircleShape)
                        )
                        Text(
                            text = "过期",
                            style = MaterialTheme.typography.bodySmall,
                            color = labelColor
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    text = value.ifBlank { "--" },
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.titleLarge,
                    color = valueColor
                )
                if (!unit.isNullOrBlank()) {
                    Text(
                        text = unit,
                        modifier = Modifier.padding(start = RoadbookTheme.Spacing.xs),
                        style = MaterialTheme.typography.bodySmall,
                        color = labelColor
                    )
                }
            }
        }
    }
}
