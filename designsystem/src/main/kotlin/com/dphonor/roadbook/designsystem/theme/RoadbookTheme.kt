package com.dphonor.roadbook.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.unit.dp

/**
 * Roadbook theme: light/dark Material3 color scheme, Roadbook typography and
 * shapes. Dynamic color is intentionally not used, so the brand route blue and
 * the warm paper / graphite palette stay intact on every device.
 */
@Composable
fun RoadbookTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkRoadbookColorScheme else LightRoadbookColorScheme
    val roadbookColors = if (darkTheme) DarkRoadbookColors else LightRoadbookColors
    val glassTokens = if (darkTheme) DarkGlassTokens else LightGlassTokens
    val ambientBlobs = if (darkTheme) DarkAmbientBlobs else LightAmbientBlobs

    CompositionLocalProvider(
        LocalRoadbookColors provides roadbookColors,
        LocalGlassTokens provides glassTokens,
        LocalAmbientBlobs provides ambientBlobs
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
        val sm = 8.dp
        val md = 12.dp
        val lg = 16.dp
        val xl = 24.dp
        val pill = 999.dp
    }

    object Size {
        val touchMin = 48.dp
        val iconSm = 16.dp
        val iconMd = 20.dp
        val iconLg = 24.dp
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
    }
}
