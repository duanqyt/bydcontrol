package com.dphonor.roadbook.designsystem.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Liquid Glass 材质分层 token（对齐 `原型/BYD控车-LiquidGlass.html` 与 skill §5）。
 *
 * 三档材质按功能层级划分，底色取自 Roadbook 品牌面（暖纸白 / 石墨黑），
 * 不使用纯白/纯黑，避免「脏玻璃」。描边与高光为品牌墨色/白色派生的低透明度色。
 *
 * 数值换算来源（HTML → Compose）：
 * - Thin   ：rgba(252,252,253,.44) / blur 18px
 * - Regular：rgba(252,252,253,.58) / blur 24px（主力层：顶栏、操作台）
 * - Thick  ：rgba(252,252,253,.76) / blur 28px（面板、弹层，可读性优先）
 * 夜间档按 skill §14 提示提高填充不透明度、压低高光，阴影改用更深的墨色。
 */
enum class GlassThickness {
    /** 图标类小控件、紧凑次级操作：填充最低、模糊最小。 */
    Thin,

    /** 带文字的导航、工具栏、悬浮操作台：主力层。 */
    Regular,

    /** 菜单、弹层、面板、文字密集浮层：可读性优先。 */
    Thick
}

/**
 * 一档玻璃材质的完整 token。
 *
 * 在 v1（单一 fill / 单描边 / 单阴影）基础上扩展 v2 的**镜面高光弧、双层内描边、双层阴影**，
 * 所有新增字段带默认值，既有构造调用点（含 `LightGlassTokens`/`DarkGlassTokens`）无需改动即可编译。
 *
 * @property baseColor 玻璃底色（品牌面），用于派生填充与降级实色。
 * @property fill 半透明填充色（带 alpha），玻璃在内容之上的着色。
 * @property solidFill 降级（无背景模糊）时的不透明底色，保证可读。
 * @property blur 背景模糊半径（dp）。API 31+ 由 RenderEffect 使用；低版本忽略。
 * @property edgeColor 外层分隔描边（发丝线），低 alpha。
 * @property highlightColor 顶部内高光颜色，绘制为上→下的线性渐变。
 * @property shadowColor 阴影色，取自品牌墨色，非纯黑。v1 单阴影兼容字段，等同 ambient。
 * @property shadowBlur 阴影模糊半径。v1 兼容字段，等同 ambient。
 * @property shadowOffsetY 阴影纵向偏移（恒为正向，向下投落）。
 * @property saturation 饱和度增益（1.4f = 140%），仅 API 33+ 由 SaturationEffect 使用。
 * @property rimLightColor 受光弧高光色（左上角径向渐变），模拟原型 rim-light 的镜面高光弧，
 *   纯透明层绘制、不用混合模式。仅在 [edgeColor]/[highlightColor] 基础上补一段左上角受光。
 * @property innerHighlightColor 内衬高光描边色：在 [edgeColor] 外描边内侧再画一条更亮、更细的
 *   高光描边，形成「外分隔 + 内受光」的双层边缘。默认取 [highlightColor]。
 * @property shadowAmbientColor 环境阴影色：低 elevation、大范围、低 alpha 的大气阴影，让玻璃
 *   「浮」而不「飘」。
 * @property shadowAmbientBlur 环境阴影模糊半径，通常大于 spot。
 * @property shadowSpotColor 聚光阴影色：高 elevation、小范围的近场投影，强化悬浮感。
 *   默认取 [shadowColor]。
 * @property shadowSpotBlur 聚光阴影模糊半径，通常小于 ambient。
 */
@Immutable
data class GlassTokens(
    val baseColor: Color,
    val fill: Color,
    val solidFill: Color,
    val blur: Dp,
    val edgeColor: Color,
    val highlightColor: Color,
    val shadowColor: Color,
    val shadowBlur: Dp,
    val shadowOffsetY: Dp,
    val saturation: Float,
    val rimLightColor: Color = highlightColor,
    val innerHighlightColor: Color = highlightColor,
    val shadowAmbientColor: Color = shadowColor,
    val shadowAmbientBlur: Dp = shadowBlur,
    val shadowSpotColor: Color = shadowColor,
    val shadowSpotBlur: Dp = shadowBlur * 0.5f
)

/** 浅色（日间）玻璃材质 token。底色取 BYD 冷灰白面，与品牌 bg/surface 同族。 */
val LightGlassTokens = mapOf(
    GlassThickness.Thin to GlassTokens(
        baseColor = Color(0xFFF7F8FA),
        fill = Color(0x6BF7F8FA),       // ~42% 填充
        solidFill = Color(0xFFEFF1F4),
        blur = 18.dp,
        edgeColor = Color(0x54FFFFFF),  // 白 33%
        highlightColor = Color(0x99FFFFFF), // 白 60%
        shadowColor = Color(0x26141416), // BYD 近黑 15%
        shadowBlur = 22.dp,
        shadowOffsetY = 6.dp,
        saturation = 1.4f,
        rimLightColor = Color(0xCCFFFFFF),      // 受光弧更亮，镜面高光
        innerHighlightColor = Color(0xB3FFFFFF), // 内衬高光描边
        // D3 去画框：阴影色 alpha 下调，避免浅色下玻璃外缘形成灰厚框。
        // ambient 弥散大气阴影压到 ~6%，spot 近场投影压到 ~12%，观感=浮而不飘。
        shadowAmbientColor = Color(0x0F141416), // 环境阴影更淡、更散
        shadowAmbientBlur = 22.dp,
        shadowSpotColor = Color(0x1F141416),   // 聚光阴影更淡、更近
        shadowSpotBlur = 11.dp
    ),
    GlassThickness.Regular to GlassTokens(
        baseColor = Color(0xFFF7F8FA),
        fill = Color(0x93F7F8FA),       // ~57% 填充
        solidFill = Color(0xFFEFF0F3),
        blur = 24.dp,
        edgeColor = Color(0x54FFFFFF),
        highlightColor = Color(0x99FFFFFF),
        shadowColor = Color(0x26141416),
        shadowBlur = 30.dp,
        shadowOffsetY = 8.dp,
        saturation = 1.4f,
        rimLightColor = Color(0xCCFFFFFF),
        innerHighlightColor = Color(0xB3FFFFFF),
        shadowAmbientColor = Color(0x10141416),
        shadowAmbientBlur = 30.dp,
        shadowSpotColor = Color(0x22141416),
        shadowSpotBlur = 13.dp
    ),
    GlassThickness.Thick to GlassTokens(
        baseColor = Color(0xFFF7F8FA),
        fill = Color(0xC0F7F8FA),       // ~75% 填充
        solidFill = Color(0xFFF1F2F4),
        blur = 28.dp,
        edgeColor = Color(0x54FFFFFF),
        highlightColor = Color(0x99FFFFFF),
        shadowColor = Color(0x40141416), // 层级更高，阴影略深
        shadowBlur = 38.dp,
        shadowOffsetY = 10.dp,
        saturation = 1.4f,
        rimLightColor = Color(0xD9FFFFFF),
        innerHighlightColor = Color(0xBBFFFFFF),
        shadowAmbientColor = Color(0x14141416),
        shadowAmbientBlur = 38.dp,
        shadowSpotColor = Color(0x28141416),
        shadowSpotBlur = 15.dp
    )
)

/** 深色（夜间）玻璃材质 token。底色取 BYD 石墨面，填充更不透明、高光更暗。 */
val DarkGlassTokens = mapOf(
    GlassThickness.Thin to GlassTokens(
        baseColor = Color(0xFF191A1E),
        fill = Color(0x8019191E),       // 50% 填充，夜间需更高不透明度
        solidFill = Color(0xFF1C1D22),
        blur = 18.dp,
        edgeColor = Color(0x2BFFFFFF),  // 白 17%
        highlightColor = Color(0x38FFFFFF), // 白 22%
        shadowColor = Color(0x80000000),
        shadowBlur = 22.dp,
        shadowOffsetY = 6.dp,
        saturation = 1.4f,
        rimLightColor = Color(0x45FFFFFF),      // 夜间受光弧压低
        innerHighlightColor = Color(0x38FFFFFF),
        shadowAmbientColor = Color(0x38000000), // 夜间环境阴影
        shadowAmbientBlur = 22.dp,
        shadowSpotColor = Color(0x5A000000),
        shadowSpotBlur = 11.dp
    ),
    GlassThickness.Regular to GlassTokens(
        baseColor = Color(0xFF191A1E),
        fill = Color(0xA619191E),       // ~65% 填充
        solidFill = Color(0xFF1C1D22),
        blur = 24.dp,
        edgeColor = Color(0x2BFFFFFF),
        highlightColor = Color(0x38FFFFFF),
        shadowColor = Color(0x80000000),
        shadowBlur = 30.dp,
        shadowOffsetY = 8.dp,
        saturation = 1.4f,
        rimLightColor = Color(0x45FFFFFF),
        innerHighlightColor = Color(0x38FFFFFF),
        shadowAmbientColor = Color(0x3C000000),
        shadowAmbientBlur = 30.dp,
        shadowSpotColor = Color(0x66000000),
        shadowSpotBlur = 13.dp
    ),
    GlassThickness.Thick to GlassTokens(
        baseColor = Color(0xFF15161A),
        fill = Color(0xC515161A),       // ~77% 填充
        solidFill = Color(0xFF17181D),
        blur = 28.dp,
        edgeColor = Color(0x2BFFFFFF),
        highlightColor = Color(0x38FFFFFF),
        shadowColor = Color(0x99000000),
        shadowBlur = 38.dp,
        shadowOffsetY = 10.dp,
        saturation = 1.4f,
        rimLightColor = Color(0x50FFFFFF),
        innerHighlightColor = Color(0x40FFFFFF),
        shadowAmbientColor = Color(0x45000000),
        shadowAmbientBlur = 38.dp,
        shadowSpotColor = Color(0x73000000),
        shadowSpotBlur = 15.dp
    )
)

/** 当前主题下的整套玻璃 token，由 [RoadbookTheme] 注入（向后兼容保留）。 */
val LocalGlassTokens = staticCompositionLocalOf { LightGlassTokens }

/**
 * 当前主题的夜间标志，由 [RoadbookTheme] 注入。
 *
 * 仅作为主题昼夜状态的冗余标志保留，**不用于玻璃 token 的选择**。
 * 玻璃材质的日夜切换以 [LocalGlassTokens] 为准——[RoadbookTheme] 已按 darkTheme
 * 提供好整套日/夜 token，[currentGlassTokens] 直接读取即可。
 *
 * 历史教训：曾改用「按此标志在日/夜 map 间二选一」，但 staticCompositionLocalOf
 * 不触发子项重组，深色切换时玻璃修饰符工厂读取到的仍是初始值，导致「内容已暗、
 * 玻璃仍浅」的 token 丢失。直接读已切换好的 [LocalGlassTokens] 是实测可靠的路径。
 */
val LocalGlassNight = staticCompositionLocalOf { false }

/** 取当前主题的玻璃 token 集（直接读 [RoadbookTheme] 已切换好的整套 token）。 */
@Composable
@ReadOnlyComposable
fun currentGlassTokens(): Map<GlassThickness, GlassTokens> = LocalGlassTokens.current

/** 便捷访问：取指定档位的玻璃 token（直接读 [RoadbookTheme] 已切换好的整套 token）。 */
@Composable
@ReadOnlyComposable
fun GlassThickness.glassToken(): GlassTokens =
    currentGlassTokens()[this] ?: LightGlassTokens.getValue(this)

/**
 * 玻璃表面的圆角角色（对齐 skill §7 半径层级，与 HTML 的 radius-* 对应）。
 * 玻璃层使用比内容卡片更大的圆角，强化「悬浮面板」的观感。
 *
 * **同心圆角规则（skill §7 Concentricity）：** 嵌套形状共享圆心，
 * 内层圆角 = 外层圆角 − 内边距（下限取 8dp 的控件最小值）。
 * 推导一律走 [concentricInner]，不要手写不匹配的半径——嵌套圆角错位是「廉价感」的最快来源。
 * 典型链路：卡 20（[component]）→ 卡内控件 14（20−6）→ 控件内 icon 容器 10（14−4）。
 */
object GlassRadius {
    /** 小控件（图标按钮、状态胶囊内层）：对应 radius-control。 */
    val control = 14.dp

    /** 中型组件（操作台、菜单、工具栏）：对应 radius-component。 */
    val component = 20.dp

    /** 大型表面（面板、弹层、对话框）：对应 radius-surface。 */
    val surface = 26.dp

    /** 胶囊：状态条、底部操作台。 */
    val pill = 999.dp

    /** 控件内圆角下限，低于此值在缩放/按压时会显得尖锐失真。 */
    val controlMin = 8.dp

    /**
     * 由外层圆角与内边距推算**同心内层圆角**：`内 = (外 − 内边距).coerceAtLeast(controlMin)`。
     *
     * 嵌套形状必须共享圆心——外层用 20、内层用 16 但内边距只有 4 时会错位，
     * 观感廉价。任何「卡片→卡内控件→控件内 icon 容器」的圆角都应经此函数推导。
     *
     * @param outer 外层形状的圆角。
     * @param padding 内外层之间的留白（内边距）。
     * @return 内层圆角，不低于 [controlMin]。
     */
    fun concentricInner(outer: Dp, padding: Dp): Dp =
        (outer - padding).coerceAtLeast(controlMin)
}
