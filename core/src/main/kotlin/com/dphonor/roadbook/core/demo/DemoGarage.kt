package com.dphonor.roadbook.core.demo

import com.dphonor.roadbook.core.model.AcState
import com.dphonor.roadbook.core.model.CapabilityKey
import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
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
 * 本地车辆状态缓存。**不再预置任何演示数据**：
 * 初始全部为未知，只有真实 BLE 指令确认或真实车况帧才会写入。
 */
object DemoGarage {
    private fun now(): Long = System.currentTimeMillis()

    private fun <T> field(value: T?): Field<T> = Field(value, Source.LOCAL, now())

    private val _state = MutableStateFlow(initial())
    val state: StateFlow<VehicleSnapshot> = _state.asStateFlow()

    val capabilities: VehicleCapabilities = VehicleCapabilities(
        values = CapabilityKey.entries.associateWith { Tri.UNKNOWN },
        model = "",
        year = null,
        source = Source.LOCAL,
        at = now(),
    )

    fun setLocked(locked: Boolean) = _state.update { it.copy(locked = field(locked)) }
    fun setTrunk(open: Boolean) = _state.update { it.copy(trunkOpen = field(open)) }
    fun setAc(on: Boolean) = _state.update {
        it.copy(ac = field((it.ac.value ?: AcState()).copy(on = on)))
    }
    fun setWindowsClosed() = _state.update {
        it.copy(windowsOpen = it.windowsOpen.mapValues { entry -> field(false) })
    }

    fun applyRealVin(vin: String?) {
        if (vin.isNullOrBlank()) return
        _state.update { it.copy(vin = field(vin)) }
    }

    fun refresh() = _state.update { it.copy(observedAt = now(), stale = false) }

    private fun initial(): VehicleSnapshot {
        return VehicleSnapshot(
            vin = Field(),
            name = Field(),
            plate = Field(),
            online = Field(),
            locked = Field(),
            engineOn = Field(),
            power = Field(),
            gear = Field(),
            speedKph = Field(),
            batteryPercent = Field(),
            evRangeKm = Field(),
            charging = Field(),
            chargePowerKw = Field(),
            chargeRemainMin = Field(),
            totalMileageKm = Field(),
            doorsOpen = Door.entries.associateWith { Field() },
            windowsOpen = Window.entries.associateWith { Field() },
            trunkOpen = Field(),
            skylightOpen = Field(),
            tireKpa = List(4) { Field() },
            insideTempC = Field(),
            outsideTempC = Field(),
            ac = Field(AcState()),
            alarms = Field(emptyList()),
            observedAt = 0L,
            stale = true,
        )
    }
}
