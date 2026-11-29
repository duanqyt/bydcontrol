package com.dphonor.roadbook.data.runtime

import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.runtime.InMemoryKeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TripRecorder 单测（qinl 无同名测试，这里补核心路径）。
 * 覆盖：上电开行程、熄火收行程、km 差分、0km 丢弃、24h 悬挂丢弃、200 条上限、持久化重载、windowEnergy。
 */
class TripRecorderTest {

    private var now = 1_700_000_000_000L
    private val store = InMemoryKeyValueStore()
    private val recorder = TripRecorder(store = store, clock = { now })

    private fun snapshot(
        power: PowerState,
        totalKm: Int,
        soc: Int? = null,
        oil: Int? = null,
    ): VehicleSnapshot {
        val base = VehicleSnapshot(
            power = Field(power, Source.CLOUD, now),
            totalMileageKm = totalKm.takeIf { it > 0 }?.let {
                Field<Int>(it, Source.CLOUD, now)
            } ?: Field(),
            batteryPercent = soc?.let { Field(it, Source.CLOUD, now) } ?: Field(),
            fuelPercent = oil?.let { Field(it, Source.CLOUD, now) } ?: Field(),
            observedAt = now,
        )
        return base
    }

    @Test
    fun poweredOn_opensTrip() {
        recorder.onStatus(snapshot(PowerState.ON, totalKm = 1000, soc = 80))
        val open = recorder.openTrip
        assertNotNull(open)
        assertEquals(1000L, open!!.startTotalKm)
        assertEquals(80, open.startSoc)
        assertEquals(0f, open.km)
        assertNull(recorder.trips.firstOrNull())
    }

    @Test
    fun powerOff_closesTrip_withDiffKm() {
        now = 1_700_000_000_000L
        recorder.onStatus(snapshot(PowerState.ON, totalKm = 1000))
        now = 1_700_000_100_000L
        recorder.onStatus(snapshot(PowerState.OFF, totalKm = 1008))
        val closed = recorder.trips.first()
        assertEquals(8f, closed.km, 0.001f)
        assertEquals(1000L, closed.startTotalKm)
        assertEquals(1008L, closed.endTotalKm)
        assertNull(recorder.openTrip)
    }

    @Test
    fun powerOff_belowHalfKm_isDiscarded() {
        recorder.onStatus(snapshot(PowerState.ON, totalKm = 1000))
        now = 1_700_000_100_000L
        recorder.onStatus(snapshot(PowerState.OFF, totalKm = 1000))
        assertTrue(recorder.trips.isEmpty())
    }

    @Test
    fun unknownPower_doesNothing() {
        recorder.onStatus(snapshot(PowerState.UNKNOWN, totalKm = 1000))
        assertNull(recorder.openTrip)
        assertTrue(recorder.trips.isEmpty())
    }

    @Test
    fun totalMileageMissing_skipsOpen() {
        recorder.onStatus(snapshot(PowerState.ON, totalKm = 0))
        assertNull(recorder.openTrip)
    }

    @Test
    fun staleOpenTrip_over24h_isDiscardedOnLoad() {
        recorder.onStatus(snapshot(PowerState.ON, totalKm = 1000))
        assertNotNull(recorder.openTrip)

        // 模拟进程重启：构造时用一个远晚于开行程时间的 now。
        val restored = TripRecorder(store = store, clock = { now + 25 * 60 * 60 * 1000L })
        assertNull(restored.openTrip)
    }

    @Test
    fun tripList_cappedAt200() {
        for (i in 0 until 205) {
            recorder.onStatus(snapshot(PowerState.ON, totalKm = 1000))
            now += 60_000L
            recorder.onStatus(snapshot(PowerState.OFF, totalKm = 1000 + i + 1))
        }
        assertEquals(200, recorder.trips.size)
        // 最新行程在最前：i=204 时 endTotalKm=1000+204+1。
        assertEquals(1205L, recorder.trips.first().endTotalKm)
    }

    @Test
    fun persist_roundTripsThroughStore() {
        recorder.onStatus(snapshot(PowerState.ON, totalKm = 1000, soc = 90))
        now += 60_000L
        recorder.onStatus(snapshot(PowerState.OFF, totalKm = 1010, soc = 70))

        val restored = TripRecorder(store = store, clock = { now })
        assertEquals(1, restored.trips.size)
        val t = restored.trips.first()
        assertEquals(10f, t.km, 0.001f)
        assertEquals(90, t.startSoc)
        assertEquals(70, t.endSoc)
    }

    @Test
    fun openTrip_persistsAndRestores() {
        recorder.onStatus(snapshot(PowerState.ON, totalKm = 5000, soc = 66))
        val restored = TripRecorder(store = store, clock = { now })
        val open = restored.openTrip
        assertNotNull(open)
        assertEquals(5000L, open!!.startTotalKm)
        assertEquals(66, open.startSoc)
    }

    @Test
    fun windowEnergy_sumsRecentKm() {
        val trips = listOf(
            TripRecorder.Trip(
                startTs = 1L, endTs = 2L, km = 30f, startTotalKm = 1000, endTotalKm = 1030,
                startSoc = 90, endSoc = 60, startOil = 50, endOil = 50,
            ),
        )
        val energy = recorder.windowEnergy(trips, windowKm = 20f)
        // 电耗：SOC 差 30 → 0.3 * 18.3 kWh，EV 里程 30km，按比例 20km 折算。
        assertEquals(20f, energy.km, 0.001f)
        assertEquals(20f, energy.evKm, 0.001f)
        assertTrue(energy.evKwh100 != null)
    }

    @Test
    fun windowEnergy_smallSample_returnsNull() {
        val trips = listOf(
            TripRecorder.Trip(
                startTs = 1L, endTs = 2L, km = 5f, startTotalKm = 1000, endTotalKm = 1005,
                startSoc = 90, endSoc = 60, startOil = 50, endOil = 50,
            ),
        )
        val energy = recorder.windowEnergy(trips, windowKm = 5f)
        // 样本 < 20km，不显示能耗。
        assertEquals(null, energy.evKwh100)
        assertEquals(null, energy.fuelL100)
    }

    @Test
    fun clear_resetsEverything() {
        recorder.onStatus(snapshot(PowerState.ON, totalKm = 1000))
        recorder.clear()
        assertNull(recorder.openTrip)
        assertTrue(recorder.trips.isEmpty())
    }
}
