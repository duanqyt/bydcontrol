package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.runtime.presence.GuardDecision
import com.dphonor.roadbook.core.runtime.presence.MotionGate
import com.dphonor.roadbook.core.runtime.presence.MotionTracker
import com.dphonor.roadbook.core.runtime.presence.PocketSense
import com.dphonor.roadbook.core.runtime.presence.PresenceFusion
import com.dphonor.roadbook.core.runtime.presence.PresenceHmm
import com.dphonor.roadbook.core.runtime.presence.PresenceState
import com.dphonor.roadbook.core.runtime.presence.ProximityRssiFilter
import com.dphonor.roadbook.core.runtime.presence.RssiBus
import com.dphonor.roadbook.core.runtime.presence.SceneGuard

/**
 * 守护引擎纯编排（阶段 1：把 qinl GuardService 的 500ms 判定循环抽成可测纯逻辑）。
 *
 * 一次 [tick] 内部按 qinl 调用图串行推进：
 *  RssiBus.push → PresenceFusion.update → PresenceState.evaluate → MotionGate.check
 *  → SceneGuard.decide → 输出决策（无动作/解锁/锁车复核/锁车+关窗/锁车+熄火/暂停）。
 *
 * 阈值/滞回/冷却照抄 qinl GuardService（由语料 guard.csv 实测日志与 presence 模块常量还原）：
 *  - tick 周期 500ms；RSSI 滞回默认 enter=-70 / exit=-80（官方默认，可在 guard prefs
 *    的 guard_enter_db / guard_leave_db 调节，每 tick 读取并同步给 PresenceState 与净化链）；
 *  - 车内停留宽限：judged≥-60 持续时 LEAVING 延长 120s（IN_CAR_GRACE_MS）；
 *  - 靠近/离开滞回保持：nearHoldMs=1500 / leaveHoldMs=3000（rawHold 实测 1743ms 量级）；
 *  - ROADMAP A5：离开滞回取 qinl 原语义 3000ms——净化链 farConfirm(5s) 已保证判定值
 *    持续低于离开阈值，若引擎侧再叠 5000ms hold，端到端锁车延迟会被放大到 ~10s；
 *    两段只取 farConfirm 一段，离开确认总时长回到 ~5s 量级。
 *  - 口袋静默 3s（[PocketSense.isGuardActive]），口袋解锁阈值偏移照 [PocketSense.offsetDb]；
 *  - 锁车复核 LOCK_RECHECK：锁车后 5s 车况未确认且已确认离场 → 补发复核，
 *    单轮最多 [MAX_LOCK_RECHECKS] 次；走近解锁/锁车确认后取消并清零；
 *  - 失联补锁：无样本 5min 后输出 CLOUD_LOCK（云端兜底链），不再复用普通 LOCK（LOSS_LOCK_MS）；
 *  - 锁车被门/尾箱/引擎盖拦截：布防 3min，场景恢复且仍在离场时补锁一次（[LOCK_REARM_MS]）；
 *  - 服务重启静默：Env.quietUntil 之前强制 NONE，避免重建瞬间误判；
 *  - 官方冷却窗：自动解锁 30s / 自动锁车 20s / 锁后 20s 内不解锁；
 *  - ROADMAP A3：云兜底失败重试间隔 60s（成功路径由 reportLockOk 重置，
 *    再次失联仍按 LOSS_LOCK_MS 全窗判定）；
 *  - ROADMAP A4：开关/阈值快照每 tick 读一次（审计 #10 磁盘 IO 收敛）。
 *
 * 适配：原 qinl GuardService 是 Android Service 内私有循环，这里改为无 Android 依赖的纯
 * Kotlin 类——传感器读数、车况、开关由调用方（阶段 2 的 BydControlService）按 tick 喂入，
 * 判定逻辑与 qinl 逐条一致。所有自动化开关默认 OFF（见 [Switches]），装上即用行为不变。
 *
 * 注意：本类只做「判定编排」，不发帧；动作执行与拦截链复核在阶段 3 由调用方按返回的
 * [Decision] 走对应自动化链完成。
 */
class GuardEngine(
    private val store: KeyValueStore? = null,
    private val motionTracker: MotionTracker = MotionTracker(),
    private val pocketSense: PocketSense = PocketSense(),
    private val sceneGuard: SceneGuard = SceneGuard(),
    /** ROADMAP A1：HMM 四态观测模型（只挂 Tick 观测字段，不动判定决策链）。 */
    private val presenceHmm: PresenceHmm = PresenceHmm(),
) {

    /** RSSI 净化链（原始值 → 判定用 judged；500ms 一拍，由 [tick] 喂入）。 */
    private val rssiFilter = ProximityRssiFilter()

    /** 守护决策（阶段 1 判定循环的输出）。 */
    enum class Decision {
        /** 无动作。 */
        NONE,
        /** 自动解锁（走近解锁链）。 */
        UNLOCK,
        /** 自动锁车（离开锁车链）。 */
        LOCK,
        /** 失联补锁：无样本超 5min 时的云端兜底锁车（不走 BLE 普通锁车链）。 */
        CLOUD_LOCK,
        /** 锁车复核：锁车后车况未确认，补发一次锁车（LOCK_RECHECK，最多 3 次）。 */
        LOCK_RECHECK,
        /** 锁车并自动关窗（锁车自动关窗链）。 */
        LOCK_CLOSE_WINDOWS,
        /** 锁车并熄火（锁车后熄火链）。 */
        LOCK_FLAMEOUT,
        /** 守护已暂停（临时暂停/充电暂停/洗车暂停）。 */
        PAUSED,
    }

    /**
     * 自动化开关（全部默认 OFF——安全铁律 1：装上即用行为与现状完全一致，
     * 用户手动开启才生效）。键名按 qinl GuardService 的 prefs 命名惯例，待真机核对。
     */
    data class Switches(
        /** 走近解锁。 */
        val autoUnlock: Boolean = false,
        /** 离开锁车（含失联补锁）。 */
        val autoLock: Boolean = false,
        /** 锁车后尝试熄火（flameoutOnLock）。 */
        val flameoutOnLock: Boolean = false,
        /** 锁车自动关窗（autoCloseWindowsOnLock）。 */
        val autoCloseWindowsOnLock: Boolean = false,
        /** 失联 5min 云端兜底锁车（走 CloudControlChannel）。 */
        val cloudFallback: Boolean = false,
        /** 充电时暂停自动控车（pauseWhenCharging）。 */
        val pauseWhenCharging: Boolean = false,
        /** 临时下车模式（tempPark：只拦自动锁车/熄火，走近仍解锁）。 */
        val tempPark: Boolean = false,
        /** 洗车模式（washMode：暂停 30min，只拦自动动作）。 */
        val washMode: Boolean = false,
    )

    /** 开关键名（照 qinl prefs 命名惯例；接线时由设置页读写同一组键）。 */
    object SwitchKeys {
        const val AUTO_UNLOCK = "guard_auto_unlock"
        const val AUTO_LOCK = "guard_auto_lock"
        const val FLAMEOUT_ON_LOCK = "flameoutOnLock"
        const val AUTO_CLOSE_WINDOWS_ON_LOCK = "autoCloseWindowsOnLock"
        const val CLOUD_FALLBACK = "cloudFallback"
        const val PAUSE_WHEN_CHARGING = "pauseWhenCharging"
        const val TEMP_PARK = "tempPark"
        const val WASH_MODE = "washMode"

        fun read(store: KeyValueStore): Switches = Switches(
            autoUnlock = store.read(AUTO_UNLOCK)?.toBooleanStrictOrNull() ?: false,
            autoLock = store.read(AUTO_LOCK)?.toBooleanStrictOrNull() ?: false,
            flameoutOnLock = store.read(FLAMEOUT_ON_LOCK)?.toBooleanStrictOrNull() ?: false,
            autoCloseWindowsOnLock = store.read(AUTO_CLOSE_WINDOWS_ON_LOCK)?.toBooleanStrictOrNull() ?: false,
            cloudFallback = store.read(CLOUD_FALLBACK)?.toBooleanStrictOrNull() ?: false,
            pauseWhenCharging = store.read(PAUSE_WHEN_CHARGING)?.toBooleanStrictOrNull() ?: false,
            tempPark = store.read(TEMP_PARK)?.toBooleanStrictOrNull() ?: false,
            washMode = store.read(WASH_MODE)?.toBooleanStrictOrNull() ?: false,
        )

        fun write(store: KeyValueStore, s: Switches) {
            store.write(AUTO_UNLOCK, s.autoUnlock.toString())
            store.write(AUTO_LOCK, s.autoLock.toString())
            store.write(FLAMEOUT_ON_LOCK, s.flameoutOnLock.toString())
            store.write(AUTO_CLOSE_WINDOWS_ON_LOCK, s.autoCloseWindowsOnLock.toString())
            store.write(CLOUD_FALLBACK, s.cloudFallback.toString())
            store.write(PAUSE_WHEN_CHARGING, s.pauseWhenCharging.toString())
            store.write(TEMP_PARK, s.tempPark.toString())
            store.write(WASH_MODE, s.washMode.toString())
        }
    }

    /** 每次 tick 的传感器/环境输入（由调用方装配；无传感器的字段给默认值）。 */
    data class Env(
        /** 本 tick 是否有新运动事件（步数/加速度峰值）；true 时喂入 [MotionTracker]。 */
        val motionEvent: Boolean = false,
        /** 距离传感器是否被遮挡。 */
        val proximityCovered: Boolean = false,
        /** 环境光照度（lux）。 */
        val lightLux: Float = Float.NaN,
        /** 手机是否充电。 */
        val charging: Boolean = false,
        /** 通知栏是否临时暂停。 */
        val tempPaused: Boolean = false,
        /** BLE 直连是否已连接。 */
        val connected: Boolean = false,
        /** 座椅是否有人（车型提供时为强证据）。 */
        val seatOccupied: Boolean? = null,
        /** RSSI 是否为“保持值”（超过新鲜期但仍在官方 advFallback 窗口内）。 */
        val rssiStale: Boolean = false,
        /** 服务重启静默截止时刻（ms）：在此之前自动解锁/锁车决策强制 NONE。 */
        val quietUntil: Long = 0L,
        /**
         * 官方 TEMP_AWAY（临时下车）是否生效：只拦自动锁车/熄火，不拦自动解锁，
         * 也不返回 PAUSED。停采由 SamplingPolicy 读 pausedUntil 单独负责。
         * 放在末位，保持既有位置参数调用的兼容性。
         */
        val tempAwayActive: Boolean = false,
    )

    /** 一次 tick 的判定结果（决策 + 供阶段 4 自检消费的中间值）。 */
    data class Tick(
        val at: Long,
        val decision: Decision,
        /** 在场四态（PresenceState.evaluate 输出）。 */
        val zone: PresenceState.Zone,
        /** 融合区域（PresenceFusion.update 输出）。 */
        val fusionZone: PresenceFusion.Zone,
        /** 融合置信度。 */
        val fusionConfidence: Float,
        /** 运动门判定（MotionGate.check 输出）。 */
        val motion: MotionGate.Check,
        /** 场景守卫放行结论（最近一次 decide 输出；未触发动作时为 null）。 */
        val sceneDecision: GuardDecision?,
        /** 本次判定文案（RssiBus 波形/日志口径）。 */
        val judgment: String,
        /** 拦截原因（有拦截时非空）。 */
        val blockReason: String,
        /**
         * ROADMAP A1：HMM 四态观测输出（观测阶段）。
         * 判定决策仍由 [zone]（PresenceState）驱动；本字段只供诊断/真机标定回放。
         */
        val hmmZone: PresenceHmm.Zone,
        /** ROADMAP A1：HMM argmax 状态置信度（0~1）。 */
        val hmmConfidence: Float,
    )

    // ---- qinl 阈值/冷却（照抄，语料 guard.csv 实测还原）----

    /** 车内停留宽限截止时刻（LEAVING 延长）。 */
    private var leavingGraceUntil = 0L
    /** 最近一次判定为「靠近」的时刻（滞回保持）。 */
    private var nearSince = 0L
    /** 最近一次判定为「离开」的时刻（滞回保持）。 */
    private var leaveSince = 0L
    /** 最近一次收到有效 RSSI 样本的时刻。 */
    private var lastSampleAt = 0L
    /** 最近一次净化值（广播稀疏时按官方 advFallback 保持）。 */
    private var lastJudged = Int.MIN_VALUE
    /** 最近一次口袋状态（塞兜/掏出翻转时重建净化窗）。 */
    private var lastPocket = false
    /** 上一帧车门开合（用于识别“车门关闭”事件；不能用手机运动事件代替）。 */
    private var lastDoorOpen: Boolean? = null
    /** 上次锁车动作时刻（锁车复核计时起点）。 */
    private var lastLockAt = 0L
    /** 上次自动解锁时刻（官方 AUTO_UNLOCK_MIN_GAP_MS 冷却）。 */
    private var lastAutoUnlockAt = 0L
    /** 上次自动锁车时刻（官方 AUTO_LOCK_MIN_GAP_MS / AUTO_UNLOCK_AFTER_LOCK_MS 冷却）。 */
    private var lastAutoLockAt = 0L
    /** 锁车被门/尾箱/引擎盖拦截后的补锁布防截止时刻（0=未布防）。 */
    @Volatile
    private var lockRearmUntil = 0L
    /** 补锁布防原因（诊断/日志）。 */
    @Volatile
    private var lockRearmReason = ""
    /** 本轮离车补锁布防是否已超时（超时后在离场证据中断前不再重复布防）。 */
    @Volatile
    private var lockRearmExpired = false
    /** 上次云端兜底锁车时刻（ROADMAP A3：失败 60s 后可重试；成功路径 10min 语义保持）。 */
    private var lastCloudLockAt = 0L
    /** 上次云兜底是否已确认成功（true=走 10min 成功间隔，false=走 60s 失败重试间隔）。 */
    private var lastCloudLockOk = false
    /** 本轮离车已补发复核次数（上限 [MAX_LOCK_RECHECKS]；锁车确认/走近解锁后清零）。 */
    private var lockRecheckCount = 0
    /** 洗车模式暂停截止时刻。 */
    private var washUntil = 0L    /** 最近一次决策。 */
    @Volatile
    private var lastDecision: Decision = Decision.NONE

    /**
     * 锁车族动作已发出但未确认（P0-3 引入：lockConfirmed latch）。
     * true=引擎本 tick 刚输出锁车族决策；执行层确认成功时调 [reportLockOk]，
     * 失败/超时也必须显式调用 [reportLockOk]（当前实现按“已尝试”处理），
     * 解锁/走近链调 [reportUnlock] 清零。
     */
    @Volatile
    private var lockConfirmed = false

    init {
        val st = store ?: InMemoryKeyValueStore()
        PresenceState.bind(st)
        PresenceFusion.load(st)
        pocketSense.offsetDb = 10
    }

    companion object {
        /** 失联补锁：无有效样本 5min 后尝试补锁。 */
        const val LOSS_LOCK_MS = 5L * 60L * 1000L
        /** 失联补锁只对“最近 30min 还有信号”的离开场景生效，避免停车数日后反复云锁。 */
        const val LOSS_LOCK_MAX_AGE_MS = 30L * 60L * 1000L
        /** 洗车模式暂停时长 30min。 */
        const val WASH_PAUSE_MS = 30L * 60L * 1000L
        /** 锁车被门/尾箱/引擎盖拦截后的补锁布防窗口：3min 内关好后补锁一次。 */
        const val LOCK_REARM_MS = 3L * 60L * 1000L
        /** 官方冷却：两次自动解锁最小间隔。 */
        const val AUTO_UNLOCK_MIN_GAP_MS = 30_000L
        /** 官方冷却：两次自动锁车最小间隔。 */
        const val AUTO_LOCK_MIN_GAP_MS = 20_000L
        /** 官方冷却：自动锁车后 20s 内不自动解锁（避免锁后立刻被拉门上电）。 */
        const val AUTO_UNLOCK_AFTER_LOCK_MS = 20_000L

        /**
         * 阈值 prefs 键（与 data 模块 AutomationSettings.ENTER_DB_KEY / LEAVE_DB_KEY
         * 同名字符串；core 不依赖 data，这里用同值锚定）。
         */
        const val ENTER_DB_KEY = "guard_enter_db"
        const val LEAVE_DB_KEY = "guard_leave_db"
        /** 官方默认阈值（阈值缺失/非法时回退）。 */
        const val DEFAULT_ENTER_DB = -70
        const val DEFAULT_LEAVE_DB = -80
        /** 断采超过该时长才重建净化窗（口袋遮挡/广播稀疏期间保留历史）。 */
        private const val SAMPLE_GAP_RESET_MS = 30_000L
        /** 阈值合法区间（dBm），与 AutomationSettings 一致。 */
        private const val THRESHOLD_MIN_DB = -100
        private const val THRESHOLD_MAX_DB = -40
        /** 车况新鲜度窗口（ms），与 CloudControlSafety 口径一致。 */
        private const val VEHICLE_FRESH_MS = 120_000L
        /** 车内停留宽限：judged≥-60 时 LEAVING 延长 120s。 */
        private const val IN_CAR_GRACE_MS = 120_000L
        /** 靠近滞回保持（rawHold 实测 1743ms 量级）。 */
        private const val NEAR_HOLD_MS = 1_500L
        /** 离开滞回保持（ROADMAP A5：qinl 原语义 3000ms；端到端 = farConfirm 5s + 3s hold）。 */
        private const val LEAVE_HOLD_MS = 3_000L
        /** 锁车复核窗口：锁车后 5s 车况未确认则补发复核。 */
        private const val LOCK_RECHECK_MS = 5_000L
        /**
         * 云兜底失败快速重试间隔（ROADMAP A3）：兜底 FAILED 后 60s 即可重试（原 10min
         * 会让一次云控失败把本周期锁车报废）。成功路径语义保持——[reportLockOk] 后
         * 下一次云兜底仍按原 10min 间隔防云端风暴，失败重试才走 60s 快通道。
         */
        const val CLOUD_LOCK_INTERVAL_MS = 60_000L
        /** 云兜底成功路径仍按原 10min 间隔（成功后防云端风暴的原始语义）。 */
        const val CLOUD_LOCK_INTERVAL_SUCCESS_MS = 10L * 60L * 1000L
        /** 单轮离车最多补发复核次数（防止复核失控反复发锁车帧）。 */
        const val MAX_LOCK_RECHECKS = 3
    }

    /**
     * 当前开关（从 [store] 读取；未绑定 store 时全默认 OFF）。
     * ROADMAP A4（审计 #10）：[tick] 内不再直接走本方法；开关改为 tick 首部
     * 经 [refreshSwitchesCache] 一次读入内存缓存复用，写入入口失效缓存，
     * 每 tick 的 8 次 switches 读收敛为 0 次。
     */
    fun switches(): Switches {
        val cached = switchesCache
        if (cached != null) return cached
        return refreshSwitchesCache()
    }

    /** tick 内复用的开关缓存（null=缓存失效，下次读取时重建）。 */
    @Volatile
    private var switchesCache: Switches? = null

    /** 重建开关缓存并返回（tick 首部调用一次；写入口调用使缓存失效后同步重建）。 */
    private fun refreshSwitchesCache(): Switches {
        val s = store?.let { SwitchKeys.read(it) } ?: Switches()
        switchesCache = s
        return s
    }

    /** 暴露场景守卫实例（执行器复用同一实例，保证判定状态一致）。 */
    fun sceneGuard(): SceneGuard = sceneGuard

    /** 写入开关（设置页调用；默认全 OFF 不受影响）。 */
    fun setSwitches(s: Switches) {
        val st = store ?: return
        SwitchKeys.write(st, s)
        // ROADMAP A4：写库后同步重建缓存，保证同进程读写一致（不做时间戳失效）。
        switchesCache = s
    }

    /** 开启/关闭单个开关。 */
    fun setSwitch(key: String, on: Boolean) {
        val st = store ?: return
        // ROADMAP A4：setSwitch 内部的读也走缓存（缓存由写入入口维护），不再每 tick 直读。
        val cur = switches()
        setSwitches(
            when (key) {
                SwitchKeys.AUTO_UNLOCK -> cur.copy(autoUnlock = on)
                SwitchKeys.AUTO_LOCK -> cur.copy(autoLock = on)
                SwitchKeys.FLAMEOUT_ON_LOCK -> cur.copy(flameoutOnLock = on)
                SwitchKeys.AUTO_CLOSE_WINDOWS_ON_LOCK -> cur.copy(autoCloseWindowsOnLock = on)
                SwitchKeys.CLOUD_FALLBACK -> cur.copy(cloudFallback = on)
                SwitchKeys.PAUSE_WHEN_CHARGING -> cur.copy(pauseWhenCharging = on)
                SwitchKeys.TEMP_PARK -> cur.copy(tempPark = on)
                SwitchKeys.WASH_MODE -> cur.copy(washMode = on)
                else -> cur
            },
        )
    }

    /**
     * 一次 500ms 判定 tick（纯逻辑，可重入、无副作用发帧）。
     *
     * ROADMAP E1（审计「延后」清单）：原 700+ 行单体拆为七阶段私有方法，
     * [tick] 只保留编排骨架 + 每阶段一行调用；成员状态（lastLockAt/nearSince 等）
     * 仍为类字段，阶段方法只移动代码位置，判定语义逐行保持。
     *
     * @param now      当前时刻（ms）
     * @param rssi     原始 RSSI（dBm）；Int.MIN_VALUE=本 tick 无样本
     * @param snapshot 车况快照（可 null=无车况）
     * @param env      传感器/环境输入
     * @return 判定结果 [Tick]
     */
    fun tick(now: Long, rssi: Int, snapshot: VehicleSnapshot?, env: Env = Env()): Tick {
        slotNow = now
        // 每 tick 清空上一次拦截结论，避免场景恢复后仍沿用旧 blockReason（通知会反复误报）。
        pendingSceneDecision = null
        // ROADMAP A4（审计 #10）：tick 一次性刷新开关与阈值缓存，后续判定全部读内存
        // 快照，不再每 tick 反复读 store（原实现每 tick 读 switches 2 次 + 阈值 2 次）。
        val sw = refreshSwitchesCache()
        refreshThresholdsCache()
        // E1 七阶段编排：feedSensors → purifyRssi → fuseAndEvaluate → applyGrace
        //  → gateMotion → decideAction → finalizeTick（顺序即 qinl 调用图，不可调换）。
        val pocketOffset = feedSensors(now, env)
        val judged = purifyRssi(now, rssi, env, pocketOffset)
        val fused = fuseAndEvaluate(now, rssi, judged, snapshot, env, pocketOffset)
        val leavingGraceActive = applyGrace(now, judged)
        val motion = gateMotion(snapshot)
        val stage = Stage(judged, pocketOffset, fused, leavingGraceActive, motion)
        val outcome = decideAction(now, stage, snapshot, env, sw)
        return finalizeTick(now, stage, outcome)
    }

    /** E1 决策阶段输入（judged/pocketOffset/融合产物/宽限/运动门一体传递，tick 内部私有）。 */
    private data class Stage(
        val judged: Int,
        val pocketOffset: Int,
        val fused: FusedEvidence,
        val leavingGraceActive: Boolean,
        val motion: MotionGate.Check,
    )

    /** E1 阶段 2 产物：车况证据 + 在场判定 + 融合 + HMM 观测（tick 内部私有）。 */
    private data class FusedEvidence(
        val ev: SnapshotEvidence?,
        val presence: PresenceState.Result,
        val fusion: PresenceFusion.Result,
        val hmm: PresenceHmm.Result,
    )

    /** E1 决策输出（decision/judgment/blockReason 为本 tick 决策与判定文案）。 */
    private data class Outcome(
        val decision: Decision,
        val judgment: String,
        val blockReason: String,
    )

    /** E1 阶段 0：阈值同源 + 传感器喂入（运动/口袋状态机）+ 口袋翻转净化窗重建。 */
    private fun feedSensors(now: Long, env: Env): Int {
        // 0) 阈值同源：读 A4 阈值快照（tick 首部已刷新），
        //    校验后同步给在场判定与净化链；缺失/非法回退官方默认 -70/-80。
        val (enterDb, leaveDb) = loadThresholds()
        PresenceState.setThresholds(enterDb, leaveDb)
        rssiFilter.setThresholds(enterDb, leaveDb)

        // 0.1) 传感器喂入（纯逻辑推进：运动窗口 / 口袋状态机）。
        if (env.motionEvent) motionTracker.onEvent(now)
        if (!env.lightLux.isNaN()) pocketSense.onLight(env.lightLux, now)
        pocketSense.onProximity(env.proximityCovered, now)

        // 口袋翻转（塞兜/掏出）瞬间重建净化窗，避免 10~15dB 台阶污染判定；
        // 翻转后的 3 秒由 PocketSense.isGuardActive 做双方向静默。
        val pocketNow = pocketSense.inPocket
        if (pocketNow != lastPocket) {
            lastPocket = pocketNow
            rssiFilter.reset()
        }
        return if (pocketNow) pocketSense.offsetDb else 0
    }

    /** E1 阶段 1：RSSI 净化（原始值 → judged；总线 raw/judged 双线记录）。 */
    private fun purifyRssi(now: Long, rssi: Int, env: Env, pocketOffset: Int): Int {
        // 短时断采（口袋遮挡/广播稀疏）保留净化窗，超过 30s 才复位，避免掏出后瞬跳。
        return when {
            rssi == Int.MIN_VALUE -> {
                if (lastSampleAt == 0L || now - lastSampleAt > SAMPLE_GAP_RESET_MS) {
                    rssiFilter.reset()
                }
                Int.MIN_VALUE
            }
            // 官方 advFallback：广播稀疏时用最后一次 judged 保持判定，但不伪造波形点。
            env.rssiStale -> lastJudged
            else -> {
                val sample = rssiFilter.feed(rssi, now, pocketOffset)
                // 靠近/离开翻转写入事件序列，波形上的事件竖线与日志同源。
                when (sample.event) {
                    ProximityRssiFilter.Event.APPROACH -> RssiBus.pushEvent(now, RssiBus.EVENT_APPROACH)
                    ProximityRssiFilter.Event.LEAVE -> RssiBus.pushEvent(now, RssiBus.EVENT_LEAVE)
                    null -> Unit
                }
                val j = sample.judged
                RssiBus.push(now, rssi, j)
                lastSampleAt = now
                lastJudged = j
                j
            }
        }
    }

    /** E1 阶段 2：融合 + 在场判定（PresenceFusion → PresenceState）+ HMM 四态观测。 */
    private fun fuseAndEvaluate(
        now: Long,
        rssi: Int,
        judged: Int,
        snapshot: VehicleSnapshot?,
        env: Env,
        pocketOffset: Int,
    ): FusedEvidence {
        val ev = snapshot?.let { SnapshotEvidence.of(it) }
        val obs = PresenceFusion.Observation(
            rssi = if (judged == Int.MIN_VALUE) -999 else judged,
            walking = motionTracker.isWalking(now),
            steps = motionTracker.eventCount(now),
            poweredOn = ev?.poweredOn == true,
            gearP = ev?.isGearP() == true,
            connected = env.connected,
            pocket = pocketSense.inPocket,
        )
        val fusion = PresenceFusion.update(obs)
        // 车门关闭事件只能来自车况翻转；手机运动事件不能冒充“车门关闭”。
        val doorKnownNow = ev?.doorKnown == true
        val doorOpenNow = ev?.doorOpen == true
        val doorClosedEvent = doorKnownNow && lastDoorOpen == true && !doorOpenNow
        if (doorKnownNow) lastDoorOpen = doorOpenNow
        val presence = PresenceState.evaluate(
            PresenceState.Evidence(
                now = now,
                // raw 只用于尖峰门/强近场校验，判定仍只认 judged（官方六层链语义）。
                rssi = if (rssi == Int.MIN_VALUE) -999 else rssi,
                judged = if (judged == Int.MIN_VALUE) -999 else judged,
                walking = motionTracker.isWalking(now),
                departure = motionTracker.isDepartureActive(now),
                recentDoorEvent = doorClosedEvent,
                doorOpen = ev?.doorOpen == true,
                seatOccupied = env.seatOccupied,
                poweredOn = ev?.poweredOn == true,
                gearP = ev?.isGearP() == true,
                // 行驶证据（审计 P0-3 修复）：只有「车速已知且 >0」才算在行驶。
                // 原「gear != P 即行驶」没有速度条件：D 档驻车/等红灯（车速 0）会被
                // 硬钉成 IN_CAR 0.99，离车判定被永久压制 → 离车不锁。
                // 挡位非 P 但车速未知/为 0 时不再伪造行驶证据；此时若真的在行车，
                // MotionGate 的 NOT_PARK / SceneGuard 的 DRIVING 拦截链仍会兜底拦锁。
                driving = ev?.speedKnown == true && ev.speedKmh > 0,
                pocketOffsetDb = pocketOffset,
                fusionZone = fusion.zone.name,
                fusionConfidence = fusion.confidence,
            ),
        )
        // ROADMAP A1：HMM 四态观测（IN_CAR/NEAR/LEAVING/OUTSIDE 前向滤波）。
        // 并行于 PresenceState 评估之后运行：输出只挂到 Tick.hmmZone/hmmConfidence，
        // 判定决策链完全不动（观测阶段，真机标定后再切决策）。车速证据取自车况
        // speedKph（已知才传），运动证据与在场判定同源（MotionTracker）。
        val hmmResult = presenceHmm.observe(
            PresenceHmm.Observation(
                judged = judged,
                walking = motionTracker.isWalking(now),
                departure = motionTracker.isDepartureActive(now),
                speedKmh = if (ev?.speedKnown == true && ev.speedKmh >= 0) ev.speedKmh else null,
            ),
        )
        return FusedEvidence(ev, presence, fusion, hmmResult)
    }

    /** E1 阶段 3：车内停留宽限（judged≥-60 持续时 LEAVING 延长 120s，qinl 实测语义）。 */
    private fun applyGrace(now: Long, judged: Int): Boolean {
        val inCarRssiOk = judged != Int.MIN_VALUE && judged >= SceneGuard.IN_CAR_RSSI_DB
        if (inCarRssiOk) {
            leavingGraceUntil = now + IN_CAR_GRACE_MS
        }
        return now < leavingGraceUntil
    }

    /** E1 阶段 4：运动门（只读车况原始字段，判定自动动作是否放行）。 */
    private fun gateMotion(snapshot: VehicleSnapshot?): MotionGate.Check = MotionGate.check(snapshot)

    /** E1 阶段 5：暂停层 + 滞回保持 + 决策分支（照 qinl when 链逐条）。 */
    private fun decideAction(
        now: Long,
        stage: Stage,
        snapshot: VehicleSnapshot?,
        env: Env,
        sw: Switches,
    ): Outcome {
        val judged = stage.judged
        // 临时下车（开关或 TEMP_AWAY 窗口）：只压制锁车族动作，解锁照常判定。
        // 等价 SceneGuard.Input.tempPark；但云兜底/锁车复核不经过 SceneGuard，
        // 这里一并挡住，避免停采 5min 后被误判为失联而发云端补锁。
        val lockSuppressed = sw.tempPark || env.tempAwayActive
        var judgment = stage.fused.presence.reason
        var blockReason = ""

        // 暂停层：临时暂停 / 洗车暂停 / 充电暂停（暂停优先于一切自动动作）。
        val decision = if (env.tempPaused) {
            judgment = "守护已临时暂停"
            blockReason = SceneGuard.BlockReason.TEMP_PAUSED.label
            Decision.PAUSED
        } else if (sw.washMode && now < washUntil) {
            judgment = "洗车模式暂停中（剩余${washUntil - now}ms）"
            blockReason = SceneGuard.BlockReason.TEMP_PAUSED.label
            Decision.PAUSED
        } else if (sw.pauseWhenCharging && env.charging) {
            judgment = "充电中，自动控制已暂停"
            blockReason = SceneGuard.BlockReason.CHARGING.label
            Decision.PAUSED
        } else {
            // 滞回保持：靠近/离开分别累计保持时长，防抖（照 qinl rawHold 语义）。
            // 广播稀疏期（judged==MIN_VALUE）按官方 advFallback 语义「保持旧判定」，
            // 计时器不清零：否则每 3s 一个样本间隔就会把 nearHold/leaveHold 清零，
            // 滞回永远攒不满（靠近罚站/离车不锁的共同根因，审计 P0-2）。
            // 只有出现反方向的真实判定（有样本且不满足条件）才清零。
            val nearNow = judged != Int.MIN_VALUE &&
                judged >= PresenceState.enterDb - stage.pocketOffset
            // 官方 farConfirm：判定值持续低于离开阈值 5s 才锁车（不再绑在 zone 上，
            // LEAVING latch 过期后 zone 变 UNKNOWN 会重置计时）。
            val leaveNow = judged != Int.MIN_VALUE &&
                judged <= PresenceState.exitDb
            nearSince = when {
                // 无样本：短断采（≤30s，与净化链 SAMPLE_GAP_RESET_MS 同源）保留计时器，
                // 超长断采（净化链已重建）或从未有过样本 → 重新累计。
                judged == Int.MIN_VALUE ->
                    if (lastSampleAt == 0L || now - lastSampleAt > SAMPLE_GAP_RESET_MS) 0L else nearSince
                nearNow -> if (nearSince == 0L) now else nearSince
                else -> 0L
            }
            leaveSince = when {
                judged == Int.MIN_VALUE ->
                    if (lastSampleAt == 0L || now - lastSampleAt > SAMPLE_GAP_RESET_MS) 0L else leaveSince
                leaveNow -> if (leaveSince == 0L) now else leaveSince
                else -> 0L
            }
            val nearHoldOk = nearNow && now - nearSince >= NEAR_HOLD_MS
            val leaveHoldOk = leaveNow && now - leaveSince >= LEAVE_HOLD_MS

            // 补锁布防到期：清空并标记超时，同一段离场证据内不再重复布防。
            if (lockRearmUntil > 0L && now >= lockRearmUntil) {
                lockRearmUntil = 0L
                lockRearmReason = ""
                lockRearmExpired = true
            }
            val rearmActive = lockRearmUntil > 0L
            // 离场证据中断（人回来/信号恢复）：本轮结束，下一次离场允许重新布防/锁车。
            if (!leaveHoldOk) lockRearmExpired = false

            // 场景守卫输入（由本 tick 实测数据装配，照 qinl 语义逐条）。
            val sgInput = SceneGuard.Input(
                charging = env.charging,
                tempPaused = env.tempPaused,
                vehicle = snapshot,
                lastRssi = judged,
                connected = env.connected,
                near = nearNow,
                leavingGraceActive = stage.leavingGraceActive,
                powerValid = stage.fused.ev?.poweredKnown == true,
                vehicleFresh = isFresh(snapshot, now),
                relaxed = true,
                windowBlockEnabled = false,
                blockLockWhenPowered = false,
                pauseWhenCharging = sw.pauseWhenCharging,
                // TEMP_AWAY 并入场景守卫的临时下车拦截：锁车方向拦截，解锁方向不受影响。
                tempPark = lockSuppressed,
            )

            // 已确认离场（车外/离开中）：锁车复核只在这个状态下补发。
            val away = stage.fused.presence.zone == PresenceState.Zone.OUTSIDE ||
                stage.fused.presence.zone == PresenceState.Zone.LEAVING
            // 服务重启静默期：暂停层（PAUSED）仍优先返回，其余自动动作一律 NONE。
            val d = if (now < env.quietUntil) {
                judgment = "服务重启静默期"
                Decision.NONE
            } else when {
                // 失联 5min 补锁（无样本超时 + 自动锁车总开关 + 云端兜底开关 → 交给云端链处理）。
                // 单独输出 CLOUD_LOCK：执行器必须走云端通道，不能复用普通 BLE 锁车链。
                // ROADMAP A3：兜底 FAILED（执行链不回 reportLockOk）时 60s 后即可重试，
                // 避免一次云控失败让本周期锁车报废 10min；成功路径（reportLockOk 已回）
                // 仍按 10min 间隔防云端风暴，语义保持。
                !lockSuppressed &&
                    judged == Int.MIN_VALUE && lastSampleAt > 0L &&
                    now - lastSampleAt >= LOSS_LOCK_MS &&
                    now - lastSampleAt <= LOSS_LOCK_MAX_AGE_MS &&
                    now - lastCloudLockAt >=
                    (if (lastCloudLockOk) CLOUD_LOCK_INTERVAL_SUCCESS_MS else CLOUD_LOCK_INTERVAL_MS) &&
                    sw.autoLock && sw.cloudFallback -> {
                    lastCloudLockAt = now
                    Decision.CLOUD_LOCK
                }

                // 锁车复核：只在「已确认离场」时补发，且单轮最多 MAX_LOCK_RECHECKS 次。
                // 不在车内/不确定时补锁，也不在用户走近解锁途中补锁（nearHoldOk 期间取消）。
                // 无车况（snapshot==null）时不再补发：`?.locked?.value != true` 恒真会让
                // 复核链在车况不可达时空转发帧（被执行链 STATE_UNKNOWN 拦截仍占额度，
                // 3 次耗尽后本周期锁车彻底结束）。无车况视为「无法确认」，等执行链/云链
                // 回馈或车况恢复（审计 P1-12）。
                !lockSuppressed && lastLockAt > 0L && sw.autoLock && away && !nearHoldOk &&
                    lockRecheckCount < MAX_LOCK_RECHECKS &&
                    now - lastLockAt >= LOCK_RECHECK_MS &&
                    snapshot != null && snapshot.locked.value != true -> {
                    lockRecheckCount++
                    // 以本次复核为新的计时起点：3 次复核按 5s 间隔补发，而不是同 tick 连发。
                    lastLockAt = now
                    Decision.LOCK_RECHECK
                }
                // 3min 布防补锁：被门/尾箱/引擎盖拦下后，场景恢复且仍在离场时补发一次。
                // 仍完整经过 MotionGate + SceneGuard（lockChainDecision 内部），不绕过拦截链。
                rearmActive && leaveHoldOk && sw.autoLock -> {
                    if (!stage.motion.allow) {
                        blockReason = stage.motion.reason
                        judgment = "运动门拦截：${stage.motion.detail}"
                        Decision.NONE
                    } else {
                        val lock = lockChainDecision(sw, snapshot, now, sgInput, stage.motion)
                        if (lock.isLockFamily()) {
                            // 补锁成功：清空布防；后续重复锁车由 20s 冷却与复核链兜底。
                            clearLockRearm()
                        } else {
                            val pd = pendingSceneDecision
                            if (pd != null && !pd.allow && pd.reason.isLockRearmBlock()) {
                                // 仍被门/尾箱/引擎盖拦住：只更新原因，不刷新 3min 窗口。
                                lockRearmReason = pd.reason.label
                            }
                        }
                        lock
                    }
                }

                // 离开锁车（含锁车后熄火 / 锁车自动关窗的伴随决策）。
                leaveHoldOk && sw.autoLock && !lockRearmExpired -> {
                    if (!stage.motion.allow) {
                        // 运动门拦截：行车/非 P/未知 → 不动作（拦截链由阶段 3 记录原因）。
                        blockReason = stage.motion.reason
                        judgment = "运动门拦截：${stage.motion.detail}"
                        Decision.NONE
                    } else {
                        val lock = lockChainDecision(sw, snapshot, now, sgInput, stage.motion)
                        if (lock == Decision.NONE) {
                            val pd = pendingSceneDecision
                            if (pd != null && !pd.allow && pd.reason.isLockRearmBlock()) {
                                // 锁车被门态拦下：布防 3min；后续拦截只更新原因，不延长窗口。
                                if (lockRearmUntil == 0L) {
                                    lockRearmUntil = now + LOCK_REARM_MS
                                }
                                lockRearmReason = pd.reason.label
                            }
                        }
                        lock
                    }
                }

                // 靠近解锁（临时下车模式不拦解锁，照 qinl 语义）。
                nearHoldOk -> nearUnlockDecision(sw, nearHoldOk, sgInput)
                // 其余无动作。
                else -> {
                    blockReason = ""
                    judgment = stage.fused.presence.reason
                    Decision.NONE
                }
            }
            d
        }
        if (blockReason.isEmpty()) {
            val pd = pendingSceneDecision
            blockReason = if (pd != null && !pd.allow) pd.reason.label else ""
        }
        judgment = judgment.ifEmpty { stage.fused.presence.reason }
        return Outcome(decision, judgment, blockReason)
    }

    /** E1 阶段 6：冷却计时/锁车 latch/计数器落账 + Tick 装配。 */
    private fun finalizeTick(now: Long, stage: Stage, outcome: Outcome): Tick {
        val decision = outcome.decision
        val judgment = outcome.judgment
        val blockReason = outcome.blockReason
        lastDecision = decision
        // 官方冷却计时：只统计引擎实际输出的自动动作（NONE/PAUSED 不占冷却）。
        when (decision) {
            Decision.UNLOCK -> lastAutoUnlockAt = now
            Decision.LOCK,
            Decision.LOCK_RECHECK,
            Decision.CLOUD_LOCK,
            Decision.LOCK_CLOSE_WINDOWS,
            Decision.LOCK_FLAMEOUT -> lastAutoLockAt = now
            else -> Unit
        }
        // 锁车确认回写：锁车族动作成功后由执行层调用，锁定复核计时起点并清零额度。
        // （P0-3 修复：此前只有单测调用本方法，真实执行链从未接线，导致 LOCK_RECHECK
        //  分支每 5s 重复刷新 lastLockAt，与注释“3 次复核”矛盾。）
        if (decision.isLockFamily()) {
            lockConfirmed = true
        }
        if (stage.judged != Int.MIN_VALUE) sampleCount++
        lastTickZone = stage.fused.presence.zone.name
        lastTickFusion = stage.fused.fusion.zone.name
        lastTickBlockReason = blockReason
        lastTickAt = now
        RssiBus.setJudgment(judgment)
        return Tick(
            at = now,
            decision = decision,
            zone = stage.fused.presence.zone,
            fusionZone = stage.fused.fusion.zone,
            fusionConfidence = stage.fused.fusion.confidence,
            motion = stage.motion,
            sceneDecision = pendingSceneDecision,
            judgment = judgment,
            blockReason = blockReason,
            // ROADMAP A1：HMM 观测输出（只记录，不参与决策）。
            hmmZone = stage.fused.hmm.zone,
            hmmConfidence = stage.fused.hmm.confidence,
        )
    }

    // ---- 内部：阈值 / 子决策 ----

    /**
     * 阈值缓存（ROADMAP A4）：tick 首部一次读入，后续 loadThresholds 复用。
     * 键→原始字符串快照；缺失键为 null。
     */
    @Volatile
    private var thresholdsCache: Map<String, String?> = emptyMap()

    /** tick 首部刷新阈值缓存（一次 store 读）。 */
    private fun refreshThresholdsCache() {
        val st = store
        thresholdsCache = if (st == null) {
            mapOf(ENTER_DB_KEY to null, LEAVE_DB_KEY to null)
        } else {
            // 安全读 prefs：历史 Int 值会让 getString 抛 ClassCastException，按缺失处理。
            val readSafe = { key: String ->
                try {
                    st.read(key)
                } catch (_: ClassCastException) {
                    null
                }
            }
            mapOf(ENTER_DB_KEY to readSafe(ENTER_DB_KEY), LEAVE_DB_KEY to readSafe(LEAVE_DB_KEY))
        }
    }

    /**
     * 读当前阈值（guard_enter_db / guard_leave_db 均为字符串）。
     * ROADMAP A4：改读 [thresholdsCache]（tick 首部刷新），不再每 tick 两次读 store。
     *
     * @return enter to leave；未绑定 store / 缓存缺失 / 解析失败 / 越界 / enter≤leave 时回退官方默认。
     */
    private fun loadThresholds(): Pair<Int, Int> {
        val enter = thresholdsCache[ENTER_DB_KEY]?.trim()?.toIntOrNull()
        val leave = thresholdsCache[LEAVE_DB_KEY]?.trim()?.toIntOrNull()
        return if (enter != null && leave != null &&
            enter in THRESHOLD_MIN_DB..THRESHOLD_MAX_DB &&
            leave in THRESHOLD_MIN_DB..THRESHOLD_MAX_DB &&
            enter > leave
        ) {
            enter to leave
        } else {
            DEFAULT_ENTER_DB to DEFAULT_LEAVE_DB
        }
    }

    /** 安全读 prefs（历史 Int 值按缺失处理）；ROADMAP A4 后仅 refreshThresholdsCache 快照使用。 */
    private fun readPref(key: String): String? = try {
        store?.read(key)
    } catch (_: ClassCastException) {
        null
    }

    private var pendingSceneDecision: GuardDecision? = null

    /** 靠近解锁链判定：开关 OFF / 口袋静默 / 滞回未满 / SceneGuard 拦截 全部短路。 */
    private fun nearUnlockDecision(
        sw: Switches,
        nearHoldOk: Boolean,
        sgInput: SceneGuard.Input,
    ): Decision {
        if (!sw.autoUnlock) {
            pendingSceneDecision = null
            return Decision.NONE
        }
        // 口袋静默期：翻转后 3s 内不判（塞兜/掏出台阶不当成走近）。
        if (pocketSense.isGuardActive(slotNow)) {
            pendingSceneDecision = null
            return Decision.NONE
        }
        if (!nearHoldOk) {
            pendingSceneDecision = null
            return Decision.NONE
        }
        // 官方冷却：距上次自动解锁 <30s，或自动锁车后 <20s，不重复解锁
        //（后者避免锁车后用户贴着车走触发“拉门上电”）。时间戳 0=从未发生。
        if ((lastAutoUnlockAt > 0L && slotNow - lastAutoUnlockAt < AUTO_UNLOCK_MIN_GAP_MS) ||
            (lastAutoLockAt > 0L && slotNow - lastAutoLockAt < AUTO_UNLOCK_AFTER_LOCK_MS)
        ) {
            pendingSceneDecision = null
            return Decision.NONE
        }
        val d = sceneGuard.decide(true, sgInput)
        pendingSceneDecision = d
        sceneGuard.syncScene(d.scene, d.reason)
        // 走近解锁成功：本轮离车结束，取消未完成的锁车复核（lastLockAt/count 一并清零）。
        if (d.allow) {
            cancelLockReview()
            clearLockRearm()
            return Decision.UNLOCK
        }
        return Decision.NONE
    }

    /** 锁车链判定：锁车 → （开启时）自动关窗 / 锁车后熄火 的伴随决策。 */
    private fun lockChainDecision(
        sw: Switches,
        snapshot: VehicleSnapshot?,
        now: Long,
        sgInput: SceneGuard.Input,
        motion: MotionGate.Check,
    ): Decision {
        // 口袋翻转静默期：塞兜/掏出瞬间双方向都不判（官方 PocketSense 语义）。
        if (pocketSense.isGuardActive(now)) {
            pendingSceneDecision = null
            return Decision.NONE
        }
        if (!motion.allow) {
            pendingSceneDecision = null
            return Decision.NONE
        }
        val d = sceneGuard.decide(false, sgInput)
        pendingSceneDecision = d
        sceneGuard.syncScene(d.scene, d.reason)
        if (!d.allow) return Decision.NONE
        // 官方冷却：距上次自动锁车 <20s 不重复锁车。3min 布防补锁也经过这里。
        // 放在 SceneGuard 之后：冷却期内仍要能看到并记录门/尾箱拦截，避免告警被冷却吞掉。
        if (lastAutoLockAt > 0L && now - lastAutoLockAt < AUTO_LOCK_MIN_GAP_MS) {
            return Decision.NONE
        }

        // 只在本轮离车第一次锁车时启动复核计时：leaveHold 每个 tick 都成立，
        // 若每次都刷新 lastLockAt，锁车复核会永远不到 5s，复核形同虚设。
        if (lastLockAt == 0L) lastLockAt = now
        // 注意：以下伴随决策不在这里发帧。执行器必须先发 LOCK 并确认锁车成功，
        // 再执行关窗 / 熄火（见 GuardActionExecutor 的串行链）。
        if (sw.autoCloseWindowsOnLock && anyWindowOpen(snapshot)) {
            return Decision.LOCK_CLOSE_WINDOWS
        }
        if (sw.flameoutOnLock) {
            // 熄火前置：执行器在锁车确认后用新鲜车况重新过 IgnitionGate，此处只输出伴随决策。
            return Decision.LOCK_FLAMEOUT
        }
        return Decision.LOCK
    }

    /** 车况新鲜度（observedAt 在有效期内；无车况按过期处理 fail-closed）。 */
    private fun isFresh(snapshot: VehicleSnapshot?, now: Long): Boolean {
        val at = snapshot?.observedAt ?: return false
        return at > 0L && now - at <= VEHICLE_FRESH_MS
    }

    private fun anyWindowOpen(snapshot: VehicleSnapshot?): Boolean =
        snapshot != null && snapshot.windowsOpen.values.any { it.value == true }

    /** 当前时刻（内部子决策使用；由 [tick] 传入的 now 同步）。 */
    @Volatile
    private var slotNow: Long = 0L

    /** 累计有效样本数（诊断自检）。 */
    @Volatile
    private var sampleCount = 0L

    /**
     * 守护自检快照（阶段 4：供设置页导出）。
     *
     * @param sampleCount 累计有效 RSSI 样本数
     * @param lastJudgment 最近一次判定文案
     * @param lastZone 最近在场判定
     * @param lastFusion 最近融合区域
     * @param lastBlockReason 最近拦截原因
     * @param lastDecision 最近决策
     * @param lastTickAt 最近 tick 时刻
     */
    data class Diagnostics(
        val sampleCount: Long,
        val lastJudgment: String,
        val lastZone: String,
        val lastFusion: String,
        val lastBlockReason: String,
        val lastDecision: String,
        val lastTickAt: Long,
    )

    /** 生成自检快照（只读，供设置页导出/诊断）。 */
    @Synchronized
    fun diagnostics(): Diagnostics = Diagnostics(
        sampleCount = sampleCount,
        lastJudgment = RssiBus.lastJudgment,
        lastZone = lastTickZone,
        lastFusion = lastTickFusion,
        lastBlockReason = lastTickBlockReason,
        lastDecision = lastDecision.name,
        lastTickAt = lastTickAt,
    )

    @Volatile
    private var lastTickZone = "--"
    @Volatile
    private var lastTickFusion = "--"
    @Volatile
    private var lastTickBlockReason = ""
    @Volatile
    private var lastTickAt = 0L

    /** 服务停止时复位（断链重连后重置滞回，照 qinl reset 语义）。 */
    fun reset() {
        motionTracker.reset()
        pocketSense.stop()
        rssiFilter.reset()
        presenceHmm.reset()
        leavingGraceUntil = 0L
        nearSince = 0L
        leaveSince = 0L
        lastSampleAt = 0L
        lastJudged = Int.MIN_VALUE
        lastPocket = false
        lastDoorOpen = null
        lastLockAt = 0L
        lockConfirmed = false
        lastAutoUnlockAt = 0L
        lastAutoLockAt = 0L
        lockRearmUntil = 0L
        lockRearmReason = ""
        lockRearmExpired = false
        lastCloudLockAt = 0L
        lastCloudLockOk = false
        lockRecheckCount = 0
        washUntil = 0L
        pendingSceneDecision = null
        // ROADMAP A4：reset 后缓存失效（无样本期间可能被外部改过 prefs），下次 tick 重建。
        switchesCache = null
        thresholdsCache = emptyMap()
        PresenceFusion.resetState()
    }

    /** 开启洗车模式：暂停 30min。 */
    fun startWashMode(now: Long) {
        washUntil = now + WASH_PAUSE_MS
    }

    /** 关闭洗车模式。 */
    fun stopWashMode() {
        washUntil = 0L
    }

    /** 记录一次锁车成功（锁车复核计时起点；新一轮复核额度恢复，布防补锁视为已完成）。 */
    fun reportLockOk(now: Long) {
        lastLockAt = now
        lastAutoLockAt = now
        lockRecheckCount = 0
        lockConfirmed = false
        // ROADMAP A3：成功路径语义保持——标记上次云兜底已成功，下一次云兜底
        // 仍按 CLOUD_LOCK_INTERVAL_SUCCESS_MS(10min) 间隔防云端风暴。
        lastCloudLockOk = true
        clearLockRearm()
    }

    /** 记录一次解锁成功：取消本轮锁车复核（lastLockAt/count 清零）并撤销布防。 */
    fun reportUnlock() {
        cancelLockReview()
        clearLockRearm()
    }

    /** 取消锁车复核（走近解锁成功/手动解锁后调用）。 */
    private fun cancelLockReview() {
        lastLockAt = 0L
        lockRecheckCount = 0
        lockConfirmed = false
    }

    /** 清空布防补锁状态（成功补锁/解锁/锁车确认后调用），并允许下一轮重新布防。 */
    private fun clearLockRearm() {
        lockRearmUntil = 0L
        lockRearmReason = ""
        lockRearmExpired = false
    }

    /** 决策是否属于锁车族（含复核/云端/关窗/熄火伴随链）。 */
    private fun Decision.isLockFamily(): Boolean = this == Decision.LOCK ||
        this == Decision.LOCK_RECHECK ||
        this == Decision.CLOUD_LOCK ||
        this == Decision.LOCK_CLOSE_WINDOWS ||
        this == Decision.LOCK_FLAMEOUT

    /** 会触发 3min 布防补锁的门态拦截原因（qinl CarStateGate 语义）。 */
    private fun SceneGuard.BlockReason.isLockRearmBlock(): Boolean = this == SceneGuard.BlockReason.DOOR_OPEN ||
        this == SceneGuard.BlockReason.TRUNK_OPEN ||
        this == SceneGuard.BlockReason.HOOD_OPEN

    /**
     * 补锁布防状态（服务通知/日志/自检用）。
     *
     * @param active 3min 窗口是否仍有效
     * @param until 布防截止时刻（ms）
     * @param remainingMs 剩余毫秒（未布防时为 0）
     * @param reason 触发布防的门态原因
     * @param expired 本轮离车布防是否已超时（超时后同段离场不再布防）
     */
    data class LockRecovery(
        val active: Boolean,
        val until: Long,
        val remainingMs: Long,
        val reason: String,
        val expired: Boolean,
    )

    /** 当前补锁布防状态。 */
    fun lockRecoveryState(now: Long = slotNow): LockRecovery {
        val active = lockRearmUntil > 0L && now < lockRearmUntil
        return LockRecovery(
            active = active,
            until = lockRearmUntil,
            remainingMs = if (active) lockRearmUntil - now else 0L,
            reason = lockRearmReason,
            expired = lockRearmExpired,
        )
    }

    /** 最近一次决策。 */
    fun lastDecision(): Decision = lastDecision
}
