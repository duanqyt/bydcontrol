package com.dphonor.roadbook.designsystem.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Roadbook v2 语义色 token，忠实对齐 BYD 控车（qinl）实际视觉。
 *
 * 本轮按 qinl 参考截图逐像素重定义：**暖纸白 + BYD 红 + 玻璃** 全部退役，改为
 * 冷浅灰蓝底 + 纯白大圆角卡 + 黑主按钮 / iOS 蓝链接 体系。
 *
 * 关键映射：
 * - [bg] 冷浅灰蓝 #F0F1F5（不再是暖纸白）。
 * - [surface] 纯白；卡片无边框、无可见阴影，靠大圆角（20dp）+ 大留白建立层级。
 * - [text] #1A1A1A 近黑；[textSecondary]/[textMuted] #8A8F99 灰。
 * - [accent] 主按钮黑 #17171A（浅色）；暗色反转为白底黑字，[onAccent] 随之反转。
 * - [link] iOS 蓝 #3478F6 / #5A9CFF：「编辑」「全部」等可点击文字专用，替代旧 BYD 红。
 * - [chipSoft] 状态胶囊灰底 #ECEDF0（灰字 + 圆点），对应「未授权 / 待同步 / 最近 200 条」。
 * - [iconDecor] 淡橙黄 #FBF0DC：钥匙授权卡等图标装饰圆底。
 * - 语义态色（success/warning/danger）保留但极少出现，仍与品牌主色分离。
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
    val link: Color,
    val linkPressed: Color,
    val linkSoft: Color,
    val chipSoft: Color,
    val iconDecor: Color,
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
    bg = Color(0xFFF0F1F5),
    surface = Color(0xFFFFFFFF),
    surfaceAlt = Color(0xFFEFEFF3),
    surfaceSunken = Color(0xFFE6E7EC),
    text = Color(0xFF1A1A1A),
    textSecondary = Color(0xFF8A8F99),
    textMuted = Color(0xFFA8ADB6),
    line = Color(0xFFE4E5EA),
    lineStrong = Color(0xFFCFD1D8),
    accent = Color(0xFF17171A),
    accentPressed = Color(0xFF2E2E33),
    accentSoft = Color(0xFFE9E9EC),
    onAccent = Color(0xFFFFFFFF),
    link = Color(0xFF3478F6),
    linkPressed = Color(0xFF1E5FC4),
    linkSoft = Color(0xFFE8F0FE),
    chipSoft = Color(0xFFECEDF0),
    iconDecor = Color(0xFFFBF0DC),
    success = Color(0xFF1A7F4B),
    successSoft = Color(0xFFE7F5EC),
    warning = Color(0xFFB45309),
    warningSoft = Color(0xFFFDF3E2),
    danger = Color(0xFFC0392B),
    dangerSoft = Color(0xFFFDECEA),
    info = Color(0xFF3478F6),
    infoSoft = Color(0xFFE8F0FE),
    focus = Color(0xFF3478F6),
    disabled = Color(0xFFB3B7BF),
    skeleton = Color(0xFFE9E9EE),
    chart1 = Color(0xFF17171A),
    chart2 = Color(0xFF3478F6),
    chart3 = Color(0xFF1A7F4B),
    chart4 = Color(0xFFB45309),
    overlay = Color(0x800E1116)
)

val DarkRoadbookColors = RoadbookColors(
    bg = Color(0xFF0F1013),
    surface = Color(0xFF1B1C20),
    surfaceAlt = Color(0xFF24252A),
    surfaceSunken = Color(0xFF15161A),
    text = Color(0xFFF2F2F4),
    textSecondary = Color(0xFF8A8F99),
    textMuted = Color(0xFF6E727B),
    line = Color(0xFF2A2B31),
    lineStrong = Color(0xFF3A3C44),
    accent = Color(0xFFFFFFFF),
    accentPressed = Color(0xFFE6E6EA),
    accentSoft = Color(0xFF33343B),
    onAccent = Color(0xFF17171A),
    link = Color(0xFF5A9CFF),
    linkPressed = Color(0xFF7FB5FF),
    linkSoft = Color(0xFF1C2B45),
    chipSoft = Color(0xFF26272B),
    iconDecor = Color(0xFF3A2E1C),
    success = Color(0xFF64D28B),
    successSoft = Color(0xFF16301F),
    warning = Color(0xFFFBBF24),
    warningSoft = Color(0xFF33260B),
    danger = Color(0xFFF87171),
    dangerSoft = Color(0xFF351416),
    info = Color(0xFF5A9CFF),
    infoSoft = Color(0xFF1C2B45),
    focus = Color(0xFF5A9CFF),
    disabled = Color(0xFF5B6673),
    skeleton = Color(0xFF232429),
    chart1 = Color(0xFFF2F2F4),
    chart2 = Color(0xFF5A9CFF),
    chart3 = Color(0xFF64D28B),
    chart4 = Color(0xFFFBBF24),
    overlay = Color(0xA8000000)
)

/**
 * 完整 Material3 浅色 scheme。每个槽位都由 Roadbook token 赋值，
 * 保证 Material3 默认紫/灰不会漏进 UI。
 *
 * 注意 [primary] 语义已切换为**主按钮黑**：浅色 primary = 黑、onPrimary = 白；
 * 暗色反转为 primary = 白、onPrimary = 黑（[onAccent] 对应反转）。
 */
val LightRoadbookColorScheme: ColorScheme = lightColorScheme(
    primary = LightRoadbookColors.accent,
    onPrimary = LightRoadbookColors.onAccent,
    primaryContainer = LightRoadbookColors.accentSoft,
    onPrimaryContainer = LightRoadbookColors.accent,
    inversePrimary = DarkRoadbookColors.accent,
    secondary = LightRoadbookColors.link,
    onSecondary = LightRoadbookColors.surface,
    secondaryContainer = LightRoadbookColors.linkSoft,
    onSecondaryContainer = LightRoadbookColors.link,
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
 * 完整 Material3 暗色 scheme，由同一套 token 派生。
 *
 * 暗色 [primary] = 白、[onPrimary] = 黑，与浅色主按钮语义相反（白底黑字胶囊）。
 */
val DarkRoadbookColorScheme: ColorScheme = darkColorScheme(
    primary = DarkRoadbookColors.accent,
    onPrimary = DarkRoadbookColors.onAccent,
    primaryContainer = DarkRoadbookColors.accentSoft,
    onPrimaryContainer = DarkRoadbookColors.accent,
    inversePrimary = LightRoadbookColors.accent,
    secondary = DarkRoadbookColors.link,
    onSecondary = DarkRoadbookColors.bg,
    secondaryContainer = DarkRoadbookColors.linkSoft,
    onSecondaryContainer = DarkRoadbookColors.link,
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
