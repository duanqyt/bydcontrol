package com.dphonor.roadbook.core.runtime.presence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [MotionTracker] 单测（改编自 qinl V4PresenceTest 的 MotionTracker 段落）。
 */
class MotionTrackerTest {

    @Test
    fun singleEventIsMotionAnyButNotDeparture() {
        val t = MotionTracker()
        t.onEvent(1_000L)
        assertTrue(t.isMotionAny(1_000L))
        assertFalse(t.isDepartureActive(1_000L))
    }

    @Test
    fun twoEventsLatchDepartureForThirtySeconds() {
        val t = MotionTracker()
        t.onEvent(1_000L)
        t.onEvent(1_500L)
        assertEquals(31_500L, t.departureLatchUntil())
        assertTrue(t.isDepartureActive(31_499L))
        assertFalse(t.isDepartureActive(31_500L))
    }

    @Test
    fun staleSingleEventsDoNotPairIntoDeparture() {
        val t = MotionTracker()
        t.onEvent(1_000L)
        t.onEvent(12_000L) // 11s 后：第一个事件已被 10s 窗口淘汰
        assertEquals(1, t.eventCount(12_000L))
        assertFalse(t.isDepartureActive(12_000L))
    }

    @Test
    fun motionAnyExpiresAfterWindow() {
        val t = MotionTracker()
        t.onEvent(1_000L)
        assertTrue(t.isMotionAny(10_999L))
        assertFalse(t.isMotionAny(11_001L))
    }

    @Test
    fun walkingStillRequiresFiveEvents() {
        val t = MotionTracker()
        repeat(4) { i -> t.onEvent(1_000L + i * 100L) }
        assertFalse(t.isWalking(2_000L))
        t.onEvent(1_500L)
        assertTrue(t.isWalking(2_000L))
    }

    @Test
    fun resetClearsDepartureAndMotion() {
        val t = MotionTracker()
        t.onEvent(1_000L)
        t.onEvent(1_500L)
        assertTrue(t.isDepartureActive(2_000L))
        t.reset()
        assertFalse(t.isDepartureActive(2_000L))
        assertFalse(t.isMotionAny(2_000L))
        assertEquals(0L, t.lastEventAt)
        assertEquals(0L, t.departureLatchUntil())
    }

    @Test
    fun latchRenewsOnEveryEventWhileActive() {
        val t = MotionTracker()
        t.onEvent(1_000L)
        t.onEvent(1_500L)
        assertEquals(31_500L, t.departureLatchUntil())
        // latch 有效期内再来一个事件，保持期顺延。
        t.onEvent(10_000L)
        assertEquals(40_000L, t.departureLatchUntil())
    }

    @Test
    fun eventCountTrimsByWindow() {
        val t = MotionTracker()
        t.onEvent(1_000L)
        t.onEvent(2_000L)
        t.onEvent(3_000L)
        assertEquals(3, t.eventCount(4_000L))
        // 12s 后 1000 的事件被窗口淘汰，还剩 2000/3000。
        assertEquals(2, t.eventCount(12_000L))
    }
}
