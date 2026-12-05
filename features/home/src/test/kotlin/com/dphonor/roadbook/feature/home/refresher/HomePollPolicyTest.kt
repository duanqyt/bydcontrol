package com.dphonor.roadbook.feature.home.refresher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * E5 首页前台轮询阶梯 + 推送新鲜跳过判定单测（纯逻辑，无 Android 依赖）。
 */
class HomePollPolicyTest {

    // ---- 阶梯间隔 ----

    @Test
    fun nextInterval_fastPhase_isTwoSeconds() {
        assertEquals(2_000L, HomePollPolicy.nextIntervalMs(0L))
        assertEquals(2_000L, HomePollPolicy.nextIntervalMs(1L))
        assertEquals(2_000L, HomePollPolicy.nextIntervalMs(29_999L))
    }

    @Test
    fun nextInterval_afterThirtySeconds_isFifteenSeconds() {
        assertEquals(15_000L, HomePollPolicy.nextIntervalMs(30_000L))
        assertEquals(15_000L, HomePollPolicy.nextIntervalMs(30_001L))
        assertEquals(15_000L, HomePollPolicy.nextIntervalMs(600_000L))
    }

    @Test
    fun nextInterval_negativeInput_fallsBackToFast() {
        // 时钟回拨等异常输入按快速档处理（不抛异常、不产生 0/负延迟）
        assertEquals(2_000L, HomePollPolicy.nextIntervalMs(-1L))
    }

    // ---- 推送新鲜跳过 ----

    @Test
    fun shouldSkipPoll_pushFreshWithin10s_skips() {
        val now = 100_000L
        // 9.9s 前到过推送 → 跳过
        assertTrue(HomePollPolicy.shouldSkipPoll(lastPushAt = now - 9_900L, now = now))
        // 恰好 10s 边界：不小于窗口 → 不跳过（轮询照常，重新校准云端基线）
        assertFalse(HomePollPolicy.shouldSkipPoll(lastPushAt = now - 10_000L, now = now))
    }

    @Test
    fun shouldSkipPoll_pushStale_orNever_doesNotSkip() {
        val now = 100_000L
        // 10.1s 前的推送 → 已过期，不跳过
        assertFalse(HomePollPolicy.shouldSkipPoll(lastPushAt = now - 10_100L, now = now))
        // 从未收到推送（0）→ 不跳过
        assertFalse(HomePollPolicy.shouldSkipPoll(lastPushAt = 0L, now = now))
        // 未来时间戳（时钟回拨保护）：视为新鲜，跳过本轮
        assertTrue(HomePollPolicy.shouldSkipPoll(lastPushAt = now + 1L, now = now))
    }
}
