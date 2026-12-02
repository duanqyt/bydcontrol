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
        override val sampleAt: Long? = null,
        override val source: Source = Source.BLE,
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
        // 空帧保护：不刷新任何时间，也不把初始态标成新鲜
        assertEquals(0L, s.observedAt)
        assertEquals(0L, s.sampleAt)
        assertEquals(0L, s.fetchAt)
        assertTrue(s.stale)
    }

    @Test
    fun emptyStatus_afterValidWrite_keepsTimestamps() {
        VehicleStateCache.applyVehicleStatus(StubStatus(speedKph = 30))
        val before = VehicleStateCache.state.value
        assertTrue(before.observedAt > 0)
        assertFalse(before.stale)

        // 全 null 的空帧：不得推进 observedAt/sampleAt/fetchAt，也不清空旧值
        VehicleStateCache.applyVehicleStatus(StubStatus())
        val after = VehicleStateCache.state.value
        assertEquals(before.observedAt, after.observedAt)
        assertEquals(before.sampleAt, after.sampleAt)
        assertEquals(before.fetchAt, after.fetchAt)
        assertEquals(30, after.speedKph.value)
        assertFalse(after.stale)
    }

    @Test
    fun nonNullStatus_usesServerSampleAt_andNowForFetch() {
        val wall = System.currentTimeMillis()
        VehicleStateCache.applyVehicleStatus(
            StubStatus(locked = true, sampleAt = 1_700_000_000_000L),
        )
        val s = VehicleStateCache.state.value
        assertEquals(1_700_000_000_000L, s.sampleAt)
        assertTrue("fetchAt 应为本机当前时间", s.fetchAt >= wall)
        assertEquals(s.fetchAt, s.observedAt)
        assertFalse(s.stale)
    }

    @Test
    fun nonNullStatus_unknownSampleAt_fallsBackToNow() {
        VehicleStateCache.applyVehicleStatus(StubStatus(locked = true, sampleAt = 0L))
        val s = VehicleStateCache.state.value
        assertTrue(s.sampleAt > 0)
        assertEquals(s.observedAt, s.sampleAt)
        assertEquals(s.fetchAt, s.observedAt)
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
        // 默认来源是 BLE（真实车况帧），字段与快照时间一致
        assertEquals(Source.BLE, s.locked.source)
        assertEquals(Source.BLE, s.batteryPercent.source)
        assertEquals(s.observedAt, s.fetchAt)
        assertEquals(s.observedAt, s.sampleAt)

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
        // 无法映射的枚举值不算“写入了字段”，不得刷新新鲜度
        assertEquals(0L, s.observedAt)
        assertTrue(s.stale)
    }

    @Test
    fun zeroTemperature_isWrittenAsKnown() {
        VehicleStateCache.applyVehicleStatus(
            StubStatus(insideTempC = 0.0, outsideTempC = 0.0),
        )
        val s = VehicleStateCache.state.value
        // 0℃ 是合法温度，不能被当成“未知”
        assertEquals(0.0, s.insideTempC.value!!, 1e-9)
        assertEquals(0.0, s.outsideTempC.value!!, 1e-9)
        assertFalse(s.stale)
        assertEquals(Source.BLE, s.insideTempC.source)
    }

    @Test
    fun cloudPatch_writesCloudSource_andSampleAt() {
        VehicleStateCache.applyPatch(
            VehiclePatch(
                fields = mapOf<VehicleField, Field<*>>(
                    VehicleField.LOCKED to Field(true, Source.CLOUD, 1L),
                    VehicleField.BATTERY to Field(26, Source.CLOUD, 1L),
                    VehicleField.INSIDE_TEMP to Field(0.0, Source.CLOUD, 1L),
                ),
                sampleAt = 1_700_000_000_000L,
            ),
        )
        val s = VehicleStateCache.state.value
        assertEquals(true, s.locked.value)
        assertEquals(26, s.batteryPercent.value)
        assertEquals(0.0, s.insideTempC.value!!, 1e-9)
        // 云端补丁适配器固定 source=CLOUD
        assertEquals(Source.CLOUD, s.locked.source)
        assertEquals(Source.CLOUD, s.batteryPercent.source)
        assertEquals(Source.CLOUD, s.insideTempC.source)
        // sampleAt 用补丁携带的服务端样本时间，fetchAt/observedAt 用本机时间
        assertEquals(1_700_000_000_000L, s.sampleAt)
        assertEquals(s.fetchAt, s.observedAt)
        assertTrue(s.fetchAt > 0)
        assertFalse(s.stale)
    }

    @Test
    fun cloudPatch_chargingUnknown_notWritten_butKnownFalseWritten() {
        // 未知：补丁完全不携带 CHARGING，缓存保持 null（首页显示 --）
        VehicleStateCache.applyPatch(
            VehiclePatch(
                fields = mapOf<VehicleField, Field<*>>(
                    VehicleField.LOCKED to Field(true, Source.CLOUD, 1L),
                ),
                sampleAt = 123L,
            ),
        )
        assertNull(VehicleStateCache.state.value.charging.value)

        // 已知未充电：补丁显式携带 false，应写入
        VehicleStateCache.applyPatch(
            VehiclePatch(
                fields = mapOf<VehicleField, Field<*>>(
                    VehicleField.CHARGING to Field(false, Source.CLOUD, 1L),
                ),
                sampleAt = 124L,
            ),
        )
        val s = VehicleStateCache.state.value
        assertEquals(false, s.charging.value)
        assertEquals(Source.CLOUD, s.charging.source)
        assertEquals(124L, s.sampleAt)
    }

    @Test
    fun emptyPatch_doesNotRefreshFreshness() {
        VehicleStateCache.applyPatch(VehiclePatch(emptyMap(), sampleAt = 999L))
        val s = VehicleStateCache.state.value
        assertEquals(0L, s.observedAt)
        assertEquals(0L, s.sampleAt)
        assertEquals(0L, s.fetchAt)
        assertTrue(s.stale)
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
