package com.dphonor.roadbook.core.runtime.presence

/**
 * 口袋检测状态机（v3.2/v3.8.2，对齐 qinl runtime/PocketSense.kt 的判定部分）。
 *
 *  - 距离传感器被遮挡 + 环境光很暗 → 判定手机在口袋/包里；
 *  - 口袋内蓝牙信号通常低 8~12dB，所以解锁阈值要一起下移（由守护服务注入偏移量，
 *    qinl 默认 13dB，仅放宽解锁，锁车阈值不动）；
 *  - 口袋状态翻转后的 3 秒为静默期，两个方向都不判，避免“塞兜/掏出”的 10~15dB 台阶被当成走近/走远；
 *  - v3.8.2：口袋状态防抖，距离/光线抖动造成的状态必须稳定 1.5s 才切换。
 *
 * 适配：原 qinl PocketSense 直接注册 SensorManager 的 PROXIMITY/LIGHT 监听；
 * 本项目 core 是纯 Kotlin/JVM，本类只移植判定状态机：由守护服务接线时把传感器读数
 * 以 [onProximity] / [onLight] 喂入，状态切换与静默期语义与 qinl 逐条一致。
 */
class PocketSense {

    private val darkLuxLow = 8f
    private val darkLuxHigh = 20f
    /** 口袋翻转静默窗（ms）：翻转瞬间双方向都不判 + 重建净化窗（规格书 §9.1：pocket.guardMs=3000）。 */
    @Volatile
    var flipGuardMs = 3000L
    /** v3.8.2：口袋状态防抖，避免距离/光线抖动造成阈值每秒翻转。 */
    private val pocketStableMs = 1500L

    private var proximityCovered = false
    private var lightDark = false
    private var candidateInPocket = false
    private var candidateSince = 0L

    /** 当前是否判定为口袋内。 */
    @Volatile
    var inPocket = false
        private set

    /** 最近一次状态翻转时刻（ms，0=尚未翻转）。 */
    @Volatile
    var lastFlipAt = 0L
        private set

    /** 口袋内阈值下移量（dB），由守护服务从 prefs 注入。 */
    @Volatile
    var offsetDb = 13

    /** 口袋遮挡补偿上限（dB）：自动学习偏移量的上界（规格书 §9.1：pocket.maxOffsetDb=8）。 */
    @Volatile
    var maxOffsetDb = 8

    /**
     * 喂入距离传感器读数。
     *
     * @param covered 是否被遮挡（距离 < 量程 × [COVER_RATIO]，或读数 ≤ 0）
     * @param now     事件时间戳（ms）
     */
    fun onProximity(covered: Boolean, now: Long) {
        proximityCovered = covered
        refresh(now)
    }

    /**
     * 喂入环境光读数。光线用滞回（<8 判暗，>20 判亮），避免在 10 lux 附近反复翻转。
     * 首次调用即视为“有光线传感器”（对应 qinl 的 l != null）。
     *
     * @param lux  光照度
     * @param now  事件时间戳（ms）
     */
    fun onLight(lux: Float, now: Long) {
        lightKnown = true
        if (lux < darkLuxLow) lightDark = true
        else if (lux > darkLuxHigh) lightDark = false
        refresh(now)
    }

    /**
     * 统一推进状态机：距离遮挡 + （无光线传感器或光线暗）即“候选在口袋”，
     * 候选状态需稳定 [POCKET_STABLE_MS] 才切换。
     */
    private fun refresh(now: Long) {
        // 对应 qinl 的 `l == null || lightDark`：无光线传感器或读数判暗时，遮挡即算在口袋。
        val next = proximityCovered && (!lightKnown || lightDark)
        if (next != candidateInPocket) {
            candidateInPocket = next
            candidateSince = now
        } else if (candidateInPocket != inPocket &&
            now - candidateSince >= pocketStableMs
        ) {
            inPocket = candidateInPocket
            lastFlipAt = now
        }
    }

    /** 是否已收到过光线样本（对应 qinl 的 l != null，区分“无光线传感器”与“光线亮”）。 */
    private var lightKnown = false

    /** 口袋翻转后的静默期：这 3 秒内不执行自动解锁/锁车。 */
    fun isGuardActive(now: Long): Boolean =
        lastFlipAt > 0 && now >= lastFlipAt && now - lastFlipAt < flipGuardMs

    /** 复位：清空状态与静默期（停止守护时调用）。 */
    fun stop() {
        proximityCovered = false
        lightDark = false
        candidateInPocket = false
        candidateSince = 0L
        inPocket = false
        lastFlipAt = 0L
        lightKnown = false
    }
}
