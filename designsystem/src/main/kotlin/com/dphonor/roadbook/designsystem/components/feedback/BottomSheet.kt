package com.dphonor.roadbook.designsystem.components.feedback

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
 * Roadbook modal bottom sheet，悬浮玻璃层（Thick 档）。
 *
 * 玻璃纪律：底部弹层是模态浮层，使用 Thick 档（可读性优先），配合遮罩分隔模态上下文
 * （skill §5/§10）。弹层本身不与内容层玻璃堆叠——内容仍为实色。
 *
 * 调用此 composable 时弹层应可见；通过遮罩、滑动或关闭按钮关闭都走 [onClose]。
 * 关闭操作保持 48dp 触摸目标，正文在大字号与键盘上方仍可滚动。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BottomSheet(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    closeLabel: String = "关闭",
    glass: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = RoadbookTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onClose,
        modifier = if (glass) {
            modifier.liquidGlass(
                thickness = GlassThickness.Thick,
                shape = RoundedCornerShape(
                    topStart = GlassRadius.surface,
                    topEnd = GlassRadius.surface
                )
            )
        } else {
            modifier
        },
        sheetState = sheetState,
        shape = RoundedCornerShape(
            topStart = GlassRadius.surface,
            topEnd = GlassRadius.surface
        ),
        containerColor = if (glass) colors.surface.copy(alpha = 0f) else colors.surface,
        contentColor = colors.text,
        scrimColor = colors.overlay,
        dragHandle = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = RoadbookTheme.Spacing.sm),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(RoadbookTheme.Spacing.xxl)
                        .height(RoadbookTheme.Spacing.xs)
                        .background(
                            color = colors.lineStrong,
                            shape = CircleShape
                        )
                )
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = RoadbookTheme.Spacing.lg,
                        vertical = RoadbookTheme.Spacing.sm
                    ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.text,
                    modifier = Modifier
                        .weight(1f)
                        .semantics { heading() }
                )
                Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.sm))
                TextButton(
                    onClick = onClose,
                    modifier = Modifier.heightIn(min = RoadbookTheme.Size.touchMin)
                ) {
                    Text(
                        text = closeLabel,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            HorizontalDivider(color = colors.line)

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = RoadbookTheme.Spacing.lg)
                    .padding(
                        top = RoadbookTheme.Spacing.lg,
                        bottom = RoadbookTheme.Spacing.xl
                    )
            ) {
                content()
            }
        }
    }
}
