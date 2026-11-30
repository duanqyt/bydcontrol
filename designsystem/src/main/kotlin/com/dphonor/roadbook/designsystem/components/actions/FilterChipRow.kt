package com.dphonor.roadbook.designsystem.components.actions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.dphonor.roadbook.designsystem.modifiers.pressable
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * 过滤 chips 行（v3 重设计）：无边框的「文字分段条」。
 *
 * 设计决定（2026-11 UI 大改）：旧版选中项用 1.5dp 蓝描边胶囊，未选项还有 1dp 灰描边，
 * 一排圈圈读感零碎（审计反馈：操作日志按钮边框太丑）。新版全部无边框：
 * - 未选中：透明底灰字（卡片上的安静文字）。
 * - 选中：白底 + 加粗正文色文字 + 极淡阴影意（不用描边）。
 * 颜色语义：过滤是状态选择，不上品牌色。
 */
@Composable
fun FilterChipRow(
    options: List<String>,
    selected: String?,
    onSelect: (String) -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val roadbookColors = RoadbookTheme.colors

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.xs)
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                val containerColor: Color = when {
                    !enabled -> roadbookColors.chipSoft
                    isSelected -> roadbookColors.surface
                    else -> Color.Transparent
                }
                val contentColor: Color = when {
                    !enabled -> roadbookColors.disabled
                    isSelected -> roadbookColors.text
                    else -> roadbookColors.textSecondary
                }

                Surface(
                    onClick = { if (enabled) onSelect(option) },
                    enabled = enabled,
                    shape = RoundedCornerShape(RoadbookTheme.Radius.pill),
                    color = containerColor,
                    contentColor = contentColor,
                    modifier = Modifier
                        .heightIn(min = RoadbookTheme.Size.touchMin)
                        .pressable(
                            enabled = enabled,
                            pressedScale = 0.97f,
                            highlightColor = Color.Black,
                            restHighlightAlpha = 0f,
                            pressedHighlightAlpha = 0.05f
                        )
                ) {
                    Box(
                        modifier = Modifier.padding(
                            horizontal = RoadbookTheme.Spacing.md,
                            vertical = RoadbookTheme.Spacing.sm
                        )
                    ) {
                        Text(
                            text = option,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = contentColor
                        )
                    }
                }
            }
        }
    }
}
