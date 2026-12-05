package com.dphonor.roadbook.core.runtime.presence

/**
 * ROADMAP A1（BLE-ALGO-PROPOSAL 后续）：四态在场判定隐马尔可夫模型（观测阶段）。
 *
 * 四态：[Zone.IN_CAR] / [Zone.NEAR] / [Zone.LEAVING] / [Zone.OUTSIDE]。
 * 每个 tick 输入一组观测（RSSI judged 值、运动证据、车速），按「预测 → 更新 → 归一化」
 * 的前向滤波推进状态概率，输出 argmax 状态及其置信度。
 *
 * 观测模型默认参数参考 BLE-ALGO-PROPOSAL-20261202 的参数表与既有 qinl 语料量级：
 *  - RSSI 分档阈值：[Companion.STRONG_DB] / [Companion.MID_DB] / [Companion.WEAK_DB]；
 *  - 发射概率：[Companion.EMISSION]（行=状态，列=RSSI 分档，行和=1）；
 *  - 转移概率：[Companion.TRANSITION]（行=from，列=to，行和=1，强对角=状态持续）；
 *  - 运动/车速证据乘子：[Companion.DRIVING_IN_CAR_BOOST] 等。
 * 全部常量公开，真机标定后可直接替换（无需改逻辑）。
 *
 * **观测阶段声明**：本模型输出只挂到 [com.dphonor.roadbook.core.runtime.GuardEngine.Tick]
 * 的 hmmZone / hmmConfidence 字段供诊断与标定回放，**判定决策仍由 PresenceState 输出驱动**，
 * 不动决策链，避免回归。真机标定通过后再切换决策来源。
 *
 * 无样本 tick（judged == Int.MIN_VALUE）不做转移预测也不做发射更新（纯转移会把信念
 * 漂向平稳分布，广播稀疏期 argmax 会翻转）：只应用运动/车速证据乘子并保持当前信念；
 * 运动/车速证据独立于 RSSI 通道，有样本/无样本都生效。另有单帧后验平滑（
 * [Companion.SMOOTH_ALPHA]）：单帧极端尖峰不能翻转 argmax，持续同向证据才能完成切换。
 */
class PresenceHmm {

    /** HMM 四态。 */
    enum class Zone { IN_CAR, NEAR, LEAVING, OUTSIDE }

    /** 每 tick 的观测输入。 */
    data class Observation(
        /** 净化 RSSI（dBm）；[Int.MIN_VALUE] = 本 tick 无样本（广播稀疏/停采）。 */
        val judged: Int,
        /** 运动证据：窗口内有步态事件。 */
        val walking: Boolean = false,
        /** 运动证据：下车运动 latch 处于激活期。 */
        val departure: Boolean = false,
        /** 车速（km/h）；null = 车速未知。 */
        val speedKmh: Int? = null,
    )

    /** 一次观测推进后的状态结论。 */
    data class Result(
        val zone: Zone,
        /** argmax 状态概率（0~1）。 */
        val confidence: Float,
        /** 全状态概率快照（诊断/标定用）。 */
        val probabilities: Map<Zone, Float>,
    )

    companion object {
        /** RSSI 分档阈值（dBm，可调）：judged ≥ STRONG 强近场；≥ MID 中距；≥ WEAK 弱；其余极弱。 */
        const val STRONG_DB = -60
        const val MID_DB = -75
        const val WEAK_DB = -85

        /** 状态固定顺序（概率数组下标；[TRANSITION] 行列、[EMISSION] 行序均按此）。 */
        val ZONES: List<Zone> = listOf(Zone.IN_CAR, Zone.NEAR, Zone.LEAVING, Zone.OUTSIDE)

        /**
         * 发射概率（行=状态，列=[强, 中, 弱, 极弱]；行和=1）。
         * 依据：车内/门边强信号占比高，离场段弱信号占比高（qinl guard.csv 语料量级）。
         */
        val EMISSION: Map<Zone, DoubleArray> = linkedMapOf(
            Zone.IN_CAR to doubleArrayOf(0.63, 0.28, 0.07, 0.02),
            Zone.NEAR to doubleArrayOf(0.58, 0.30, 0.10, 0.02),
            Zone.LEAVING to doubleArrayOf(0.10, 0.30, 0.40, 0.20),
            Zone.OUTSIDE to doubleArrayOf(0.02, 0.08, 0.30, 0.60),
        )

        /**
         * 转移概率（行=from，列=[IN_CAR, NEAR, LEAVING, OUTSIDE]；行和=1）。
         * 500ms tick 步长：强对角（状态持续）+ 温和的相邻态过渡 + 极小的跨态跳变。
         */
        val TRANSITION: Map<Zone, DoubleArray> = linkedMapOf(
            Zone.IN_CAR to doubleArrayOf(0.92, 0.06, 0.01, 0.01),
            Zone.NEAR to doubleArrayOf(0.10, 0.82, 0.06, 0.02),
            Zone.LEAVING to doubleArrayOf(0.04, 0.10, 0.72, 0.14),
            Zone.OUTSIDE to doubleArrayOf(0.01, 0.06, 0.10, 0.83),
        )

        // ---- 运动/车速证据乘子（对发射概率按状态缩放；车速已知且 >0 为行驶证据）----

        /** 行驶证据 → IN_CAR 强增强。 */
        const val DRIVING_IN_CAR_BOOST = 6.0
        /** 行驶证据 → OUTSIDE 强压制。 */
        const val DRIVING_OUTSIDE_DAMP = 0.10
        /** 下车 latch → LEAVING 增强。 */
        const val DEPARTURE_LEAVING_BOOST = 2.5
        /** 下车 latch → IN_CAR 压制。 */
        const val DEPARTURE_IN_CAR_DAMP = 0.30
        /** 步态 → LEAVING 轻增强。 */
        const val WALKING_LEAVING_BOOST = 1.3
        /** 步态 → IN_CAR 压制。 */
        const val WALKING_IN_CAR_DAMP = 0.50

        /** 均匀先验（复位/归一化失效兜底）。 */
        private const val UNIFORM = 0.25

        /**
         * 单帧后验平滑系数（0~1）：new = smooth·当前 + (1-smooth)·本帧后验。
         * 越小越保守——单帧野值影响被压平，持续同向证据（多帧同档）仍能完成状态切换。
         */
        const val SMOOTH_ALPHA = 0.30
    }

    private var probs = DoubleArray(ZONES.size) { 0.25 }

    /** 当前概率快照（诊断用）。 */
    fun probabilities(): Map<Zone, Float> =
        ZONES.indices.associate { ZONES[it] to probs[it].toFloat() }

    /**
     * 推进一步：
     *  - 有样本：转移预测 → 发射 × 运动乘子 → 归一化 → 与当前信念按 [SMOOTH_ALPHA] 平滑
 *    （单帧野值不翻转 argmax，持续同向证据多帧后仍能切换）；
     *  - 无样本：不预测不发射（纯转移会把信念漂向平稳分布），只应用运动乘子并保持信念。
     *
     * @return argmax 状态与置信度；判定链不消费本结果（观测阶段）。
     */
    fun observe(obs: Observation): Result {
        val n = ZONES.size
        val hasSample = obs.judged != Int.MIN_VALUE && obs.judged in -127..0
        if (!hasSample) {
            // 广播稀疏/停采：保持信念，只让运动/车速证据缓慢生效（无转移、无发射）。
            val motionOnly = DoubleArray(n) { probs[it] * motionMultiplier(ZONES[it], obs) }
            val sum = motionOnly.sum()
            probs = if (sum > 1e-12) DoubleArray(n) { motionOnly[it] / sum }
            else DoubleArray(n) { 0.25 }
            val best = probs.indices.maxByOrNull { probs[it] } ?: 0
            return Result(ZONES[best], probs[best].toFloat(), probabilities())
        }
        // 1) 预测步（转移）。
        val predicted = DoubleArray(n)
        for (from in 0 until n) {
            val row = TRANSITION[ZONES[from]] ?: continue
            for (to in 0 until n) {
                predicted[to] += probs[from] * row[to]
            }
        }
        // 2) 更新步（发射 × 运动乘子）。
        for (s in 0 until n) {
            val row = EMISSION[ZONES[s]] ?: DoubleArray(4) { 0.25 }
            predicted[s] *= row[bandOf(obs.judged)] * motionMultiplier(ZONES[s], obs)
        }
        // 3) 归一化。
        val sum = predicted.sum()
        val posterior = if (sum > 1e-12) DoubleArray(n) { predicted[it] / sum }
        else DoubleArray(n) { 0.25 }
        // 4) 单帧平滑：抑制单帧野值翻转，持续同向证据多帧后仍能完成切换。
        probs = DoubleArray(n) { SMOOTH_ALPHA * probs[it] + (1 - SMOOTH_ALPHA) * posterior[it] }
        val best = probs.indices.maxByOrNull { probs[it] } ?: 0
        return Result(ZONES[best], probs[best].toFloat(), probabilities())
    }

    /** 复位到均匀先验（服务 reset 时调用）。 */
    fun reset() {
        probs = DoubleArray(ZONES.size) { 0.25 }
    }

    private fun bandOf(judged: Int): Int = when {
        judged >= STRONG_DB -> 0
        judged >= MID_DB -> 1
        judged >= WEAK_DB -> 2
        else -> 3
    }

    private fun motionMultiplier(z: Zone, obs: Observation): Double {
        var m = 1.0
        val driving = obs.speedKmh != null && obs.speedKmh > 0
        if (driving) {
            if (z == Zone.IN_CAR) m *= DRIVING_IN_CAR_BOOST
            if (z == Zone.OUTSIDE) m *= DRIVING_OUTSIDE_DAMP
        }
        if (obs.departure) {
            if (z == Zone.LEAVING) m *= DEPARTURE_LEAVING_BOOST
            if (z == Zone.IN_CAR) m *= DEPARTURE_IN_CAR_DAMP
        }
        if (obs.walking) {
            if (z == Zone.LEAVING) m *= WALKING_LEAVING_BOOST
            if (z == Zone.IN_CAR) m *= WALKING_IN_CAR_DAMP
        }
        return m
    }
}
