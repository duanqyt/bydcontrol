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
 * 本轮按 BYD 品牌色系重定义：**品牌蓝退役**，改为
 * 冷浅灰底 + 纯白大圆角卡 + BYD 红主按钮 体系（黑白灰红 + 必要功能色）。
 *
 * 关键映射：
 * - [bg] 冷浅灰 #F2F3F5（BYD 官网同族灰底）。
 * - [surface] 纯白；卡片无边框、无可见阴影，靠大圆角（20dp）+ 大留白建立层级。
 * - [text] #141414 BYD 近黑；[textSecondary]/[textMuted] 中性灰。
 * - [accent] 主按钮 BYD 红 #C22A26（浅色）；暗色为亮红 #F2635C，[onAccent] 统一白。
 *   红是唯一强调色，用在小面积关键动作上（主按钮/选中态），不铺满界面。
 * - [link] iOS 蓝 #3478F6 / #5A9CFF：「编辑」「全部」等可点击文字专用（必要辅助色）。
 * - [chipSoft] 状态胶囊灰底 #EBECEF（灰字 + 圆点），对应「未授权 / 待同步 / 最近 200 条」。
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
    /** 功能色板：控件/数据分类的直观色彩语义（空调冷、车窗/通风青、后备箱橙、寻车紫）。 */
    val funcAc: Color,
    val funcAcSoft: Color,
    val funcVent: Color,
    val funcVentSoft: Color,
    val funcTrunk: Color,
    val funcTrunkSoft: Color,
    val funcFind: Color,
    val funcFindSoft: Color,
    /**
     * 首页「控制塔」深色面板（cockpit）：
     * 黑/白/红/灰体系里的唯一整块深色焦点，承载锁车与高频控制。
     * 不是 Material 的 inverseSurface——暗色模式下也保持近黑，避免整页反白。
     */
    val cockpit: Color,
    val cockpitRaised: Color,
    val onCockpit: Color,
    val onCockpitMuted: Color,
    val cockpitLine: Color,
    val cockpitTile: Color,
    /** 卡片阴影（P1-6 token 化）：环境影更浅、聚光影稍深，替代硬编码 0x0F/0x1A15181D。 */
    val shadowAmbient: Color,
    val shadowSpot: Color,
    /**
     * 按压高光（P1-11 token 化）：浅色用黑 8%、暗色用白，替代四处混用的
     * Color.White/Color.Black 裸值。仅小面积按压反馈，不改变内容对比。
     */
    val pressHighlight: Color,
    val overlay: Color
)

val LightRoadbookColors = RoadbookColors(
    bg = Color(0xFFF2F3F5),
    surface = Color(0xFFFFFFFF),
    surfaceAlt = Color(0xFFEFEFF2),
    surfaceSunken = Color(0xFFE6E7EA),
    text = Color(0xFF141414),
    textSecondary = Color(0xFF878C95),
    textMuted = Color(0xFFA6AAB2),
    line = Color(0xFFE5E6E9),
    lineStrong = Color(0xFFCFD1D5),
    accent = Color(0xFFC22A26),
    accentPressed = Color(0xFFA3221E),
    accentSoft = Color(0xFFE9E9EC),
    onAccent = Color(0xFFFFFFFF),
    link = Color(0xFF3478F6),
    linkPressed = Color(0xFF1E5FC4),
    linkSoft = Color(0xFFE8F0FE),
    chipSoft = Color(0xFFEBECEF),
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
    chart1 = Color(0xFFC22A26),
    chart2 = Color(0xFF55595F),
    chart3 = Color(0xFF1A7F4B),
    chart4 = Color(0xFFB45309),
    // 功能色板（浅色）：低饱和分类色 + 同系淡底，状态与动作一眼可辨
    funcAc = Color(0xFF0E7490),        // 空调：深青蓝（冷风）
    funcAcSoft = Color(0xFFE0F2FE),
    funcVent = Color(0xFF0F766E),      // 车窗/透气：青绿（清风）
    funcVentSoft = Color(0xFFCCFBF1),
    funcTrunk = Color(0xFFB45309),     // 后备箱：琥珀橙（储物）
    funcTrunkSoft = Color(0xFFFEF3C7),
    funcFind = Color(0xFFC22A26),      // 寻车/闪灯：BYD 红（警示灯语义）
    funcFindSoft = Color(0xFFFDECEA),
    cockpit = Color(0xFF101113),
    cockpitRaised = Color(0xFF1B1C1F),
    onCockpit = Color(0xFFF7F7F5),
    onCockpitMuted = Color(0xFF9A9DA5),
    cockpitLine = Color(0x1FFFFFFF),
    cockpitTile = Color(0x10FFFFFF),
    shadowAmbient = Color(0x0F15181D),
    shadowSpot = Color(0x1A15181D),
    pressHighlight = Color(0x14000000),
    overlay = Color(0x800E1116)
)

val DarkRoadbookColors = RoadbookColors(
    bg = Color(0xFF0E0F11),
    surface = Color(0xFF1A1B1E),
    surfaceAlt = Color(0xFF242528),
    surfaceSunken = Color(0xFF141518),
    text = Color(0xFFF2F2F4),
    textSecondary = Color(0xFF8D929B),
    textMuted = Color(0xFF6E727B),
    line = Color(0xFF2A2B30),
    lineStrong = Color(0xFF3A3C44),
    accent = Color(0xFFF2635C),
    accentPressed = Color(0xFFF88A84),
    accentSoft = Color(0xFF33343B),
    onAccent = Color(0xFFFFFFFF),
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
    chart1 = Color(0xFFF2635C),
    chart2 = Color(0xFF8D929B),
    chart3 = Color(0xFF64D28B),
    chart4 = Color(0xFFFBBF24),
    // 功能色板（暗色）：提亮分类色 + 深色同系底
    funcAc = Color(0xFF38BDF8),
    funcAcSoft = Color(0xFF0C2A3A),
    funcVent = Color(0xFF2DD4BF),
    funcVentSoft = Color(0xFF0A2E2B),
    funcTrunk = Color(0xFFFBBF24),
    funcTrunkSoft = Color(0xFF2E2408),
    funcFind = Color(0xFFF2635C),
    funcFindSoft = Color(0xFF351416),
    cockpit = Color(0xFF17181B),
    cockpitRaised = Color(0xFF232429),
    onCockpit = Color(0xFFF5F5F2),
    onCockpitMuted = Color(0xFFA2A5AC),
    cockpitLine = Color(0x26FFFFFF),
    cockpitTile = Color(0x14FFFFFF),
    shadowAmbient = Color(0x33151A20),
    shadowSpot = Color(0x66151A20),
    pressHighlight = Color(0x24FFFFFF),
    overlay = Color(0xA8000000)
)

/**
 * 完整 Material3 浅色 scheme。每个槽位都由 Roadbook token 赋值，
 * 保证 Material3 默认紫/灰不会漏进 UI。
 *
 * 注意 [primary] 语义已切换为**主按钮 BYD 红**：浅色 primary = #C22A26、onPrimary = 白；
 * 暗色 primary = 亮红 #F2635C、onPrimary = 白（[onAccent] 统一白）。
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
 * 暗色 [primary] = 亮红 #F2635C、[onPrimary] = 白，与浅色同为红底白字胶囊。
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
