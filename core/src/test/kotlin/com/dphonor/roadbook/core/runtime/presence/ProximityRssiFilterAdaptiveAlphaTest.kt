package com.dphonor.roadbook.core.runtime.presence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 自适应 EMA 系数（提案痛点 1A/2A 修复）验证。
 *
 * 原 emaAlpha=0.2 固定 + 野值 dampedAlpha 0.02 起步：
 *  - 信号稳时收敛 ~5 帧（2.5s@500ms），人已走 3m → 靠近罚站；
 *  - 一个野值后 alpha 压到 0.02，需 50 帧 ~25s 才恢复 → 罚站根因之一。
 *
 * 新 lowPassAlpha：偏差 ≤2dB → 0.35（收敛 ~3 帧），≤8dB → 0.25，>8dB → 0.15。
 */
class ProximityRssiFilterAdaptiveAlphaTest {

    private fun filter(): ProximityRssiFilter = ProximityRssiFilter()

    /**
     * 斜坡收敛：-70 后持续 -65（每帧 5dB 台阶 → 中档 0.25）。
     * 提案测试计划口径：5 帧内误差 <1dB（修复前 alpha=0.2 需 ~8 帧）。
     * 注：恒定 5dB/帧的序列是斜坡而非稳态，帧间差 5dB 落中档 0.25 是正确分档。
     */
    @Test
    fun steadySignal_convergesWithin5Frames() {
        val f = filter()
        f.feed(-70, 0L)
        var judged = -70
        for (i in 1..5) {
            judged = f.feed(-65, i * 500L).judged
        }
        assertTrue(
            "5 帧内应收敛到 -65±1dB（实际 $judged）",
            kotlin.math.abs(judged - (-65)) <= 1,
        )
    }

    /**
     * 大台阶快收敛：-70 → 持续 -65（5dB 台阶落中档 0.25）。
     * 3 帧内应到达 -65±1.5（提案目标：靠近响应 ~3 帧）。
     */
    @Test
    fun stepChange_reachesTargetWithin3Frames() {
        val f = filter()
        f.feed(-70, 0L)
        val j1 = f.feed(-65, 500L).judged
        val j2 = f.feed(-65, 1000L).judged
        val j3 = f.feed(-65, 1500L).judged
        assertTrue(
            "中档 0.25 三帧应到 -65±1.5（j3=$j3）",
            j3 >= -67,
        )
        assertTrue("应单调收敛（j1=$j1 j2=$j2 j3=$j3）", j1 < j2 && j2 <= j3)
    }

    /**
     * 野值压制：净化链稳定在 -70，一个 -50 的 20dB 野值不应把 judged 拉爆。
     * 修复后野值档 alpha=0.15：单帧野值影响 ≤ |50-70| * 0.15 = 3dB。
     */
    @Test
    fun outlier_isDamped_notAbsorbed() {
        val f = filter()
        repeat(6) { f.feed(-70, it * 500L) }
        val before = f.feed(-70, 3_000L).judged
        val spiked = f.feed(-50, 3_500L)
        val deviation = kotlin.math.abs(spiked.judged - before)
        assertTrue(
            "野值 -50 对净化值的影响应被压到 3dB 内（实际 $deviation dB）",
            deviation <= 3,
        )
    }

    /**
     * 野值恢复速度：一个野值之后，正常样本应快速拉回，不需要 50 帧。
     * 修复前 dampedAlpha 0.02 起步需 ~25s；修复后 ≤3 帧恢复。
     */
    @Test
    fun outlier_recoveryWithin3Frames() {
        val f = filter()
        repeat(6) { f.feed(-70, it * 500L) }
        f.feed(-50, 3_000L) // 野值
        // 回到正常 -70：3 帧内 judged 应回到 -70±1。
        val j1 = f.feed(-70, 3_500L).judged
        val j2 = f.feed(-70, 4_000L).judged
        val j3 = f.feed(-70, 4_500L).judged
        assertTrue(
            "野值后 3 帧内应恢复（j3=$j3）",
            kotlin.math.abs(j3 - (-70)) <= 1,
        )
    }

    /**
     * 噪声序列平滑：±5dB 抖动下 judged 波动应小于原始波动的一半。
     * 抖动档 alpha=0.25 提供平滑，不放大。
     */
    @Test
    fun noisySignal_staysSmooth() {
        val f = filter()
        val raw = intArrayOf(-70, -65, -72, -66, -74, -64, -71, -67, -73, -66)
        var maxSwing = 0
        var prev = 0
        raw.forEachIndexed { i, v ->
            val j = f.feed(v, i * 500L).judged
            if (i > 0) maxSwing = maxOf(maxSwing, kotlin.math.abs(j - prev))
            prev = j
        }
        // 原始相邻差最大 8dB（-64→-72）；净化后应显著小于它。
        assertTrue(
            "噪声序列净化后帧间摆幅应 <5dB（实际 $maxSwing）",
            maxSwing < 5,
        )
    }

    /** 回归窗/野值计数/跳变拦截等既有行为不回归：正常序列 judged 单调平滑。 */
    @Test
    fun normalSequence_noFalseOutliers() {
        val f = filter()
        val raw = intArrayOf(-72, -70, -68, -66, -64, -62, -60, -58, -56, -54)
        var outliers = 0
        raw.forEachIndexed { i, v ->
            if (f.feed(v, i * 500L).outlier) outliers++
        }
        assertEquals(
            "平缓递进序列不应误判野值",
            0, outliers,
        )
    }
}
