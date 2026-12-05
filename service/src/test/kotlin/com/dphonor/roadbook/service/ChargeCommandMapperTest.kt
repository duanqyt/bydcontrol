package com.dphonor.roadbook.service

import com.dphonor.roadbook.data.charge.ChargePrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ROADMAP F11：充电管理单测（阈值通知判断 + 云控开关默认关）。
 */
class ChargeCommandMapperTest {

    private val now = 1_764_000_000_000L

    // ---- 阈值通知判断 ----

    @Test
    fun `notify when charging and battery reaches threshold`() {
        assertTrue(
            ChargePrefs.shouldNotify(
                enabled = true,
                thresholdPercent = 80,
                batteryPercent = 82,
                charging = true,
                lastNotifiedAt = 0L,
                nowAt = now,
            ),
        )
    }

    @Test
    fun `no notify when disabled`() {
        assertFalse(
            ChargePrefs.shouldNotify(
                enabled = false,
                thresholdPercent = 80,
                batteryPercent = 95,
                charging = true,
                lastNotifiedAt = 0L,
                nowAt = now,
            ),
        )
    }

    @Test
    fun `no notify when below threshold`() {
        assertFalse(
            ChargePrefs.shouldNotify(
                enabled = true,
                thresholdPercent = 80,
                batteryPercent = 79,
                charging = true,
                lastNotifiedAt = 0L,
                nowAt = now,
            ),
        )
    }

    @Test
    fun `no notify when not charging`() {
        assertFalse(
            ChargePrefs.shouldNotify(
                enabled = true,
                thresholdPercent = 80,
                batteryPercent = 95,
                charging = false,
                lastNotifiedAt = 0L,
                nowAt = now,
            ),
        )
    }

    @Test
    fun `no notify when charging unknown`() {
        assertFalse(
            ChargePrefs.shouldNotify(
                enabled = true,
                thresholdPercent = 80,
                batteryPercent = 95,
                charging = null,
                lastNotifiedAt = 0L,
                nowAt = now,
            ),
        )
    }

    @Test
    fun `no notify when battery unknown`() {
        assertFalse(
            ChargePrefs.shouldNotify(
                enabled = true,
                thresholdPercent = 80,
                batteryPercent = null,
                charging = true,
                lastNotifiedAt = 0L,
                nowAt = now,
            ),
        )
    }

    @Test
    fun `same day dedupe blocks repeat notify`() {
        // 用真实日历锚点：today 10:00 → now（同一天 11:00），跨过 0 点边界风险可控。
        val cal = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 10)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val morning = cal.timeInMillis
        val later = morning + 60L * 60L * 1000L // 同一天 +1h
        assertFalse(
            ChargePrefs.shouldNotify(
                enabled = true,
                thresholdPercent = 80,
                batteryPercent = 95,
                charging = true,
                lastNotifiedAt = morning,
                nowAt = later,
            ),
        )
    }

    @Test
    fun `cross day allows notify again`() {
        val cal = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 10)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val yesterdayMorning = cal.timeInMillis - 24L * 60L * 60L * 1000L // 昨天 10:00
        val todayMorning = cal.timeInMillis + 60L * 60L * 1000L // 今天 11:00
        assertTrue(
            ChargePrefs.shouldNotify(
                enabled = true,
                thresholdPercent = 80,
                batteryPercent = 95,
                charging = true,
                lastNotifiedAt = yesterdayMorning,
                nowAt = todayMorning,
            ),
        )
    }

    @Test
    fun `boundary exactly threshold notifies`() {
        assertTrue(
            ChargePrefs.shouldNotify(
                enabled = true,
                thresholdPercent = 80,
                batteryPercent = 80,
                charging = true,
                lastNotifiedAt = 0L,
                nowAt = now,
            ),
        )
    }

    // ---- 云控映射默认关 ----

    @Test
    fun `cloud command null when control disabled by default`() {
        assertNull(ChargeCommandMapper.cloudCommandType(startCharge = true, controlEnabled = false))
        assertNull(ChargeCommandMapper.cloudCommandType(startCharge = false, controlEnabled = false))
    }

    @Test
    fun `cloud command mapped when explicitly enabled`() {
        assertEquals(
            ChargeCommandMapper.CMD_START_CHARGE,
            ChargeCommandMapper.cloudCommandType(startCharge = true, controlEnabled = true),
        )
        assertEquals(
            ChargeCommandMapper.CMD_STOP_CHARGE,
            ChargeCommandMapper.cloudCommandType(startCharge = false, controlEnabled = true),
        )
    }

    @Test
    fun `default constant matches vpd remote power pattern`() {
        // 与 VPDREMOTEPOWER 的 ENGINE_STOP_ENABLED_DEFAULT 同口径：默认关。
        assertEquals(false, ChargePrefs.CLOUD_CONTROL_ENABLED_DEFAULT)
        assertEquals(false, com.dphonor.roadbook.protocol.real.CloudControlChannel.ENGINE_STOP_ENABLED_DEFAULT)
    }
}
