package com.dphonor.roadbook.designsystem.components.actions

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Immutable

/**
 * A single shortcut shown by [QuickActionGrid].
 *
 * The model deliberately stays inside the design system so feature modules do
 * not need to depend on the core action registry just to draw a shortcut.
 *
 * @property id stable action identifier used by the caller when routing.
 * @property label short, user-facing action name. It may wrap.
 * @property enabled false renders the disabled tile and blocks taps.
 * @property danger true marks a destructive action with the error color and a
 *   literal "!" marker, so color is not the only signal.
 * @property iconRes drawable shown at the leading edge of the tile; 0 means no
 *   icon and the tile falls back to a plain label.
 */
@Immutable
data class QuickAction(
    val id: String,
    val label: String,
    val enabled: Boolean = true,
    val danger: Boolean = false,
    @DrawableRes val iconRes: Int = 0
)
