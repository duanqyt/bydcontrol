package com.dphonor.roadbook.core.state

import com.dphonor.roadbook.core.model.AcState
import com.dphonor.roadbook.core.model.CapabilityKey
import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.Tri
import com.dphonor.roadbook.core.model.VehicleCapabilities
import com.dphonor.roadbook.core.model.VehiclePatch
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import com.dphonor.roadbook.core.model.VehicleField
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

/**
 * 车辆状态缓存（由 DemoGarage 改名而来，写入点统一属接线冲刺阶段 1）。
 * **不再预置任何演示数据**：
 * 初始全部为未知，只有真实 BLE 指令确认、真实车况帧或云端车况才会写入。
 *
 * 全仓统一写入入口：BLE 0x3D 帧、云端车况都经 [applyVehicleStatus] 落盘，
 * 保证单一写者、字段级来源/时间可追溯。
 */
object VehicleStateCache {
    private fun now(): Long = System.currentTimeMillis()

    /**
     * 最近一次 BLE 订阅推送帧（0x36/0x32）到达的本机时间戳（ms，0=从未收到）。
     * E5 轮询降频用：首页轮询前读该值，推送 <10s 内到过则跳过云端拉取
     * （推送数据比云端新，省接口调用）。@Volatile：推送线程写 / 轮询协程读，跨线程可见。
     */
    @Volatile
    var lastPushAt: Long = 0L
        private set

    // ---- 缓存变更流（控制反馈提速，2026-12-05）----
    // 版本号单调递增：首次 applyVehicleStatus 写缓存 → 1，之后每次实际写入 +1。
    // StateFlow<Long> 方案（任务允许的两种形态之一）：首页 UI
    // collectAsStateWithLifecycle 订阅后，推送帧（0x36/0x32）到达 →
    // applyVehicleStatus 实际落盘 → 版本号更新 → UI 立即重组，
    // 不再等下一轮轮询回调才渲染（控制反馈从最坏 7~8s 砍半的关键路径）。
    private val _version = AtomicLong(0L)
    private val _updates = MutableStateFlow(0L)

    /**
     * 缓存每次实际写入（业务字段有变化）后的版本号流。
     *
     * 契约：
     * - 版本号从 1 开始单调递增；空帧（无任何非 null 字段）不 bump。
     * - StateFlow 语义 = 任务要求的「首次订阅 replay 最新一版」：新订阅者
     *   立即收到当前版本号；连续写入自动合并（等价 DROP_OLDEST 防背压），
     *   value 写入永不挂起。
     */
    val updates: StateFlow<Long> = _updates.asStateFlow()

    /** 版本号递增；写入线程/协程可安全并发（AtomicLong 保证不重号）。 */
    private fun bumpVersionAndEmit() {
        _updates.value = _version.incrementAndGet()
    }

    /** 推送帧到达时间戳（仅订阅推送帧路径调用；时间由调用方取本机时钟）。 */
    fun notePushAt(atMs: Long) {
        if (atMs > lastPushAt) lastPushAt = atMs
    }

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
        val fuelPercent: Int? get() = null
        val fuelRangeKm: Int? get() = null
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

        /** 车端/服务端样本时间（ms）；null/<=0 表示未知，落盘时回退为本机时间。 */
        val sampleAt: Long? get() = null

        /** 本帧来源：BLE 车况帧默认 BLE，云端补丁适配器覆盖为 CLOUD。 */
        val source: Source get() = Source.BLE
    }

    fun applyVehicleStatus(status: VehicleStatusFields) {
        val at = now()
        val src = status.source
        var wroteAny = false
        _state.update { cur ->
            var s = cur
            // 空帧保护：只有真正写入了至少一个非 null 字段，才刷新时间/新鲜度。
            var wrote = false

            if (status.locked != null) {
                s = s.copy(locked = Field(status.locked, src, at))
                wrote = true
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
                    doors[door] = Field(open, src, at)
                    s = s.copy(doorsOpen = doors)
                    if (door == Door.TRUNK) s = s.copy(trunkOpen = Field(open, src, at))
                    wrote = true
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
                    windows[win] = Field(open, src, at)
                    s = s.copy(windowsOpen = windows)
                    if (win == Window.SUNROOF) s = s.copy(skylightOpen = Field(open, src, at))
                    wrote = true
                }
            }
            status.tireKpaList.forEachIndexed { idx, kpa ->
                if (kpa != null && idx < 4) {
                    val tires = s.tireKpa.toMutableList()
                    tires[idx] = Field(kpa, src, at)
                    s = s.copy(tireKpa = tires)
                    wrote = true
                }
            }
            status.batteryPercent?.let { s = s.copy(batteryPercent = Field(it, src, at)); wrote = true }
            status.evRangeKm?.let { s = s.copy(evRangeKm = Field(it, src, at)); wrote = true }
            status.fuelPercent?.let { s = s.copy(fuelPercent = Field(it, src, at)); wrote = true }
            status.fuelRangeKm?.let { s = s.copy(fuelRangeKm = Field(it, src, at)); wrote = true }
            status.totalMileageKm?.let { s = s.copy(totalMileageKm = Field(it, src, at)); wrote = true }
            status.charging?.let { s = s.copy(charging = Field(it, src, at)); wrote = true }
            status.chargePowerKw?.let { s = s.copy(chargePowerKw = Field(it, src, at)); wrote = true }
            status.chargeRemainMin?.let { s = s.copy(chargeRemainMin = Field(it, src, at)); wrote = true }
            status.insideTempC?.let { s = s.copy(insideTempC = Field(it, src, at)); wrote = true }
            status.outsideTempC?.let { s = s.copy(outsideTempC = Field(it, src, at)); wrote = true }
            if (status.acOn != null || status.acTargetTempC != null) {
                val ac = (s.ac.value ?: AcState()).copy(
                    on = status.acOn ?: s.ac.value?.on,
                    targetC = status.acTargetTempC ?: s.ac.value?.targetC,
                )
                s = s.copy(ac = Field(ac, src, at))
                wrote = true
            }
            status.powerStateName?.let { ps ->
                val mapped = when (ps) {
                    "OFF" -> PowerState.OFF
                    "ACC" -> PowerState.ACC
                    "ON" -> PowerState.ON
                    "READY" -> PowerState.READY
                    else -> null
                }
                if (mapped != null) {
                    s = s.copy(power = Field(mapped, src, at))
                    wrote = true
                }
            }
            status.gearName?.let { g ->
                val mapped = when (g) {
                    "P" -> Gear.P
                    "R" -> Gear.R
                    "N" -> Gear.N
                    "D" -> Gear.D
                    else -> null
                }
                if (mapped != null) {
                    s = s.copy(gear = Field(mapped, src, at))
                    wrote = true
                }
            }
            status.speedKph?.let { s = s.copy(speedKph = Field(it, src, at)); wrote = true }

            if (!wrote) return@update cur
            wroteAny = true
            // BLE 帧到达即样本时间；云端若无服务端样本时间则保持 0（未知），
            // 绝不能用本机时间冒充车端样本时间，否则安全门会把旧数据当新鲜。
            val sample = status.sampleAt?.takeIf { it > 0 }
                ?: if (src == Source.BLE) at else 0L
            s.copy(
                observedAt = at,
                fetchAt = at,
                sampleAt = sample,
                stale = false,
            )
        }
        // 缓存实际有写入才 bump 版本并通知订阅者（UI 直接跟着重组，不等轮询）；
        // 空帧不 bump，UI 不做无效重组。
        if (wroteAny) bumpVersionAndEmit()
    }

    /**
     * 云端车况补丁写入：把 [VehiclePatch]（由 CloudStatusBridge.toPatch 产出）
     * 一一映射为 [VehicleStatusFields]，再复用 [applyVehicleStatus] 落盘。
     * 适配器固定 source=CLOUD、sampleAt=patch.sampleAt；空补丁不会刷新时间/新鲜度。
     */
    fun applyPatch(patch: VehiclePatch) {
        applyVehicleStatus(PatchStatusFields(patch))
    }

    /**
     * [VehiclePatch] → [VehicleStatusFields] 字段一一映射适配器。
     * 只暴露补丁里实际携带的字段，未携带的保持 null，绝不猜测填充。
     */
    private class PatchStatusFields(
        private val patch: VehiclePatch,
    ) : VehicleStatusFields {

        private val f = patch.fields

        override val source: Source
            get() = Source.CLOUD

        override val sampleAt: Long?
            get() = patch.sampleAt

        override val doorOpenMap: Map<VehicleStatusFields.DoorSlot, Boolean?>
            get() = buildMap {
                put(VehicleStatusFields.DoorSlot.FL, boolAt(VehicleField.DOOR_FL))
                put(VehicleStatusFields.DoorSlot.FR, boolAt(VehicleField.DOOR_FR))
                put(VehicleStatusFields.DoorSlot.RL, boolAt(VehicleField.DOOR_RL))
                put(VehicleStatusFields.DoorSlot.RR, boolAt(VehicleField.DOOR_RR))
                put(VehicleStatusFields.DoorSlot.HOOD, boolAt(VehicleField.DOOR_HOOD))
                put(VehicleStatusFields.DoorSlot.TRUNK, boolAt(VehicleField.DOOR_TRUNK))
            }

        override val windowOpenMap: Map<VehicleStatusFields.WindowSlot, Boolean?>
            get() = buildMap {
                put(VehicleStatusFields.WindowSlot.FL, boolAt(VehicleField.WIN_FL))
                put(VehicleStatusFields.WindowSlot.FR, boolAt(VehicleField.WIN_FR))
                put(VehicleStatusFields.WindowSlot.RL, boolAt(VehicleField.WIN_RL))
                put(VehicleStatusFields.WindowSlot.RR, boolAt(VehicleField.WIN_RR))
                put(VehicleStatusFields.WindowSlot.SUNROOF, boolAt(VehicleField.WIN_SUNROOF))
            }

        override val tireKpaList: List<Int?>
            get() = listOf(
                intAt(VehicleField.TIRE_0),
                intAt(VehicleField.TIRE_1),
                intAt(VehicleField.TIRE_2),
                intAt(VehicleField.TIRE_3),
            )

        override val locked: Boolean?
            get() = boolAt(VehicleField.LOCKED)

        override val batteryPercent: Int?
            get() = intAt(VehicleField.BATTERY)

        override val evRangeKm: Int?
            get() = intAt(VehicleField.EV_RANGE)

        override val fuelPercent: Int?
            get() = intAt(VehicleField.FUEL)

        override val fuelRangeKm: Int?
            get() = intAt(VehicleField.FUEL_RANGE)

        override val totalMileageKm: Int?
            get() = intAt(VehicleField.MILEAGE)

        override val charging: Boolean?
            get() = boolAt(VehicleField.CHARGING)

        override val chargePowerKw: Double?
            get() = (f[VehicleField.CHARGE_POWER]?.value as? Number)?.toDouble()

        override val chargeRemainMin: Int?
            get() = intAt(VehicleField.CHARGE_REMAIN)

        override val insideTempC: Double?
            get() = (f[VehicleField.INSIDE_TEMP]?.value as? Number)?.toDouble()

        override val outsideTempC: Double?
            get() = (f[VehicleField.OUTSIDE_TEMP]?.value as? Number)?.toDouble()

        override val acOn: Boolean?
            get() = (f[VehicleField.AC]?.value as? AcState)?.on

        override val acTargetTempC: Double?
            get() = (f[VehicleField.AC]?.value as? AcState)?.targetC

        override val powerStateName: String?
            get() = (f[VehicleField.POWER]?.value as? PowerState)?.name

        override val speedKph: Int?
            get() = intAt(VehicleField.SPEED)

        override val gearName: String?
            get() = (f[VehicleField.GEAR]?.value as? Gear)?.name

        private fun boolAt(key: VehicleField): Boolean? =
            (f[key]?.value as? Boolean)

        private fun intAt(key: VehicleField): Int? =
            (f[key]?.value as? Number)?.toInt()
    }

    fun refresh() = _state.update { it.copy(observedAt = now(), stale = false) }

    /** 仅限单元测试：恢复为全未知初始态（object 单例跨测试隔离用）。 */
    fun resetForTest() {
        _state.update { initial() }
        lastPushAt = 0L
        _version.set(0L)
        _updates.value = 0L
    }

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
            sampleAt = 0L,
            fetchAt = 0L,
            stale = true,
        )
    }
}
