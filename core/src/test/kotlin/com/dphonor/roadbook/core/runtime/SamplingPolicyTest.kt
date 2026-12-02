package com.dphonor.roadbook.core.runtime

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [decide] 采样策略单测（Wave 2）。
 * 覆盖四条规则、优先级与 ACTIVE 兜底。
 */
class SamplingPolicyTest {

    private fun input(
        tempAway: Boolean = false,
        manualPaused: Boolean = false,
        charging: Boolean = false,
        chargingPause: Boolean = false,
        screenOn: Boolean = true,
        connected: Boolean = true,
    ): SamplingInput = SamplingInput(
        tempAway = tempAway,
        manualPaused = manualPaused,
        charging = charging,
        chargingPause = chargingPause,
        screenOn = screenOn,
        connected = connected,
    )

    @Test
    fun tempAway_usesSparseScanToKeepApproachUnlock() {
        val d = decide(input(tempAway = true))
        assertEquals(SamplingMode.SPARSE, d.mode)
        assertEquals("临时下车·稀疏扫描", d.reason)
    }

    @Test
    fun manualPaused_pauses() {
        val d = decide(input(manualPaused = true))
        assertEquals(SamplingMode.PAUSED, d.mode)
        assertEquals("手动停采", d.reason)
    }

    @Test
    fun chargingWithPauseSwitch_pauses() {
        val d = decide(input(charging = true, chargingPause = true))
        assertEquals(SamplingMode.PAUSED, d.mode)
        assertEquals("充电停采", d.reason)
    }

    @Test
    fun chargingWithoutPauseSwitch_doesNotPause() {
        val d = decide(input(charging = true, chargingPause = false))
        assertEquals(SamplingMode.ACTIVE, d.mode)
        assertEquals("", d.reason)
    }

    @Test
    fun screenOffAndDisconnected_sparse() {
        val d = decide(input(screenOn = false, connected = false))
        assertEquals(SamplingMode.SPARSE, d.mode)
        assertEquals("息屏稀疏扫描", d.reason)
    }

    @Test
    fun screenOffButConnected_active() {
        val d = decide(input(screenOn = false, connected = true))
        assertEquals(SamplingMode.ACTIVE, d.mode)
        assertEquals("", d.reason)
    }

    @Test
    fun screenOnAndDisconnected_active() {
        val d = decide(input(screenOn = true, connected = false))
        assertEquals(SamplingMode.ACTIVE, d.mode)
        assertEquals("", d.reason)
    }

    @Test
    fun allNormal_active() {
        val d = decide(input())
        assertEquals(SamplingMode.ACTIVE, d.mode)
        assertEquals("", d.reason)
    }

    @Test
    fun manualPause_precedesTempAwayAndCharging() {
        val d = decide(
            input(
                tempAway = true,
                manualPaused = true,
                charging = true,
                chargingPause = true,
                screenOn = false,
                connected = false,
            ),
        )
        assertEquals(SamplingMode.PAUSED, d.mode)
        assertEquals("手动停采", d.reason)
    }

    @Test
    fun chargingPause_precedesTempAway() {
        val d = decide(
            input(
                tempAway = true,
                charging = true,
                chargingPause = true,
            ),
        )
        assertEquals(SamplingMode.PAUSED, d.mode)
        assertEquals("充电停采", d.reason)
    }

    @Test
    fun manualPause_precedesChargingAndSparse() {
        val d = decide(
            input(
                manualPaused = true,
                charging = true,
                chargingPause = true,
                screenOn = false,
                connected = false,
            ),
        )
        assertEquals(SamplingMode.PAUSED, d.mode)
        assertEquals("手动停采", d.reason)
    }

    @Test
    fun chargingPause_precedesSparse() {
        val d = decide(
            input(
                charging = true,
                chargingPause = true,
                screenOn = false,
                connected = false,
            ),
        )
        assertEquals(SamplingMode.PAUSED, d.mode)
        assertEquals("充电停采", d.reason)
    }
}
