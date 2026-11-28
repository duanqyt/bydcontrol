package com.dphonor.roadbook.core.catalog

import com.dphonor.roadbook.core.registry.SettingSpec
import com.dphonor.roadbook.core.registry.SettingType
import com.dphonor.roadbook.core.registry.SettingsGroup

/**
 * Stable seed settings. Exactly the eight user-facing knobs are `advanced = false`; every other
 * seed entry is an advanced parameter. `titleRes` is `0` because localization lives in the UI.
 */
object SettingsRegistry {

    const val APPROACH_UNLOCK = "ble.approach_unlock"
    const val LEAVE_LOCK = "ble.leave_lock"
    const val CLOUD_ONLY = "ble.cloud_only"
    const val LOCK_VERIFY = "ble.lock_verify"
    const val WIFI_SUPPRESS = "ble.suppress_wifi"
    const val CHARGE_SUPPRESS = "ble.suppress_charging"
    const val LOW_BATTERY_SCAN = "ble.low_battery_scan"
    const val CONFIRM_ACTIONS = "actions.confirm"

    val userKnobKeys: Set<String> = setOf(
        APPROACH_UNLOCK,
        LEAVE_LOCK,
        CLOUD_ONLY,
        LOCK_VERIFY,
        WIFI_SUPPRESS,
        CHARGE_SUPPRESS,
        LOW_BATTERY_SCAN,
        CONFIRM_ACTIONS,
    )

    val all: List<SettingSpec> = listOf(
        SettingSpec(
            key = APPROACH_UNLOCK,
            group = SettingsGroup.AUTOMATION,
            titleRes = 0,
            type = SettingType.BOOL,
            default = false,
            order = 100,
            advanced = false,
        ),
        SettingSpec(
            key = LEAVE_LOCK,
            group = SettingsGroup.AUTOMATION,
            titleRes = 0,
            type = SettingType.BOOL,
            default = false,
            order = 110,
            advanced = false,
        ),
        SettingSpec(
            key = CLOUD_ONLY,
            group = SettingsGroup.AUTOMATION,
            titleRes = 0,
            type = SettingType.BOOL,
            default = false,
            order = 120,
            advanced = false,
        ),
        SettingSpec(
            key = LOCK_VERIFY,
            group = SettingsGroup.AUTOMATION,
            titleRes = 0,
            type = SettingType.BOOL,
            default = true,
            order = 130,
            advanced = false,
        ),
        SettingSpec(
            key = WIFI_SUPPRESS,
            group = SettingsGroup.AUTOMATION,
            titleRes = 0,
            type = SettingType.BOOL,
            default = false,
            order = 140,
            advanced = false,
        ),
        SettingSpec(
            key = CHARGE_SUPPRESS,
            group = SettingsGroup.AUTOMATION,
            titleRes = 0,
            type = SettingType.BOOL,
            default = false,
            order = 150,
            advanced = false,
        ),
        SettingSpec(
            key = LOW_BATTERY_SCAN,
            group = SettingsGroup.AUTOMATION,
            titleRes = 0,
            type = SettingType.BOOL,
            default = false,
            order = 160,
            advanced = false,
        ),
        SettingSpec(
            key = CONFIRM_ACTIONS,
            group = SettingsGroup.DAILY,
            titleRes = 0,
            type = SettingType.BOOL,
            default = true,
            order = 170,
            advanced = false,
        ),
        SettingSpec(
            key = "ble.approach_rssi",
            group = SettingsGroup.AUTOMATION,
            titleRes = 0,
            type = SettingType.INT,
            default = -65,
            order = 200,
            advanced = true,
        ),
        SettingSpec(
            key = "ble.leave_rssi",
            group = SettingsGroup.AUTOMATION,
            titleRes = 0,
            type = SettingType.INT,
            default = -82,
            order = 210,
            advanced = true,
        ),
        SettingSpec(
            key = "ble.ema_alpha",
            group = SettingsGroup.AUTOMATION,
            titleRes = 0,
            type = SettingType.DOUBLE,
            default = 0.3,
            order = 220,
            advanced = true,
        ),
        SettingSpec(
            key = "ble.pocket_compensation",
            group = SettingsGroup.AUTOMATION,
            titleRes = 0,
            type = SettingType.BOOL,
            default = true,
            order = 230,
            advanced = true,
        ),
        SettingSpec(
            key = "ble.approach_cooldown_s",
            group = SettingsGroup.AUTOMATION,
            titleRes = 0,
            type = SettingType.INT,
            default = 30,
            order = 240,
            advanced = true,
        ),
        SettingSpec(
            key = "ble.lock_verify_timeout_ms",
            group = SettingsGroup.AUTOMATION,
            titleRes = 0,
            type = SettingType.LONG,
            default = 5000L,
            order = 250,
            advanced = true,
        ),
        SettingSpec(
            key = "ble.lock_chain_gap_ms",
            group = SettingsGroup.AUTOMATION,
            titleRes = 0,
            type = SettingType.LONG,
            default = 500L,
            order = 260,
            advanced = true,
        ),
        SettingSpec(
            key = "ble.scan_always",
            group = SettingsGroup.AUTOMATION,
            titleRes = 0,
            type = SettingType.BOOL,
            default = false,
            order = 270,
            advanced = true,
        ),
        SettingSpec(
            key = "ble.fast_connect",
            group = SettingsGroup.AUTOMATION,
            titleRes = 0,
            type = SettingType.BOOL,
            default = true,
            order = 280,
            advanced = true,
        ),
        SettingSpec(
            key = "app.hide_recent_task",
            group = SettingsGroup.DAILY,
            titleRes = 0,
            type = SettingType.BOOL,
            default = false,
            order = 290,
            advanced = true,
        ),
        SettingSpec(
            key = "diagnostics.redact_vin",
            group = SettingsGroup.DIAGNOSTICS,
            titleRes = 0,
            type = SettingType.BOOL,
            default = true,
            order = 300,
            advanced = true,
        ),
        SettingSpec(
            key = "log.retention",
            group = SettingsGroup.DIAGNOSTICS,
            titleRes = 0,
            type = SettingType.INT,
            default = 2000,
            order = 310,
            advanced = true,
        ),
    )

    val byKey: Map<String, SettingSpec> = all.associateBy { it.key }

    init {
        require(all.map { it.key }.distinct().size == all.size) { "duplicate settings key" }
        require(all.map { it.order }.distinct().size == all.size) { "duplicate settings order" }
        require(all.count { !it.advanced } == userKnobKeys.size) { "user knob seed drift" }
    }

    operator fun get(key: String): SettingSpec? = byKey[key]

    fun userKnobs(): List<SettingSpec> =
        all.filterNot { it.advanced }.sortedBy { it.order }

    fun advancedSettings(): List<SettingSpec> =
        all.filter { it.advanced }.sortedBy { it.order }
}
