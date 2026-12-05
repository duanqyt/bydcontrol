package com.dphonor.roadbook.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * E5 服务后台刷新策略单测：三场景切换 + 优先级边界。
 */
class RefreshPolicyTest {

    private val now = 100_000_000L

    @Test
    fun charging_overridesEverything() {
        // 充电中：即使未连接/推送不新鲜也 60s（官方充电页也是高频）
        assertEquals(
            RefreshPolicy.CHARGING_MS,
            RefreshPolicy.intervalMs(charging = true, bleConnected = false, lastPushAt = 0L, now = now),
        )
        assertEquals(
            RefreshPolicy.CHARGING_MS,
            RefreshPolicy.intervalMs(
                charging = true,
                bleConnected = true,
                lastPushAt = now - 60_000L,
                now = now,
            ),
        )
    }

    @Test
    fun connectedAndPushFresh_backsOffTo30Minutes() {
        assertEquals(
            RefreshPolicy.CONNECTED_FRESH_MS,
            RefreshPolicy.intervalMs(
                charging = false,
                bleConnected = true,
                lastPushAt = now - 5_000L,
                now = now,
            ),
        )
        // 窗口边界：恰好 10s → 不新鲜 → 降级到未连接档
        assertEquals(
            RefreshPolicy.DISCONNECTED_MS,
            RefreshPolicy.intervalMs(
                charging = false,
                bleConnected = true,
                lastPushAt = now - RefreshPolicy.PUSH_FRESH_WINDOW_MS,
                now = now,
            ),
        )
    }

    @Test
    fun connectedButPushStale_fallsBackTo10Minutes() {
        // 已连接但推送过期（车机静默/停采慢推中）：云端仍要 10 分钟兜底校准
        assertEquals(
            RefreshPolicy.DISCONNECTED_MS,
            RefreshPolicy.intervalMs(
                charging = false,
                bleConnected = true,
                lastPushAt = now - 30_000L,
                now = now,
            ),
        )
        // 已连接但从未收到推送（lastPushAt=0）
        assertEquals(
            RefreshPolicy.DISCONNECTED_MS,
            RefreshPolicy.intervalMs(charging = false, bleConnected = true, lastPushAt = 0L, now = now),
        )
    }

    @Test
    fun disconnected_uses10Minutes() {
        assertEquals(
            RefreshPolicy.DISCONNECTED_MS,
            RefreshPolicy.intervalMs(charging = false, bleConnected = false, lastPushAt = 0L, now = now),
        )
        // 未连接即使推送时间戳残留（旧会话）也不按新鲜算
        assertEquals(
            RefreshPolicy.DISCONNECTED_MS,
            RefreshPolicy.intervalMs(
                charging = false,
                bleConnected = false,
                lastPushAt = now - 1_000L,
                now = now,
            ),
        )
    }

    @Test
    fun pushFresh_windowSemantics() {
        assertTrue(RefreshPolicy.pushFresh(lastPushAt = now - 9_999L, now = now))
        assertFalse(RefreshPolicy.pushFresh(lastPushAt = now - 10_000L, now = now))
        assertFalse(RefreshPolicy.pushFresh(lastPushAt = 0L, now = now))
    }
}
