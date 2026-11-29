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

    /**
     * 真实车况帧写入（A 组「真实车况接入」）。
     * 契约接口 [VehicleStatusFields] 由 protocol 层的 VehicleStatusFrameParser.VehicleStatus 实现，
     * core 不反向依赖 protocol。null 字段=帧内未确认，保持当前值不动，绝不猜测填充。
     */
    interface VehicleStatusFields {
        enum class DoorSlot { FL, FR, RL, RR, HOOD, TRUNK }
        enum class WindowSlot { FL, FR, RL, RR, SUNROOF }

        val doorOpenMap: Map<DoorSlot, Boolean?>
        val windowOpenMap: Map<WindowSlot, Boolean?>
        val tireKpaList: List<Int?>
        val locked: Boolean? get() = null
        val batteryPercent: Int? get() = null
        val evRangeKm: Int? get() = null
        val totalMileageKm: Int? get() = null
        val charging: Boolean? get() = null
        val chargePowerKw: Double? get() = null
        val chargeRemainMin: Int? get() = null
        val insideTempC: Double? get() = null
        val outsideTempC: Double? get() = null
        val acOn: Boolean? get() = null
        val acTargetTempC: Double? get() = null
        val powerStateName: String? get() = null
        val speedKph: Int? get() = null
        val gearName: String? get() = null
    }

    fun applyVehicleStatus(status: VehicleStatusFields) {
        val at = now()
        _state.update { cur ->
            var s = cur
            fun <T> set(field: Field<T>?, value: T?): Field<T>? =
                if (value != null && field != null) Field(value, Source.BLE, at) else field

            if (status.locked != null) {
                s = s.copy(locked = Field(status.locked, Source.BLE, at))
            }
            status.doorOpenMap.forEach { (slot, open) ->
                if (open != null) {
                    val door = when (slot) {
                        VehicleStatusFields.DoorSlot.FL -> Door.FL
                        VehicleStatusFields.DoorSlot.FR -> Door.FR
                        VehicleStatusFields.DoorSlot.RL -> Door.RL
                        VehicleStatusFields.DoorSlot.RR -> Door.RR
                        VehicleStatusFields.DoorSlot.HOOD -> Door.HOOD
                        VehicleStatusFields.DoorSlot.TRUNK -> Door.TRUNK
                    }
                    val doors = s.doorsOpen.toMutableMap()
                    doors[door] = Field(open, Source.BLE, at)
                    s = s.copy(doorsOpen = doors)
                    if (door == Door.TRUNK) s = s.copy(trunkOpen = Field(open, Source.BLE, at))
                }
            }
            status.windowOpenMap.forEach { (slot, open) ->
                if (open != null) {
                    val win = when (slot) {
                        VehicleStatusFields.WindowSlot.FL -> Window.FL
                        VehicleStatusFields.WindowSlot.FR -> Window.FR
                        VehicleStatusFields.WindowSlot.RL -> Window.RL
                        VehicleStatusFields.WindowSlot.RR -> Window.RR
                        VehicleStatusFields.WindowSlot.SUNROOF -> Window.SUNROOF
                    }
                    val windows = s.windowsOpen.toMutableMap()
                    windows[win] = Field(open, Source.BLE, at)
                    s = s.copy(windowsOpen = windows)
                    if (win == Window.SUNROOF) s = s.copy(skylightOpen = Field(open, Source.BLE, at))
                }
            }
            status.tireKpaList.forEachIndexed { idx, kpa ->
                if (kpa != null && idx < 4) {
                    val tires = s.tireKpa.toMutableList()
                    tires[idx] = Field(kpa, Source.BLE, at)
                    s = s.copy(tireKpa = tires)
                }
            }
            status.batteryPercent?.let { s = s.copy(batteryPercent = Field(it, Source.BLE, at)) }
            status.evRangeKm?.let { s = s.copy(evRangeKm = Field(it, Source.BLE, at)) }
            status.totalMileageKm?.let { s = s.copy(totalMileageKm = Field(it, Source.BLE, at)) }
            status.charging?.let { s = s.copy(charging = Field(it, Source.BLE, at)) }
            status.chargePowerKw?.let { s = s.copy(chargePowerKw = Field(it, Source.BLE, at)) }
            status.chargeRemainMin?.let { s = s.copy(chargeRemainMin = Field(it, Source.BLE, at)) }
            status.insideTempC?.let { s = s.copy(insideTempC = Field(it, Source.BLE, at)) }
            status.outsideTempC?.let { s = s.copy(outsideTempC = Field(it, Source.BLE, at)) }
            if (status.acOn != null || status.acTargetTempC != null) {
                val ac = (s.ac.value ?: AcState()).copy(
                    on = status.acOn ?: s.ac.value?.on,
                    targetC = status.acTargetTempC ?: s.ac.value?.targetC,
                )
                s = s.copy(ac = Field(ac, Source.BLE, at))
            }
            status.powerStateName?.let { ps ->
                val mapped = when (ps) {
                    "OFF" -> PowerState.OFF
                    "ACC" -> PowerState.ACC
                    "ON" -> PowerState.ON
                    "READY" -> PowerState.READY
                    else -> null
                }
                if (mapped != null) s = s.copy(power = Field(mapped, Source.BLE, at))
            }
            status.gearName?.let { g ->
                val mapped = when (g) {
                    "P" -> Gear.P
                    "R" -> Gear.R
                    "N" -> Gear.N
                    "D" -> Gear.D
                    else -> null
                }
                if (mapped != null) s = s.copy(gear = Field(mapped, Source.BLE, at))
            }
            status.speedKph?.let { s = s.copy(speedKph = Field(it, Source.BLE, at)) }
            s.copy(observedAt = at, stale = false)
        }
    }

    fun refresh() = _state.update { it.copy(observedAt = now(), stale = false) }

    /** 仅限单元测试：恢复为全未知初始态（object 单例跨测试隔离用）。 */
    fun resetForTest() = _state.update { initial() }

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
