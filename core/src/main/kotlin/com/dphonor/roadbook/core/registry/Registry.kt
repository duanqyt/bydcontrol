package com.dphonor.roadbook.core.registry

import com.dphonor.roadbook.core.model.VehicleCapabilities
import com.dphonor.roadbook.core.model.VehicleSnapshot

enum class UiSlot {
    HERO, PRIMARY, QUICK, CLIMATE, SAFETY, DETAILS,
    BLE_HEADER, BLE_SCENES, TRIPS, ACCOUNT, SETTINGS,
}

enum class Overflow { COLLAPSE, SCROLL, MORE_SHEET }

data class UiContext(
    val snapshot: VehicleSnapshot,
    val capabilities: VehicleCapabilities,
    val flags: Set<String> = emptySet(),
)

data class SectionSpec(
    val id: String,
    val slot: UiSlot,
    val order: Int,
    val maxItems: Int? = null,
    val overflow: Overflow = Overflow.COLLAPSE,
    val visibleWhen: (UiContext) -> Boolean = { true },
)

enum class SettingsGroup { DAILY, AUTOMATION, DIAGNOSTICS, ABOUT }
enum class SettingType { BOOL, INT, LONG, DOUBLE, TEXT, ENUM }

data class SettingSpec(
    val key: String,
    val group: SettingsGroup,
    val titleRes: Int,
    val type: SettingType,
    val default: Any,
    val order: Int,
    val advanced: Boolean = false,
    val visibleWhen: (VehicleCapabilities) -> Boolean = { true },
)
