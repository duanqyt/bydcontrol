package com.dphonor.roadbook.designsystem.components.gauge

import android.content.res.Configuration
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dphonor.roadbook.designsystem.components.typography.NumberText
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme

/**
 * SOC 环形仪表：环形进度仪表，hero 大数字的视觉中心。
 *
 * 规格（对齐 qinl 参考与设计规范）：
 * - 直径参数化（hero 用 120-140dp），[size] 即外圆直径。
 * - 弧宽 [strokeWidth]（10-12dp），圆头线帽（[StrokeCap.Round]）。
 * - 进度弧用 [Brush.sweepGradient]：accent 起、accentSoft 过渡，沿弧扫描渐变。
 * - 轨道色 surfaceSunken，低对比底弧。
 * - **弧端发光点**：进度弧终点处一个小圆 + 外层低 alpha 光晕，强化进度尖端。
 * - 中心槽位放任意 [content]，默认大数字 + 单位（用 [NumberText] 等宽数字）。
 * - 未知态（[known]=false）：灰弧 8% + 中心灰 `--`。
 *
 * 绘制纪律：Canvas 内按固定 [size] 绘制（Box 约束尺寸），**不使用 fillMaxSize** 撑爆 wrap-content。
 *
 * @property progress 进度 0f~1f；超出范围自动夹取。
 * @property known 是否为已知有效值；false 显示灰态（灰弧 8% + 中心 --）。
 * @property size 外圆直径。
 * @property strokeWidth 弧宽。
 * @property content 中心槽位内容；默认放 [NumberText] 大数字。
 * @property modifier 外层修饰符。
 */
@Composable
fun RingGauge(
    progress: Float,
    known: Boolean = true,
    size: Dp = 130.dp,
    strokeWidth: Dp = 11.dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit = {
        NumberText(
            value = if (known) (progress.coerceIn(0f, 1f) * 100f).toInt().toString() else "",
            unit = "%",
            known = known,
            numberSize = 34.sp,
            unitSize = 13.sp
        )
    }
) {
    val colors = RoadbookTheme.colors
    val trackColor = colors.surfaceSunken
    val accent = colors.accent
    val accentSoft = colors.accentSoft

    // 未知态：灰弧 8%
    val effectiveProgress = if (known) progress.coerceIn(0f, 1f) else 0.08f

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            drawRing(
                progress = effectiveProgress,
                known = known,
                sizePx = size.toPx(),
                strokeWidthPx = strokeWidth.toPx(),
                trackColor = trackColor,
                accent = accent,
                accentSoft = accentSoft
            )
        }
        Box(contentAlignment = Alignment.Center) {
            content()
        }
    }
}

/**
 * 绘制环形仪表：轨道弧 + 进度弧（SweepGradient）+ 弧端发光点。
 * 弧以画布中心为圆心，整体内缩半个弧宽，保证圆头线帽不溢出画布。
 */
private fun DrawScope.drawRing(
    progress: Float,
    known: Boolean,
    sizePx: Float,
    strokeWidthPx: Float,
    trackColor: Color,
    accent: Color,
    accentSoft: Color
) {
    val arcRadius = (sizePx - strokeWidthPx) / 2f
    // 弧整体内缩 strokeWidth/2，圆心仍在画布中心
    val topLeft = Offset(strokeWidthPx / 2f, strokeWidthPx / 2f)
    val arcSize = Size(arcRadius * 2f, arcRadius * 2f)
    val center = Offset(sizePx / 2f, sizePx / 2f)

    // 起始角 135°，顺时针扫描 270°，左下留缺口（对齐 qinl 环形仪表开口方向）
    val startAngle = 135f
    val sweepSpan = 270f
    val progressSweep = sweepSpan * progress
    val stroke = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)

    // 轨道弧：整段底弧
    drawArc(
        color = trackColor,
        startAngle = startAngle,
        sweepAngle = sweepSpan,
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = stroke
    )

    if (!known || progress <= 0f) return

    // 进度弧：SweepGradient，accent 起、accentSoft 过渡（径向扫描渐变）
    val sweepGradient = Brush.sweepGradient(
        colors = listOf(accent, accentSoft),
        center = center
    )
    drawArc(
        brush = sweepGradient,
        startAngle = startAngle,
        sweepAngle = progressSweep,
        useCenter = false,
        topLeft = topLeft,
        size = arcSize,
        style = stroke
    )

    // 弧端发光点：进度弧终点处小圆 + 外层低 alpha 光晕
    // D3：光晕半径压到弧宽 1.2 倍（原 1.6 过大像红气球），alpha 减半；实心端点保持在弧宽内。
    val endAngle = startAngle + progressSweep
    val glowPoint = polarToOffset(center, arcRadius, endAngle)
    val glowOuter = strokeWidthPx * 1.2f
    drawCircle(color = accent.copy(alpha = 0.11f), radius = glowOuter, center = glowPoint)
    drawCircle(color = accent, radius = strokeWidthPx * 0.45f, center = glowPoint)
}

/** 极坐标（顺时针角度，0° 指向右）转偏移。 */
private fun polarToOffset(center: Offset, radius: Float, angleDeg: Float): Offset {
    val rad = Math.toRadians(angleDeg.toDouble())
    return Offset(
        center.x + (radius * Math.cos(rad)).toFloat(),
        center.y + (radius * Math.sin(rad)).toFloat()
    )
}

@Preview(name = "RingGauge light", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_NO)
@Composable
private fun RingGaugeLightPreview() {
    RoadbookTheme(darkTheme = false) {
        Surface(color = RoadbookTheme.colors.bg) {
            RingGaugePreviewContent()
        }
    }
}

@Preview(name = "RingGauge dark", showBackground = true, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun RingGaugeDarkPreview() {
    RoadbookTheme(darkTheme = true) {
        Surface(color = RoadbookTheme.colors.bg) {
            RingGaugePreviewContent()
        }
    }
}

@Composable
private fun RingGaugePreviewContent() {
    Box(
        modifier = Modifier.size(160.dp),
        contentAlignment = Alignment.Center
    ) {
        RingGauge(progress = 0.86f, known = true, size = 130.dp)
    }
}
