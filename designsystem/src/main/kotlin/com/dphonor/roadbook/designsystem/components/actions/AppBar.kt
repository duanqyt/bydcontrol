package com.dphonor.roadbook.designsystem.components.actions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.dphonor.roadbook.designsystem.components.glass.liquidGlass
import com.dphonor.roadbook.designsystem.theme.GlassRadius
import com.dphonor.roadbook.designsystem.theme.GlassThickness
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * Roadbook top bar，悬浮玻璃层（Regular 档）。
 *
 * 文本操作替代图标依赖：「返回」仅在提供 [back] 时出现，右侧恒有「设置」。
 * 标题允许换行，长车名/页名增加栏高而不是截断。
 *
 * 玻璃纪律：顶栏属悬浮功能层（skill §10 默认分类），使用 Regular 档玻璃；
 * 底部分隔线移除，改由玻璃自身的发丝描边承担边缘分离，避免玻璃上叠分隔线。
 */
@Composable
fun AppBar(
    title: String,
    onSettings: () -> Unit,
    back: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    glass: Boolean = true
) {
    val colors = MaterialTheme.colorScheme

    Surface(
        modifier = if (glass) {
            modifier
                .fillMaxWidth()
                .liquidGlass(
                    thickness = GlassThickness.Regular,
                    shape = RoundedCornerShape(GlassRadius.component)
                )
        } else {
            modifier.fillMaxWidth()
        },
        color = if (glass) colors.surface.copy(alpha = 0f) else colors.surface,
        contentColor = colors.onSurface,
        border = null
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = RoadbookTheme.Size.topBarHeight)
                    .padding(horizontal = RoadbookTheme.Spacing.sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (back != null) {
                    AppBarTextAction(
                        label = "返回",
                        onClick = back
                    )
                }
                Text(
                    text = title,
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = RoadbookTheme.Spacing.sm)
                        .semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.onSurface
                )
                AppBarTextAction(
                    label = "设置",
                    onClick = onSettings
                )
            }
        }
    }
}

@Composable
private fun AppBarTextAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    TextButton(
        onClick = onClick,
        modifier = modifier.defaultMinSize(
            minWidth = RoadbookTheme.Size.touchMin,
            minHeight = RoadbookTheme.Size.touchMin
        ),
        contentPadding = PaddingValues(horizontal = RoadbookTheme.Spacing.sm)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
    }
}
