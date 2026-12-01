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
    var lastRawDbm = Int.MIN_VALUE
        private set

    /** 最近一次判定文案。 */
    var lastJudgment = "--"
        private set

    /** BLE 连接态（已直连/待命/未运行）——三格状态行「连接」列。 */
    var lastConnState = "未运行"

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
        lastJudgment = judgment
    }

    /** 采样点只读快照（按时间先后）。 */
    fun snapshotPoints(): List<Pt> = synchronized(lock) { points.toList() }

    /** 事件序列只读快照。 */
    fun snapshotEvents(): List<Pair<Long, String>> = synchronized(lock) { events.toList() }

    /** 清空采样与事件，并复位信号/判定。 */
    fun clear() {
        synchronized(lock) {
            points.clear()
            events.clear()
        }
        lastRawDbm = Int.MIN_VALUE
        lastJudgment = "--"
    }

    /**
     * v3.0：链路断开时同步清空「波形/信号/判定/连接」四处显示，
     * 避免界面还停在旧的采样点、“靠近/已直连”。
     * 事件序列保留（断链不清历史事件日志）。
     */
    fun resetLink() {
        clearPoints()
        lastRawDbm = Int.MIN_VALUE
        lastJudgment = "--"
        lastConnState = "待命"
    }

    /** 只清采样点（波形曲线），保留事件序列与信号/判定显示。 */
    fun clearPoints() {
        synchronized(lock) {
            points.clear()
        }
    }

    /** 只清信号/判定，保留调用方随后写入的连接状态文案。 */
    fun resetSignal() {
        lastRawDbm = Int.MIN_VALUE
        lastJudgment = "--"
    }
}
