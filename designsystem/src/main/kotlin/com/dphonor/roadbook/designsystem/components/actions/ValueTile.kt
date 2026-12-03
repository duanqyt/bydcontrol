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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import com.dphonor.roadbook.designsystem.R
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * 紧凑标签/数值小卡，用于胎压、温度等关键读数，qinl 实色白卡（无玻璃）。
 *
 * 过期态用 warning 语义色提示「过期」，并保留字面「过期」标记，
 * 使新鲜度不只靠颜色表达。空值显示为 "--"（产品的缺失数据标记）。
 */
@Composable
fun ValueTile(
    label: String,
    value: String,
    unit: String? = null,
    stale: Boolean = false,
    /** 异常态：标签着 warning 色（车门未关等），不只靠文字表达。 */
    warn: Boolean = false,
    modifier: Modifier = Modifier,
    glass: Boolean = true
) {
    val colors = MaterialTheme.colorScheme
    val roadbookColors = RoadbookTheme.colors
    val labelColor = when {
        warn -> roadbookColors.warning
        stale -> roadbookColors.textSecondary
        else -> colors.onSurfaceVariant
    }
    val valueColor = if (stale) roadbookColors.textSecondary else colors.onSurface

    Surface(
        modifier = modifier.semantics(mergeDescendants = true) {},
        shape = RoundedCornerShape(RoadbookTheme.Radius.control),
        color = if (stale) roadbookColors.surfaceSunken else colors.surface,
        contentColor = valueColor,
        border = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = RoadbookTheme.CardSpacing.padding,
                    vertical = RoadbookTheme.CardSpacing.padding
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
                            text = stringResource(R.string.ds_value_stale),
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
