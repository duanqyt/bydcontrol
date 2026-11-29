package com.dphonor.roadbook.designsystem.components.glass

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp
import com.dphonor.roadbook.designsystem.theme.DarkGlassTokens
import com.dphonor.roadbook.designsystem.theme.GlassRadius
import com.dphonor.roadbook.designsystem.theme.GlassThickness
import com.dphonor.roadbook.designsystem.theme.GlassTokens
import com.dphonor.roadbook.designsystem.theme.LightGlassTokens

/**
 * Liquid Glass 材质背景绘制工具。
 *
 * 材质统一走**静态绘制**：半透明填充 + 顶部内高光渐变 + 发丝描边 + 品牌墨色阴影，
 * 不挂载任何 RenderEffect 背景模糊。
 *
 * 为什么不做 RenderEffect 模糊（skill §6 铁律「Never blur content itself」、§16 blur-cost 测试、
 * 反模式 #14/#21）：
 * - Compose 的 `graphicsLayer.renderEffect` 只能模糊该节点**自身的渲染**，无法采样节点背后的内容。
 *   `drawContent()` 与材质绘制在同一层里执行，`BlurEffect` 会把层内的**文字与图标一并糊掉**，
 *   导致标题、按钮文字、导航图标不可读（API 31+ 实测复现）。
 * - 对纯色半透明填充做自模糊收益为零：平色糊完仍是平色，像素差异≈0（skill §16 的 blur-cost 测试），
 *   纯付出可读性代价。玻璃的「磨砂感」若要成立，需要的是**背后有结构可透出**，而非对自身做模糊。
 * - 因此玻璃的观感来自「半透明填充 + 顶部高光 + 发丝描边 + 阴影」的组合，配合有内容（环境光斑/车景）
 *   可透出的背景；玻璃层必须放在背景之上，全灰底上等同脏玻璃（skill §17.4）。
 *
 * API 31+ 与 API 26-30 从此无视觉分歧——都走同一静态绘制路径。
 *
 * @param thickness 材质档位（Thin/Regular/Thick）。
 * @param shape 玻璃表面形状，默认中型组件圆角；玻璃材质按此形状填充，不溢出圆角。
 * @param tint 语义着色。提供时用它替换玻璃底色（保留原 token 的 alpha），
 *   使充电中/告警等状态语义色不被玻璃白化；默认 null 表示使用 token 的中性底色。
 * @param blur 保留用于调用点签名稳定，**已无效**：任何取值都不改变渲染，始终走静态绘制。
 *   新代码无需传入；传 true 不产生模糊（历史兼容，见上文为何不模糊）。
 * @param enabled false 时不绘制任何玻璃材质（保留调用方已有的底色），用于降级开关。
 */
@Composable
fun Modifier.liquidGlass(
    thickness: GlassThickness,
    shape: Shape = RoundedCornerShape(GlassRadius.component),
    tint: Color? = null,
    blur: Boolean = false,
    enabled: Boolean = true
): Modifier {
    if (!enabled) return this
    // 深浅选择直接读 isSystemInDarkTheme()，与 RoadbookTheme 判暗同源，uimode 切换时触发本函数重组。
    // 不读 LocalGlassTokens：它是 staticCompositionLocalOf，值在首次组合固定且不触发消费者刷新，
    // 即使夜间启动，玻璃栏仍会拿到首次组合的浅色 token——「内容已暗、玻璃仍浅」的 stale-capture 根因。
    // 绘制期读取：rememberUpdatedState 把每次重组的最新 token/shape/tint 写进 State，
    // graphicsLayer 的 block 在**绘制阶段**读 State——始终拿当前值，与修饰符节点是否被替换无关。
    val tokens = if (isSystemInDarkTheme()) DarkGlassTokens else LightGlassTokens
    val updatedToken by rememberUpdatedState(tokens[thickness] ?: LightGlassTokens.getValue(thickness))
    val updatedShape by rememberUpdatedState(shape)
    val updatedTint by rememberUpdatedState(tint)
    return this.graphicsLayer {
        // 绘制期读取：delegated 属性每次读取都会走 State 的当前值，绘制阶段始终拿最新 token
        val token = updatedToken
        // 语义着色：用 tint 替换底色（保留 token 填充的 alpha），状态色不被白化
        val tintValue = updatedTint
        val fill = if (tintValue != null) {
            tintValue.copy(alpha = token.fill.alpha)
        } else {
            token.fill
        }
        // 阴影（v2 双层）：环境阴影（低 elevation、大范围、低 alpha 大气阴影）+
        // 聚光阴影（高 elevation、小范围近场投影）。graphicsLayer 只保留一份 spot 投影叠加，
        // ambient 的弥散感由 ambientShadowColor 的大范围模糊承担，两者共同形成「浮而不飘」。
        shadowElevation = token.shadowSpotBlur.value
        ambientShadowColor = token.shadowAmbientColor
        spotShadowColor = token.shadowSpotColor
        // 不设置 renderEffect：见类文档，RenderEffect 会连内容一起糊掉且对平色填充零收益
        drawWithContent {
            drawGlassMaterial(token, updatedShape, fill)
            drawContent()
        }
    }
}

/**
 * 绘制玻璃材质本身：半透明填充 + 顶部内高光 + 左上角受光弧 + 双层内描边，
 * 全部按 shape 填充不溢出圆角。内容（[DrawContent]）随后叠加绘制，均为实色，保持锐利可读。
 *
 * **v2 材质升级（对齐 Liquid Glass 双层模型）：**
 * - **镜面高光弧**：左上角叠加一段椭圆径向渐变高光（[GlassTokens.rimLightColor]），
 *   模拟原型 rim-light 的受光弧，纯透明层绘制、不用混合模式，避免触发孤立合成组。
 * - **双层内描边**：外描边（[GlassTokens.edgeColor]，1px 发丝分隔）+ 内衬高光描边
 *   （[GlassTokens.innerHighlightColor]，0.5px、内缩 1px），形成「外分隔 + 内受光」的双层边缘。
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

    // 镜面高光弧：左上角椭圆径向渐变，模拟 rim-light 受光弧。
    // 光源方向固定左上（-45°），椭圆主轴沿对角，纯透明叠加，不改变内容对比。
    val rimCenterX = size.width * 0.24f
    val rimCenterY = size.height * 0.22f
    val rimRadius = maxOf(size.width, size.height) * 0.85f
    val rim = Brush.radialGradient(
        colors = listOf(
            token.rimLightColor,
            token.rimLightColor.copy(alpha = 0f)
        ),
        center = androidx.compose.ui.geometry.Offset(rimCenterX, rimCenterY),
        radius = rimRadius
    )
    drawOutline(outline = outline, brush = rim)

    // 双层内描边：
    // 1) 外层发丝分隔线（1px），强化边缘分离感；
    // 2) 内衬高光描边（0.5px、向中心内缩 1dp），让边缘有一道受光内高光，形成双层玻璃边。
    //    内缩采用「向中心等比缩放」——对圆角形状天然保持同心（圆角同步内缩），符合 skill §7 同心性。
    drawOutline(
        outline = outline,
        color = token.edgeColor,
        style = Stroke(width = 1f)
    )
    val insetPx = 1.dp.toPx()
    if (size.width > insetPx * 2f && size.height > insetPx * 2f) {
        val scaleX = (size.width - insetPx * 2f) / size.width
        val scaleY = (size.height - insetPx * 2f) / size.height
        withTransform({
            translate(
                size.width * (1f - scaleX) / 2f,
                size.height * (1f - scaleY) / 2f
            )
            scale(scaleX, scaleY)
        }) {
            drawOutline(
                outline = outline,
                color = token.innerHighlightColor,
                style = Stroke(width = 0.5f)
            )
        }
    }
}
