package com.dphonor.roadbook.designsystem.modifiers

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput

/**
 * 统一的按压态修饰符，供 [com.dphonor.roadbook.designsystem.components.control.RoundControl]、
 * QuickAction、主按钮等可点击控件复用。
 *
 * 行为：
 * - 检测指针按压（down/up/cancel 全量跟踪），用 [animateFloatAsState] 将缩放从 1f 缓动到
 *   [pressedScale]（默认 0.96），松手回弹；满足 skill §11「按压 0.96~1.02 的细微缩放」。
 * - [enabled]=false 时不响应按压，缩放恒为 1f（保留调用方的禁用样式）。
 * - [highlightColor] 非 null 时，按压期间用 [drawWithContent] 叠加一层该色高光（alpha 由
 *   [restHighlightAlpha] 提升到 [pressedHighlightAlpha]），模拟"交互式照亮"。
 *
 * 无第三方依赖，仅用 Compose 基础交互与动画 API。命中检测走 [pointerInput]，
 * 按压态用 [mutableStateOf] 直接驱动动画，无需依赖 interaction 事件时序。
 *
 * @param enabled false 时忽略按压、不产生缩放与高光动画。
 * @param pressedScale 按压时的缩放比例，默认 0.96。
 * @param highlightColor 高光叠加色；null 表示不叠加高光，仅缩放。
 * @param restHighlightAlpha 静止态高光 alpha（0f~1f）。
 * @param pressedHighlightAlpha 按压态高光 alpha，应大于静止态。
 * @param animation 缩放/高光动画规格，默认轻阻尼 spring，无可见过冲回弹。
 */
@Composable
fun Modifier.pressable(
    enabled: Boolean = true,
    pressedScale: Float = 0.96f,
    highlightColor: Color? = null,
    restHighlightAlpha: Float = 0f,
    pressedHighlightAlpha: Float = 0f,
    animation: AnimationSpec<Float> = spring(
        dampingRatio = Spring.DampingRatioMediumBouncy.coerceAtMost(0.85f),
        stiffness = Spring.StiffnessMedium
    )
): Modifier {
    if (!enabled) return this

    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = animation,
        label = "pressable-scale"
    )
    val highlightAlpha by animateFloatAsState(
        targetValue = if (pressed) pressedHighlightAlpha else restHighlightAlpha,
        animationSpec = animation,
        label = "pressable-highlight"
    )

    var chain = this
        .graphicsLayer {
            this.scaleX = scale
            this.scaleY = scale
        }
        .pointerInput(enabled) {
            detectPointerPress { isDown -> pressed = isDown }
        }

    // 高光叠加层：仅在提供高光色且 alpha>0 时叠加，纯透明层绘制，不改变内容对比
    if (highlightColor != null) {
        chain = chain.drawWithContent {
            drawContent()
            if (highlightAlpha > 0f) {
                // 高光叠加层：圆底控件用圆形高光，避免矩形高光溢出圆角（pressable 包在 Surface 外层）
                val r = minOf(size.width, size.height) / 2f
                drawCircle(
                    color = highlightColor.copy(alpha = highlightAlpha),
                    radius = r,
                    center = Offset(size.width / 2f, size.height / 2f)
                )
            }
        }
    }
    return chain
}

/**
 * 在 [pointerInput] 协程内跟踪指针按下/抬起/取消，回调 [onChange]（true=按下，false=抬起/取消）。
 * 抬起与取消都视为「非按下」，避免指针滑出控件后状态卡在按下。
 */
private suspend fun androidx.compose.ui.input.pointer.PointerInputScope.detectPointerPress(
    onChange: (Boolean) -> Unit
) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull() ?: continue
            if (change.pressed) {
                onChange(true)
            } else if (change.previousPressed) {
                onChange(false)
            }
        }
    }
}
