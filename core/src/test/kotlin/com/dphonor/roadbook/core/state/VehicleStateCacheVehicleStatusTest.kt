package com.dphonor.roadbook.core.state

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleField
import com.dphonor.roadbook.core.model.VehiclePatch
import com.dphonor.roadbook.core.model.Window
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** VehicleStateCache.applyVehicleStatus 契约单测（A 组）。 */
class VehicleStateCacheVehicleStatusTest {

    @Before
    fun resetCache() = VehicleStateCache.resetForTest()

    /** 模拟 protocol 层 VehicleStatus 的测试实现。 */
    private class StubStatus(
        override val doorOpenMap: Map<VehicleStateCache.VehicleStatusFields.DoorSlot, Boolean?> = emptyMap(),
        override val windowOpenMap: Map<VehicleStateCache.VehicleStatusFields.WindowSlot, Boolean?> = emptyMap(),
        override val tireKpaList: List<Int?> = listOf(null, null, null, null),
        override val locked: Boolean? = null,
        override val batteryPercent: Int? = null,
        override val evRangeKm: Int? = null,
        override val totalMileageKm: Int? = null,
        override val charging: Boolean? = null,
        override val chargePowerKw: Double? = null,
        override val chargeRemainMin: Int? = null,
        override val insideTempC: Double? = null,
        override val outsideTempC: Double? = null,
        override val acOn: Boolean? = null,
        override val acTargetTempC: Double? = null,
        override val powerStateName: String? = null,
        override val speedKph: Int? = null,
        override val gearName: String? = null,
    ) : VehicleStateCache.VehicleStatusFields

    @Test
    fun allNullFields_noChange() {
        VehicleStateCache.applyVehicleStatus(StubStatus())
        val s = VehicleStateCache.state.value
        // 全 null：不写入任何业务字段
        assertNull(s.locked.value)
        assertNull(s.batteryPercent.value)
        assertTrue(s.doorsOpen.values.all { it.value == null })
        assertTrue(s.windowsOpen.values.all { it.value == null })
        assertTrue(s.tireKpa.all { it.value == null })
        assertNull(s.ac.value?.on)
        assertNull(s.power.value)
        assertNull(s.gear.value)
    }

    @Test
    fun confirmedFields_writeAsBleSource() {
        VehicleStateCache.applyVehicleStatus(
            StubStatus(
                locked = true,
                batteryPercent = 66,
                evRangeKm = 470,
                totalMileageKm = 12000,
                charging = false,
                chargePowerKw = 0.0,
                chargeRemainMin = 0,
                insideTempC = 23.5,
                outsideTempC = 18.0,
                acOn = true,
                acTargetTempC = 24.0,
                powerStateName = "READY",
                gearName = "P",
                speedKph = 0,
                doorOpenMap = mapOf(
                    VehicleStateCache.VehicleStatusFields.DoorSlot.FL to false,
                    VehicleStateCache.VehicleStatusFields.DoorSlot.FR to false,
                    VehicleStateCache.VehicleStatusFields.DoorSlot.RL to false,
                    VehicleStateCache.VehicleStatusFields.DoorSlot.RR to false,
                    VehicleStateCache.VehicleStatusFields.DoorSlot.HOOD to false,
                    VehicleStateCache.VehicleStatusFields.DoorSlot.TRUNK to true,
                ),
                windowOpenMap = mapOf(
                    VehicleStateCache.VehicleStatusFields.WindowSlot.FL to false,
                    VehicleStateCache.VehicleStatusFields.WindowSlot.FR to false,
                    VehicleStateCache.VehicleStatusFields.WindowSlot.RL to false,
                    VehicleStateCache.VehicleStatusFields.WindowSlot.RR to false,
                    VehicleStateCache.VehicleStatusFields.WindowSlot.SUNROOF to false,
                ),
                tireKpaList = listOf(250, 248, 251, 249),
            ),
        )
        val s = VehicleStateCache.state.value
        assertEquals(true, s.locked.value)
        assertEquals(66, s.batteryPercent.value)
        assertEquals(470, s.evRangeKm.value)
        assertEquals(12000, s.totalMileageKm.value)
        assertEquals(false, s.charging.value)
        assertEquals(0.0, s.chargePowerKw.value!!, 1e-9)
        assertEquals(0, s.chargeRemainMin.value)
        assertEquals(23.5, s.insideTempC.value!!, 1e-9)
        assertEquals(18.0, s.outsideTempC.value!!, 1e-9)
        assertEquals(true, s.ac.value?.on)
        assertEquals(24.0, s.ac.value?.targetC!!, 1e-9)
        assertEquals(com.dphonor.roadbook.core.model.PowerState.READY, s.power.value)
        assertEquals(com.dphonor.roadbook.core.model.Gear.P, s.gear.value)
        assertEquals(0, s.speedKph.value)
        assertFalse(s.stale)
        assertTrue(s.observedAt > 0)

        // 门/盖
        assertEquals(false, s.doorsOpen[Door.FL]?.value)
        assertEquals(false, s.doorsOpen[Door.FR]?.value)
        assertEquals(false, s.doorsOpen[Door.RL]?.value)
        assertEquals(false, s.doorsOpen[Door.RR]?.value)
        assertEquals(false, s.doorsOpen[Door.HOOD]?.value)
        assertEquals(true, s.doorsOpen[Door.TRUNK]?.value)
        assertEquals(true, s.trunkOpen.value)

        // 窗/天窗
        assertEquals(false, s.windowsOpen[Window.FL]?.value)
        assertEquals(false, s.windowsOpen[Window.FR]?.value)
        assertEquals(false, s.windowsOpen[Window.RL]?.value)
        assertEquals(false, s.windowsOpen[Window.RR]?.value)
        assertEquals(false, s.windowsOpen[Window.SUNROOF]?.value)
        assertEquals(false, s.skylightOpen.value)

        // 胎压
        assertEquals(250, s.tireKpa[0].value)
        assertEquals(248, s.tireKpa[1].value)
        assertEquals(251, s.tireKpa[2].value)
        assertEquals(249, s.tireKpa[3].value)
    }

    @Test
    fun unknownEnumValues_doNotPoisonState() {
        VehicleStateCache.applyVehicleStatus(
            StubStatus(powerStateName = "UNKNOWN", gearName = "UNKNOWN"),
        )
        val s = VehicleStateCache.state.value
        assertNull(s.power.value)
        assertNull(s.gear.value)
    }

    @Test
    fun applyPatch_mapsFieldsToSnapshot() {
        // 补丁 → VehicleStatusFields 适配器契约单测
        val fields = mapOf<VehicleField, Field<*>>(
            VehicleField.LOCKED to Field(true, Source.CLOUD, 1L),
            VehicleField.BATTERY to Field(26, Source.CLOUD, 1L),
            VehicleField.WIN_FL to Field(false, Source.CLOUD, 1L),
            VehicleField.TIRE_0 to Field(250, Source.CLOUD, 1L),
        )
        VehicleStateCache.applyPatch(
            VehiclePatch(fields),
        )
        val s = VehicleStateCache.state.value
        assertEquals(true, s.locked.value)
        assertEquals(26, s.batteryPercent.value)
        assertEquals(false, s.windowsOpen[Window.FL]?.value)
        assertEquals(250, s.tireKpa[0].value)
        // 补丁未携带字段保持未知
        assertNull(s.evRangeKm.value)
    }
}
