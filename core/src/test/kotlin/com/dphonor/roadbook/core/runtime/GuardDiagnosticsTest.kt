package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.runtime.presence.PresenceFusion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [GuardEngine.diagnostics] 自检快照单测（阶段 4）。
 */
class GuardDiagnosticsTest {

    private val t0 = 1_764_000_000_000L

    @Before
    fun setUp() {
        PresenceFusion.resetState()
    }

    @Test
    fun diagnostics_reflectsTickState() {
        val eng = GuardEngine(InMemoryKeyValueStore())
        eng.tick(t0, -50, com.dphonor.roadbook.core.model.VehicleSnapshot(
            observedAt = t0,
        ))
        val d = eng.diagnostics()
        assertTrue("样本数应累计", d.sampleCount >= 1)
        assertEquals("最近决策应为 NONE（开关默认 OFF）", "NONE", d.lastDecision)
        assertEquals("tick 时刻应记录", t0, d.lastTickAt)
    }
}
