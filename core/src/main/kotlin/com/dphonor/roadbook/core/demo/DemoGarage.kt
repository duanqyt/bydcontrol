package com.dphonor.roadbook.core.demo

import com.dphonor.roadbook.core.model.AcState
import com.dphonor.roadbook.core.model.CapabilityKey
import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.Tri
import com.dphonor.roadbook.core.model.VehicleCapabilities
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Demo-only garage. It lets the B3 shell look and behave like a real car
 * without touching BLE/Cloud. Replace with VehicleRepository wiring in P1.
 */
object DemoGarage {
    private fun now(): Long = System.currentTimeMillis()

    private fun <T> field(value: T?): Field<T> = Field(value, Source.LOCAL, now())

    private val _state = MutableStateFlow(initial())
    val state: StateFlow<VehicleSnapshot> = _state.asStateFlow()

    val capabilities: VehicleCapabilities = VehicleCapabilities(
        values = mapOf(
            CapabilityKey.POWER_TRUNK to Tri.YES,
            CapabilityKey.SUNROOF to Tri.YES,
            CapabilityKey.SEAT_HEAT to Tri.YES,
            CapabilityKey.SEAT_VENT to Tri.YES,
            CapabilityKey.WHEEL_HEAT to Tri.YES,
            CapabilityKey.REMOTE_START to Tri.YES,
            CapabilityKey.CHARGE_CONTROL to Tri.YES,
            CapabilityKey.BLE_STATE_FRAMES to Tri.YES,
            CapabilityKey.CLOUD_FALLBACK to Tri.YES,
        ),
        model = "汉 L EV 730",
        year = 2025,
        source = Source.LOCAL,
        at = now(),
    )

    fun toggleLock() = _state.update { it.copy(locked = field(it.locked.value != true)) }
    fun toggleTrunk() = _state.update { it.copy(trunkOpen = field(it.trunkOpen.value != true)) }
    fun toggleCharging() = _state.update { it.copy(charging = field(it.charging.value != true)) }
    fun toggleAc() = _state.update {
        val on = it.ac.value?.on != true
        it.copy(ac = field((it.ac.value ?: AcState()).copy(on = on)))
    }

    /** 真实控车确认后乐观回写，避免页面继续显示旧状态。 */
    fun setLocked(locked: Boolean) = _state.update { it.copy(locked = field(locked)) }
    fun setTrunk(open: Boolean) = _state.update { it.copy(trunkOpen = field(open)) }
    fun setAc(on: Boolean) = _state.update {
        it.copy(ac = field((it.ac.value ?: AcState()).copy(on = on)))
    }
    fun setWindowsClosed() = _state.update {
        it.copy(windowsOpen = it.windowsOpen.mapValues { entry -> field(false) })
    }

    fun refresh() = _state.update { it.copy(observedAt = now(), stale = false) }

    private fun initial(): VehicleSnapshot {
        val stamp = now()
        return VehicleSnapshot(
            vin = field("DEMO-VIN-000000000"),
            name = field("汉 L EV 730"),
            plate = field("沪A·DEMO"),
            online = field(true),
            locked = field(true),
            engineOn = field(false),
            power = field(PowerState.OFF),
            gear = field(Gear.P),
            speedKph = field(0),
            batteryPercent = field(66),
            evRangeKm = field(470),
            charging = field(false),
            chargePowerKw = field(0.0),
            chargeRemainMin = field(0),
            totalMileageKm = field(9876),
            doorsOpen = Door.entries.associateWith { field(false) },
            windowsOpen = Window.entries.associateWith { field(false) },
            trunkOpen = field(false),
            skylightOpen = field(false),
            tireKpa = listOf(field(235), field(238), field(236), field(237)),
            insideTempC = field(22.5),
            outsideTempC = field(-9.0),
            ac = field(AcState(on = false, targetC = 24.0, insideC = 22.5, outsideC = -9.0, cycle = com.dphonor.roadbook.core.model.Cycle.FRESH)),
            alarms = field(emptyList()),
            observedAt = stamp,
            stale = false,
        )
    }
}
