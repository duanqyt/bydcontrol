package com.dphonor.roadbook.designsystem.components.feedback

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * A loading placeholder sized in design tokens. The moving highlight is drawn
 * with the skeleton and line colors from [RoadbookTheme], so the same component
 * works on light and dark surfaces without a hard-coded grey.
 *
 * Callers choose the width, height and optional shape (the default is the 8dp
 * Roadbook small radius). Passing `width <= 0.dp` lets the caller's modifier
 * decide the width (e.g. `Modifier.fillMaxWidth()`). The box is decorative and
 * has no accessibility node.
 */
@Composable
fun Skeleton(
    width: Dp,
    height: Dp,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(RoadbookTheme.Radius.sm)
) {
    val colors = RoadbookTheme.colors
    // width <= 0 表示由调用方 modifier 决定宽度（如 fillMaxWidth），不强制 size。
    val safeWidth = if (width <= 0.dp) Dp.Unspecified else width
    val safeHeight = if (height < 0.dp) 0.dp else height
    val transition = rememberInfiniteTransition(label = "skeleton")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = RoadbookTheme.Motion.slow * 2,
                easing = LinearEasing
            ),
            repeatMode = RepeatMode.Restart
        ),
        label = "skeleton-shimmer"
    )

    Box(
        modifier = modifier
            .then(
                if (safeWidth == Dp.Unspecified) {
                    Modifier
                } else {
                    Modifier.size(width = safeWidth, height = safeHeight)
                }
            )
            .clip(shape)
            .drawWithCache {
                val bandWidth = size.width * 0.55f
                val travel = size.width + bandWidth
                val startX = progress * travel - bandWidth
                val brush = Brush.linearGradient(
                    colors = listOf(
                        colors.skeleton,
                        colors.line,
                        colors.skeleton
                    ),
                    start = Offset(startX, 0f),
                    end = Offset(startX + bandWidth, size.height)
                )
                onDrawBehind {
                    drawRect(brush = brush)
                }
            }
    )
}
