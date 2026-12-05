package com.dphonor.roadbook.core.runtime.presence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ROADMAP A1：[PresenceHmm] 四态在场判定单测（观测阶段）。
 *
 * 覆盖 4 类场景：
 *  1. 稳态收敛：持续同档 RSSI 下概率收敛到对应状态且置信度上升；
 *  2. 靠近转移：弱信号 → 强信号 → OUTSIDE/LEAVING 迁移到 NEAR；
 *  3. 离场转移：强信号 → 弱信号 → NEAR/IN_CAR 迁移到 OUTSIDE；
 *  4. 野值鲁棒：单帧极端尖峰不把 argmax 拉翻（转移矩阵对角占优 + 单帧发射权重有限）。
 */
class PresenceHmmTest {

    private fun hmm(): PresenceHmm = PresenceHmm()

    /** 连续观测 n 次（同一输入）。 */
    private fun repeat(h: PresenceHmm, obs: PresenceHmm.Observation, n: Int): PresenceHmm.Result {
        var r = h.observe(obs)
        repeat(n - 1) { r = h.observe(obs) }
        return r
    }

    @Test
    fun steadyStrongSignal_convergesToNearOrInCar() {
        val h = hmm()
        // 门边强信号（-58）：稳态应收敛到 NEAR（或 IN_CAR），置信度 > 0.6。
        val r = repeat(h, PresenceHmm.Observation(judged = -58), 30)
        assertTrue(
            "强信号稳态应收敛到近场/车内：${r.zone}",
            r.zone == PresenceHmm.Zone.NEAR || r.zone == PresenceHmm.Zone.IN_CAR,
        )
        assertTrue("稳态置信度应足够高：${r.confidence}", r.confidence > 0.6f)
    }

    @Test
    fun steadyWeakSignal_convergesToOutside() {
        val h = hmm()
        val r = repeat(h, PresenceHmm.Observation(judged = -92), 40)
        assertEquals("极弱信号稳态应收敛到 OUTSIDE", PresenceHmm.Zone.OUTSIDE, r.zone)
        assertTrue("稳态置信度应足够高：${r.confidence}", r.confidence > 0.6f)
    }

    @Test
    fun approachTransition_outsideToNear() {
        val h = hmm()
        // 先站稳在车外。
        repeat(h, PresenceHmm.Observation(judged = -92), 40)
        // 逐步走近到门边强信号：argmax 应回到 NEAR（或 IN_CAR）。
        var r = h.observe(PresenceHmm.Observation(judged = -78))
        r = repeat(h, PresenceHmm.Observation(judged = -58), 12)
        assertTrue(
            "靠近转移应回到 NEAR/IN_CAR：${r.zone}",
            r.zone == PresenceHmm.Zone.NEAR || r.zone == PresenceHmm.Zone.IN_CAR,
        )
    }

    @Test
    fun leavingTransition_withDepartureLatch() {
        val h = hmm()
        // 从车内强信号起步。
        repeat(h, PresenceHmm.Observation(judged = -55), 30)
        // 中距信号 + 下车 latch：LEAVING 概率应被显著抬升。
        var r = h.observe(PresenceHmm.Observation(judged = -78, departure = true))
        r = repeat(h, PresenceHmm.Observation(judged = -80, departure = true), 6)
        assertTrue(
            "下车 latch + 中距信号应先落 LEAVING 再转 OUTSIDE；当前 ${r.zone}",
            r.zone == PresenceHmm.Zone.LEAVING || r.zone == PresenceHmm.Zone.OUTSIDE,
        )
    }

    @Test
    fun outlierFrame_doesNotFlipArgmax() {
        val h = hmm()
        // 稳在车外。
        repeat(h, PresenceHmm.Observation(judged = -92), 40)
        // 单帧 +60dB 极端尖峰（车外不可能的强信号野值）。
        val afterSpike = h.observe(PresenceHmm.Observation(judged = -55))
        assertTrue(
            "单帧野值不应把 argmax 从 OUTSIDE 拉翻：${afterSpike.zone}",
            afterSpike.zone == PresenceHmm.Zone.OUTSIDE || afterSpike.zone == PresenceHmm.Zone.LEAVING,
        )
        // 下帧回到 -92：立即恢复 OUTSIDE。
        val recovered = h.observe(PresenceHmm.Observation(judged = -92))
        assertEquals("野值过后应恢复稳态", PresenceHmm.Zone.OUTSIDE, recovered.zone)
    }

    @Test
    fun noSampleTick_keepsPredictedState() {
        val h = hmm()
        repeat(h, PresenceHmm.Observation(judged = -92), 40)
        // 广播稀疏期（无样本 tick）：只做转移预测，argmax 不应翻转成近场。
        val r = repeat(h, PresenceHmm.Observation(judged = Int.MIN_VALUE), 20)
        assertEquals(
            "无样本期 argmax 应保持在 OUTSIDE（转移矩阵强对角）",
            PresenceHmm.Zone.OUTSIDE,
            r.zone,
        )
    }

    @Test
    fun drivingEvidence_keepsStateInsideAndSuppressesOutside() {
        val h = hmm()
        // 行驶证据 + 中距信号：不应被判到 OUTSIDE（行车中人在车内）。
        repeat(h, PresenceHmm.Observation(judged = -70, speedKmh = 40), 20)
        val r = h.observe(PresenceHmm.Observation(judged = -84, speedKmh = 40))
        assertTrue(
            "行驶证据应压制 OUTSIDE：${r.zone}",
            r.zone != PresenceHmm.Zone.OUTSIDE,
        )
    }

    @Test
    fun probabilitiesNormalize_alwaysSumToOne() {
        val h = hmm()
        h.observe(PresenceHmm.Observation(judged = -58))
        h.observe(PresenceHmm.Observation(judged = -92))
        h.observe(PresenceHmm.Observation(judged = Int.MIN_VALUE))
        val sum = h.probabilities().values.sum()
        assertTrue("概率应归一化：$sum", sum > 0.98f && sum < 1.02f)
    }
}
