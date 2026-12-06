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

    // ---- 确认冲刺窗口（控制反馈提速 2026-12-05）----

    @Test
    fun sprintWindow_within10s_enters() {
        val actionAt = 100_000L
        // 动作后 0~9.9s 内都处于冲刺窗口
        assertTrue(HomePollPolicy.inSprintWindow(lastActionAt = actionAt, now = actionAt))
        assertTrue(HomePollPolicy.inSprintWindow(lastActionAt = actionAt, now = actionAt + 9_999L))
        assertTrue(HomePollPolicy.inSprintWindow(lastActionAt = actionAt, now = actionAt + 1L))
    }

    @Test
    fun sprintWindow_after10s_exits_fallsBackToLadder() {
        val actionAt = 100_000L
        // 恰好 10s 边界：窗口结束（< 10s 才算在窗内），自动回落阶梯
        assertFalse(HomePollPolicy.inSprintWindow(lastActionAt = actionAt, now = actionAt + 10_000L))
        assertFalse(HomePollPolicy.inSprintWindow(lastActionAt = actionAt, now = actionAt + 10_001L))
        // 回落后按原阶梯：前 30s 快档 2s
        assertEquals(
            2_000L,
            HomePollPolicy.nextIntervalMs(
                sinceResumedMs = 5_000L,
                lastActionAt = actionAt,
                now = actionAt + 10_000L,
            ),
        )
        // 回落后按原阶梯：30s 后慢档 15s
        assertEquals(
            15_000L,
            HomePollPolicy.nextIntervalMs(
                sinceResumedMs = 40_000L,
                lastActionAt = actionAt,
                now = actionAt + 10_000L,
            ),
        )
    }

    @Test
    fun nextInterval_sprintPriorityOverLadder() {
        val actionAt = 100_000L
        // 冲刺窗口优先于阶梯（即使进前台已超 30s，动作后仍在冲刺）
        assertEquals(
            500L,
            HomePollPolicy.nextIntervalMs(
                sinceResumedMs = 60_000L,
                lastActionAt = actionAt,
                now = actionAt + 100L,
            ),
        )
        // 从未动作（lastActionAt=0）：纯阶梯行为（向后兼容旧签名）
        assertEquals(2_000L, HomePollPolicy.nextIntervalMs(sinceResumedMs = 0L))
        assertEquals(15_000L, HomePollPolicy.nextIntervalMs(sinceResumedMs = 30_000L))
    }

    @Test
    fun nextInterval_sprintBoundary_exactEdge() {
        val actionAt = 100_000L
        // 边界反例复核：窗口内最后 1ms 仍 500ms；第 10s 整即回落阶梯
        assertEquals(
            500L,
            HomePollPolicy.nextIntervalMs(sinceResumedMs = 0L, lastActionAt = actionAt, now = actionAt + 9_999L),
        )
        assertEquals(
            2_000L,
            HomePollPolicy.nextIntervalMs(sinceResumedMs = 0L, lastActionAt = actionAt, now = actionAt + 10_000L),
        )
    }

    @Test
    fun shouldSkipPoll_pushFreshStillSkipsDuringSprint() {
        val actionAt = 100_000L
        val now = actionAt + 2_000L
        // 冲刺期内推送新鲜（3s 前到过 0x36/0x32）：仍然跳过云端拉取，只读缓存
        assertTrue(HomePollPolicy.inSprintWindow(lastActionAt = actionAt, now = now))
        assertTrue(HomePollPolicy.shouldSkipPoll(lastPushAt = now - 3_000L, now = now))
        // 冲刺期内推送已过期（15s 前到过）：不跳过，500ms 轮询照常打云端
        assertFalse(HomePollPolicy.shouldSkipPoll(lastPushAt = now - 15_000L, now = now))
    }

    // ---- 空壳退避感知（qinl 空壳语义，2026-12-06）----

    @Test
    fun emptyBackoff_stablePhase_widensTo60s() {
        // 稳定档（>30s）+ 空壳退避期：15s 放宽到 60s，过渡态不反复打云
        assertEquals(
            60_000L,
            HomePollPolicy.nextIntervalMs(sinceResumedMs = 60_000L, inEmptyBackoff = true),
        )
        assertEquals(
            60_000L,
            HomePollPolicy.nextIntervalMs(sinceResumedMs = 600_000L, inEmptyBackoff = true),
        )
    }

    @Test
    fun emptyBackoff_fastPhase_unaffected() {
        // 前 30s 快档是「用户刚打开页面」的主动窗口：空壳退避不影响 2s 节奏
        // （唤醒链路通常 3~4s 内出数据，快档保住实时感）
        assertEquals(
            2_000L,
            HomePollPolicy.nextIntervalMs(sinceResumedMs = 5_000L, inEmptyBackoff = true),
        )
        assertEquals(
            2_000L,
            HomePollPolicy.nextIntervalMs(sinceResumedMs = 29_999L, inEmptyBackoff = true),
        )
    }

    @Test
    fun emptyBackoff_sprintWindow_unaffected() {
        // 动作后冲刺窗口：控制反馈路径优先于空壳退避（500ms 照常）
        val actionAt = 100_000L
        assertEquals(
            500L,
            HomePollPolicy.nextIntervalMs(
                sinceResumedMs = 60_000L,
                lastActionAt = actionAt,
                now = actionAt + 2_000L,
                inEmptyBackoff = true,
            ),
        )
    }

    @Test
    fun emptyBackoff_false_keepsLadder() {
        // 未命中空壳：维持原阶梯（15s）
        assertEquals(
            15_000L,
            HomePollPolicy.nextIntervalMs(sinceResumedMs = 60_000L, inEmptyBackoff = false),
        )
        // 旧三参签名等价 inEmptyBackoff=false（向后兼容护栏）
        assertEquals(
            15_000L,
            HomePollPolicy.nextIntervalMs(sinceResumedMs = 60_000L),
        )
    }
}
