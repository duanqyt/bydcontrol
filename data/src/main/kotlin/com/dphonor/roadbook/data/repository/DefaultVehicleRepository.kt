package com.dphonor.roadbook.data.repository

import com.dphonor.roadbook.core.model.Alarm
import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleCapabilities
import com.dphonor.roadbook.core.model.VehicleField
import com.dphonor.roadbook.core.model.VehiclePatch
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import com.dphonor.roadbook.core.protocol.VehicleRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Single writer for vehicle state.
 *
 * Every field is merged independently: a newer [Field.at] wins, equal timestamps use
 * BLE > CLOUD > LOCAL, and equal timestamps from the same source use arrival order.
 * Staleness is derived from the oldest reported critical field and is recomputed on
 * every [apply] or [refresh].
 */
class DefaultVehicleRepository(
    private val clock: () -> Long = System::currentTimeMillis,
    private val refreshSource: RefreshSource = NoOpRefreshSource,
) : VehicleRepository {

    private val writeLock = Any()
    private val _snapshot = MutableStateFlow(VehicleSnapshot())
    private val _capabilities = MutableStateFlow(VehicleCapabilities())
    private val _ignoredFieldCount = MutableStateFlow(0)

    override val snapshot: StateFlow<VehicleSnapshot> = _snapshot.asStateFlow()
    override val capabilities: StateFlow<VehicleCapabilities> = _capabilities.asStateFlow()

    /** Number of patch entries that were ignored because they had no value or a wrong type. */
    val ignoredFieldCount: StateFlow<Int> = _ignoredFieldCount.asStateFlow()

    /** Snapshot-style access to [ignoredFieldCount] for simple assertions and diagnostics. */
    val unknownFieldCount: Int
        get() = _ignoredFieldCount.value

    override fun apply(patch: VehiclePatch) {
        synchronized(writeLock) {
            applyLocked(patch.fields)
        }
    }

    /**
     * Applies fields keyed by their protocol names, so a newer adapter can add fields without
     * changing the core enum. Unknown names are ignored and included in [ignoredFieldCount].
     */
    fun applyRawFields(fields: Map<String, Field<*>>) {
        synchronized(writeLock) {
            val mapped = LinkedHashMap<VehicleField, Field<*>>(fields.size)
            var ignored = 0
            fields.forEach { (name, field) ->
                val vehicleField = VehicleField.entries.firstOrNull { it.name == name }
                if (vehicleField == null) {
                    ignored++
                } else {
                    mapped[vehicleField] = field
                }
            }
            applyLocked(mapped, ignored)
        }
    }

    /**
     * Replaces capabilities when the update is newer, or when it has the same timestamp and a
     * source of equal or higher priority. An older update never rolls capabilities back.
     */
    fun updateCapabilities(updated: VehicleCapabilities) {
        synchronized(writeLock) {
            val current = _capabilities.value
            if (supersedes(updated.at, updated.source, current.at, current.source)) {
                _capabilities.value = updated
            }
        }
    }

    /** Alias that reads naturally next to [apply]. */
    fun applyCapabilities(updated: VehicleCapabilities) {
        updateCapabilities(updated)
    }

    override suspend fun refresh(force: Boolean) {
        val patch = refreshSource.refresh(force)
        if (patch != null) {
            apply(patch)
        } else {
            synchronized(writeLock) {
                _snapshot.value = withFreshness(_snapshot.value, clock())
            }
        }
    }

    private fun applyLocked(fields: Map<VehicleField, Field<*>>, ignoredAtEntry: Int = 0) {
        var ignored = ignoredAtEntry
        val current = _snapshot.value
        var merged = current
        var doors = current.doorsOpen
        var windows = current.windowsOpen
        var tires = current.tireKpa

        fields.forEach { (vehicleField, raw) ->
            if (raw.value == null) {
                ignored++
                return@forEach
            }

            when (vehicleField) {
                VehicleField.VIN -> {
                    val next = raw.mergeOnto(merged.vin)
                    if (next == null) ignored++ else merged = merged.copy(vin = next)
                }

                VehicleField.NAME -> {
                    val next = raw.mergeOnto(merged.name)
                    if (next == null) ignored++ else merged = merged.copy(name = next)
                }

                VehicleField.PLATE -> {
                    val next = raw.mergeOnto(merged.plate)
                    if (next == null) ignored++ else merged = merged.copy(plate = next)
                }

                VehicleField.ONLINE -> {
                    val next = raw.mergeOnto(merged.online)
                    if (next == null) ignored++ else merged = merged.copy(online = next)
                }

                VehicleField.LOCKED -> {
                    val next = raw.mergeOnto(merged.locked)
                    if (next == null) ignored++ else merged = merged.copy(locked = next)
                }

                VehicleField.ENGINE_ON -> {
                    val next = raw.mergeOnto(merged.engineOn)
                    if (next == null) ignored++ else merged = merged.copy(engineOn = next)
                }

                VehicleField.POWER -> {
                    val next = raw.mergeOnto(merged.power)
                    if (next == null) ignored++ else merged = merged.copy(power = next)
                }

                VehicleField.GEAR -> {
                    val next = raw.mergeOnto(merged.gear)
                    if (next == null) ignored++ else merged = merged.copy(gear = next)
                }

                VehicleField.SPEED -> {
                    val next = raw.mergeOnto(merged.speedKph)
                    if (next == null) ignored++ else merged = merged.copy(speedKph = next)
                }

                VehicleField.BATTERY -> {
                    val next = raw.mergeOnto(merged.batteryPercent)
                    if (next == null) ignored++ else merged = merged.copy(batteryPercent = next)
                }

                VehicleField.EV_RANGE -> {
                    val next = raw.mergeOnto(merged.evRangeKm)
                    if (next == null) ignored++ else merged = merged.copy(evRangeKm = next)
                }

                VehicleField.FUEL -> {
                    val next = raw.mergeOnto(merged.fuelPercent)
                    if (next == null) ignored++ else merged = merged.copy(fuelPercent = next)
                }

                VehicleField.FUEL_RANGE -> {
                    val next = raw.mergeOnto(merged.fuelRangeKm)
                    if (next == null) ignored++ else merged = merged.copy(fuelRangeKm = next)
                }

                VehicleField.CHARGING -> {
                    val next = raw.mergeOnto(merged.charging)
                    if (next == null) ignored++ else merged = merged.copy(charging = next)
                }

                VehicleField.CHARGE_POWER -> {
                    val next = raw.mergeOnto(merged.chargePowerKw)
                    if (next == null) ignored++ else merged = merged.copy(chargePowerKw = next)
                }

                VehicleField.CHARGE_REMAIN -> {
                    val next = raw.mergeOnto(merged.chargeRemainMin)
                    if (next == null) ignored++ else merged = merged.copy(chargeRemainMin = next)
                }

                VehicleField.MILEAGE -> {
                    val next = raw.mergeOnto(merged.totalMileageKm)
                    if (next == null) ignored++ else merged = merged.copy(totalMileageKm = next)
                }

                VehicleField.DOOR_FL -> {
                    val next = raw.mergeOnto(doors[Door.FL] ?: Field())
                    if (next == null) ignored++ else doors = doors + (Door.FL to next)
                }

                VehicleField.DOOR_FR -> {
                    val next = raw.mergeOnto(doors[Door.FR] ?: Field())
                    if (next == null) ignored++ else doors = doors + (Door.FR to next)
                }

                VehicleField.DOOR_RL -> {
                    val next = raw.mergeOnto(doors[Door.RL] ?: Field())
                    if (next == null) ignored++ else doors = doors + (Door.RL to next)
                }

                VehicleField.DOOR_RR -> {
                    val next = raw.mergeOnto(doors[Door.RR] ?: Field())
                    if (next == null) ignored++ else doors = doors + (Door.RR to next)
                }

                VehicleField.DOOR_HOOD -> {
                    val next = raw.mergeOnto(doors[Door.HOOD] ?: Field())
                    if (next == null) ignored++ else doors = doors + (Door.HOOD to next)
                }

                VehicleField.DOOR_TRUNK -> {
                    val next = raw.mergeOnto(doors[Door.TRUNK] ?: Field())
                    if (next == null) ignored++ else doors = doors + (Door.TRUNK to next)
                }

                VehicleField.WIN_FL -> {
                    val next = raw.mergeOnto(windows[Window.FL] ?: Field())
                    if (next == null) ignored++ else windows = windows + (Window.FL to next)
                }

                VehicleField.WIN_FR -> {
                    val next = raw.mergeOnto(windows[Window.FR] ?: Field())
                    if (next == null) ignored++ else windows = windows + (Window.FR to next)
                }

                VehicleField.WIN_RL -> {
                    val next = raw.mergeOnto(windows[Window.RL] ?: Field())
                    if (next == null) ignored++ else windows = windows + (Window.RL to next)
                }

                VehicleField.WIN_RR -> {
                    val next = raw.mergeOnto(windows[Window.RR] ?: Field())
                    if (next == null) ignored++ else windows = windows + (Window.RR to next)
                }

                VehicleField.WIN_SUNROOF -> {
                    val next = raw.mergeOnto(windows[Window.SUNROOF] ?: Field())
                    if (next == null) ignored++ else windows = windows + (Window.SUNROOF to next)
                }

                VehicleField.TRUNK -> {
                    val next = raw.mergeOnto(merged.trunkOpen)
                    if (next == null) ignored++ else merged = merged.copy(trunkOpen = next)
                }

                VehicleField.SKYLIGHT -> {
                    val next = raw.mergeOnto(merged.skylightOpen)
                    if (next == null) ignored++ else merged = merged.copy(skylightOpen = next)
                }

                VehicleField.TIRE_0 -> {
                    val next = raw.mergeOnto(tires[0])
                    if (next == null) ignored++ else tires = tires.withAt(0, next)
                }

                VehicleField.TIRE_1 -> {
                    val next = raw.mergeOnto(tires[1])
                    if (next == null) ignored++ else tires = tires.withAt(1, next)
                }

                VehicleField.TIRE_2 -> {
                    val next = raw.mergeOnto(tires[2])
                    if (next == null) ignored++ else tires = tires.withAt(2, next)
                }

                VehicleField.TIRE_3 -> {
                    val next = raw.mergeOnto(tires[3])
                    if (next == null) ignored++ else tires = tires.withAt(3, next)
                }

                VehicleField.INSIDE_TEMP -> {
                    val next = raw.mergeOnto(merged.insideTempC)
                    if (next == null) ignored++ else merged = merged.copy(insideTempC = next)
                }

                VehicleField.OUTSIDE_TEMP -> {
                    val next = raw.mergeOnto(merged.outsideTempC)
                    if (next == null) ignored++ else merged = merged.copy(outsideTempC = next)
                }

                VehicleField.AC -> {
                    val next = raw.mergeOnto(merged.ac)
                    if (next == null) ignored++ else merged = merged.copy(ac = next)
                }

                VehicleField.ALARMS -> {
                    val next = raw.asAlarmList()?.let { merge(merged.alarms, it) }
                    if (next == null) ignored++ else merged = merged.copy(alarms = next)
                }
            }
        }

        merged = merged.copy(doorsOpen = doors, windowsOpen = windows, tireKpa = tires)
        merged = withFreshness(merged, clock())
        _snapshot.value = merged
        if (ignored > 0) {
            _ignoredFieldCount.value = _ignoredFieldCount.value + ignored
        }
    }

    private fun withFreshness(snapshot: VehicleSnapshot, now: Long): VehicleSnapshot =
        snapshot.copy(
            observedAt = latestObservationAt(snapshot),
            stale = isStale(snapshot, now),
        )

    private fun latestObservationAt(snapshot: VehicleSnapshot): Long {
        var latest = 0L
        fun visit(field: Field<*>) {
            if (field.value != null) latest = maxOf(latest, field.at)
        }

        visit(snapshot.vin)
        visit(snapshot.name)
        visit(snapshot.plate)
        visit(snapshot.online)
        visit(snapshot.locked)
        visit(snapshot.engineOn)
        visit(snapshot.power)
        visit(snapshot.gear)
        visit(snapshot.speedKph)
        visit(snapshot.batteryPercent)
        visit(snapshot.evRangeKm)
        visit(snapshot.fuelPercent)
        visit(snapshot.fuelRangeKm)
        visit(snapshot.charging)
        visit(snapshot.chargePowerKw)
        visit(snapshot.chargeRemainMin)
        visit(snapshot.totalMileageKm)
        snapshot.doorsOpen.values.forEach(::visit)
        snapshot.windowsOpen.values.forEach(::visit)
        visit(snapshot.trunkOpen)
        visit(snapshot.skylightOpen)
        snapshot.tireKpa.forEach(::visit)
        visit(snapshot.insideTempC)
        visit(snapshot.outsideTempC)
        visit(snapshot.ac)
        visit(snapshot.alarms)
        return latest
    }

    private fun isStale(snapshot: VehicleSnapshot, now: Long): Boolean {
        val critical = buildList {
            add(snapshot.locked)
            add(snapshot.engineOn)
            add(snapshot.power)
            add(snapshot.gear)
            add(snapshot.speedKph)
            add(snapshot.batteryPercent)
            add(snapshot.charging)
            add(snapshot.trunkOpen)
            add(snapshot.skylightOpen)
            add(snapshot.ac)
            add(snapshot.alarms)
            addAll(snapshot.doorsOpen.values)
            addAll(snapshot.windowsOpen.values)
            addAll(snapshot.tireKpa)
        }.filter { it.value != null }

        if (critical.isEmpty()) return true

        val oldestAt = critical.minOf { it.at }
        return oldestAt < now - FRESHNESS_WINDOW_MS
    }

    private fun <T> merge(current: Field<T>, incoming: Field<T>): Field<T> {
        val currentValue = current.value
        if (currentValue == null && incoming.at >= current.at) return incoming
        if (incoming.at > current.at) return incoming
        if (incoming.at == current.at &&
            sourceRank(incoming.source) >= sourceRank(current.source)
        ) {
            return incoming
        }
        return current
    }

    private fun supersedes(
        incomingAt: Long,
        incomingSource: Source,
        currentAt: Long,
        currentSource: Source,
    ): Boolean =
        incomingAt > currentAt ||
            (incomingAt == currentAt && sourceRank(incomingSource) >= sourceRank(currentSource))

    private fun sourceRank(source: Source): Int = when (source) {
        Source.BLE -> 3
        Source.CLOUD -> 2
        Source.LOCAL -> 1
    }

    private inline fun <reified T> Field<*>.mergeOnto(current: Field<T>): Field<T>? {
        val typed = asTyped<T>() ?: return null
        return merge(current, typed)
    }

    @Suppress("UNCHECKED_CAST")
    private inline fun <reified T> Field<*>.asTyped(): Field<T>? =
        if (value is T) this as Field<T> else null

    @Suppress("UNCHECKED_CAST")
    private fun Field<*>.asAlarmList(): Field<List<Alarm>>? {
        val items = value
        if (items !is List<*> || items.any { it !is Alarm }) return null
        return this as Field<List<Alarm>>
    }

    private fun List<Field<Int>>.withAt(index: Int, value: Field<Int>): List<Field<Int>> {
        val normalized = if (size >= TIRE_COUNT) {
            this
        } else {
            this + List(TIRE_COUNT - size) { Field() }
        }
        return normalized.mapIndexed { currentIndex, current ->
            if (currentIndex == index) value else current
        }
    }

    companion object {
        const val FRESHNESS_WINDOW_MS: Long = 20_000L
        private const val TIRE_COUNT = 4
    }
}
