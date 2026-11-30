package com.dphonor.roadbook.designsystem.components.actions

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.modifiers.pressable
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * 过滤 chips 行，对齐 qinl 操作日志的「全部 / 蓝牙 / 云端 / 未执行」。
 *
 * 规格：
 * - 选中态：白底 + iOS 蓝描边 1.5dp + 蓝字。
 * - 未选态：灰底（chipSoft）+ 灰字。
 * - 禁用态：灰底灰字，不响应点击。
 * - 每项为 48dp 最小触摸目标的胶囊；整行可水平换行。
 *
 * @property options 选项文案列表。
 * @property selected 当前选中项；null 表示无选中。
 * @property onSelect 选中回调。
 * @property enabled 是否整体可用；false 全部禁用。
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
    val cs = MaterialTheme.colorScheme

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(RoadbookTheme.Spacing.sm)
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                // 选中：白底蓝描边蓝字；未选/禁用：灰底灰字。
                val containerColor: Color = when {
                    !enabled -> roadbookColors.chipSoft
                    isSelected -> cs.surface
                    else -> roadbookColors.chipSoft
                }
                val contentColor: Color = when {
                    !enabled -> roadbookColors.disabled
                    isSelected -> roadbookColors.link
                    else -> roadbookColors.textSecondary
                }
                val border = when {
                    !enabled -> null
                    isSelected -> BorderStroke(1.5.dp, roadbookColors.link)
                    else -> BorderStroke(1.dp, roadbookColors.line)
                }

                Surface(
                    onClick = { if (enabled) onSelect(option) },
                    enabled = enabled,
                    shape = RoundedCornerShape(RoadbookTheme.Radius.pill),
                    color = containerColor,
                    contentColor = contentColor,
                    border = border,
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
                            style = MaterialTheme.typography.labelLarge,
                            color = contentColor
                        )
                    }
                }
            }
        }
    }
}
