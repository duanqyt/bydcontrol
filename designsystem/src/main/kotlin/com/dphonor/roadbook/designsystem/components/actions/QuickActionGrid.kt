package com.dphonor.roadbook.designsystem.components.actions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * 双列快捷操作网格。各格共享行高，标签换行时整行仍对齐；调用方保持项数较少
 * （车辆页最多十个）。qinl 无玻璃：白底实色卡 + 大圆角。
 */
@Composable
fun QuickActionGrid(
    items: List<QuickAction>,
    onAction: (QuickAction) -> Unit,
    modifier: Modifier = Modifier,
    glass: Boolean = true
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
    ) {
        items.chunked(2).forEach { rowItems ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
            ) {
                rowItems.forEach { action ->
                    QuickActionTile(
                        action = action,
                        onAction = onAction,
                        glass = glass,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }
                if (rowItems.size == 1) {
                    Spacer(modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun QuickActionTile(
    action: QuickAction,
    onAction: (QuickAction) -> Unit,
    modifier: Modifier = Modifier,
    glass: Boolean = true
) {
    val colors = MaterialTheme.colorScheme
    val roadbookColors = RoadbookTheme.colors
    val containerColor = when {
        !action.enabled -> roadbookColors.surfaceSunken
        action.danger -> colors.errorContainer
        else -> colors.surface
    }
    val contentColor = when {
        !action.enabled -> roadbookColors.disabled
        action.danger -> colors.error
        else -> colors.onSurface
    }

    Surface(
        onClick = { onAction(action) },
        modifier = modifier,
        enabled = action.enabled,
        shape = RoundedCornerShape(RoadbookTheme.Radius.card),
        color = containerColor,
        contentColor = contentColor,
        border = null
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(
                    horizontal = RoadbookTheme.CardSpacing.padding,
                    vertical = RoadbookTheme.CardSpacing.padding
                )
                .defaultMinSize(minHeight = RoadbookTheme.Size.touchMin),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (action.iconRes != 0) {
                Icon(
                    painter = painterResource(action.iconRes),
                    contentDescription = null,
                    modifier = Modifier
                        .size(RoadbookTheme.Size.iconMd)
                        .alpha(if (action.enabled) 1f else 0.45f),
                    tint = contentColor
                )
                Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
            }
            Text(
                text = action.label,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                color = contentColor
            )
        }
    }
}
