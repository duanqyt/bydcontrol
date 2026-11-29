package com.dphonor.roadbook.designsystem.components.glass

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.dphonor.roadbook.designsystem.theme.AmbientBlob
import com.dphonor.roadbook.designsystem.theme.RoadbookTheme
import com.dphonor.roadbook.designsystem.theme.currentAmbientBlobs

/**
 * 品牌衍生环境光背景：整屏底色 + 2-3 个静态柔和光斑。
 *
 * 用途：给玻璃悬浮层「可糊的东西」（skill §17.4）——玻璃是半透明填充，背后若没有结构/色彩，
 * 磨砂观感无从支撑。本背景画在**内容层之下**，玻璃顶栏/操作台/面板透过它取色，呈现玻璃质感。
 *
 * 光斑颜色与位置照 `原型/BYD控车-LiquidGlass.html`（已用户验收），是品牌调色衍生的环境光，
 * 不是随机装饰 blob（skill 反模式 #10）。静态不动画，省电省帧；用径向渐变模拟大半径模糊的柔和光斑。
 *
 * 玻璃纪律：本背景只在 app 级内容容器铺底，玻璃层叠加其上；内容卡片仍为实色，不受影响。
 */
@Composable
fun AmbientBlobsBackdrop(
    modifier: Modifier = Modifier,
    background: Color? = null
) {
    val bg = background ?: RoadbookTheme.colors.bg
    val blobs = currentAmbientBlobs()

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(bg)
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawAmbientBlobs(blobs)
        }
    }
}

/**
 * 绘制环境光斑：每个光斑按其锚点定位，用径向渐变（中心实、边缘透明）呈现柔和光斑，
 * 等效原型的大半径 blur。静态绘制，不依赖动画帧。
 */
private fun DrawScope.drawAmbientBlobs(blobs: List<AmbientBlob>) {
    blobs.forEach { blob ->
        // 锚点定位到容器内，光斑中心略向内，避免半边被裁掉
        val centerX = (blob.anchorX * size.width).coerceIn(0f, size.width)
        val centerY = (blob.anchorY * size.height).coerceIn(0f, size.height)
        val radius = blob.radius.toPx()
        val brush = Brush.radialGradient(
            colors = listOf(
                blob.color,
                blob.color.copy(alpha = 0f)
            ),
            center = Offset(centerX, centerY),
            radius = radius
        )
        drawCircle(brush = brush, radius = radius, center = Offset(centerX, centerY))
    }
}
