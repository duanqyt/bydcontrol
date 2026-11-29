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
 * @property baseColor 玻璃底色（品牌面），用于派生填充与降级实色。
 * @property fill 半透明填充色（带 alpha），玻璃在内容之上的着色。
 * @property solidFill 降级（无背景模糊）时的不透明底色，保证可读。
 * @property blur 背景模糊半径（dp）。API 31+ 由 RenderEffect 使用；低版本忽略。
 * @property edgeColor 外层分隔描边（发丝线），低 alpha。
 * @property highlightColor 顶部内高光颜色，绘制为上→下的线性渐变。
 * @property shadowColor 阴影色，取自品牌墨色，非纯黑。
 * @property shadowBlur 阴影模糊半径。
 * @property shadowOffsetY 阴影纵向偏移（恒为正向，向下投落）。
 * @property saturation 饱和度增益（1.4f = 140%），仅 API 33+ 由 SaturationEffect 使用。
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
    val saturation: Float
)

/** 浅色（日间）玻璃材质 token。底色取暖纸白，与品牌 surface 一致。 */
val LightGlassTokens = mapOf(
    GlassThickness.Thin to GlassTokens(
        baseColor = Color(0xFFFCFBF7),
        fill = Color(0x6BFCFBF7),       // ~42% 填充
        solidFill = Color(0xFFF1EFE7),
        blur = 18.dp,
        edgeColor = Color(0x54FFFFFF),  // 白 33%
        highlightColor = Color(0x99FFFFFF), // 白 60%
        shadowColor = Color(0x2615181D), // 品牌墨 15%
        shadowBlur = 22.dp,
        shadowOffsetY = 6.dp,
        saturation = 1.4f
    ),
    GlassThickness.Regular to GlassTokens(
        baseColor = Color(0xFFFCFBF7),
        fill = Color(0x93FCFBF7),       // ~57% 填充
        solidFill = Color(0xFFF0EEE6),
        blur = 24.dp,
        edgeColor = Color(0x54FFFFFF),
        highlightColor = Color(0x99FFFFFF),
        shadowColor = Color(0x2615181D),
        shadowBlur = 30.dp,
        shadowOffsetY = 8.dp,
        saturation = 1.4f
    ),
    GlassThickness.Thick to GlassTokens(
        baseColor = Color(0xFFFCFBF7),
        fill = Color(0xC0FCFBF7),       // ~75% 填充
        solidFill = Color(0xFFF2F1EA),
        blur = 28.dp,
        edgeColor = Color(0x54FFFFFF),
        highlightColor = Color(0x99FFFFFF),
        shadowColor = Color(0x4015181D), // 层级更高，阴影略深
        shadowBlur = 38.dp,
        shadowOffsetY = 10.dp,
        saturation = 1.4f
    )
)

/** 深色（夜间）玻璃材质 token。底色取石墨面，填充更不透明、高光更暗。 */
val DarkGlassTokens = mapOf(
    GlassThickness.Thin to GlassTokens(
        baseColor = Color(0xFF1B222C),
        fill = Color(0x801B222C),       // 50% 填充，夜间需更高不透明度
        solidFill = Color(0xFF1E252E),
        blur = 18.dp,
        edgeColor = Color(0x2BFFFFFF),  // 白 17%
        highlightColor = Color(0x38FFFFFF), // 白 22%
        shadowColor = Color(0x80000000),
        shadowBlur = 22.dp,
        shadowOffsetY = 6.dp,
        saturation = 1.4f
    ),
    GlassThickness.Regular to GlassTokens(
        baseColor = Color(0xFF1B222C),
        fill = Color(0xA61B222C),       // ~65% 填充
        solidFill = Color(0xFF1E252E),
        blur = 24.dp,
        edgeColor = Color(0x2BFFFFFF),
        highlightColor = Color(0x38FFFFFF),
        shadowColor = Color(0x80000000),
        shadowBlur = 30.dp,
        shadowOffsetY = 8.dp,
        saturation = 1.4f
    ),
    GlassThickness.Thick to GlassTokens(
        baseColor = Color(0xFF171D26),
        fill = Color(0xC5171D26),       // ~77% 填充
        solidFill = Color(0xFF191F28),
        blur = 28.dp,
        edgeColor = Color(0x2BFFFFFF),
        highlightColor = Color(0x38FFFFFF),
        shadowColor = Color(0x99000000),
        shadowBlur = 38.dp,
        shadowOffsetY = 10.dp,
        saturation = 1.4f
    )
)

/** 当前主题下的整套玻璃 token，由 [RoadbookTheme] 注入。 */
val LocalGlassTokens = staticCompositionLocalOf { LightGlassTokens }

/** 取当前主题的玻璃 token 集。 */
@Composable
@ReadOnlyComposable
fun currentGlassTokens(): Map<GlassThickness, GlassTokens> = LocalGlassTokens.current

/** 便捷访问：取指定档位的玻璃 token。 */
@Composable
@ReadOnlyComposable
fun GlassThickness.glassToken(): GlassTokens =
    currentGlassTokens()[this] ?: LightGlassTokens.getValue(this)

/**
 * 玻璃表面的圆角角色（对齐 skill §7 半径层级，与 HTML 的 radius-* 对应）。
 * 玻璃层使用比内容卡片更大的圆角，强化「悬浮面板」的观感。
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
}

/**
 * 品牌衍生的环境光斑（ambient blobs），画在内容层之下、玻璃悬浮层之上可透出。
 *
 * 来源：`原型/BYD控车-LiquidGlass.html` 的 `.pageblobs`/`.blobs`，已用户验收。
 * 这不是随机装饰 blob（skill 反模式 #10），而是与品牌调色一致的环境光，给玻璃「可糊的东西」
 * （skill §17.4）：玻璃透过它取色，磨砂观感才有支撑，全灰底上玻璃会显得脏。
 *
 * 位置照原型：左上、右中、左下错落。大半径模糊，**静态不动画**（省电省帧）。
 * 日间为粉/蓝/琥珀三色，夜间切换为深蓝/紫红/青绿。
 */
data class AmbientBlob(
    val color: Color,
    /** 光斑半径（dp），对应原型的 width/2。 */
    val radius: Dp,
    /** 水平位置权重：0f=左, 0.5f=中, 1f=右（相对容器宽度）。 */
    val anchorX: Float,
    /** 垂直位置权重：0f=顶, 1f=底（相对容器高度）。 */
    val anchorY: Float
)

/** 日间（浅色）环境光斑：#f3b0c3 粉 / #9ec5ff 蓝 / #f6d9a0 琥珀。 */
val LightAmbientBlobs = listOf(
    AmbientBlob(Color(0xFFF3B0C3), 150.dp, anchorX = 0.08f, anchorY = 0.16f),
    AmbientBlob(Color(0xFF9EC5FF), 140.dp, anchorX = 0.9f, anchorY = 0.42f),
    AmbientBlob(Color(0xFFF6D9A0), 130.dp, anchorX = 0.26f, anchorY = 0.85f)
)

/** 夜间（深色）环境光斑：#31427a / #5b2a52 / #1f4d55。 */
val DarkAmbientBlobs = listOf(
    AmbientBlob(Color(0xFF31427A), 150.dp, anchorX = 0.08f, anchorY = 0.16f),
    AmbientBlob(Color(0xFF5B2A52), 140.dp, anchorX = 0.9f, anchorY = 0.42f),
    AmbientBlob(Color(0xFF1F4D55), 130.dp, anchorX = 0.26f, anchorY = 0.85f)
)

/** 当前主题下的环境光斑集。 */
val LocalAmbientBlobs = staticCompositionLocalOf { LightAmbientBlobs }

/** 取当前主题的环境光斑。 */
@Composable
@ReadOnlyComposable
fun currentAmbientBlobs(): List<AmbientBlob> = LocalAmbientBlobs.current
