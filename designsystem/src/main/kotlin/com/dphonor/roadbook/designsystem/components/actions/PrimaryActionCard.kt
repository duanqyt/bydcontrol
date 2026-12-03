package com.dphonor.roadbook.designsystem.components.actions

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.R
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * 页面上唯一的最主要操作，qinl 实色白卡（无玻璃）。
 *
 * 整张卡片即点击目标。[loading] 在禁用点击时保持可读并以进度指示替代提示；
 * [enabled] 为 false 时全部子项切换到禁用 token 调色板。
 *
 * 卡片纪律：qinl 无玻璃，白底 + 20dp 大圆角 + 大留白承担层级；左侧强调条取黑
 * （主按钮语义），右侧操作文字取 iOS 蓝链接色，保证主操作在冷灰底上清晰可点。
 */
@Composable
fun PrimaryActionCard(
    title: String,
    subtitle: String,
    actionLabel: String,
    enabled: Boolean = true,
    loading: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    glass: Boolean = true
) {
    val colors = MaterialTheme.colorScheme
    val roadbookColors = RoadbookTheme.colors
    val clickable = enabled && !loading
    val emphasisColor = if (enabled) colors.primary else roadbookColors.disabled
    val titleColor = if (enabled) colors.onSurface else roadbookColors.disabled
    val subtitleColor = if (enabled) colors.onSurfaceVariant else roadbookColors.disabled
    // 操作文字：启用态用 iOS 蓝链接色，禁用态用禁用灰。
    val actionColor = if (enabled) roadbookColors.link else roadbookColors.disabled
    val cardShape = RoundedCornerShape(RoadbookTheme.Radius.card)

    Card(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = RoadbookTheme.Size.touchMin),
        enabled = clickable,
        shape = cardShape,
        colors = CardDefaults.cardColors(
            containerColor = colors.surface,
            contentColor = colors.onSurface,
            disabledContainerColor = colors.surface,
            disabledContentColor = roadbookColors.disabled
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        border = BorderStroke(1.dp, colors.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = RoadbookTheme.CardSpacing.padding,
                    vertical = RoadbookTheme.CardSpacing.padding
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(RoadbookTheme.Spacing.sm)
                    .height(RoadbookTheme.Size.iconLg)
                    .background(
                        color = emphasisColor,
                        shape = RoundedCornerShape(RoadbookTheme.Radius.pill)
                    )
            )
            Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.md))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = titleColor
                )
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyLarge,
                    color = subtitleColor
                )
            }
            Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.md))
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(RoadbookTheme.Size.iconMd),
                    color = actionColor,
                    strokeWidth = 2.dp
                )
                Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = actionColor,
                    textAlign = TextAlign.End
                )
            } else {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = actionColor,
                    textAlign = TextAlign.End
                )
                Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.xs))
                Icon(
                    painter = painterResource(R.drawable.ic_chev),
                    contentDescription = null,
                    modifier = Modifier.size(RoadbookTheme.Size.iconSm),
                    tint = actionColor
                )
            }
        }
    }
}
