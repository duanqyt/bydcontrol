package com.dphonor.roadbook.core.runtime.presence

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * RSSI 净化链（ProximityRssiFilter），对齐 qinl 的六层结构。
 *
 * 判定链（规格书 §5.1）：
 *  1. 500ms 采样（由调用方按固定节拍喂入，本类不负责计时）；
 *  2. 回归外推：用最近 [Config.regWindow] 个样本做最小二乘线性回归，
 *     外推预测“当前时刻”的 RSSI，补偿扫描采集延迟；
 *  3. 野值剔除：|实测 - 预测| > [Config.outlierDb] 判为野值，用降 alpha 阻尼；
 *     连续 [Config.maxReject] 次野值 → 强制接受当前值并清空回归窗；
 *  4. 单步跳变拦截：相邻净化样本差 > [Config.stepJumpDb] → 拦截，沿用上一净化值；
 *  5. EMA（[Config.emaAlpha]）→ 净化值（唯一用于判定的数）；
 *  6. 阈值 + 持续确认窗：净化值越过 [Config.enterDb] / [Config.exitDb]，
 *     离开需持续 [Config.farConfirmMs] 才翻转状态。
 *
 * 关键约束（规格书 §5.1 / 任务 P0-2）：**走近/离开判定只认净化值，不用原始 RSSI**。
 * 本类所有阈值判定都基于 [Sample.judged]（EMA 净化值），原始 [Sample.raw] 仅用于
 * 回归预测、野值判定与跳变拦截，不参与 near/far 判定。
 *
 * 口袋遮挡补偿按规格书 §5.2 只作用在“进入阈值”（解锁方向），离开阈值不动：
 * [feed] 的 [pocketOffsetDb] 把进入阈值下移，锁车侧（离开）阈值不受影响。
 *
 * 默认参数来源：规格书 §9.1 关键默认参数速查。
 */
class ProximityRssiFilter(
    config: Config = Config(),
) {

    /** 当前生效参数：阈值可运行时更新（[setThresholds]），其余参数初始化后不变。 */
    private var config: Config = config

    /** 净化链默认参数。全部可配置，默认值来源：规格书 §9.1。 */
    data class Config(
        /** 进入阈值 dBm（§9.1：enter=-70）。 */
        val enterDb: Int = -70,
        /** 离开阈值 dBm（§9.1：exit=-80）。 */
        val exitDb: Int = -80,
        /** 离开确认窗 ms（§9.1：farConfirmMs=5000）；0=单帧即锁。 */
        val farConfirmMs: Long = 5_000L,
        /** EMA 平滑系数（§9.1：emaAlpha=0.2）。 */
        val emaAlpha: Double = 0.2,
        /** 回归窗样本数（§9.1：regWindow=12）。 */
        val regWindow: Int = 12,
        /** 野值判定阈值 dB（§9.1：outlierDb=8）。 */
        val outlierDb: Double = 8.0,
        /** 单步跳变拦截阈值 dB（§9.1：stepJumpDb=20）。 */
        val stepJumpDb: Double = 20.0,
        /** 连续野值强制接受次数（§9.1：maxReject=3）。 */
        val maxReject: Int = 3,
        /** 口袋遮挡补偿上限 dB（§9.1：pocket.maxOffsetDb=8）。 */
        val pocketMaxOffsetDb: Int = 8,
        /** 口袋翻转静默窗 ms（§9.1：pocket.guardMs=3000）。 */
        val pocketGuardMs: Long = 3_000L,
    ) {
        init {
            // 滞回方向硬校验：enter 必须强于 exit，否则永远无法触发或频繁抖动。
            require(enterDb > exitDb) { "enterDb($enterDb) 必须大于 exitDb($exitDb)" }
            require(regWindow >= 2) { "regWindow($regWindow) 至少为 2，否则无法回归外推" }
            require(maxReject >= 1) { "maxReject($maxReject) 至少为 1" }
            require(emaAlpha in 0.0..1.0) { "emaAlpha($emaAlpha) 必须在 [0,1]" }
        }
    }

    /** 判定事件。 */
    enum class Event { APPROACH, LEAVE }

    /** 一次采样的净化结果。 */
    data class Sample(
        /** 原始 RSSI（dBm），仅用于回归/野值/跳变，不用于 near/far 判定。 */
        val raw: Int,
        /** 净化值（EMA 输出），唯一用于判定的数。 */
        val judged: Int,
        /** 本帧是否被回归预测判为野值。 */
        val outlier: Boolean,
        /** 本帧是否被单步跳变拦截（沿用上一净化值）。 */
        val blocked: Boolean,
        /** 本帧是否触发“连续 maxReject 次野值强制接受”。 */
        val forced: Boolean,
        /** 判定状态：true=靠近中（净化值≥进入阈值）。 */
        val near: Boolean,
        /** 判定状态：true=远离（已离开）。 */
        val far: Boolean,
        /** 本帧产生的状态翻转事件；无翻转为 null。 */
        val event: Event?,
    )

    /** 回归窗：最近 [Config.regWindow] 个已接受样本，用于线性外推。 */
    private val window = ArrayDeque<Double>()

    /** EMA 状态；null 表示尚无有效样本。 */
    private var ema: Double? = null

    /** 连续野值计数。 */
    private var rejects = 0

    /** 上一已接受的净化候选值（原始值经野值判定后的值），用于单步跳变拦截。 */
    private var lastCandidate: Double? = null

    /** 连续被单步跳变拦截的帧数；达到 [Config.maxReject] 视为真实跳变并强制接受。 */
    private var blockedFrames = 0

    /** 当前判定状态：true=靠近中，false=远离。 */
    private var near = false

    /** 离开确认窗起点（ms）；null=未开始确认。 */
    private var farSince: Long? = null

    /** 喂入一个 500ms 采样，返回净化结果。 */
    fun feed(raw: Int, now: Long, pocketOffsetDb: Int = 0): Sample {
        val candidate = raw.toDouble()

        // 1) 回归外推：用当前窗预测“当前时刻”值，补偿采集延迟。
        val pred = predictCurrent()
        // 2) 野值剔除：实测与预测偏差超阈值 → 野值。
        val outlier = pred != null && abs(candidate - pred) > config.outlierDb

        // 3) 单步跳变拦截：相邻净化样本差 > stepJumpDb → 拦，沿用上一净化值。
        //    连续 maxReject 帧仍跳变时视为真实跳变（重连/遮挡恢复），重建窗口并接受，
        //    避免 judged 永久卡在旧值。
        val prev = lastCandidate
        if (prev != null && abs(candidate - prev) > config.stepJumpDb) {
            blockedFrames += 1
            if (blockedFrames < config.maxReject) {
                return Sample(
                    raw = raw,
                    judged = ema?.roundToInt() ?: raw,
                    outlier = outlier,
                    blocked = true,
                    forced = false,
                    near = near,
                    far = !near,
                    event = null,
                )
            }
            window.clear()
            ema = candidate
            lastCandidate = candidate
            blockedFrames = 0
            rejects = 0
            val judged = candidate.roundToInt()
            val event = applyJudgement(judged, now, pocketOffsetDb)
            return Sample(
                raw = raw,
                judged = judged,
                outlier = outlier,
                blocked = false,
                forced = true,
                near = near,
                far = !near,
                event = event,
            )
        }
        blockedFrames = 0

        // 4) 自适应 alpha（提案痛点 1A/2A 修复）：
        //    分档依据 = 帧间变化量（|candidate − 上一接受样本|）：
        //    - ≤2dB（信号稳）→ 0.35，收敛快，靠近响应 ~3 帧；
        //    - ≤8dB（一般抖动/台阶）→ 0.25；
        //    - >8dB（野值/遮挡台阶）→ 0.15，压制野值但保持响应性。
        //    野值帧天然落 >8dB 档，与正常帧共用同一函数（原 dampedAlpha 0.02 起步
        //    需 50 帧 ~25s 才恢复，是罚站的另一重根因，已废弃）。
        //    注：不用回归预测偏差分档——回归外推会过冲趋势线，把稳态误判成抖动。
        val force = outlier && (rejects + 1) >= config.maxReject
        rejects = if (outlier) rejects + 1 else 0
        val stepDb = lastCandidate?.let { abs(candidate - it) } ?: 0.0
        val alpha = lowPassAlpha(stepDb)

        if (force) {
            window.clear()
            ema = candidate
            lastCandidate = candidate
            rejects = 0
        } else {
            val base = ema ?: candidate
            ema = base + alpha * (candidate - base)
            // 野值剔除：野值不污染回归窗，保持预测基于干净历史。
            if (!outlier) {
                window.addLast(candidate)
                while (window.size > config.regWindow) {
                    window.removeFirst()
                }
            }
            lastCandidate = candidate
        }

        // 5) EMA → 净化值。
        val judged = ema!!.roundToInt()

        // 6) 阈值 + 持续确认窗：只用净化值判定。
        val event = applyJudgement(judged, now, pocketOffsetDb)
        return Sample(
            raw = raw,
            judged = judged,
            outlier = outlier,
            blocked = false,
            forced = force,
            near = near,
            far = !near,
            event = event,
        )
    }

    /**
     * 用净化值推进 near/far 滞回状态。**只接收净化值 [judged]**，绝不接触原始 RSSI。
     *
     * @return 本帧产生的状态翻转事件；无翻转为 null。
     */
    internal fun applyJudgement(judged: Int, now: Long, pocketOffsetDb: Int = 0): Event? {
        // 口袋遮挡补偿仅放宽进入阈值（解锁方向），离开阈值不补偿（规格书 §5.2）。
        val effectiveEnter = config.enterDb - pocketOffsetDb
        val effectiveExit = config.exitDb
        var event: Event? = null

        if (judged >= effectiveEnter) {
            // 净化值达到进入阈值 → 靠近中。
            if (!near) event = Event.APPROACH
            near = true
            farSince = null
        } else if (judged <= effectiveExit) {
            // 净化值低于离开阈值 → 进入离开确认窗。
            if (near) {
                if (farSince == null) farSince = now
                val since = farSince!!
                if (config.farConfirmMs == 0L || now - since >= config.farConfirmMs) {
                    near = false
                    farSince = null
                    event = Event.LEAVE
                }
            } else {
                farSince = null
            }
        } else {
            // 死区（exit < judged < enter）：维持当前状态，取消未完成的离开确认。
            if (near) farSince = null
        }
        return event
    }

    /** 复位净化链与判定状态（口袋翻转重建净化窗时调用）。 */
    fun reset() {
        window.clear()
        ema = null
        rejects = 0
        lastCandidate = null
        blockedFrames = 0
        near = false
        farSince = null
    }

    /**
     * 更新进入/离开阈值（只改 [Config.enterDb] / [Config.exitDb]，其余参数不动）。
     *
     * 合法性校验：enter 必须强于 exit（enter > exit），否则保持原值不变。
     * 阈值变化不重置净化状态，下一帧采样按新阈值判定。
     *
     * @return true=已应用；false=非法被忽略
     */
    fun setThresholds(enterDb: Int, exitDb: Int): Boolean {
        if (enterDb <= exitDb) return false
        config = config.copy(enterDb = enterDb, exitDb = exitDb)
        return true
    }

    private fun predictCurrent(): Double? = regressionPredict(window.toList())

    /**
     * 本帧相对预测的偏差（dB）。
     *
     * 有回归预测时用 |candidate - pred|；样本不足（<2）或首帧时用
     * |candidate - ema|（EMA 尚未建立时偏差按 0 处理，走快收敛档）。
     */
    /**
     * 自适应 EMA 系数（提案痛点 1A 修复，替代原 dampedAlpha）。
     *
     * 分档依据是帧间变化量（stepDb = |candidate − 上一接受样本|）：
     * ≤2dB（信号稳）→ 0.35，一步时间常数 ~3 帧；
     * ≤8dB（一般抖动/台阶）→ 0.25；
     * >8dB（野值/遮挡台阶）→ 0.15，压制野值但保持响应性。
     *
     * 原 dampedAlpha 的 0.02 起步需 50 帧 ~25s 才恢复，是罚站根因之一。
     */
    private fun lowPassAlpha(stepDb: Double): Double = when {
        stepDb <= 2.0 -> 0.35
        stepDb <= 8.0 -> 0.25
        else -> 0.15
    }
}

/**
 * 最小二乘线性回归外推：对样本 [samples]（按时间先后）拟合 y=slope*x+b，
 * 并预测“下一个时刻”（x = samples.size）的取值，用于补偿采集延迟。
 *
 * 样本少于 2 个时无法回归，返回 null（此时不做野值判定，直接走 EMA）。
 */
internal fun regressionPredict(samples: List<Double>): Double? {
    val n = samples.size
    if (n < 2) return null
    var sumX = 0.0
    var sumY = 0.0
    var sumXY = 0.0
    var sumXX = 0.0
    for (i in 0 until n) {
        val x = i.toDouble()
        val y = samples[i]
        sumX += x
        sumY += y
        sumXY += x * y
        sumXX += x * x
    }
    val denom = n * sumXX - sumX * sumX
    if (denom == 0.0) return null
    val slope = (n * sumXY - sumX * sumY) / denom
    val intercept = (sumY - slope * sumX) / n
    return intercept + slope * n.toDouble()
}
