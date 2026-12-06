package com.dphonor.roadbook.service

/**
 * 服务后台云端车况刷新策略（E5 车况刷新策略，纯逻辑可测）。
 *
 * 旧策略：固定 5 分钟兜底，不看场景——车在身边时浪费接口调用（风控风险），
 * 充电时又跟不上官方 App 的高频充电进度。
 *
 * 新策略（优先级从上到下，命中即返回）：
 * 1. 充电中 → 60s：静态场景数据慢变化，官方也是高频看充电进度；
 * 2. BLE 已连接 && 推送新鲜（0x36/0x32 帧 10s 内到过）→ 30 分钟兜底：
 *    车端订阅推送是实时数据源，云端只做长间隔校准；
 * 3. 其余（BLE 未连接，车不在身边）→ 10 分钟：只能靠云端。
 *
 * 纯函数：不读 prefs、不碰控制器，便于单测与 500ms tick 内复用。
 */
object RefreshPolicy {

    /** 充电中刷新间隔。 */
    const val CHARGING_MS = 60_000L

    /** BLE 已连接且推送新鲜的兜底间隔。 */
    const val CONNECTED_FRESH_MS = 30L * 60_000L

    /** BLE 未连接（车不在身边）时的兜底间隔。 */
    const val DISCONNECTED_MS = 10L * 60_000L

    /** 推送新鲜窗口：与首页 shouldSkipPoll 同口径（10s）。 */
    const val PUSH_FRESH_WINDOW_MS = 10_000L

    /**
     * 计算当前场景的云端刷新间隔。
     *
     * @param charging 车辆是否充电中（VehicleStateCache.charging）
     * @param bleConnected BLE 是否已直连（BleState.Ready）
     * @param lastPushAt 最近一次 BLE 推送帧（0x36/0x32）到达时间戳（0=从未）
     * @param now 当前本机时间戳
     * @return 下一轮云端刷新间隔毫秒数
     */
    fun intervalMs(
        charging: Boolean,
        bleConnected: Boolean,
        lastPushAt: Long,
        now: Long,
    ): Long = when {
        charging -> CHARGING_MS
        bleConnected && pushFresh(lastPushAt, now) -> CONNECTED_FRESH_MS
        else -> DISCONNECTED_MS
    }

    /** 推送是否新鲜（与首页轮询跳过同一窗口口径）。 */
    fun pushFresh(lastPushAt: Long, now: Long): Boolean =
        lastPushAt > 0L && now - lastPushAt < PUSH_FRESH_WINDOW_MS

    /**
     * 云端车况拉取间隔（feat(wake) 协同版）：
     * 「唤醒节流」（protocol WatchVehicleFetcher，后台档 5min）与「code=29 退避」
     * 并存时取更短者生效——唤醒节流比退避积极，唤醒成功车况就恢复；
     * 只有唤醒也失败（车真没电/深睡）才让 30min 退避接管防呆。
     *
     * 实际节拍判定在 BydControlService：backoff.isBackedOff(now) 已覆盖 30min，
     * 退避期内本函数返回退避档（30min）与场景档的更短者。
     */
    fun intervalMsWithBackoff(
        charging: Boolean,
        bleConnected: Boolean,
        lastPushAt: Long,
        now: Long,
        backedOff: Boolean,
    ): Long {
        val base = intervalMs(charging, bleConnected, lastPushAt, now)
        return if (backedOff) minOf(base, CloudBackoff.BACKOFF_MS) else base
    }
}

/**
 * 空壳退避状态机（qinl WebBridge 空壳语义移植，纯逻辑可测，内存态）。
 *
 * qinl 口径（WebBridge.java:343-345、2541-2550、2508-2516）：
 *  - 云端回「空壳」（车醒但 TSP 缓存未就绪 / 轮询未就绪归一后的空结果）→
 *    退避从 [STEP_MS]（60s）起步，每次命中 ×2，至 [MAX_MS]（5min）封顶；
 *  - 手动刷新/回前台（force）清除退避，立即打一次云；
 *  - 云端回真实车况 → 退避清零。
 * 与 CloudBackoff（code=29 固定 30min）并存：轮询未就绪是「过渡态」比 29（深睡）
 * 更乐观，退避也更短；Service 侧取两者更短者生效。
 */
class EmptyShellBackoff {
    companion object {
        /** 空壳退避起步间隔（qinl EMPTY_BACKOFF_STEP_MS=60000L）。 */
        const val STEP_MS = 60_000L

        /** 空壳退避上限（qinl BACKOFF_MAX_MS=300000L）。 */
        const val MAX_MS = 5L * 60_000L
    }

    /** 当前退避时长（0=未在退避期）。 */
    @Volatile
    var backoffMs: Long = 0L
        private set

    /** 退避截止时刻（0=未在退避期）。 */
    @Volatile
    var backoffUntil: Long = 0L
        private set

    /** 是否处于退避期。 */
    fun isBackedOff(now: Long): Boolean =
        backoffUntil > 0L && now < backoffUntil

    /**
     * 空结果命中：按 qinl 步进 ×2（60s → 120s → 240s → 300s 封顶）。
     */
    fun onEmpty(atMs: Long) {
        backoffMs = if (backoffMs <= 0L) {
            STEP_MS
        } else {
            minOf(backoffMs * 2, MAX_MS)
        }
        backoffUntil = atMs + backoffMs
    }

    /** force（手动刷新/回前台）：清除退避，立即打云。 */
    fun clear() {
        backoffMs = 0L
        backoffUntil = 0L
    }

    /** 拿到真实车况：退避清零。 */
    fun onRealData() = clear()
}

/**
 * 云端车况 code=29 退避状态机（E5 语义刷新 2026-12-06，纯逻辑可测，内存态随服务进程生命周期）。
 *
 * 语义：最近一次 code=29（TSP 无车况缓存，车辆休眠正常态）之后，云端车况拉取间隔
 * 退避到 [BACKOFF_MS]（30 分钟）——车越静止 29 越频繁，旧策略会在休眠车上空转打接口。
 * 恢复条件（车醒了数据会恢复）：
 *  - onlineStatus 变 true（云端观测到车辆在线）；
 *  - BLE 重连 / 推送帧到达（车端直连即车醒）。
 */
class CloudBackoff {
    companion object {
        /** code=29 后云端车况拉取退避间隔。 */
        const val BACKOFF_MS = 30L * 60_000L
    }

    /** 最近一次 code=29 时刻（0=未在退避期）。 */
    @Volatile
    var noDataAt: Long = 0L
        private set

    /** 是否处于 30 分钟退避期。 */
    fun isBackedOff(now: Long): Boolean =
        noDataAt > 0L && now - noDataAt < BACKOFF_MS

    /** code=29 空结果：记时刻进入退避。 */
    fun onNoData(atMs: Long) {
        if (atMs > noDataAt) noDataAt = atMs
    }

    /**
     * 云端观测 onlineStatus=true：车醒了，解除退避。
     * @return true = 状态实际发生变化（用于日志去重）。
     */
    fun onCloudOnline(now: Long): Boolean {
        if (noDataAt != 0L) {
            noDataAt = 0L
            return true
        }
        return false
    }

    /**
     * BLE 重连/推送帧到达（车端直连即车醒）：解除退避。
     * @return true = 状态实际发生变化（用于日志去重）。
     */
    fun onBleAwake(now: Long): Boolean {
        if (noDataAt != 0L) {
            noDataAt = 0L
            return true
        }
        return false
    }
}
