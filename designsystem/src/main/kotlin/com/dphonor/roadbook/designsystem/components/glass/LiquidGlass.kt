package com.dphonor.roadbook.designsystem.components.glass

import android.os.Build
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.dphonor.roadbook.designsystem.theme.GlassRadius
import com.dphonor.roadbook.designsystem.theme.GlassThickness
import com.dphonor.roadbook.designsystem.theme.GlassTokens
import com.dphonor.roadbook.designsystem.theme.glassToken

/**
 * Liquid Glass 材质背景绘制工具。
 *
 * API 31+：通过 [BlurEffect]（[TileMode.Clamp] 边缘）作用于 graphicsLayer，对玻璃表面
 * 自身渲染做真实模糊，得到磨砂质感；描边与顶部内高光仍为实色绘制。
 *
 * API 26–30：无背景模糊能力，回退为「半透明底 + 渐变描边」近似——即只绘制半透明填充、
 * 顶部高光渐变与发丝描边，观感为一层带高光的半透明面板（skill §14 的降级基线）。
 *
 * 注意：Compose 的 RenderEffect 模糊的是该节点自身渲染，不能采样节点背后的内容，
 * 因此玻璃的磨砂感来自「半透明填充 + 自身边缘模糊 + 高光描边」的组合，而非真正的背景模糊。
 * 玻璃层必须放在有内容可透出的背景之上（车景/渐变），否则全灰底上等同脏玻璃。
 *
 * @param thickness 材质档位（Thin/Regular/Thick）。
 * @param shape 玻璃表面形状，默认中型组件圆角；玻璃材质按此形状填充，不溢出圆角。
 * @param tint 语义着色。提供时用它替换玻璃底色（保留原 token 的 alpha），
 *   使充电中/告警等状态语义色不被玻璃白化；默认 null 表示使用 token 的中性底色。
 * @param blur true 时启用 RenderEffect 模糊（API 31+）；false 时为静态玻璃变体
 *   ——保留填充/高光/描边但不做逐帧模糊，适合位于滚动内容中的表面（skill §11，零逐帧成本）。
 * @param enabled false 时不绘制任何玻璃材质（保留调用方已有的底色），用于降级开关。
 */
@Composable
fun Modifier.liquidGlass(
    thickness: GlassThickness,
    shape: Shape = RoundedCornerShape(GlassRadius.component),
    tint: Color? = null,
    blur: Boolean = true,
    enabled: Boolean = true
): Modifier = if (!enabled) {
    this
} else {
    val token = thickness.glassToken()
    // 语义着色：用 tint 替换底色（保留 token 填充的 alpha），状态色不被白化
    val fill = if (tint != null) tint.copy(alpha = token.fill.alpha) else token.fill
    val radiusPx = token.blur.value
    this.graphicsLayer {
        // 阴影：品牌墨色，非纯黑，低 alpha 大气阴影
        shadowElevation = token.shadowBlur.value
        ambientShadowColor = token.shadowColor
        spotShadowColor = token.shadowColor
        renderEffect = if (blur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            BlurEffect(
                radiusX = radiusPx,
                radiusY = radiusPx,
                edgeTreatment = TileMode.Clamp
            )
        } else {
            null
        }
        drawWithContent {
            drawGlassMaterial(token, shape, fill)
            drawContent()
        }
    }
}

/**
 * 绘制玻璃材质本身：半透明填充 + 顶部内高光 + 发丝描边，全部按 shape 填充不溢出圆角。
 * 内容（[DrawContent]）随后叠加绘制，保持可读。
 */
private fun DrawScope.drawGlassMaterial(token: GlassTokens, shape: Shape, fill: Color) {
    val outline = shape.createOutline(size, layoutDirection, this)

    // 半透明底色：玻璃的主体着色（可被语义 tint 覆盖）
    drawOutline(outline = outline, color = fill)

    // 顶部内高光：顶部高光色向下渐变到透明，模拟受光面亮弧（仅顶部一段，避免压低内容对比）
    val highlight = Brush.verticalGradient(
        colors = listOf(
            token.highlightColor,
            token.highlightColor.copy(alpha = 0f)
        ),
        startY = 0f,
        endY = size.height * 0.3f
    )
    drawOutline(outline = outline, brush = highlight)

    // 发丝描边：低 alpha 分隔线，强化边缘分离感
    drawOutline(
        outline = outline,
        color = token.edgeColor,
        style = Stroke(width = 1f)
    )
}
