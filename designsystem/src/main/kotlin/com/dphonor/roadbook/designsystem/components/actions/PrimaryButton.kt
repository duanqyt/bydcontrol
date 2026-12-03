package com.dphonor.roadbook.designsystem.components.actions

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.modifiers.pressable
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * 主按钮，对齐 qinl 黑色大胶囊（浅色）/ 白底黑字反转（暗色）。
 *
 * 规格：高 56dp、圆角 22dp 胶囊、白字（浅色）/黑字（暗色）。供「扫码授权钥匙」「完成」
 * 类主操作使用。按压 scale 0.96 + 白色高光（复用 [Modifier.pressable]）。
 * [loading] 时禁用点击并以进度指示替代文案；[enabled]=false 时全灰禁用。
 *
 * @property label 主操作文案。
 * @property onClick 点击回调。
 * @property modifier 外层修饰符。
 * @property enabled 是否可用；false 全灰禁用。
 * @property loading 加载态；为 true 时禁用点击并显示进度指示。
 */
@Composable
fun PrimaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false
) {
    val colors = MaterialTheme.colorScheme
    val roadbookColors = RoadbookTheme.colors
    val clickable = enabled && !loading
    // 主按钮黑（浅色）/白（暗色），onPrimary 对应反转；禁用态用禁用灰底 + 主题文字色（灰底上对比更稳）。
    val containerColor: Color = if (enabled) colors.primary else roadbookColors.disabled
    val contentColor: Color = if (enabled) colors.onPrimary else roadbookColors.text
    val shape = RoundedCornerShape(RoadbookTheme.Size.primaryButtonRadius)

    Surface(
        onClick = { if (clickable) onClick() },
        enabled = clickable,
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = RoadbookTheme.Size.primaryButtonHeight)
            .pressable(
                enabled = clickable,
                pressedScale = 0.97f,
                // P1-11：按压高光统一走 pressHighlight token（浅黑/暗白）。
                highlightColor = roadbookColors.pressHighlight,
                restHighlightAlpha = 0f,
                pressedHighlightAlpha = 1f
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(RoadbookTheme.Size.primaryButtonHeight)
                .padding(horizontal = RoadbookTheme.Spacing.lg),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.padding(end = RoadbookTheme.Spacing.sm),
                    color = contentColor,
                    strokeWidth = 2.dp
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = contentColor
            )
        }
    }
}
