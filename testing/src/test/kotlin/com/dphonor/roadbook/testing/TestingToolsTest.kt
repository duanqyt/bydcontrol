package com.dphonor.roadbook.testing

import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.ChannelPolicy
import com.dphonor.roadbook.core.domain.TriggerSource
import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.Window
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TestingToolsTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun mainDispatcherRule_startsWithCleanScheduler() {
        assertEquals(0L, mainDispatcherRule.testDispatcher.scheduler.currentTime)
    }

    @Test
    fun mainDispatcherRule_queuesMainWorkOnSharedScheduler() =
        runTest(mainDispatcherRule.testDispatcher) {
            var executed = false

            launch(Dispatchers.Main) { executed = true }

            assertFalse("StandardTestDispatcher must not run work eagerly", executed)

            advanceUntilIdle()

            assertTrue(executed)
            assertSame(mainDispatcherRule.testDispatcher.scheduler, testScheduler)
        }

    @Test
    fun snapshotFixture_isParkedLockedAndFresh() {
        val snapshot = TestData.snapshot()

        assertEquals(TestData.VIN, snapshot.vin.value)
        assertEquals(Source.BLE, snapshot.locked.source)
        assertEquals(true, snapshot.locked.value)
        assertEquals(0, snapshot.speedKph.value)
        assertEquals(TestData.AT_MILLIS, snapshot.observedAt)
        assertFalse(snapshot.stale)

        assertEquals(Door.entries.size, snapshot.doorsOpen.size)
        assertEquals(Window.entries.size, snapshot.windowsOpen.size)
        assertTrue(snapshot.doorsOpen.values.all { it.value == false })
        assertTrue(snapshot.windowsOpen.values.all { it.value == false })
        assertEquals(4, snapshot.tireKpa.size)
    }

    @Test
    fun commandRequestFixture_isDeterministic() {
        val first = TestData.commandRequest()
        val second = TestData.commandRequest()

        assertEquals(first, second)
        assertEquals(ActionId.LOCK, first.action)
        assertEquals(ChannelPolicy.BLE_FIRST, first.policy)
        assertEquals(TriggerSource.TEST, first.trigger)
        assertEquals(TestData.REQUEST_ID, first.id)
        assertEquals(TestData.IDEMPOTENCY_KEY, first.idempotencyKey)
    }

    @Test
    fun fakeClock_movesOnlyWhenAdvanced() {
        val clock = FakeClock()

        assertEquals(FakeClock.DEFAULT_START_AT_MILLIS, clock.now())
        assertEquals(FakeClock.DEFAULT_START_AT_MILLIS + 1_500, clock.advanceBy(1_500))
        clock.advanceSeconds(2)
        assertEquals(FakeClock.DEFAULT_START_AT_MILLIS + 3_500, clock.now())
        clock.set(42)
        assertEquals(42, clock.now())
    }

    @Test(expected = IllegalArgumentException::class)
    fun fakeClock_rejectsNegativeDelta() {
        FakeClock().advanceBy(-1)
    }
}
