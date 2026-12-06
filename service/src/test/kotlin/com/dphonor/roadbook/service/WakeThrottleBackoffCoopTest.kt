package com.dphonor.roadbook.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * feat(wake) 唤醒节流 × code=29 退避协同单测（2026-12-06）：
 *  - 唤醒节流（protocol 层后台档 5min）比 30min 退避积极，两者并存取更短者；
 *  - 退避接管 = 唤醒也失败（车真没电/深睡）的防呆，不覆盖场景档的更短间隔；
 *  - 后台兜底拉取 force=false（300s 唤醒档），与 CloudBackoff 语义互补。
 */
class WakeThrottleBackoffCoopTest {

    private val base = 100_000_000L

    @Test
    fun notBackedOff_usesSceneInterval() {
        val got = RefreshPolicy.intervalMsWithBackoff(
            charging = false,
            bleConnected = false,
            lastPushAt = 0L,
            now = base,
            backedOff = false,
        )
        assertEquals("未退避时按场景档（10min）拉取", RefreshPolicy.DISCONNECTED_MS, got)
    }

    @Test
    fun backedOff_chargingStillShorterThanBackoff() {
        val got = RefreshPolicy.intervalMsWithBackoff(
            charging = true,
            bleConnected = false,
            lastPushAt = 0L,
            now = base,
            backedOff = true,
        )
        assertEquals(
            "退避期充电 60s 场景档 < 30min 退避 → 取更短者",
            RefreshPolicy.CHARGING_MS,
            got,
        )
    }

    @Test
    fun backedOff_disconnectedClampsToBackoff() {
        val got = RefreshPolicy.intervalMsWithBackoff(
            charging = false,
            bleConnected = false,
            lastPushAt = 0L,
            now = base,
            backedOff = true,
        )
        assertEquals(
            "退避期未连接场景 10min > 退避 30min 不可能；此用例验证取更短者逻辑：场景 10min < 30min 保持 10min",
            RefreshPolicy.DISCONNECTED_MS,
            got,
        )
        assertTrue(got < CloudBackoff.BACKOFF_MS)
    }

    @Test
    fun backedOff_connectedFreshClampedToBackoff() {
        val now = base
        val got = RefreshPolicy.intervalMsWithBackoff(
            charging = false,
            bleConnected = true,
            lastPushAt = now - 1000L,
            now = now,
            backedOff = true,
        )
        assertEquals(
            "退避期 BLE 新鲜 30min 档与退避档相等 → 30min",
            RefreshPolicy.CONNECTED_FRESH_MS,
            got,
        )
    }

    @Test
    fun backoffWindow_exactly30minReleases() {
        val backoff = CloudBackoff()
        backoff.onNoData(base)
        assertTrue(backoff.isBackedOff(base + CloudBackoff.BACKOFF_MS - 1))
        assertEquals("恰 30min 退避结束", false, backoff.isBackedOff(base + CloudBackoff.BACKOFF_MS))
    }
}
