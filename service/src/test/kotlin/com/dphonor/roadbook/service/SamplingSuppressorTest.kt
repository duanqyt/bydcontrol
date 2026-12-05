package com.dphonor.roadbook.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ROADMAP F3：[SamplingSuppressor] 停采完整链单测（SSID 命中/时间窗/防抖/恢复）。
 *
 * 纯逻辑面（shouldSuppress / wifiHit / windowHit / debounced）不依赖 Android 运行时；
 * currentSsid/prefs 真机行为由 BydControlService 接线后回归（ROADMAP V1 真机项）。
 */
class SamplingSuppressorTest {

    // ---- SSID 命中 ----

    @Test
    fun `wifiHit matches ssid after stripping quotes`() {
        assertTrue(SamplingSuppressor.wifiHit("\"HomeWifi\"", "HomeWifi"))
        assertTrue(SamplingSuppressor.wifiHit("HomeWifi", "\"HomeWifi\""))
        assertTrue(SamplingSuppressor.wifiHit("\"HomeWifi\"", "Office, \"HomeWifi\" ,CarNet"))
    }

    @Test
    fun `wifiHit rejects non-listed ssid and blank inputs`() {
        assertFalse(SamplingSuppressor.wifiHit("\"OtherWifi\"", "HomeWifi"))
        assertFalse(SamplingSuppressor.wifiHit(null, "HomeWifi"))
        assertFalse(SamplingSuppressor.wifiHit("\"HomeWifi\"", ""))
        assertFalse(SamplingSuppressor.wifiHit("", "HomeWifi"))
    }

    @Test
    fun `shouldSuppress wifi list hit suppresses regardless of window`() {
        val input = SamplingSuppressor.Input(
            wifiSsid = "\"HomeWifi\"",
            minuteOfDay = 600,
            ssidsRaw = "HomeWifi",
            startMin = 0,
            endMin = 0,
        )
        assertTrue("WiFi 命中即停采（定时窗无效时也一样）", SamplingSuppressor.shouldSuppress(input))
    }

    // ---- 时间窗 ----

    @Test
    fun `windowHit same-day window inclusive start exclusive end`() {
        assertTrue(SamplingSuppressor.windowHit(minuteOfDay = 600, startMin = 600, endMin = 720))
        assertTrue(SamplingSuppressor.windowHit(minuteOfDay = 719, startMin = 600, endMin = 720))
        assertFalse("end 为开区间", SamplingSuppressor.windowHit(minuteOfDay = 720, startMin = 600, endMin = 720))
        assertFalse(SamplingSuppressor.windowHit(minuteOfDay = 599, startMin = 600, endMin = 720))
    }

    @Test
    fun `windowHit cross-midnight window`() {
        // 23:30 → 06:00（1410 → 360）：跨午夜。
        assertTrue(SamplingSuppressor.windowHit(minuteOfDay = 1420, startMin = 1410, endMin = 360))
        assertTrue(SamplingSuppressor.windowHit(minuteOfDay = 100, startMin = 1410, endMin = 360))
        assertFalse(SamplingSuppressor.windowHit(minuteOfDay = 700, startMin = 1410, endMin = 360))
    }

    @Test
    fun `windowHit invalid inputs return false`() {
        assertFalse("start==end 窗口无效", SamplingSuppressor.windowHit(600, 600, 600))
        assertFalse("分钟越界", SamplingSuppressor.windowHit(1440, 600, 720))
        assertFalse("start 越界", SamplingSuppressor.windowHit(600, 1440, 720))
        assertFalse("end 越界", SamplingSuppressor.windowHit(600, 600, 1440))
        assertFalse("负值", SamplingSuppressor.windowHit(-1, 600, 720))
    }

    @Test
    fun `shouldSuppress window hit suppresses without wifi`() {
        val input = SamplingSuppressor.Input(
            wifiSsid = null,
            minuteOfDay = 610,
            ssidsRaw = "",
            startMin = 600,
            endMin = 720,
        )
        assertTrue("时间窗内即停采（无 WiFi 也生效）", SamplingSuppressor.shouldSuppress(input))
    }

    @Test
    fun `shouldSuppress neither hit does not suppress`() {
        val input = SamplingSuppressor.Input(
            wifiSsid = "\"Other\"",
            minuteOfDay = 300,
            ssidsRaw = "HomeWifi",
            startMin = 600,
            endMin = 720,
        )
        assertFalse(SamplingSuppressor.shouldSuppress(input))
    }

    // ---- 防抖 ----

    @Test
    fun `debounced holds current state within 5min of last switch`() {
        val now = 1_000_000L
        // 刚切换（3min 前）：即使即时判定要求翻转，也保持现状态。
        val (target1, at1) = SamplingSuppressor.debounced(
            now = now, suppressedNow = true, current = false, lastSwitchAt = now - 3 * 60_000L,
        )
        assertFalse("防抖期内不翻转", target1)
        assertEquals("防抖期内不刷新切换时刻", now - 3 * 60_000L, at1)
        // 超过 5min：允许翻转并刷新时刻。
        val (target2, at2) = SamplingSuppressor.debounced(
            now = now, suppressedNow = true, current = false, lastSwitchAt = now - SamplingSuppressor.DEBOUNCE_MS - 1,
        )
        assertTrue(target2)
        assertEquals(now, at2)
    }

    @Test
    fun `debounced no-op when target equals current`() {
        val now = 2_000_000L
        val (target, at) = SamplingSuppressor.debounced(
            now = now, suppressedNow = false, current = false, lastSwitchAt = now - 1,
        )
        assertFalse(target)
        assertEquals("同状态不刷新切换时刻", now - 1, at)
    }

    @Test
    fun `debounced first-ever switch applies immediately`() {
        val now = 3_000_000L
        val (target, at) = SamplingSuppressor.debounced(
            now = now, suppressedNow = true, current = false, lastSwitchAt = 0L,
        )
        assertTrue("首次切换无历史，立即生效", target)
        assertEquals(now, at)
    }

    // ---- 恢复语义 ----

    @Test
    fun `recovery after window exit flips back after debounce`() {
        val now = 4_000_000L
        // 窗口进入（首次切换立即生效）。
        var (target, switchAt) = SamplingSuppressor.debounced(now, true, false, 0L)
        assertTrue(target)
        // 窗口退出：5min 内保持停采（防抖）。
        val hold = SamplingSuppressor.debounced(now + 60_000L, false, target, switchAt)
        assertTrue("退出窗口后防抖期内仍保持停采", hold.first)
        // 防抖窗过后恢复。
        val recover = SamplingSuppressor.debounced(
            now + SamplingSuppressor.DEBOUNCE_MS + 1L, false, target, switchAt,
        )
        assertFalse("退出后应恢复采样", recover.first)
        switchAt = recover.second
        assertTrue("恢复后记录切换时刻", switchAt > 0L)
    }
}
