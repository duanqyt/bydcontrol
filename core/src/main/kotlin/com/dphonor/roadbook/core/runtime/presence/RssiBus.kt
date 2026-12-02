package com.dphonor.roadbook.core.runtime.presence

/**
 * 本地蓝牙信号数据总线（规格 rule 11）。
 *
 * 守护服务每 500ms 推入一次采样（raw=扫描原始 RSSI；judged=引擎净化值），
 * 蓝牙页「蓝牙信号波形」双线渲染；另含事件序列（靠近/离开/解锁/锁车/判定时刻），
 * 波形事件竖线 + 事件日志。
 *
 * 适配：原 qinl runtime/RssiBus.kt 用 Compose 的 mutableStateListOf 做 UI 绑定，
 * 本项目 core 是纯 Kotlin/JVM（无 androidx.compose），因此这里改为普通列表 +
 * 只读快照：订阅方接线时自行桥接成 Compose state，判定逻辑不受影响。
 * 容量阈值与 qinl 逐条一致（200 采样 / 50 事件）。
 */
object RssiBus {

    /** 单个采样点：时间戳 + 原始 RSSI + 引擎净化值。 */
    data class Pt(val ts: Long, val raw: Int, val judged: Int)

    /** 事件类型常量（波形竖线 + 事件日志的文案来源）。 */
    const val EVENT_APPROACH = "APPROACH"
    const val EVENT_LEAVE = "LEAVE"
    const val EVENT_UNLOCK = "UNLOCK"
    const val EVENT_LOCK = "LOCK"
    const val EVENT_JUDGE = "JUDGE"

    /** 最近 200 个采样点（100s @500ms，规格 rule 11）。 */
    private val points = mutableListOf<Pt>()

    /** 最近 50 个判定事件（波形事件竖线 + 事件日志）。 */
    private val events = mutableListOf<Pair<Long, String>>()

    private val lock = Any()

    /** 最近一次原始 RSSI（dBm）；未收到样本时为 [Int.MIN_VALUE]。 */
    @Volatile
    var lastRawDbm = Int.MIN_VALUE
        private set

    /** 最近一次判定文案（内部原因，仅诊断详情使用）。 */
    @Volatile
    var lastJudgment = "--"
        private set

    /** BLE 连接态（已直连/待命/未运行）——三格状态行「连接」列。 */
    @Volatile
    var lastConnState = "未运行"

    /** 最近一次在场结论（[PresenceState.Zone.name]；空串表示未知）。 */
    @Volatile
    var lastZone = ""
        private set

    /** 最近一次自动决策（[GuardEngine.Decision.name]；空串表示无动作）。 */
    @Volatile
    var lastDecision = ""
        private set

    /** 最近一次决策被拦截的原因码；空串表示未拦截。 */
    @Volatile
    var lastBlockReason = ""
        private set

    /** 最近一次守护 tick 的时刻（ms；0 表示服务尚未跑过）。 */
    @Volatile
    var lastTickAt = 0L
        private set

    /** 最近一次有效采样时刻（ms；0 表示尚无采样）。 */
    @Volatile
    var lastSampleAt = 0L
        private set

    /**
     * UI 一次读取所需的完整快照。
     *
     * 连接/信号/在场/动作/原因必须同一时刻取，避免三格状态来自三次不同刷新，
     * 出现「待连接 + 旧 RSSI + 旧判定」互相矛盾。
     */
    data class UiSnapshot(
        val points: List<Pt>,
        val events: List<Pair<Long, String>>,
        val lastRawDbm: Int,
        val lastJudgment: String,
        val lastConnState: String,
        val lastZone: String,
        val lastDecision: String,
        val lastBlockReason: String,
        val lastTickAt: Long,
        val lastSampleAt: Long,
    )

    private const val MAX_POINTS = 200
    private const val MAX_EVENTS = 50

    /** 推入一次采样；judged 无效（Int.MIN_VALUE）时忽略。 */
    fun push(ts: Long, rawValid: Int, judgedDbm: Int) {
        if (judgedDbm == Int.MIN_VALUE) return
        synchronized(lock) {
            points.add(Pt(ts, rawValid, judgedDbm))
            while (points.size > MAX_POINTS) {
                points.removeAt(0)
            }
            lastRawDbm = rawValid
            lastSampleAt = ts
        }
    }

    /** 推入一个判定事件（时间戳 + 类型）。 */
    fun pushEvent(ts: Long, type: String) {
        synchronized(lock) {
            events.add(ts to type)
            while (events.size > MAX_EVENTS) {
                events.removeAt(0)
            }
        }
    }

    /** 记录最近一次判定文案。 */
    fun setJudgment(judgment: String) {
        synchronized(lock) { lastJudgment = judgment }
    }

    /**
     * 记录一次守护 tick 的在场结论与决策。
     *
     * @param zone  [PresenceState.Zone.name]
     * @param decision [GuardEngine.Decision.name]；空串表示本轮无动作
     * @param now tick 时刻（ms）
     */
    fun setPresence(zone: String, decision: String, blockReason: String, now: Long) {
        synchronized(lock) {
            lastZone = zone
            lastDecision = decision
            lastBlockReason = blockReason
            lastTickAt = now
        }
    }

    /** 采样点只读快照（按时间先后）。 */
    fun snapshotPoints(): List<Pt> = synchronized(lock) { points.toList() }

    /** 事件序列只读快照。 */
    fun snapshotEvents(): List<Pair<Long, String>> = synchronized(lock) { events.toList() }

    /** UI 一次性读取的完整快照（连接/信号/在场/动作/原因同一时刻）。 */
    fun uiSnapshot(): UiSnapshot = synchronized(lock) {
        UiSnapshot(
            points = points.toList(),
            events = events.toList(),
            lastRawDbm = lastRawDbm,
            lastJudgment = lastJudgment,
            lastConnState = lastConnState,
            lastZone = lastZone,
            lastDecision = lastDecision,
            lastBlockReason = lastBlockReason,
            lastTickAt = lastTickAt,
            lastSampleAt = lastSampleAt,
        )
    }

    /** 清空采样与事件，并复位信号/判定。 */
    fun clear() {
        synchronized(lock) {
            points.clear()
            events.clear()
            lastRawDbm = Int.MIN_VALUE
            lastJudgment = "--"
            lastZone = ""
            lastDecision = ""
            lastBlockReason = ""
            lastTickAt = 0L
            lastSampleAt = 0L
            lastConnState = "未运行"
        }
    }

    /**
     * v3.0：链路断开时同步清空「波形/信号/判定/连接」四处显示，
     * 避免界面还停在旧的采样点、“靠近/已直连”。
     * 事件序列保留（断链不清历史事件日志）。
     */
    fun resetLink() {
        clearPoints()
        synchronized(lock) {
            lastRawDbm = Int.MIN_VALUE
            lastJudgment = "--"
            lastZone = ""
            lastDecision = ""
            lastBlockReason = ""
            lastTickAt = 0L
            lastSampleAt = 0L
        }
        lastConnState = "待命"
    }

    /** 只清采样点（波形曲线），保留事件序列与信号/判定显示。 */
    fun clearPoints() {
        synchronized(lock) {
            points.clear()
            lastSampleAt = 0L
        }
    }

    /** 只清信号/判定，保留调用方随后写入的连接状态文案。 */
    fun resetSignal() {
        synchronized(lock) {
            lastRawDbm = Int.MIN_VALUE
            lastJudgment = "--"
            lastZone = ""
            lastDecision = ""
            lastBlockReason = ""
            lastTickAt = 0L
            lastSampleAt = 0L
        }
    }
}
