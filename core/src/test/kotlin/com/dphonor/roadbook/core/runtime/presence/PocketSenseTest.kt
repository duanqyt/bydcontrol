package com.dphonor.roadbook.core.runtime.presence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [PocketSense] 单测（适配自 qinl runtime/PocketSense.kt 的判定状态机）。
 */
class PocketSenseTest {

    @Test
    fun coveredAndDarkFlipsToPocketAfterStability() {
        val s = PocketSense()
        s.onProximity(true, 0L)
        s.onLight(2.0f, 0L)
        // 未到 1.5s 稳定期，不能翻转。
        assertFalse(s.inPocket)
        s.onProximity(true, 1_500L)
        assertTrue(s.inPocket)
        assertEquals(1_500L, s.lastFlipAt)
    }

    @Test
    fun coveredButBrightStaysOutOfPocket() {
        val s = PocketSense()
        s.onProximity(true, 0L)
        s.onLight(100.0f, 0L)
        s.onProximity(true, 2_000L)
        assertFalse(s.inPocket)
    }

    @Test
    fun uncoveredNeverFlipsToPocket() {
        val s = PocketSense()
        s.onProximity(false, 0L)
        s.onLight(1.0f, 0L)
        s.onProximity(false, 5_000L)
        assertFalse(s.inPocket)
    }

    @Test
    fun lightHysteresisKeepsStateInMiddleBand() {
        val s = PocketSense()
        s.onProximity(true, 0L)
        s.onLight(2.0f, 0L) // 判暗
        s.onLight(12.0f, 500L) // 中间带：保持暗
        s.onProximity(true, 1_600L)
        assertTrue("12 lux 在滞回带内不应判亮", s.inPocket)
    }

    @Test
    fun flipGuardActiveForThreeSeconds() {
        val s = PocketSense()
        s.onProximity(true, 0L)
        s.onLight(2.0f, 0L)
        s.onProximity(true, 1_500L)
        assertTrue(s.isGuardActive(1_500L))
        assertTrue(s.isGuardActive(4_499L))
        assertFalse(s.isGuardActive(4_500L))
    }

    @Test
    fun noFlipMeansNoGuard() {
        val s = PocketSense()
        assertFalse(s.isGuardActive(0L))
        s.onProximity(true, 0L)
        s.onLight(2.0f, 0L)
        s.onProximity(true, 1_500L)
        assertTrue(s.inPocket)
        // 静默期过后不再拦截。
        assertFalse(s.isGuardActive(5_000L))
    }

    @Test
    fun jitterDoesNotFlipStateBeforeStability() {
        val s = PocketSense()
        s.onProximity(true, 0L)
        s.onLight(2.0f, 0L)
        // 距离抖动：遮挡/未遮挡来回跳，候选状态不断重置，始终不翻转。
        s.onProximity(false, 400L)
        s.onProximity(true, 800L)
        s.onProximity(false, 1_200L)
        assertFalse("抖动期间不得翻转", s.inPocket)
    }

    @Test
    fun offsetDbDefaultAndStopResets() {
        val s = PocketSense()
        assertEquals(13, s.offsetDb)
        s.onProximity(true, 0L)
        s.onLight(2.0f, 0L)
        s.onProximity(true, 1_500L)
        assertTrue(s.inPocket)
        s.stop()
        assertFalse(s.inPocket)
        assertEquals(0L, s.lastFlipAt)
        assertFalse(s.isGuardActive(2_000L))
    }

    @Test
    fun maxOffsetDbDefaultMatchesSpec() {
        val s = PocketSense()
        assertEquals(8, s.maxOffsetDb)
    }
}
