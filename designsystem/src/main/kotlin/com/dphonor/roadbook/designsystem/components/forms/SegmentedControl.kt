package com.dphonor.roadbook.designsystem.components.forms

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.designsystem.theme.RoadbookTypeScale

/**
 * A single-choice segmented control built from Roadbook surfaces.
 *
 * Segments share the same width and the row height follows the tallest label,
 * so a wrapped label or 200% font scale cannot clip the control. The selected
 * cell is painted across the full row by the parent layout, which keeps the
 * highlight aligned even when labels have different heights.
 *
 * Variants: default, selected, enabled and disabled. Pass `null` for [selected]
 * when no option has been chosen yet.
 */
@Composable
fun SegmentedControl(
    options: List<String>,
    selected: String?,
    onSelect: (String) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    if (options.isEmpty()) return

    val colors = RoadbookTheme.colors
    val shape = RoundedCornerShape(RoadbookTheme.Radius.card)
    val selectedIndex = options.indexOf(selected)
    // 选中格用 iOS 蓝 linkSoft 底（浅色）/ linkSoft（暗色），文字用 link 蓝。
    val selectedColor = if (enabled) colors.linkSoft else colors.surfaceSunken

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = colors.surfaceAlt,
        contentColor = colors.text,
        border = BorderStroke(1.dp, colors.line)
    ) {
        EqualWidthSegmentRow(
            segmentCount = options.size,
            selectedIndex = selectedIndex,
            selectedColor = selectedColor,
            dividerColor = colors.line,
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                val textColor = when {
                    !enabled -> colors.disabled
                    isSelected -> colors.link
                    else -> colors.textSecondary
                }

                Box(
                    modifier = Modifier
                        .heightIn(min = RoadbookTheme.Size.touchMin)
                        .selectable(
                            selected = isSelected,
                            enabled = enabled,
                            role = Role.RadioButton,
                            onClick = { onSelect(option) }
                        )
                        .padding(
                            horizontal = RoadbookTheme.Spacing.sm,
                            vertical = RoadbookTheme.Spacing.sm
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = option,
                        style = if (isSelected) {
                            RoadbookTypeScale.bodyStrong
                        } else {
                            RoadbookTypeScale.body
                        },
                        color = textColor,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

/**
 * Measures children once at equal widths, then paints the selected cell and
 * vertical dividers behind/over them. Children shorter than the tallest segment
 * are vertically centered, while each one still owns a 48dp minimum target.
 */
@Composable
private fun EqualWidthSegmentRow(
    segmentCount: Int,
    selectedIndex: Int,
    selectedColor: Color,
    dividerColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val touchMin = RoadbookTheme.Size.touchMin
    // 选中块滑动动画：250ms 缓动（选中色块平滑滑到新位置，替代硬跳变）。
    val animatedIndex by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = tween(250),
        label = "segmentSlide"
    )
    Layout(
        content = content,
        modifier = modifier.drawWithContent {
            if (selectedIndex in 0 until segmentCount) {
                val cellWidth = size.width / segmentCount
                drawRect(
                    color = selectedColor,
                    topLeft = Offset(cellWidth * animatedIndex, 0f),
                    size = Size(cellWidth, size.height)
                )
            }
            drawContent()
            if (segmentCount > 1) {
                val strokeWidth = 1.dp.toPx()
                repeat(segmentCount - 1) { index ->
                    val x = size.width * (index + 1) / segmentCount
                    drawLine(
                        color = dividerColor,
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = strokeWidth
                    )
                }
            }
        }
    ) { measurables, constraints ->
        val count = measurables.size
        if (count == 0) {
            layout(constraints.maxWidth.coerceAtLeast(0), 0) {}
        } else {
            val segmentWidth = (constraints.maxWidth / count).coerceAtLeast(0)
            val placeables = measurables.map { measurable ->
                measurable.measure(
                    Constraints(
                        minWidth = segmentWidth,
                        maxWidth = segmentWidth,
                        maxHeight = constraints.maxHeight
                    )
                )
            }
            val tallest = placeables.maxOfOrNull { it.height } ?: 0
            val height = tallest
                .coerceAtLeast(touchMin.roundToPx())
                .coerceAtMost(constraints.maxHeight)
            layout(constraints.maxWidth, height) {
                placeables.forEachIndexed { index, placeable ->
                    val top = ((height - placeable.height) / 2).coerceAtLeast(0)
                    placeable.placeRelative(x = index * segmentWidth, y = top)
                }
            }
        }
    }
}
