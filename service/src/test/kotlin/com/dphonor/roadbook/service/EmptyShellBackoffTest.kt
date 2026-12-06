package com.dphonor.roadbook.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * qinl 空壳退避状态机单测（EmptyShellBackoff，2026-12-06）：
 * 空壳（轮询未就绪/空结果过渡态）→ 60s 起步 ×2 至 5min 封顶；
 * 真实车况 / force 清除退避（qinl WebBridge EMPTY_BACKOFF_STEP_MS/BACKOFF_MAX_MS 口径）。
 */
class EmptyShellBackoffTest {

    @Test
    fun firstEmpty_entersAt60s() {
        val b = EmptyShellBackoff()
        b.onEmpty(atMs = 100_000L)
        assertEquals(60_000L, b.backoffMs)
        assertEquals(160_000L, b.backoffUntil)
        assertTrue(b.isBackedOff(now = 150_000L))
    }

    @Test
    fun secondEmpty_doublesTo120s() {
        val b = EmptyShellBackoff()
        b.onEmpty(atMs = 100_000L)
        b.onEmpty(atMs = 170_000L)
        assertEquals(120_000L, b.backoffMs)
    }

    @Test
    fun repeatedEmpty_capsAt5min() {
        val b = EmptyShellBackoff()
        // 60 → 120 → 240 → 300(封顶) → 300 …
        var at = 100_000L
        var last = 0L
        repeat(6) {
            b.onEmpty(at)
            last = b.backoffMs
            at += b.backoffMs + 1_000L
        }
        assertEquals(EmptyShellBackoff.MAX_MS, last)
        assertTrue(last <= EmptyShellBackoff.MAX_MS)
    }

    @Test
    fun backoffExpires_afterInterval() {
        val b = EmptyShellBackoff()
        b.onEmpty(atMs = 100_000L)
        assertTrue(b.isBackedOff(now = 120_000L))
        // 恰好 60s 边界：退避结束
        assertFalse(b.isBackedOff(now = 160_000L))
    }

    @Test
    fun realData_clearsBackoff() {
        val b = EmptyShellBackoff()
        b.onEmpty(atMs = 100_000L)
        assertTrue(b.isBackedOff(now = 110_000L))
        b.onRealData()
        assertEquals(0L, b.backoffMs)
        assertEquals(0L, b.backoffUntil)
        assertFalse(b.isBackedOff(now = 110_500L))
    }

    @Test
    fun clear_resetsImmediately() {
        val b = EmptyShellBackoff()
        b.onEmpty(atMs = 100_000L)
        b.clear()
        assertFalse(b.isBackedOff(now = 100_500L))
    }
}
