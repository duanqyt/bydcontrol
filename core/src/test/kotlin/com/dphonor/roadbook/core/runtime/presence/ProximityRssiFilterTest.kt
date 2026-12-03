package com.dphonor.roadbook.core.runtime.presence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [ProximityRssiFilter] 单测：回归外推、野值剔除、单步跳变拦截、净化值判定、默认参数值。
 *
 * 判定链与参数对齐规格书 §5.1 / §9.1。
 */
class ProximityRssiFilterTest {

    private fun warmupNear(rssi: Int = -60, count: Int = 12): ProximityRssiFilter {
        val f = ProximityRssiFilter()
        for (i in 0 until count) {
            f.feed(rssi, i.toLong() * 500L)
        }
        return f
    }

    @Test
    fun regressionExtrapolatesToNextSample() {
        // y = 2x + 5，样本 x=0..11，外推 x=12 → 29。
        val samples = (0..11).map { (2 * it + 5).toDouble() }
        assertEquals(29.0, regressionPredict(samples)!!, 1e-6)
    }

    @Test
    fun regressionPredictNeedsAtLeastTwoSamples() {
        assertNull(regressionPredict(emptyList()))
        assertNull(regressionPredict(listOf(1.0)))
    }

    @Test
    fun outlierIsDampedAndForceAcceptedAfterMaxReject() {
        val f = warmupNear()

        // 第一次野值：-78 与预测 -60 差 18dB > 8，落野值档 alpha=0.15 阻尼（自适应 alpha，
        // 提案痛点 1A：原 dampedAlpha 0.02 起步需 25s 恢复，改为 0.15 保持响应性）。
        val s1 = f.feed(-78, 6_000L)
        assertTrue(s1.outlier)
        assertFalse(s1.forced)
        assertEquals(-63, s1.judged)

        // 第二次野值：帧间差 0（-78 → -78）→ 稳档 0.35 加速适应；净化值显著下移。
        val s2 = f.feed(-78, 6_500L)
        assertTrue(s2.outlier)
        assertFalse(s2.forced)
        assertEquals(-68, s2.judged)

        // 第三次连续野值：强制接受 + 清窗，净化值直接落到 -78。
        val s3 = f.feed(-78, 7_000L)
        assertTrue(s3.outlier)
        assertTrue(s3.forced)
        assertEquals(-78, s3.judged)
    }

    @Test
    fun singleStepJumpIsBlockedAndKeepsPreviousJudged() {
        val f = warmupNear()

        // 相邻净化样本 -60 → -35 差 25dB > 20dB，拦截，沿用上一净化值。
        val s1 = f.feed(-35, 6_000L)
        assertTrue(s1.blocked)
        assertEquals(-60, s1.judged)

        // 拦截帧不污染回归窗/EMA；随后的正常 -60 不再被拦。
        val s2 = f.feed(-60, 6_500L)
        assertFalse(s2.blocked)
        assertEquals(-60, s2.judged)
    }

    @Test
    fun judgementUsesPurifiedJudgedNotRaw() {
        val f = warmupNear()

        // 原始 -75 已低于进入阈值（若用原始值会判“不靠近”）；
        // 野值档 alpha=0.15 阻尼后净化值 -62（-60 + 0.15×(-15)），判定必须保持 near。
        // （自适应 alpha 行为变更：原 dampedAlpha 0.02 起步时几乎不动为 -60，
        //   提案痛点 1A 明确要求 0.15 档保持响应性；-62 仍 ≥ enterDb(-70) 判 near。）
        val s = f.feed(-75, 6_000L)
        assertTrue(s.outlier)
        assertFalse(s.blocked)
        assertEquals(-75, s.raw)
        assertEquals(-62, s.judged)
        assertTrue("净化值 -62 达到进入阈值，判定应保持 near", s.near)
        assertNull(s.event)
    }

    @Test
    fun farConfirmWindowRequiresSustainedBelowExit() {
        val f = ProximityRssiFilter(ProximityRssiFilter.Config(farConfirmMs = 1_000L))

        assertEquals(ProximityRssiFilter.Event.APPROACH, f.applyJudgement(-60, 0L))
        // 进入离开确认窗（起点 100ms），但尚未持续满 1000ms → 不翻转。
        assertNull(f.applyJudgement(-85, 100L))
        assertNull(f.applyJudgement(-85, 1_000L))
        assertEquals(ProximityRssiFilter.Event.LEAVE, f.applyJudgement(-85, 1_100L))
        // 已切到 far，再次达到进入阈值会重新触发 APPROACH。
        assertEquals(ProximityRssiFilter.Event.APPROACH, f.applyJudgement(-60, 2_000L))
    }

    @Test
    fun pocketOffsetShiftsEnterThresholdOnly() {
        val f = ProximityRssiFilter()
        // 无偏移：-75 在死区（-80 < -75 < -70），维持 far，无事件。
        assertNull(f.applyJudgement(-75, 0L))
        // 偏移 8dB：进入阈值下移到 -78，-75 达到进入阈值 → APPROACH。
        assertEquals(
            ProximityRssiFilter.Event.APPROACH,
            f.applyJudgement(-75, 10L, pocketOffsetDb = 8),
        )
    }

    @Test
    fun pocketOffsetDoesNotShiftExitThreshold() {
        val f = ProximityRssiFilter(ProximityRssiFilter.Config(farConfirmMs = 0L))
        assertEquals(ProximityRssiFilter.Event.APPROACH, f.applyJudgement(-60, 0L))
        // 离开阈值不补偿（仍 -80）：-82 越过退出阈值，立即 LEAVE。
        assertEquals(
            ProximityRssiFilter.Event.LEAVE,
            f.applyJudgement(-82, 100L, pocketOffsetDb = 8),
        )
    }

    @Test
    fun defaultParameterValuesMatchSpecSection91() {
        val c = ProximityRssiFilter.Config()
        assertEquals(-70, c.enterDb)
        assertEquals(-80, c.exitDb)
        assertEquals(5_000L, c.farConfirmMs)
        assertEquals(0.2, c.emaAlpha, 1e-9)
        assertEquals(12, c.regWindow)
        assertEquals(8.0, c.outlierDb, 1e-9)
        assertEquals(20.0, c.stepJumpDb, 1e-9)
        assertEquals(3, c.maxReject)
        assertEquals(8, c.pocketMaxOffsetDb)
        assertEquals(3_000L, c.pocketGuardMs)
    }

    @Test
    fun setThresholdsUpdatesEnterExitOnly() {
        val f = ProximityRssiFilter()
        assertTrue(f.setThresholds(-60, -72))
        // 新进入阈值 -60：-65 不再算靠近（默认 -70 下会算）。
        assertFalse(f.feed(-65, 0L).near)
        assertEquals(ProximityRssiFilter.Event.APPROACH, f.applyJudgement(-60, 600L))
        // -75 落在新死区（-72 < -75 < -60），维持 near。
        assertNull(f.applyJudgement(-75, 1_000L))
        // 其余参数不变：离开确认窗仍是默认 5000ms。
        assertNull(f.applyJudgement(-80, 2_000L))
        assertEquals(ProximityRssiFilter.Event.LEAVE, f.applyJudgement(-80, 7_100L))
    }

    @Test
    fun setThresholdsRejectsNonHystereticPair() {
        val f = ProximityRssiFilter()
        assertFalse(f.setThresholds(-80, -70))
        assertFalse(f.setThresholds(-70, -70))
        // 非法值被忽略，仍按默认阈值判定：-75 在死区，不判 near。
        assertFalse(f.feed(-75, 0L).near)
    }

    @Test
    fun stepJumpEscapesAfterMaxRejectFrames() {
        val f = warmupNear(-55)
        // 真实跳变 -55 → -85（30dB > stepJumpDb 20）：前两帧拦截，第三帧强制接受。
        val s1 = f.feed(-85, 6_000L)
        assertTrue(s1.blocked)
        assertEquals(-55, s1.judged)
        val s2 = f.feed(-85, 6_500L)
        assertTrue(s2.blocked)
        val s3 = f.feed(-85, 7_000L)
        assertFalse(s3.blocked)
        assertTrue(s3.forced)
        assertEquals(-85, s3.judged)
    }

    @Test
    fun resetClearsFilterAndState() {
        val f = warmupNear()
        assertTrue(f.feed(-60, 6_000L).near)
        f.reset()
        // 复位后重新喂入，第一帧不产生事件、判定从 far 重新开始。
        val s = f.feed(-60, 7_000L)
        assertEquals(ProximityRssiFilter.Event.APPROACH, s.event)
        assertFalse(s.forced)
        assertFalse(s.blocked)
    }
}
