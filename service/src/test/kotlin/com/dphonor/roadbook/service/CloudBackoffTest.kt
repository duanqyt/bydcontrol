package com.dphonor.roadbook.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * E5 code=29 退避状态机单测（2026-12-06）：
 *  - 29 触发 30min 退避（退避期 isBackedOff=true，30min 边界外解除）；
 *  - onlineStatus 变 true 解除；
 *  - BLE 重连/推送帧到达解除；
 *  - 未触发过 29 时恢复调用是 no-op。
 */
class CloudBackoffTest {

    private val base = 100_000_000L

    @Test
    fun noData_entersBackoffFor30Minutes() {
        val backoff = CloudBackoff()
        assertFalse("未触发过 29 不应退避", backoff.isBackedOff(base))

        backoff.onNoData(base)
        assertTrue("29 后必须进入退避", backoff.isBackedOff(base + 1))
        assertTrue("29 后 29min59s 仍在退避", backoff.isBackedOff(base + 29 * 60_000L + 59_999L))
        // 边界：恰好 30min → 退避结束。
        assertFalse("恰好 30min 退避结束", backoff.isBackedOff(base + CloudBackoff.BACKOFF_MS))
        assertEquals(30L * 60_000L, CloudBackoff.BACKOFF_MS)
    }

    @Test
    fun cloudOnlineClearsBackoff() {
        val backoff = CloudBackoff()
        backoff.onNoData(base)
        assertTrue(backoff.isBackedOff(base + 1000))

        // onlineStatus 变 true（车醒了）：解除。
        val changed = backoff.onCloudOnline(base + 2000)
        assertTrue("恢复应报告状态变化", changed)
        assertFalse("解除后不再退避", backoff.isBackedOff(base + 3000))
        // 再次 onNoData 重新进入退避。
        backoff.onNoData(base + 4000)
        assertTrue(backoff.isBackedOff(base + 5000))
    }

    @Test
    fun bleAwakeClearsBackoff() {
        val backoff = CloudBackoff()
        backoff.onNoData(base)
        assertTrue(backoff.isBackedOff(base + 1000))

        val changed = backoff.onBleAwake(base + 2000)
        assertTrue("BLE 重连/推送到达应报告状态变化", changed)
        assertFalse(backoff.isBackedOff(base + 3000))
    }

    @Test
    fun clearWhenNotBackedOff_isNoOp() {
        val backoff = CloudBackoff()
        // 从未触发 29：恢复调用不产生状态变化。
        assertFalse(backoff.onCloudOnline(base))
        assertFalse(backoff.onBleAwake(base))
        assertFalse(backoff.isBackedOff(base))
    }
}
