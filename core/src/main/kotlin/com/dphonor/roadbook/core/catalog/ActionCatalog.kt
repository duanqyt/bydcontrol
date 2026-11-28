package com.dphonor.roadbook.core.catalog

import com.dphonor.roadbook.core.domain.ActionGroup
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.ActionSlot
import com.dphonor.roadbook.core.domain.ActionSpec
import com.dphonor.roadbook.core.domain.ChannelPolicy
import com.dphonor.roadbook.core.domain.ConfirmMode
import com.dphonor.roadbook.core.domain.ParamSpec
import com.dphonor.roadbook.core.domain.ParamType
import com.dphonor.roadbook.core.domain.Readback
import com.dphonor.roadbook.core.model.CapabilityKey
import com.dphonor.roadbook.core.model.Cycle
import com.dphonor.roadbook.core.model.Tri
import com.dphonor.roadbook.core.model.VehicleCapabilities
import com.dphonor.roadbook.core.model.VehicleSnapshot

/**
 * Stable seed catalog for every v1 action.
 *
 * `labelRes` is deliberately `0` because `:core` has no Android resources; the UI layer maps
 * [ActionSpec.iconKey] / [ActionSpec.id] to localized labels. Protocol bindings (`bleCode`,
 * `cloudType`) stay `null` until the P1 adapters carry verified frame evidence.
 */
object ActionCatalog {

    private val seatCapabilities = setOf(
        CapabilityKey.SEAT_HEAT,
        CapabilityKey.SEAT_VENT,
        CapabilityKey.WHEEL_HEAT,
    )

    private fun capabilityVisible(key: CapabilityKey): (VehicleSnapshot, VehicleCapabilities) -> Boolean =
        { _, caps -> caps.of(key) != Tri.UNKNOWN }

    private fun capabilityEnabled(key: CapabilityKey): (VehicleSnapshot, VehicleCapabilities) -> Boolean =
        { _, caps -> caps.of(key) == Tri.YES }

    private val seatVisible: (VehicleSnapshot, VehicleCapabilities) -> Boolean =
        { _, caps -> seatCapabilities.any { caps.of(it) != Tri.UNKNOWN } }

    private val seatEnabled: (VehicleSnapshot, VehicleCapabilities) -> Boolean =
        { _, caps -> seatCapabilities.any { caps.of(it) == Tri.YES } }

    val all: List<ActionSpec> = listOf(
        ActionSpec(
            id = ActionId.UNLOCK,
            labelRes = 0,
            iconKey = "unlock",
            group = ActionGroup.ACCESS,
            order = 10,
            slot = ActionSlot.PRIMARY,
            policy = ChannelPolicy.BLE_FIRST,
            confirm = ConfirmMode.OPTIONAL,
            danger = false,
            required = emptySet(),
            params = emptyList(),
            bleCode = null,
            cloudType = null,
            readback = Readback.STATE_REQUIRED,
        ),
        ActionSpec(
            id = ActionId.LOCK,
            labelRes = 0,
            iconKey = "lock",
            group = ActionGroup.SECURITY,
            order = 20,
            slot = ActionSlot.PRIMARY,
            policy = ChannelPolicy.BLE_FIRST,
            confirm = ConfirmMode.NONE,
            danger = false,
            required = emptySet(),
            params = emptyList(),
            bleCode = null,
            cloudType = null,
            readback = Readback.STATE_REQUIRED,
        ),
        ActionSpec(
            id = ActionId.TRUNK_OPEN,
            labelRes = 0,
            iconKey = "trunk-open",
            group = ActionGroup.ACCESS,
            order = 30,
            slot = ActionSlot.QUICK,
            policy = ChannelPolicy.BLE_FIRST,
            confirm = ConfirmMode.ALWAYS,
            danger = true,
            required = setOf(CapabilityKey.POWER_TRUNK),
            params = emptyList(),
            bleCode = null,
            cloudType = null,
            readback = Readback.STATE_REQUIRED,
            visibleWhen = capabilityVisible(CapabilityKey.POWER_TRUNK),
            enabledWhen = capabilityEnabled(CapabilityKey.POWER_TRUNK),
        ),
        ActionSpec(
            id = ActionId.TRUNK_CLOSE,
            labelRes = 0,
            iconKey = "trunk-close",
            group = ActionGroup.ACCESS,
            order = 40,
            slot = ActionSlot.MORE,
            policy = ChannelPolicy.BLE_FIRST,
            confirm = ConfirmMode.ALWAYS,
            danger = true,
            required = setOf(CapabilityKey.POWER_TRUNK),
            params = emptyList(),
            bleCode = null,
            cloudType = null,
            readback = Readback.STATE_REQUIRED,
            visibleWhen = capabilityVisible(CapabilityKey.POWER_TRUNK),
            enabledWhen = capabilityEnabled(CapabilityKey.POWER_TRUNK),
        ),
        ActionSpec(
            id = ActionId.FLASH,
            labelRes = 0,
            iconKey = "flash",
            group = ActionGroup.INFO,
            order = 50,
            slot = ActionSlot.QUICK,
            policy = ChannelPolicy.BLE_FIRST,
            confirm = ConfirmMode.NONE,
            danger = false,
            required = emptySet(),
            params = emptyList(),
            bleCode = null,
            cloudType = null,
            readback = Readback.ACK_ONLY,
        ),
        ActionSpec(
            id = ActionId.FIND,
            labelRes = 0,
            iconKey = "find",
            group = ActionGroup.INFO,
            order = 60,
            slot = ActionSlot.QUICK,
            policy = ChannelPolicy.BLE_FIRST,
            confirm = ConfirmMode.NONE,
            danger = false,
            required = emptySet(),
            params = emptyList(),
            bleCode = null,
            cloudType = null,
            readback = Readback.ACK_ONLY,
        ),
        ActionSpec(
            id = ActionId.WINDOWS_CLOSE,
            labelRes = 0,
            iconKey = "windows-close",
            group = ActionGroup.ACCESS,
            order = 70,
            slot = ActionSlot.QUICK,
            policy = ChannelPolicy.BLE_FIRST,
            confirm = ConfirmMode.NONE,
            danger = false,
            required = emptySet(),
            params = emptyList(),
            bleCode = null,
            cloudType = null,
            readback = Readback.STATE_REQUIRED,
        ),
        ActionSpec(
            id = ActionId.WINDOWS_VENT,
            labelRes = 0,
            iconKey = "windows-vent",
            group = ActionGroup.ACCESS,
            order = 80,
            slot = ActionSlot.QUICK,
            policy = ChannelPolicy.BLE_FIRST,
            confirm = ConfirmMode.OPTIONAL,
            danger = false,
            required = emptySet(),
            params = emptyList(),
            bleCode = null,
            cloudType = null,
            readback = Readback.STATE_REQUIRED,
        ),
        ActionSpec(
            id = ActionId.SUNROOF_CLOSE,
            labelRes = 0,
            iconKey = "sunroof-close",
            group = ActionGroup.ACCESS,
            order = 90,
            slot = ActionSlot.MORE,
            policy = ChannelPolicy.BLE_FIRST,
            confirm = ConfirmMode.ALWAYS,
            danger = true,
            required = setOf(CapabilityKey.SUNROOF),
            params = emptyList(),
            bleCode = null,
            cloudType = null,
            readback = Readback.STATE_REQUIRED,
            visibleWhen = capabilityVisible(CapabilityKey.SUNROOF),
            enabledWhen = capabilityEnabled(CapabilityKey.SUNROOF),
        ),
        ActionSpec(
            id = ActionId.SUNROOF_OPEN,
            labelRes = 0,
            iconKey = "sunroof-open",
            group = ActionGroup.ACCESS,
            order = 100,
            slot = ActionSlot.MORE,
            policy = ChannelPolicy.BLE_FIRST,
            confirm = ConfirmMode.ALWAYS,
            danger = true,
            required = setOf(CapabilityKey.SUNROOF),
            params = emptyList(),
            bleCode = null,
            cloudType = null,
            readback = Readback.STATE_REQUIRED,
            visibleWhen = capabilityVisible(CapabilityKey.SUNROOF),
            enabledWhen = capabilityEnabled(CapabilityKey.SUNROOF),
        ),
        ActionSpec(
            id = ActionId.ENGINE_START,
            labelRes = 0,
            iconKey = "engine-start",
            group = ActionGroup.DRIVE,
            order = 110,
            slot = ActionSlot.MORE,
            policy = ChannelPolicy.CLOUD_ONLY,
            confirm = ConfirmMode.ALWAYS,
            danger = true,
            required = setOf(CapabilityKey.REMOTE_START),
            params = emptyList(),
            bleCode = null,
            cloudType = null,
            readback = Readback.STATE_REQUIRED,
            visibleWhen = capabilityVisible(CapabilityKey.REMOTE_START),
            enabledWhen = capabilityEnabled(CapabilityKey.REMOTE_START),
        ),
        ActionSpec(
            id = ActionId.ENGINE_STOP,
            labelRes = 0,
            iconKey = "engine-stop",
            group = ActionGroup.DRIVE,
            order = 120,
            slot = ActionSlot.MORE,
            policy = ChannelPolicy.CLOUD_ONLY,
            confirm = ConfirmMode.ALWAYS,
            danger = true,
            required = setOf(CapabilityKey.REMOTE_START),
            params = emptyList(),
            bleCode = null,
            cloudType = null,
            readback = Readback.STATE_REQUIRED,
            visibleWhen = capabilityVisible(CapabilityKey.REMOTE_START),
            enabledWhen = capabilityEnabled(CapabilityKey.REMOTE_START),
        ),
        ActionSpec(
            id = ActionId.AC_ON,
            labelRes = 0,
            iconKey = "ac-on",
            group = ActionGroup.CLIMATE,
            order = 130,
            slot = ActionSlot.QUICK,
            policy = ChannelPolicy.BLE_FIRST,
            confirm = ConfirmMode.NONE,
            danger = false,
            required = emptySet(),
            params = listOf(
                ParamSpec(
                    key = "tempC",
                    type = ParamType.DOUBLE,
                    min = 16.0,
                    max = 32.0,
                    step = 0.5,
                    default = 22.0,
                    unit = "°C",
                ),
                ParamSpec(
                    key = "minutes",
                    type = ParamType.INT,
                    min = 1.0,
                    max = 30.0,
                    step = 1.0,
                    default = 10,
                    unit = "min",
                ),
                ParamSpec(
                    key = "cycle",
                    type = ParamType.ENUM,
                    default = Cycle.FRESH,
                ),
            ),
            bleCode = null,
            cloudType = null,
            readback = Readback.STATE_REQUIRED,
        ),
        ActionSpec(
            id = ActionId.AC_OFF,
            labelRes = 0,
            iconKey = "ac-off",
            group = ActionGroup.CLIMATE,
            order = 140,
            slot = ActionSlot.QUICK,
            policy = ChannelPolicy.BLE_FIRST,
            confirm = ConfirmMode.NONE,
            danger = false,
            required = emptySet(),
            params = emptyList(),
            bleCode = null,
            cloudType = null,
            readback = Readback.STATE_REQUIRED,
        ),
        ActionSpec(
            id = ActionId.SEAT_CLIMATE,
            labelRes = 0,
            iconKey = "seat-climate",
            group = ActionGroup.CLIMATE,
            order = 150,
            slot = ActionSlot.QUICK,
            policy = ChannelPolicy.BLE_FIRST,
            confirm = ConfirmMode.NONE,
            danger = false,
            required = seatCapabilities,
            params = listOf(
                ParamSpec(
                    key = "heat",
                    type = ParamType.INT,
                    min = 0.0,
                    max = 3.0,
                    step = 1.0,
                    default = 0,
                ),
                ParamSpec(
                    key = "vent",
                    type = ParamType.INT,
                    min = 0.0,
                    max = 3.0,
                    step = 1.0,
                    default = 0,
                ),
                ParamSpec(
                    key = "wheel",
                    type = ParamType.BOOL,
                    default = false,
                ),
            ),
            bleCode = null,
            cloudType = null,
            readback = Readback.STATE_REQUIRED,
            visibleWhen = seatVisible,
            enabledWhen = seatEnabled,
        ),
    )

    val byId: Map<ActionId, ActionSpec> = all.associateBy { it.id }

    init {
        require(all.map { it.id }.distinct().size == all.size) { "duplicate action id" }
        require(all.map { it.order }.distinct().size == all.size) { "duplicate action order" }
        require(all.size == ActionId.entries.size) { "every ActionId must have one seed spec" }
    }

    operator fun get(id: ActionId): ActionSpec = byId.getValue(id)

    fun inSlot(slot: ActionSlot): List<ActionSpec> =
        all.filter { it.slot == slot }.sortedBy { it.order }

    /** Primary plus quick candidates, ordered for the home screen. */
    fun featured(): List<ActionSpec> =
        all.filter { it.slot == ActionSlot.PRIMARY || it.slot == ActionSlot.QUICK }
            .sortedBy { it.order }
}
