package com.dphonor.roadbook.feature.home.refresher

/**
 * 首页前台轮询阶梯（E5 车况刷新策略 + 控制反馈提速 2026-12-05）：
 *
 * 进前台立即拉 1 次 → 前 30s 每 2s（与旧节奏一致，页面刚打开时给足实时感）
 * → 之后每 15s（稳定期降频，靠 BLE 推送帧兜实时；推送 <10s 内到过则跳过云端拉取）。
 * 控制动作（Sent/Confirmed）后 10s 内进入 CONFIRM_SPRINT：每 500ms 轮询一次，
 * 窗口结束自动回落阶梯。退出前台即停（repeatOnLifecycle 已有语义），后台兜底交给 BydControlService。
 *
 * 纯函数（只有输入/输出），供 HomeScreen 循环与单测共用。
 */
object HomePollPolicy {

    /** 前 30s 的快速档间隔。 */
    const val FAST_INTERVAL_MS = 2_000L

    /** 30s 后的稳定档间隔。 */
    const val SLOW_INTERVAL_MS = 15_000L

    /** 快速档总时长（进前台起算）。 */
    const val FAST_PHASE_MS = 30_000L

    /** 确认冲刺窗口时长：动作 Sent/Confirmed 后 10s 内保持 500ms 轮询节奏。 */
    const val CONFIRM_SPRINT_WINDOW_MS = 10_000L

    /** 确认冲刺窗口内的轮询间隔。 */
    const val CONFIRM_SPRINT_INTERVAL_MS = 500L

    /**
     * 现在是否处于确认冲刺窗口内。
     *
     * 边界口径（整数毫秒数学不等式）：窗口内 ⇔ lastActionAt > 0 且
     * 0 ≤ now - lastActionAt < CONFIRM_SPRINT_WINDOW_MS；
     * 恰好 now = lastActionAt + 10_000 时不在窗内（边界反例已在单测复核）。
     *
     * @param lastActionAt 最近一次控制动作（Sent/Confirmed 回执）时刻；0=从未动作
     * @param now 当前时刻（毫秒）
     */
    fun inSprintWindow(lastActionAt: Long, now: Long): Boolean =
        lastActionAt > 0L && now >= lastActionAt &&
            now - lastActionAt < CONFIRM_SPRINT_WINDOW_MS

    /**
     * 计算下一轮轮询间隔。
     *
     * 优先级：确认冲刺窗口（500ms）> 阶梯（2s→15s）。冲刺窗口结束自动回落阶梯。
     *
     * @param sinceResumedMs 进前台（repeatOnLifecycle RESUMED）起已流逝毫秒数
     * @param lastActionAt 最近一次控制动作时刻；0=从未动作（默认，纯阶梯行为）
     * @param now 当前时刻（毫秒）；默认 System.currentTimeMillis()
     * @return 下一轮 delay 毫秒数：冲刺期 500ms；否则前 30s 每 2s，之后每 15s
     * @see nextIntervalMs 三参重载（含空壳退避感知）为本函数超集，默认参数等价。
     */
    fun nextIntervalMs(
        sinceResumedMs: Long,
        lastActionAt: Long = 0L,
        now: Long = System.currentTimeMillis(),
    ): Long = nextIntervalMs(sinceResumedMs, lastActionAt, now, inEmptyBackoff = false)

    /**
     * 本轮是否应跳过云端拉取（推送新鲜跳过）：
     * BLE 推送帧在 [VehicleStatusRefresher.PUSH_FRESH_WINDOW_MS] 内到过 → 跳过。
     * 判定逻辑与 VehicleStatusRefresher.shouldSkipPoll 同源（读 VehicleStateCache.lastPushAt）。
     *
     * 冲刺期同样生效：推送帧新鲜说明车端数据已经直进缓存（UI 已随 updates 流重组），
     * 本轮 500ms 轮询照跳，只读缓存不打云端。
     */
    fun shouldSkipPoll(lastPushAt: Long, now: Long): Boolean =
        lastPushAt > 0L && now - lastPushAt < VehicleStatusRefresher.PUSH_FRESH_WINDOW_MS

    /** 空壳退避放宽档（qinl EMPTY_BACKOFF_STEP_MS=60s）：稳定档命中空壳后放宽到 60s。 */
    const val EMPTY_BACKOFF_MS = 60_000L

    /**
     * 空壳退避感知的间隔计算重载：轮询未就绪/空结果命中后，稳定档（15s）放宽到 60s，
     * 避免前台在车醒但 TSP 缓存未补上的过渡态里反复打云。
     * 冲刺窗口与快速档不受限（手动/主动口径，qinl「手动刷新/回前台不受限」）。
     */
    fun nextIntervalMs(
        sinceResumedMs: Long,
        lastActionAt: Long = 0L,
        now: Long = System.currentTimeMillis(),
        inEmptyBackoff: Boolean = false,
    ): Long = when {
        inSprintWindow(lastActionAt, now) -> CONFIRM_SPRINT_INTERVAL_MS
        sinceResumedMs < 0L -> FAST_INTERVAL_MS
        sinceResumedMs < FAST_PHASE_MS -> FAST_INTERVAL_MS
        inEmptyBackoff -> EMPTY_BACKOFF_MS
        else -> SLOW_INTERVAL_MS
    }
}
