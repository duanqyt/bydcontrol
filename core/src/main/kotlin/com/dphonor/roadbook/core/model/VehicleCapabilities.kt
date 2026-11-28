package com.dphonor.roadbook.core.model

enum class CapabilityKey {
    POWER_TRUNK, SUNROOF, SEAT_HEAT, SEAT_VENT, WHEEL_HEAT,
    REMOTE_START, CHARGE_CONTROL, BLE_STATE_FRAMES, CLOUD_FALLBACK,
}

data class VehicleCapabilities(
    val values: Map<CapabilityKey, Tri> = CapabilityKey.entries.associateWith { Tri.UNKNOWN },
    val model: String? = null,
    val year: Int? = null,
    val source: Source = Source.LOCAL,
    val at: Long = 0L,
) {
    fun of(key: CapabilityKey): Tri = values[key] ?: Tri.UNKNOWN
}
