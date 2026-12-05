package com.dphonor.roadbook.feature.home.refresher

/**
 * 首页前台轮询阶梯（E5 车况刷新策略）：
 *
 * 进前台立即拉 1 次 → 前 30s 每 2s（与旧节奏一致，页面刚打开时给足实时感）
 * → 之后每 15s（稳定期降频，靠 BLE 推送帧兜实时；推送 <10s 内到过则跳过云端拉取）。
 * 退出前台即停（repeatOnLifecycle 已有语义），后台兜底交给 BydControlService。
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

    /**
     * 计算下一轮轮询间隔。
     *
     * @param sinceResumedMs 进前台（repeatOnLifecycle RESUMED）起已流逝毫秒数
     * @return 下一轮 delay 毫秒数：前 30s 每 2s，之后每 15s
     */
    fun nextIntervalMs(sinceResumedMs: Long): Long = when {
        sinceResumedMs < 0L -> FAST_INTERVAL_MS
        sinceResumedMs < FAST_PHASE_MS -> FAST_INTERVAL_MS
        else -> SLOW_INTERVAL_MS
    }

    /**
     * 本轮是否应跳过云端拉取（推送新鲜跳过）：
     * BLE 推送帧在 [VehicleStatusRefresher.PUSH_FRESH_WINDOW_MS] 内到过 → 跳过。
     * 判定逻辑与 VehicleStatusRefresher.shouldSkipPoll 同源（读 VehicleStateCache.lastPushAt）。
     */
    fun shouldSkipPoll(lastPushAt: Long, now: Long): Boolean =
        lastPushAt > 0L && now - lastPushAt < VehicleStatusRefresher.PUSH_FRESH_WINDOW_MS
}
