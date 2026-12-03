package com.dphonor.roadbook.designsystem.components.actions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.dphonor.roadbook.designsystem.R
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * Roadbook 顶栏，qinl 无玻璃：与页面同色融入，不画玻璃高光与发丝描边。
 *
 * 文本操作替代图标依赖：「返回」仅在提供 [back] 时出现，右侧恒有「设置」。
 * 标题允许换行，长车名/页名增加栏高而不是截断。顶栏操作文字用 iOS 蓝链接色。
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
    val roadbookColors = RoadbookTheme.colors

    Surface(
        modifier = modifier.fillMaxWidth(),
        // qinl 顶栏与页面背景融合：容器取页面底色，无玻璃、无描边。
        color = colors.background,
        contentColor = colors.onSurface,
        border = null
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = RoadbookTheme.Size.topBarHeight)
                    .padding(horizontal = RoadbookTheme.Spacing.lg),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (back != null) {
                    AppBarTextAction(
                        label = stringResource(R.string.ds_action_back),
                        onClick = back,
                        color = roadbookColors.link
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
                    label = stringResource(R.string.ds_action_settings),
                    onClick = onSettings,
                    color = roadbookColors.link
                )
            }
        }
    }
}

@Composable
private fun AppBarTextAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color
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
            color = color
        )
    }
}
