package com.dphonor.roadbook.designsystem.components.actions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import com.dphonor.roadbook.designsystem.modifiers.pressable
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * 次级按钮（v3 新增）：无边框的安静灰底胶囊。
 *
 * 设计决定（2026-11 UI 大改）：页面里大量「连接/扫描/导入」类二级操作原先用
 * Material OutlinedButton（1dp 描边框），描边和文字色不统一、读感碎。
 * 次级操作用 surfaceAlt 灰底胶囊 + 正文色中黑文字，无描边；
 * 只有唯一的页面主操作才用 [PrimaryButton] 品牌色，保持强调稀缺。
 */
@Composable
fun QuietButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    danger: Boolean = false,
    height: Dp = RoadbookTheme.Size.buttonHeight,
) {
    val colors = RoadbookTheme.colors
    val resolvedHeight = height.coerceAtLeast(RoadbookTheme.Size.touchMin)
    val container: Color = when {
        !enabled -> colors.surfaceSunken
        else -> colors.surfaceAlt
    }
    val content: Color = when {
        !enabled -> colors.disabled
        danger -> colors.warning
        else -> colors.text
    }

    Surface(
        onClick = { if (enabled) onClick() },
        enabled = enabled,
        shape = RoundedCornerShape(RoadbookTheme.Size.primaryButtonRadius),
        color = container,
        contentColor = content,
        modifier = modifier
            .heightIn(min = resolvedHeight)
            .pressable(
                enabled = enabled,
                pressedScale = 0.97f,
                // P1-11：按压高光统一走 pressHighlight token（浅黑/暗白）。
                highlightColor = RoadbookTheme.colors.pressHighlight,
                restHighlightAlpha = 0f,
                pressedHighlightAlpha = 1f
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(resolvedHeight)
                .padding(horizontal = RoadbookTheme.Spacing.lg),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                color = content,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
