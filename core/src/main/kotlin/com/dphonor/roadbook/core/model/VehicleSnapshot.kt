package com.dphonor.roadbook.core.model

enum class Source { BLE, CLOUD, LOCAL }
enum class Tri { YES, NO, UNKNOWN }
enum class PowerState { OFF, ACC, ON, READY, UNKNOWN }
enum class Gear { P, R, N, D, UNKNOWN }
enum class Door { FL, FR, RL, RR, HOOD, TRUNK }
enum class Window { FL, FR, RL, RR, SUNROOF }
enum class Cycle { FRESH, RECIRC, UNKNOWN }
enum class Severity { INFO, WARNING, CRITICAL }

/** 单字段带来源/时间，仓库按 at 逐字段合并。 */
data class Field<T>(
    val value: T? = null,
    val source: Source = Source.LOCAL,
    val at: Long = 0L,
)

data class AcState(
    val on: Boolean? = null,
    val targetC: Double? = null,
    val insideC: Double? = null,
    val outsideC: Double? = null,
    val fanLevel: Int? = null,
    val cycle: Cycle? = null,
    val seatHeat: Int? = null,
    val seatVent: Int? = null,
    val wheelHeat: Boolean? = null,
)

data class Alarm(
    val id: String,
    val key: String,
    val severity: Severity = Severity.WARNING,
    val message: String? = null,
    val at: Long = 0L,
)

data class VehicleSnapshot(
    val vin: Field<String> = Field(),
    val name: Field<String> = Field(),
    val plate: Field<String> = Field(),
    val online: Field<Boolean> = Field(),
    val locked: Field<Boolean> = Field(),
    val engineOn: Field<Boolean> = Field(),
    val power: Field<PowerState> = Field(),
    val gear: Field<Gear> = Field(),
    val speedKph: Field<Int> = Field(),
    val batteryPercent: Field<Int> = Field(),
    val evRangeKm: Field<Int> = Field(),
    val fuelPercent: Field<Int> = Field(),
    val fuelRangeKm: Field<Int> = Field(),
    val charging: Field<Boolean> = Field(),
    val chargePowerKw: Field<Double> = Field(),
    val chargeRemainMin: Field<Int> = Field(),
    val totalMileageKm: Field<Int> = Field(),
    val doorsOpen: Map<Door, Field<Boolean>> = emptyMap(),
    val windowsOpen: Map<Window, Field<Boolean>> = emptyMap(),
    val trunkOpen: Field<Boolean> = Field(),
    val skylightOpen: Field<Boolean> = Field(),
    val tireKpa: List<Field<Int>> = List(4) { Field() },
    val insideTempC: Field<Double> = Field(),
    val outsideTempC: Field<Double> = Field(),
    val ac: Field<AcState> = Field(),
    val alarms: Field<List<Alarm>> = Field(),
    /** 兼容旧口径的“最近一次有效写入”时间（本机时钟），保留给现有新鲜度判定。 */
    val observedAt: Long = 0L,
    /** 车端/服务端样本时间（ms，0=未知）；与 [observedAt] 分离，云端优先用服务端时间。 */
    val sampleAt: Long = 0L,
    /** 本机拉取/写入时间（ms，0=未知）。 */
    val fetchAt: Long = 0L,
    val stale: Boolean = true,
)

enum class VehicleField {
    VIN, NAME, PLATE, ONLINE, LOCKED, ENGINE_ON, POWER, GEAR, SPEED,
    BATTERY, EV_RANGE, FUEL, FUEL_RANGE, CHARGING, CHARGE_POWER, CHARGE_REMAIN,
    MILEAGE, DOOR_FL, DOOR_FR, DOOR_RL, DOOR_RR, DOOR_HOOD, DOOR_TRUNK,
    WIN_FL, WIN_FR, WIN_RL, WIN_RR, WIN_SUNROOF, TRUNK, SKYLIGHT,
    TIRE_0, TIRE_1, TIRE_2, TIRE_3, INSIDE_TEMP, OUTSIDE_TEMP, AC, ALARMS,
}

/** 稀疏补丁：只携带本次更新的字段。 */
data class VehiclePatch(
    val fields: Map<VehicleField, Field<*>>,
    /** 车端/服务端样本时间（ms，0=未知）；由云端 toPatch 填入，不能用本机时间冒充。 */
    val sampleAt: Long = 0L,
)
