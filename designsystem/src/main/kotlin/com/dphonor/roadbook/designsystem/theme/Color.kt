package com.dphonor.roadbook.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Roadbook v1.1 semantic color tokens, mirrored from `design/tokens.json`.
 *
 * Light/dark accent is the BYD brand red (#C22A26 / #E0483F). The night variant
 * #E0483F is a lifted red chosen for WCAG contrast against the graphite surface;
 * onPrimary stays white in both modes. Semantic state colors (success green,
 * warning amber, danger red) are intentionally distinct from the brand accent.
 */
@Immutable
data class RoadbookColors(
    val bg: Color,
    val surface: Color,
    val surfaceAlt: Color,
    val surfaceSunken: Color,
    val text: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val line: Color,
    val lineStrong: Color,
    val accent: Color,
    val accentPressed: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val success: Color,
    val successSoft: Color,
    val warning: Color,
    val warningSoft: Color,
    val danger: Color,
    val dangerSoft: Color,
    val info: Color,
    val infoSoft: Color,
    val focus: Color,
    val disabled: Color,
    val skeleton: Color,
    val chart1: Color,
    val chart2: Color,
    val chart3: Color,
    val chart4: Color,
    val overlay: Color
)

val LightRoadbookColors = RoadbookColors(
    bg = Color(0xFFF6F4EE),
    surface = Color(0xFFFFFFFF),
    surfaceAlt = Color(0xFFFBF9F3),
    surfaceSunken = Color(0xFFF0ECE3),
    text = Color(0xFF15181D),
    textSecondary = Color(0xFF3F4652),
    textMuted = Color(0xFF68707C),
    line = Color(0xFFE3DED3),
    lineStrong = Color(0xFFC9C1B2),
    accent = Color(0xFFC22A26),
    accentPressed = Color(0xFF9F2220),
    accentSoft = Color(0xFFF7E6E5),
    onAccent = Color(0xFFFFFFFF),
    success = Color(0xFF0F766E),
    successSoft = Color(0xFFE7F6F3),
    warning = Color(0xFFB45309),
    warningSoft = Color(0xFFFDF3E2),
    danger = Color(0xFFB91C1C),
    dangerSoft = Color(0xFFFDECEC),
    info = Color(0xFFC22A26),
    infoSoft = Color(0xFFF7E6E5),
    focus = Color(0xFFC22A26),
    disabled = Color(0xFFA8A399),
    skeleton = Color(0xFFECE7DC),
    chart1 = Color(0xFFC22A26),
    chart2 = Color(0xFF0F766E),
    chart3 = Color(0xFFB45309),
    chart4 = Color(0xFF7C3AED),
    overlay = Color(0x800E1116)
)

val DarkRoadbookColors = RoadbookColors(
    bg = Color(0xFF0E1116),
    surface = Color(0xFF161B22),
    surfaceAlt = Color(0xFF1B222C),
    surfaceSunken = Color(0xFF11161D),
    text = Color(0xFFF3F5F8),
    textSecondary = Color(0xFFC7D0DA),
    textMuted = Color(0xFF9AA6B2),
    line = Color(0xFF2A3340),
    lineStrong = Color(0xFF3A4655),
    accent = Color(0xFFE0483F),
    accentPressed = Color(0xFFC22A26),
    accentSoft = Color(0xFF3A1716),
    onAccent = Color(0xFFFFFFFF),
    success = Color(0xFF5EEAD4),
    successSoft = Color(0xFF0F2E2A),
    warning = Color(0xFFFBBF24),
    warningSoft = Color(0xFF33260B),
    danger = Color(0xFFF87171),
    dangerSoft = Color(0xFF351416),
    info = Color(0xFFE0483F),
    infoSoft = Color(0xFF3A1716),
    focus = Color(0xFFE0483F),
    disabled = Color(0xFF5B6673),
    skeleton = Color(0xFF232B36),
    chart1 = Color(0xFFE0483F),
    chart2 = Color(0xFF5EEAD4),
    chart3 = Color(0xFFFBBF24),
    chart4 = Color(0xFFC4B5FD),
    overlay = Color(0xA8000000)
)

/**
 * Full Material3 light scheme. Every slot is assigned from a Roadbook token so
 * Material3 defaults (purple/grey) can never leak into the UI.
 */
val LightRoadbookColorScheme: ColorScheme = lightColorScheme(
    primary = LightRoadbookColors.accent,
    onPrimary = LightRoadbookColors.onAccent,
    primaryContainer = LightRoadbookColors.accentSoft,
    onPrimaryContainer = LightRoadbookColors.accent,
    inversePrimary = DarkRoadbookColors.accent,
    secondary = LightRoadbookColors.success,
    onSecondary = LightRoadbookColors.surface,
    secondaryContainer = LightRoadbookColors.successSoft,
    onSecondaryContainer = LightRoadbookColors.success,
    tertiary = LightRoadbookColors.warning,
    onTertiary = LightRoadbookColors.surface,
    tertiaryContainer = LightRoadbookColors.warningSoft,
    onTertiaryContainer = LightRoadbookColors.warning,
    background = LightRoadbookColors.bg,
    onBackground = LightRoadbookColors.text,
    surface = LightRoadbookColors.surface,
    onSurface = LightRoadbookColors.text,
    surfaceVariant = LightRoadbookColors.surfaceAlt,
    onSurfaceVariant = LightRoadbookColors.textSecondary,
    surfaceTint = LightRoadbookColors.accent,
    inverseSurface = LightRoadbookColors.text,
    inverseOnSurface = LightRoadbookColors.bg,
    error = LightRoadbookColors.danger,
    onError = LightRoadbookColors.onAccent,
    errorContainer = LightRoadbookColors.dangerSoft,
    onErrorContainer = LightRoadbookColors.danger,
    outline = LightRoadbookColors.lineStrong,
    outlineVariant = LightRoadbookColors.line,
    scrim = LightRoadbookColors.overlay,
    surfaceBright = LightRoadbookColors.surface,
    surfaceDim = LightRoadbookColors.surfaceSunken,
    surfaceContainer = LightRoadbookColors.bg,
    surfaceContainerHigh = LightRoadbookColors.surfaceSunken,
    surfaceContainerHighest = LightRoadbookColors.skeleton,
    surfaceContainerLow = LightRoadbookColors.surfaceAlt,
    surfaceContainerLowest = LightRoadbookColors.surface
)

/**
 * Full Material3 dark scheme, derived from the same token set as the light one.
 */
val DarkRoadbookColorScheme: ColorScheme = darkColorScheme(
    primary = DarkRoadbookColors.accent,
    onPrimary = DarkRoadbookColors.onAccent,
    primaryContainer = DarkRoadbookColors.accentSoft,
    onPrimaryContainer = DarkRoadbookColors.accent,
    inversePrimary = LightRoadbookColors.accent,
    secondary = DarkRoadbookColors.success,
    onSecondary = DarkRoadbookColors.bg,
    secondaryContainer = DarkRoadbookColors.successSoft,
    onSecondaryContainer = DarkRoadbookColors.success,
    tertiary = DarkRoadbookColors.warning,
    onTertiary = DarkRoadbookColors.bg,
    tertiaryContainer = DarkRoadbookColors.warningSoft,
    onTertiaryContainer = DarkRoadbookColors.warning,
    background = DarkRoadbookColors.bg,
    onBackground = DarkRoadbookColors.text,
    surface = DarkRoadbookColors.surface,
    onSurface = DarkRoadbookColors.text,
    surfaceVariant = DarkRoadbookColors.surfaceAlt,
    onSurfaceVariant = DarkRoadbookColors.textSecondary,
    surfaceTint = DarkRoadbookColors.accent,
    inverseSurface = DarkRoadbookColors.text,
    inverseOnSurface = DarkRoadbookColors.bg,
    error = DarkRoadbookColors.danger,
    onError = DarkRoadbookColors.onAccent,
    errorContainer = DarkRoadbookColors.dangerSoft,
    onErrorContainer = DarkRoadbookColors.danger,
    outline = DarkRoadbookColors.lineStrong,
    outlineVariant = DarkRoadbookColors.line,
    scrim = DarkRoadbookColors.overlay,
    surfaceBright = DarkRoadbookColors.skeleton,
    surfaceDim = DarkRoadbookColors.bg,
    surfaceContainer = DarkRoadbookColors.surface,
    surfaceContainerHigh = DarkRoadbookColors.surfaceAlt,
    surfaceContainerHighest = DarkRoadbookColors.skeleton,
    surfaceContainerLow = DarkRoadbookColors.surfaceSunken,
    surfaceContainerLowest = DarkRoadbookColors.bg
)

val LocalRoadbookColors = staticCompositionLocalOf { LightRoadbookColors }
