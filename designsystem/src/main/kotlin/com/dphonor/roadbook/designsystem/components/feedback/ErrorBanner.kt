package com.dphonor.roadbook.designsystem.components.feedback

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.dphonor.roadbook.designsystem.R
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.designsystem.theme.RoadbookTypeScale

/**
 * 行内可恢复错误提示，qinl 实色卡（无玻璃）。
 *
 * 容器、边框、文案、标记全部走 Material3 error 槽位，组件内不写死危险色值。
 * 长文案与错误码换行。重试操作为文案下方独立的 48dp 目标，
 * 窄屏或 200% 字号下文案不会被挤占。横幅是 assertive live region，
 * 使新出现的错误可被朗读。
 */
@Composable
fun ErrorBanner(
    message: String,
    code: String? = null,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    retryLabel: String = stringResource(R.string.ds_common_retry),
    glass: Boolean = true
) {
    val errorColor = MaterialTheme.colorScheme.error

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(RoadbookTheme.Radius.card),
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        border = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(RoadbookTheme.CardSpacing.padding)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(RoadbookTheme.Size.iconLg)
                        .clip(CircleShape)
                        .background(errorColor)
                        .clearAndSetSemantics {},
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "!",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onError
                    )
                }

                Spacer(modifier = Modifier.width(RoadbookTheme.Spacing.md))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .semantics(mergeDescendants = true) {
                            liveRegion = LiveRegionMode.Assertive
                        }
                ) {
                    Text(
                        text = message,
                        style = RoadbookTypeScale.body,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!code.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.xs))
                        Text(
                            text = code,
                            style = RoadbookTypeScale.mono,
                            color = errorColor,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            if (onRetry != null) {
                Spacer(modifier = Modifier.height(RoadbookTheme.Spacing.sm))
                TextButton(
                    onClick = onRetry,
                    modifier = Modifier
                        .align(Alignment.End)
                        .heightIn(min = RoadbookTheme.Size.touchMin),
                    colors = ButtonDefaults.textButtonColors(contentColor = errorColor)
                ) {
                    Text(
                        text = retryLabel,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}
