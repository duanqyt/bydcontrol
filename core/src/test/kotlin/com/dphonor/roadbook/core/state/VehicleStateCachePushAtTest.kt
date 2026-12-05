package com.dphonor.roadbook.core.state

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * E5 轮询降频依赖项：VehicleStateCache.lastPushAt 时间戳语义。
 */
class VehicleStateCachePushAtTest {

    @Before
    fun resetCache() {
        VehicleStateCache.resetForTest()
    }

    @Test
    fun initialPushAt_isZero() {
        assertEquals(0L, VehicleStateCache.lastPushAt)
    }

    @Test
    fun notePushAt_updatesMonotonically() {
        VehicleStateCache.notePushAt(1_000L)
        assertEquals(1_000L, VehicleStateCache.lastPushAt)
        VehicleStateCache.notePushAt(2_000L)
        assertEquals(2_000L, VehicleStateCache.lastPushAt)
    }

    @Test
    fun notePushAt_olderTimestamp_ignored() {
        VehicleStateCache.notePushAt(5_000L)
        VehicleStateCache.notePushAt(3_000L)
        assertEquals(5_000L, VehicleStateCache.lastPushAt)
    }
}
