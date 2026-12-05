package com.dphonor.roadbook.data.prep

/**
 * 备车决策纯逻辑（ROADMAP F4）。
 *
 * 输入输出全部不可变：[Input] 携带时刻/车外温度/配置快照，[Output] 描述
 * 「应执行什么动作」。时间统一按「每天分钟数」表达，不依赖本地时区/日历，
 * 便于单测注入任意时刻。
 *
 * 联锁约束（ROADMAP P0 / BLUEPRINT §8.2）：
 *  - 自动执行（计划/季节）只在车辆 P 挡或静止熄火且离场状态放行；
 *    [Input.inParkOrIdle] 由调用方结合车况新鲜度装配，false = 不放行；
 *  - 行车中（挡位 D/R 或车速 > 5）无论配置如何都 [deny]，原因 [DenyReason.DRIVING]；
 *  - MANUAL 模式不做任何自动决策（返回 [Output.idle]）；
 *  - 同一动作的「当日已执行」由 [lastActionAt] 提供，[DAY_MS] 内不重复触发。
 */
object PrepDecision {

    /** 一天毫秒数（重复触发去重窗口）。 */
    const val DAY_MS = 24L * 60L * 60L * 1000L

    /** 车外温度合法性区间：云字段缺失或超出视为无效，不据此触发季节预热。 */
    const val TEMP_MIN_C = -40
    const val TEMP_MAX_C = 60

    data class Input(
        val minuteOfDay: Int,
        val outsideTempC: Double?,
        val inParkOrIdle: Boolean,
        val lastActionAt: Long,
        val nowAt: Long,
        val snapshot: PrepSnapshot,
    )

    enum class Kind { NONE, AC_ON, AC_OFF }

    enum class DenyReason { MANUAL_MODE, DRIVING, TEMPERATURE_UNKNOWN, WINDOW_INVALID }

    data class Output(
        val kind: Kind,
        val tempC: Int? = null,
        val minutes: Int? = null,
        val reason: String = "",
        val denyReason: DenyReason? = null,
    ) {
        val isAction: Boolean get() = kind != Kind.NONE
    }

    /** 决策入口：产出 [Output]。[Output.denyReason] 非 null 时为拦截原因。 */
    fun evaluate(input: Input): Output {
        val s = input.snapshot
        // 同一动作当日去重：lastActionAt 在今天且距今 < 24h → 不重复触发。
        if (input.lastActionAt > 0L && input.nowAt - input.lastActionAt < DAY_MS) {
            return Output(Kind.NONE, reason = "今日已执行备车")
        }
        return when (s.mode) {
            PrepMode.MANUAL -> Output(
                Kind.NONE,
                reason = "手动模式仅 UI 触发",
                denyReason = DenyReason.MANUAL_MODE,
            )

            PrepMode.SCHEDULE -> {
                if (input.minuteOfDay != s.scheduleMin.coerceIn(0, PrepPrefs.MINUTES_PER_DAY - 1)) {
                    return Output(Kind.NONE, reason = "未到计划时刻")
                }
                gateAndBuild(input, "计划时刻备车")
            }

            PrepMode.SEASONAL -> {
                val temp = input.outsideTempC
                if (temp == null || temp < TEMP_MIN_C || temp > TEMP_MAX_C) {
                    return Output(
                        Kind.NONE,
                        reason = "车外温度未知，不触发季节预热",
                        denyReason = DenyReason.TEMPERATURE_UNKNOWN,
                    )
                }
                val inWindow = windowHit(input.minuteOfDay, s.seasonStartMin, s.seasonEndMin)
                if (!inWindow) {
                    return Output(Kind.NONE, reason = "不在季节窗口")
                }
                if (temp >= s.seasonThresholdC) {
                    return Output(Kind.NONE, reason = "温度不低于阈值")
                }
                gateAndBuild(input, "季节低温预热")
            }
        }
    }

    /** 到点后的公共联锁门：行车/挡位不放行；其余按配置构造 AC 动作。 */
    private fun gateAndBuild(input: Input, reason: String): Output {
        val s = input.snapshot
        if (!input.inParkOrIdle) {
            return Output(
                Kind.NONE,
                reason = "车辆不在 P 挡/静止熄火，自动备车不放行",
                denyReason = DenyReason.DRIVING,
            )
        }
        if (!s.acOn) {
            return Output(Kind.NONE, reason = "备车参数未开空调，无需下发")
        }
        return Output(
            kind = Kind.AC_ON,
            tempC = s.acTempC.coerceIn(PrepPrefs.MIN_TEMP_C, PrepPrefs.MAX_TEMP_C),
            minutes = s.acMinutes.coerceIn(1, PrepPrefs.MAX_MINUTES),
            reason = reason,
        )
    }

    /**
     * 季节窗口判定：[start, end) 同日；end < start 视为跨午夜
     * （minute >= start 或 < end）；start == end → 窗口无效（恒 false）。
     */
    fun windowHit(minuteOfDay: Int, startMin: Int, endMin: Int): Boolean {
        if (minuteOfDay !in 0 until PrepPrefs.MINUTES_PER_DAY) return false
        if (startMin !in 0 until PrepPrefs.MINUTES_PER_DAY) return false
        if (endMin !in 0 until PrepPrefs.MINUTES_PER_DAY) return false
        if (startMin == endMin) return false
        return if (startMin < endMin) {
            minuteOfDay >= startMin && minuteOfDay < endMin
        } else {
            minuteOfDay >= startMin || minuteOfDay < endMin
        }
    }
}
