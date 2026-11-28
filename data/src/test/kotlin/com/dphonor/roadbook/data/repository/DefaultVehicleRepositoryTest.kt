package com.dphonor.roadbook.data.repository

import com.dphonor.roadbook.core.model.AcState
import com.dphonor.roadbook.core.model.Alarm
import com.dphonor.roadbook.core.model.CapabilityKey
import com.dphonor.roadbook.core.model.Cycle
import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.Tri
import com.dphonor.roadbook.core.model.VehicleCapabilities
import com.dphonor.roadbook.core.model.VehicleField
import com.dphonor.roadbook.core.model.VehiclePatch
import com.dphonor.roadbook.core.model.Window
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultVehicleRepositoryTest {

    private val clock = TestClock(T0)
    private val repository = DefaultVehicleRepository(clock = clock::now)

    @Test
    fun newerBleOverridesOlderCloud_andAppliesAllRequiredStatusFields() {
        val oldAt = T0 - 5_000L
        val newAt = T0
        val oldAlarm = Alarm("old", "old.alarm", at = oldAt)
        val newAlarm = Alarm("new", "door.open", message = "杞﹂棬鏈叧", at = newAt)

        repository.apply(
            patch(
                VehicleField.LOCKED to Field(false, Source.CLOUD, oldAt),
                VehicleField.BATTERY to Field(51, Source.CLOUD, oldAt),
                VehicleField.TRUNK to Field(false, Source.CLOUD, oldAt),
                VehicleField.DOOR_FL to Field(false, Source.CLOUD, oldAt),
                VehicleField.WIN_FL to Field(false, Source.CLOUD, oldAt),
                VehicleField.AC to Field(AcState(on = false), Source.CLOUD, oldAt),
                VehicleField.ALARMS to Field(listOf(oldAlarm), Source.CLOUD, oldAt),
            ),
        )

        repository.apply(
            patch(
                VehicleField.LOCKED to Field(true, Source.BLE, newAt),
                VehicleField.BATTERY to Field(67, Source.BLE, newAt),
                VehicleField.TRUNK to Field(true, Source.BLE, newAt),
                VehicleField.DOOR_FL to Field(true, Source.BLE, newAt),
                VehicleField.DOOR_TRUNK to Field(true, Source.BLE, newAt),
                VehicleField.WIN_FL to Field(true, Source.BLE, newAt),
                VehicleField.WIN_SUNROOF to Field(true, Source.BLE, newAt),
                VehicleField.AC to Field(
                    AcState(on = true, targetC = 21.5, fanLevel = 3, cycle = Cycle.RECIRC),
                    Source.BLE,
                    newAt,
                ),
                VehicleField.ALARMS to Field(listOf(newAlarm), Source.BLE, newAt),
            ),
        )

        val snapshot = repository.snapshot.value
        assertEquals(Field(true, Source.BLE, newAt), snapshot.locked)
        assertEquals(Field(67, Source.BLE, newAt), snapshot.batteryPercent)
        assertEquals(Field(true, Source.BLE, newAt), snapshot.trunkOpen)
        assertEquals(Field(true, Source.BLE, newAt), snapshot.doorsOpen[Door.FL])
        assertEquals(Field(true, Source.BLE, newAt), snapshot.doorsOpen[Door.TRUNK])
        assertEquals(Field(true, Source.BLE, newAt), snapshot.windowsOpen[Window.FL])
        assertEquals(Field(true, Source.BLE, newAt), snapshot.windowsOpen[Window.SUNROOF])
        assertEquals(true, snapshot.ac.value?.on)
        assertEquals(21.5, snapshot.ac.value?.targetC)
        assertEquals(3, snapshot.ac.value?.fanLevel)
        assertEquals(Cycle.RECIRC, snapshot.ac.value?.cycle)
        assertEquals(listOf(newAlarm), snapshot.alarms.value)
        assertEquals(newAt, snapshot.observedAt)
        assertFalse(snapshot.stale)
    }

    @Test
    fun olderCloudNeverOverwritesNewerBle_andUnknownFieldsAreCounted() {
        val newerAt = T0
        val olderAt = T0 - 1L

        repository.apply(
            patch(
                VehicleField.LOCKED to Field(false, Source.BLE, newerAt),
                VehicleField.BATTERY to Field(66, Source.BLE, newerAt),
            ),
        )

        repository.apply(
            patch(
                VehicleField.LOCKED to Field(true, Source.CLOUD, olderAt),
                VehicleField.BATTERY to Field(12, Source.CLOUD, olderAt),
            ),
        )

        val snapshot = repository.snapshot.value
        assertEquals(Field(false, Source.BLE, newerAt), snapshot.locked)
        assertEquals(Field(66, Source.BLE, newerAt), snapshot.batteryPercent)

        repository.applyRawFields(
            mapOf(
                "FUTURE_SECURITY_STATE" to Field("sentinel", Source.BLE, newerAt),
            ),
        )

        assertEquals(1, repository.ignoredFieldCount.value)
        assertEquals(1, repository.unknownFieldCount)
        assertEquals(snapshot, repository.snapshot.value)
    }

    @Test
    fun equalTimestampsUseBleThenCloudThenLocal_andSameSourceUsesArrivalOrder() {
        repository.apply(patch(VehicleField.LOCKED to Field(false, Source.LOCAL, T0)))

        repository.apply(patch(VehicleField.LOCKED to Field(true, Source.CLOUD, T0)))
        assertEquals(Field(true, Source.CLOUD, T0), repository.snapshot.value.locked)

        repository.apply(patch(VehicleField.LOCKED to Field(false, Source.BLE, T0)))
        assertEquals(Field(false, Source.BLE, T0), repository.snapshot.value.locked)

        repository.apply(patch(VehicleField.LOCKED to Field(true, Source.CLOUD, T0)))
        assertEquals(Field(false, Source.BLE, T0), repository.snapshot.value.locked)

        repository.apply(patch(VehicleField.LOCKED to Field(true, Source.BLE, T0)))
        assertEquals(Field(true, Source.BLE, T0), repository.snapshot.value.locked)
    }

    @Test
    fun staleIsDrivenByOldestCriticalFieldAtTheTwentySecondBoundary() = runTest {
        assertTrue(repository.snapshot.value.stale)

        repository.apply(criticalPatch(at = T0, source = Source.BLE))
        assertFalse(repository.snapshot.value.stale)

        clock.advance(DefaultVehicleRepository.FRESHNESS_WINDOW_MS)
        repository.refresh(force = false)
        assertFalse(repository.snapshot.value.stale)

        clock.advance(1L)
        repository.refresh(force = false)
        assertTrue(repository.snapshot.value.stale)

        repository.apply(
            patch(VehicleField.LOCKED to Field(true, Source.BLE, clock.now())),
        )
        assertTrue(repository.snapshot.value.stale)

        repository.apply(criticalPatch(at = clock.now(), source = Source.BLE))
        assertFalse(repository.snapshot.value.stale)
    }

    @Test
    fun capabilitiesAcceptNewerOrHigherPriorityAtEqualTime_andRejectRollback() {
        val local = VehicleCapabilities(
            values = mapOf(
                CapabilityKey.POWER_TRUNK to Tri.YES,
                CapabilityKey.SUNROOF to Tri.NO,
            ),
            model = "Seal Local",
            year = 2024,
            source = Source.LOCAL,
            at = T0,
        )
        repository.updateCapabilities(local)
        assertEquals(local, repository.capabilities.value)

        val cloud = local.copy(
            values = mapOf(CapabilityKey.POWER_TRUNK to Tri.NO),
            model = "Seal Cloud",
            source = Source.CLOUD,
        )
        repository.updateCapabilities(cloud)
        assertEquals(cloud, repository.capabilities.value)

        val ble = cloud.copy(
            values = mapOf(CapabilityKey.POWER_TRUNK to Tri.YES),
            model = "Seal BLE",
            source = Source.BLE,
        )
        repository.updateCapabilities(ble)
        assertEquals(ble, repository.capabilities.value)

        val newerCloud = ble.copy(
            values = mapOf(CapabilityKey.POWER_TRUNK to Tri.NO),
            model = "Seal 2025 Cloud",
            year = 2025,
            source = Source.CLOUD,
            at = T0 + 1L,
        )
        repository.applyCapabilities(newerCloud)
        assertEquals(newerCloud, repository.capabilities.value)

        repository.updateCapabilities(
            newerCloud.copy(
                values = mapOf(CapabilityKey.POWER_TRUNK to Tri.YES),
                model = "Stale BLE",
                source = Source.BLE,
                at = T0,
            ),
        )
        assertEquals(newerCloud, repository.capabilities.value)
        assertEquals(Tri.NO, repository.capabilities.value.of(CapabilityKey.POWER_TRUNK))
    }

    private fun criticalPatch(at: Long, source: Source): VehiclePatch =
        patch(
            VehicleField.LOCKED to Field(true, source, at),
            VehicleField.ENGINE_ON to Field(false, source, at),
            VehicleField.POWER to Field(PowerState.OFF, source, at),
            VehicleField.GEAR to Field(Gear.P, source, at),
            VehicleField.SPEED to Field(0, source, at),
            VehicleField.BATTERY to Field(80, source, at),
            VehicleField.CHARGING to Field(false, source, at),
            VehicleField.TRUNK to Field(false, source, at),
            VehicleField.SKYLIGHT to Field(false, source, at),
            VehicleField.AC to Field(AcState(on = false, cycle = Cycle.FRESH), source, at),
            VehicleField.ALARMS to Field(emptyList<Alarm>(), source, at),
            VehicleField.DOOR_FL to Field(false, source, at),
            VehicleField.DOOR_FR to Field(false, source, at),
            VehicleField.DOOR_RL to Field(false, source, at),
            VehicleField.DOOR_RR to Field(false, source, at),
            VehicleField.DOOR_HOOD to Field(false, source, at),
            VehicleField.DOOR_TRUNK to Field(false, source, at),
            VehicleField.WIN_FL to Field(false, source, at),
            VehicleField.WIN_FR to Field(false, source, at),
            VehicleField.WIN_RL to Field(false, source, at),
            VehicleField.WIN_RR to Field(false, source, at),
            VehicleField.WIN_SUNROOF to Field(false, source, at),
            VehicleField.TIRE_0 to Field(250, source, at),
            VehicleField.TIRE_1 to Field(250, source, at),
            VehicleField.TIRE_2 to Field(250, source, at),
            VehicleField.TIRE_3 to Field(250, source, at),
        )

    private fun patch(vararg fields: Pair<VehicleField, Field<*>>): VehiclePatch =
        VehiclePatch(fields.toMap())

    private class TestClock(private var current: Long) {
        fun now(): Long = current

        fun advance(delta: Long) {
            current += delta
        }
    }

    private companion object {
        const val T0: Long = 1_700_000_000_000L
    }
}

