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
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * Roadbook modal bottom sheet with a wrapping title, an explicit text close
 * action and a scrollable content column.
 *
 * Call this composable only while the sheet should be visible; dismissing via
 * the scrim, swipe or close button all route through [onClose]. The close
 * action keeps a 48dp touch target and the body stays scrollable at large font
 * scales and above the keyboard.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BottomSheet(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    closeLabel: String = "关闭",
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = RoadbookTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onClose,
        modifier = modifier,
        sheetState = sheetState,
        shape = RoundedCornerShape(
            topStart = RoadbookTheme.Radius.xl,
            topEnd = RoadbookTheme.Radius.xl
        ),
        containerColor = colors.surface,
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
