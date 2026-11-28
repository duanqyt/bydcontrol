package com.dphonor.roadbook.designsystem.components.feedback

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.designsystem.theme.RoadbookTypeScale

/**
 * An inline recoverable error. The container, border, message and badge all
 * resolve to the Material3 error slots, so no danger hex value is embedded in
 * the component.
 *
 * Long messages and codes wrap. The retry action is a separate 48dp target
 * below the copy so a narrow screen or 200% text size cannot squeeze the text.
 * The banner is an assertive live region, making a newly shown error audible.
 */
@Composable
fun ErrorBanner(
    message: String,
    code: String? = null,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val errorColor = MaterialTheme.colorScheme.error

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        border = BorderStroke(1.dp, errorColor.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(RoadbookTheme.Spacing.lg)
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
                        text = "重试",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        }
    }
}
