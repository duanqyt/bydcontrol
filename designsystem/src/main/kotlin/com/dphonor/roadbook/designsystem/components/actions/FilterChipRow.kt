package com.dphonor.roadbook.designsystem.components.actions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.modifiers.pressable
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * 过滤 chips 行（v3.1）：三等分分段条。
 *
 * 设计决定：过滤是状态选择，不上品牌色，但必须让「当前选中」一眼可见。
 * - 轨道：surfaceSunken 下沉底 + 圆角。
 * - 选中：正文色实底（浅色近黑 / 暗色近白）+ 反色文字，形成清晰的分段选择。
 * - 未选中：透明底，文字用正文色 72% 透明度，保证 12sp 计数也可读。
 * - 计数：labelSmall，不加品牌色。
 */
@Composable
fun FilterChipRow(
    options: List<String>,
    selected: String?,
    onSelect: (String) -> Unit,
    enabled: Boolean = true,
    counts: Map<String, Int> = emptyMap(),
    modifier: Modifier = Modifier
) {
    val roadbookColors = RoadbookTheme.colors

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                color = roadbookColors.surfaceSunken,
                shape = RoundedCornerShape(RoadbookTheme.Radius.md)
            )
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            val containerColor: Color = when {
                !enabled -> roadbookColors.surfaceSunken
                isSelected -> roadbookColors.text
                else -> Color.Transparent
            }
            val contentColor: Color = when {
                !enabled -> roadbookColors.disabled
                isSelected -> roadbookColors.bg
                else -> roadbookColors.text.copy(alpha = 0.72f)
            }

            Surface(
                onClick = { if (enabled) onSelect(option) },
                enabled = enabled,
                shape = RoundedCornerShape(RoadbookTheme.Radius.sm),
                color = containerColor,
                contentColor = contentColor,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .pressable(
                        enabled = enabled,
                        pressedScale = 0.98f,
                        // P1-11：按压高光统一走 pressHighlight token（浅黑/暗白）。
                        highlightColor = roadbookColors.pressHighlight,
                        restHighlightAlpha = 0f,
                        pressedHighlightAlpha = 1f
                    )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = option,
                            style = MaterialTheme.typography.labelLarge.copy(
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                            ),
                            color = contentColor
                        )
                        counts[option]?.let { count ->
                            Text(
                                text = count.toString(),
                                modifier = Modifier.padding(start = 4.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentColor.copy(alpha = 0.9f)
                            )
                        }
                    }
                }
            }
        }
    }
}
