package com.dphonor.roadbook.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp

private const val TABULAR_FIGURES = "tnum"

/**
 * Semantic type scale from `design/tokens.json` (v1.1).
 *
 * System sans only. Every numeric style has tabular figures enabled so live
 * values (speed, SOC, range, timers) keep a stable width while updating.
 */
object RoadbookTypeScale {
    val display: TextStyle = roadbookTextStyle(32, 38, FontWeight.SemiBold, (-0.4).sp)
    val title: TextStyle = roadbookTextStyle(20, 26, FontWeight.SemiBold, (-0.1).sp)
    val subtitle: TextStyle = roadbookTextStyle(16, 22, FontWeight.SemiBold, 0.sp)
    val body: TextStyle = roadbookTextStyle(14, 22, FontWeight.Normal, 0.sp)
    val bodyStrong: TextStyle = roadbookTextStyle(14, 22, FontWeight.SemiBold, 0.sp)
    val caption: TextStyle = roadbookTextStyle(12, 16, FontWeight.Medium, 0.1.sp)

    /**
     * 首页控制塔密排档（P1-7）：BYD 仪表盘观感需要 9.5–14sp 的低行高密排层级，
     * 通用档（body 22sp 行高）会撑高卡片。四档 + tnum，替代 HomeCockpit 的内联 TextStyle。
     */
    val micro: TextStyle = roadbookTextStyle(9, 13, FontWeight.Medium, 0.sp)
    val footnote: TextStyle = roadbookTextStyle(10, 14, FontWeight.Normal, 0.sp)
    val minor: TextStyle = roadbookTextStyle(11, 14, FontWeight.Medium, 0.sp)
    val compactBody: TextStyle = roadbookTextStyle(13, 17, FontWeight.SemiBold, 0.sp)

    val mono: TextStyle = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.sp
    )
}

/**
 * Full Material3 typography, mapped from [RoadbookTypeScale] so every slot is
 * Roadbook-owned and no Material3 default size/weight survives.
 */
val RoadbookTypography = Typography(
    displayLarge = RoadbookTypeScale.display,
    displayMedium = RoadbookTypeScale.display,
    displaySmall = RoadbookTypeScale.title,
    headlineLarge = RoadbookTypeScale.title,
    headlineMedium = RoadbookTypeScale.title,
    headlineSmall = RoadbookTypeScale.subtitle,
    titleLarge = RoadbookTypeScale.title,
    titleMedium = RoadbookTypeScale.subtitle,
    titleSmall = RoadbookTypeScale.bodyStrong,
    bodyLarge = RoadbookTypeScale.body,
    bodyMedium = RoadbookTypeScale.body,
    bodySmall = RoadbookTypeScale.caption,
    labelLarge = RoadbookTypeScale.bodyStrong,
    labelMedium = RoadbookTypeScale.caption,
    labelSmall = RoadbookTypeScale.caption
)

private fun roadbookTextStyle(
    size: Int,
    lineHeight: Int,
    weight: FontWeight,
    letterSpacing: TextUnit
): TextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = letterSpacing,
    fontFeatureSettings = TABULAR_FIGURES
)
