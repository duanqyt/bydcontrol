package com.dphonor.roadbook.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Roadbook corner tokens: 12dp for controls, 16dp for cards, 24dp for
 * sheets/dialogs. All Material3 shape slots are covered by these three steps.
 */
val RoadbookShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(24.dp)
)
