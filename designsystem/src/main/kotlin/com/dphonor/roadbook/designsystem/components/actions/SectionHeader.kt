package com.dphonor.roadbook.designsystem.components.actions

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * 分节标题 + 短标记 + 可选尾随操作。标题与操作文案都允许换行而非截断。
 *
 * 卡片纪律：qinl 无玻璃，分节标题直接落在页面冷灰底上，黑字 + 主色标记条；
 * 尾随操作（「编辑」「全部」类）用 iOS 蓝链接色，符合 qinl 可点击文字语言。
 */
@Composable
fun SectionHeader(
    title: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    glass: Boolean = true
) {
    val roadbookColors = RoadbookTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = RoadbookTheme.Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(RoadbookTheme.Spacing.sm)
                .height(RoadbookTheme.Size.iconMd)
                .background(
                    color = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(RoadbookTheme.Radius.pill)
                )
        )
        Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
        Text(
            text = title,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        if (actionLabel != null && onAction != null) {
            Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
            TextButton(
                onClick = onAction,
                modifier = Modifier.defaultMinSize(
                    minWidth = RoadbookTheme.Size.touchMin,
                    minHeight = RoadbookTheme.Size.touchMin
                ),
                contentPadding = PaddingValues(horizontal = RoadbookTheme.Spacing.sm)
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelLarge,
                    color = roadbookColors.link,
                    textAlign = TextAlign.End
                )
            }
        }
    }
}
