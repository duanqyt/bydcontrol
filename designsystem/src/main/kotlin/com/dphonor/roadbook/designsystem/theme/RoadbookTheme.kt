package com.dphonor.roadbook.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.unit.dp

/**
 * Roadbook 主题：Material3 明暗色板、Roadbook 字体与形状。
 * 不启用动态取色，qinl 的冷灰底 / 白卡 / 黑主按钮 / 蓝链接体系在每台设备上保持一致。
 */
@Composable
fun RoadbookTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkRoadbookColorScheme else LightRoadbookColorScheme
    val roadbookColors = if (darkTheme) DarkRoadbookColors else LightRoadbookColors

    // P2-6：玻璃 token 体系（Glass.kt/LiquidGlass.kt）全仓零消费，已归档删除；
    // 主题只保留语义色板 + Material3 映射，不再注入玻璃 CompositionLocal。
    CompositionLocalProvider(
        LocalRoadbookColors provides roadbookColors
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = RoadbookTypography,
            shapes = RoadbookShapes,
            content = content
        )
    }
}

/**
 * Access point for tokens that Material3 does not model (semantic colors,
 * spacing, sizes, elevation, motion).
 */
object RoadbookTheme {

    val colors: RoadbookColors
        @Composable
        @ReadOnlyComposable
        get() = LocalRoadbookColors.current

    object Spacing {
        val xs = 4.dp
        val sm = 8.dp
        val md = 12.dp
        val lg = 16.dp
        val xl = 24.dp
        val xxl = 32.dp
        val xxxl = 48.dp
    }

    object Radius {
        /** 控件内层圆角（嵌套于 20dp 卡片内，保持同心）。 */
        val control = 14.dp
        val sm = 10.dp
        val md = 14.dp
        val lg = 18.dp
        /** 卡片/弹层统一圆角，对齐 qinl 20dp。 */
        val card = 20.dp
        val xl = 24.dp
        /** 悬浮底栏胶囊圆角（参考商店风格 28dp）。 */
        val bar = 28.dp
        val pill = 999.dp
        /** 首页控制塔外层圆角（P1-8 沉淀，避免裸值 26）。 */
        val cockpit = 26.dp
        /** 控制塔内层控件圆角（P1-8 沉淀，避免裸值 16）。 */
        val cockpitInner = 16.dp
    }

    /** 卡片间距：qinl 大留白，卡片之间 16dp。 */
    object CardSpacing {
        val gap = 16.dp
        /** 卡片内边距下限，qinl 卡内留白充足，默认 20dp。 */
        val padding = 20.dp
        /** 控制塔等密排卡片的水平内边距（P1-9），统一 16dp。 */
        val compact = 16.dp
        /** 密排卡片的纵向内边距（P1-9），14dp 略小于水平。 */
        val compactVertical = 14.dp
    }

    object Size {
        val touchMin = 48.dp
        val iconSm = 16.dp
        val iconMd = 20.dp
        val iconLg = 24.dp
        /** 主按钮高度：qinl 黑色大胶囊 56dp。 */
        val primaryButtonHeight = 56.dp
        /** 主按钮圆角：qinl 胶囊 22dp。 */
        val primaryButtonRadius = 22.dp
        val buttonHeight = 48.dp
        val topBarHeight = 56.dp
        val bottomBarHeight = 64.dp
        val contentMaxWidth = 720.dp
    }

    object Elevation {
        val none = 0.dp
        val card = 1.dp
        val sheet = 8.dp
        val dialog = 16.dp
    }

    object Motion {
        const val fast = 150
        const val normal = 250
        const val slow = 400
        /** 页面交叉淡入（tab 切换），参考商店约 1s 录屏实测，取移动端规范上限。 */
        const val pageCrossfade = 400
        /** 底部导航选中指示胶囊滑动。 */
        const val navIndicator = 250
        /** 手指拖动时白色气泡跟随的弹簧/缓动时长。 */
        const val navDragBubble = 150
    }
}
