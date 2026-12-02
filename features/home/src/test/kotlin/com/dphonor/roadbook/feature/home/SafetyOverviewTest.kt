package com.dphonor.roadbook.feature.home

import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SafetyOverviewTest {

    private val now = 1_700_000_000_000L

    private fun snapshot(
        locked: Boolean? = null,
        power: PowerState? = null,
        windows: Map<Window, Boolean?> = mapOf(
            Window.FL to null,
            Window.FR to null,
            Window.RL to null,
            Window.RR to null,
        ),
        trunk: Boolean? = null,
        at: Long = now,
    ): VehicleSnapshot = VehicleSnapshot(
        locked = Field(locked, Source.CLOUD, at),
        power = Field(power, Source.CLOUD, at),
        windowsOpen = windows.mapValues { Field(it.value, Source.CLOUD, at) },
        trunkOpen = Field(trunk, Source.CLOUD, at),
        observedAt = at,
        fetchAt = at,
        sampleAt = at,
    )

    @Test
    fun allUnknown_isUnknown() {
        val overview = safetyOverview(snapshot(), now)
        assertEquals(SafetyLevel.UNKNOWN, overview.level)
        assertEquals("状态未知", overview.title)
    }

    @Test
    fun knownUnlockedButOtherUnknown_stillUnknown() {
        // 锁已知未锁，但电源/车窗/尾门未知：不能因为“有一项需注意”就升级为可判断。
        val overview = safetyOverview(snapshot(locked = false), now)
        assertEquals(SafetyLevel.UNKNOWN, overview.level)
        assertEquals("状态未知", overview.title)
    }

    @Test
    fun unlockedWithEverythingElseSafe_isAttention() {
        val overview = safetyOverview(
            snapshot(
                locked = false,
                power = PowerState.OFF,
                windows = mapOf(
                    Window.FL to false,
                    Window.FR to false,
                    Window.RL to false,
                    Window.RR to false,
                ),
                trunk = false,
            ),
            now,
        )
        assertEquals(SafetyLevel.ATTENTION, overview.level)
        assertEquals("1 项需注意", overview.title)
        assertNull(overview.riskText)
    }

    @Test
    fun allSafe_isSafe() {
        val overview = safetyOverview(
            snapshot(
                locked = true,
                power = PowerState.OFF,
                windows = mapOf(
                    Window.FL to false,
                    Window.FR to false,
                    Window.RL to false,
                    Window.RR to false,
                ),
                trunk = false,
            ),
            now,
        )
        assertEquals(SafetyLevel.SAFE, overview.level)
        assertEquals("车辆已安全", overview.title)
    }

    @Test
    fun oneWindowUnknown_isUnknownNotAllClosed() {
        val overview = safetyOverview(
            snapshot(
                locked = true,
                power = PowerState.OFF,
                windows = mapOf(
                    Window.FL to false,
                    Window.FR to null,
                    Window.RL to false,
                    Window.RR to false,
                ),
                trunk = false,
            ),
            now,
        )
        assertEquals(SafetyLevel.UNKNOWN, overview.level)
        val windows = overview.items.first { it.label == "车窗" }
        assertEquals("部分未知", windows.value)
        assertEquals(SafetyTone.UNKNOWN, windows.tone)
    }

    @Test
    fun oldSample_isUnknown() {
        val overview = safetyOverview(
            snapshot(
                locked = true,
                power = PowerState.OFF,
                windows = mapOf(
                    Window.FL to false,
                    Window.FR to false,
                    Window.RL to false,
                    Window.RR to false,
                ),
                trunk = false,
                at = now - SAFETY_STALE_AFTER_MS - 1,
            ),
            now,
        )
        assertEquals(SafetyLevel.UNKNOWN, overview.level)
        assertEquals("状态未知", overview.title)
        assertNotNull(overview.subtitle)
    }

    @Test
    fun unlockedAndWindowOpen_hasRiskAction() {
        val overview = safetyOverview(
            snapshot(
                locked = false,
                power = PowerState.OFF,
                windows = mapOf(
                    Window.FL to true,
                    Window.FR to false,
                    Window.RL to false,
                    Window.RR to false,
                ),
                trunk = false,
            ),
            now,
        )
        assertEquals("未锁 · 车窗/尾门未关", overview.riskText)
        assertEquals(SAFETY_ACTION_WINDOWS, overview.riskAction)
    }
}
