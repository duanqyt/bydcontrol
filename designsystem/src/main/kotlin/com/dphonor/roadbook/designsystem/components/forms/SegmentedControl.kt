package com.dphonor.roadbook.designsystem.components.forms

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.geometry.CornerRadius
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
 * 单选分段控件（v3 重设计）：安静的分段条。
 *
 * 设计决定（2026-11 UI 大改）：
 * - **去掉外框与分隔线**：旧版灰条 + 1dp 描边 + 竖分隔线读作「表单控件」，
 *   新版只有一层浅灰底（surfaceAlt），选中项是白色滑动胶囊 + 细微阴影，
 *   是 iOS 风格的「分段选择器」，不是「边框按钮」。
 * - 选中态白底 + 正文色文字；未选中灰字。品牌色不再进入分段条——
 *   通道/场景切换是状态选择，不是行动号召。
 * - 选中胶囊用 spring 滑动（替代 250ms tween），手感更物理。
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
    val shape = RoundedCornerShape(RoadbookTheme.Radius.md)
    val selectedIndex = options.indexOf(selected)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = colors.surfaceAlt,
        contentColor = colors.text
    ) {
        EqualWidthSegmentRow(
            segmentCount = options.size,
            selectedIndex = selectedIndex,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .padding(RoadbookTheme.Spacing.xs)
                .selectableGroup()
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                val textColor = when {
                    !enabled -> colors.disabled
                    isSelected -> colors.text
                    else -> colors.textSecondary
                }

                Box(
                    modifier = Modifier
                        .heightIn(min = RoadbookTheme.Size.touchMin - RoadbookTheme.Spacing.xs)
                        .selectable(
                            selected = isSelected,
                            enabled = enabled,
                            role = Role.RadioButton,
                            onClick = { onSelect(option) }
                        )
                        .padding(horizontal = RoadbookTheme.Spacing.md),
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
 * Measures children once at equal widths, then paints the selected pill
 * behind them. Children shorter than the tallest segment are vertically
 * centered; each still owns a ≥44dp touch target.
 */
@Composable
private fun EqualWidthSegmentRow(
    segmentCount: Int,
    selectedIndex: Int,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val touchMin = RoadbookTheme.Size.touchMin - RoadbookTheme.Spacing.xs
    val colors = RoadbookTheme.colors
    val pillColor = if (enabled) colors.surface else colors.surfaceSunken
    // 选中胶囊弹簧滑动：快速拖选时胶囊轻微滞后再追上，比固定时长更跟手。
    val animatedIndex by animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f),
        label = "segmentPill"
    )
    Layout(
        content = content,
        modifier = modifier.drawWithContent {
            if (selectedIndex in 0 until segmentCount) {
                val cellWidth = size.width / segmentCount
                val inset = 2.dp.toPx()
                drawRoundRect(
                    color = pillColor,
                    topLeft = Offset(cellWidth * animatedIndex + inset, inset),
                    size = Size(cellWidth - inset * 2, size.height - inset * 2),
                    cornerRadius = CornerRadius(
                        (touchMin / 2f).toPx(),
                        (touchMin / 2f).toPx()
                    )
                )
            }
            drawContent()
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
