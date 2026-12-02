package com.dphonor.roadbook.core.runtime.presence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [RssiBus] 单测（适配自 qinl 的 RSSI 总线语义）。
 */
class RssiBusTest {

    @Before
    fun setUp() {
        RssiBus.clear()
        RssiBus.lastConnState = "未运行"
    }

    @Test
    fun pushAddsPointAndTracksLastRaw() {
        RssiBus.push(1_000L, -55, -57)
        val pts = RssiBus.snapshotPoints()
        assertEquals(1, pts.size)
        assertEquals(-55, pts[0].raw)
        assertEquals(-57, pts[0].judged)
        assertEquals(-55, RssiBus.lastRawDbm)
    }

    @Test
    fun pushRejectsInvalidJudged() {
        RssiBus.push(1_000L, -55, Int.MIN_VALUE)
        assertTrue(RssiBus.snapshotPoints().isEmpty())
    }

    @Test
    fun slidingWindowCapsAtTwoHundred() {
        repeat(250) { i -> RssiBus.push(i.toLong() * 10, -60, -61) }
        assertEquals(200, RssiBus.snapshotPoints().size)
        // 保留的是最近 200 个，前 50 个被顶掉。
        assertEquals(50L * 10, RssiBus.snapshotPoints().first().ts)
    }

    @Test
    fun eventsCapAtFifty() {
        repeat(60) { i -> RssiBus.pushEvent(i.toLong() * 10, RssiBus.EVENT_JUDGE) }
        assertEquals(50, RssiBus.snapshotEvents().size)
        assertEquals(10L * 10, RssiBus.snapshotEvents().first().first)
    }

    @Test
    fun clearResetsSignalAndEvents() {
        RssiBus.push(1_000L, -55, -57)
        RssiBus.pushEvent(1_000L, RssiBus.EVENT_APPROACH)
        RssiBus.setJudgment("靠近")
        RssiBus.clear()
        assertTrue(RssiBus.snapshotPoints().isEmpty())
        assertTrue(RssiBus.snapshotEvents().isEmpty())
        assertEquals(Int.MIN_VALUE, RssiBus.lastRawDbm)
        assertEquals("--", RssiBus.lastJudgment)
    }

    @Test
    fun resetLinkClearsPointsAndSignalButKeepsEvents() {
        RssiBus.push(1_000L, -55, -57)
        RssiBus.pushEvent(1_000L, RssiBus.EVENT_JUDGE)
        RssiBus.setJudgment("靠近")
        RssiBus.lastConnState = "已直连"
        RssiBus.resetLink()
        assertTrue("断链应清空波形采样点", RssiBus.snapshotPoints().isEmpty())
        assertEquals("断链不清历史事件", 1, RssiBus.snapshotEvents().size)
        assertEquals(Int.MIN_VALUE, RssiBus.lastRawDbm)
        assertEquals("--", RssiBus.lastJudgment)
        assertEquals("待命", RssiBus.lastConnState)
    }

    @Test
    fun clearPointsKeepsEventsAndSignal() {
        RssiBus.push(1_000L, -55, -57)
        RssiBus.pushEvent(1_000L, RssiBus.EVENT_APPROACH)
        RssiBus.clearPoints()
        assertTrue(RssiBus.snapshotPoints().isEmpty())
        assertEquals(1, RssiBus.snapshotEvents().size)
        assertEquals(-55, RssiBus.lastRawDbm)
    }

    @Test
    fun resetSignalKeepsConnState() {
        RssiBus.push(1_000L, -55, -57)
        RssiBus.lastConnState = "已直连"
        RssiBus.resetSignal()
        assertEquals(Int.MIN_VALUE, RssiBus.lastRawDbm)
        assertEquals("已直连", RssiBus.lastConnState)
    }

    @Test
    fun judgmentIsStored() {
        RssiBus.setJudgment("门边")
        assertEquals("门边", RssiBus.lastJudgment)
        assertFalse(RssiBus.lastJudgment == "--")
    }

    @Test
    fun pushTracksLastSampleAt() {
        RssiBus.push(1_234L, -61, -63)
        assertEquals(1_234L, RssiBus.lastSampleAt)
        assertEquals(1_234L, RssiBus.uiSnapshot().lastSampleAt)
    }

    @Test
    fun setPresenceTracksZoneDecisionAndTick() {
        RssiBus.setPresence(zone = "OUTSIDE", decision = "LOCK", blockReason = "", now = 9_000L)
        val snapshot = RssiBus.uiSnapshot()
        assertEquals("OUTSIDE", snapshot.lastZone)
        assertEquals("LOCK", snapshot.lastDecision)
        assertEquals("", snapshot.lastBlockReason)
        assertEquals(9_000L, snapshot.lastTickAt)
    }

    @Test
    fun setPresenceTracksBlockReason() {
        RssiBus.setPresence(zone = "IN_CAR", decision = "LOCK", blockReason = "MOTION", now = 9_000L)
        assertEquals("MOTION", RssiBus.uiSnapshot().lastBlockReason)
    }

    @Test
    fun uiSnapshotReturnsPointsAndPresenceTogether() {
        RssiBus.push(1_000L, -55, -57)
        RssiBus.setJudgment("judged未知，不能判离车")
        RssiBus.setPresence(zone = "UNKNOWN", decision = "", blockReason = "", now = 1_100L)
        val snapshot = RssiBus.uiSnapshot()
        assertEquals(1, snapshot.points.size)
        assertEquals("UNKNOWN", snapshot.lastZone)
        assertEquals("", snapshot.lastDecision)
        assertEquals("judged未知，不能判离车", snapshot.lastJudgment)
    }

    @Test
    fun resetLinkClearsPresenceFields() {
        RssiBus.setPresence(zone = "LEAVING", decision = "LOCK", blockReason = "", now = 9_000L)
        RssiBus.push(9_000L, -70, -72)
        RssiBus.resetLink()
        val snapshot = RssiBus.uiSnapshot()
        assertEquals("", snapshot.lastZone)
        assertEquals("", snapshot.lastDecision)
        assertEquals(0L, snapshot.lastTickAt)
        assertEquals(0L, snapshot.lastSampleAt)
        assertEquals("待命", snapshot.lastConnState)
    }

    @Test
    fun resetSignalClearsPresenceButKeepsConnState() {
        RssiBus.setPresence(zone = "IN_CAR", decision = "UNLOCK", blockReason = "", now = 9_000L)
        RssiBus.lastConnState = "已直连"
        RssiBus.resetSignal()
        val snapshot = RssiBus.uiSnapshot()
        assertEquals("", snapshot.lastZone)
        assertEquals("", snapshot.lastDecision)
        assertEquals(0L, snapshot.lastTickAt)
        assertEquals("已直连", snapshot.lastConnState)
    }
}
