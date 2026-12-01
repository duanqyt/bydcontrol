package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.runtime.presence.GuardDecision
import com.dphonor.roadbook.core.runtime.presence.MotionGate
import com.dphonor.roadbook.core.runtime.presence.MotionTracker
import com.dphonor.roadbook.core.runtime.presence.PocketSense
import com.dphonor.roadbook.core.runtime.presence.PresenceFusion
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
 *  - 口袋静默 3s（[PocketSense.isGuardActive]），口袋解锁阈值偏移照 [PocketSense.offsetDb]；
 *  - 锁车复核 LOCK_RECHECK：锁车后 5s 车况未确认 → 补发复核（语料 11:54:37/11:54:40）；
 *  - 失联补锁：无样本 5min 后尝试补锁（LOSS_LOCK_MS）。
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
        /** 锁车复核：锁车后车况未确认，补发一次锁车（LOCK_RECHECK）。 */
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
    /** 洗车模式暂停截止时刻。 */
    private var washUntil = 0L
    /** 最近一次决策。 */
    @Volatile
    private var lastDecision: Decision = Decision.NONE

    init {
        val st = store ?: InMemoryKeyValueStore()
        PresenceState.bind(st)
        PresenceFusion.load(st)
        pocketSense.offsetDb = 10
    }

    companion object {
        /** 失联补锁：无有效样本 5min 后尝试补锁。 */
        const val LOSS_LOCK_MS = 5L * 60L * 1000L
        /** 洗车模式暂停时长 30min。 */
        const val WASH_PAUSE_MS = 30L * 60L * 1000L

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
        /** 离开滞回保持。 */
        private const val LEAVE_HOLD_MS = 5_000L
        /** 锁车复核窗口：锁车后 5s 车况未确认则补发复核。 */
        private const val LOCK_RECHECK_MS = 5_000L
    }

    /** 当前开关（从 [store] 读取；未绑定 store 时全默认 OFF）。 */
    fun switches(): Switches = store?.let { SwitchKeys.read(it) } ?: Switches()

    /** 暴露场景守卫实例（执行器复用同一实例，保证判定状态一致）。 */
    fun sceneGuard(): SceneGuard = sceneGuard

    /** 写入开关（设置页调用；默认全 OFF 不受影响）。 */
    fun setSwitches(s: Switches) {
        val st = store ?: return
        SwitchKeys.write(st, s)
    }

    /** 开启/关闭单个开关。 */
    fun setSwitch(key: String, on: Boolean) {
        val st = store ?: return
        val cur = SwitchKeys.read(st)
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
     * @param now      当前时刻（ms）
     * @param rssi     原始 RSSI（dBm）；Int.MIN_VALUE=本 tick 无样本
     * @param snapshot 车况快照（可 null=无车况）
     * @param env      传感器/环境输入
     * @return 判定结果 [Tick]
     */
    fun tick(now: Long, rssi: Int, snapshot: VehicleSnapshot?, env: Env = Env()): Tick {
        slotNow = now
        val sw = switches()

        // 0) 阈值同源：每 tick 从 store 读 guard_enter_db / guard_leave_db（字符串），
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
        val pocketOffset = if (pocketNow) pocketSense.offsetDb else 0

        // 1) RSSI 净化：原始值喂净化链，judged 取净化值；总线按 raw/judged 双线记录。
        //    短时断采（口袋遮挡/广播稀疏）保留净化窗，超过 30s 才复位，避免掏出后瞬跳。
        val judged = when {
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

        // 2) 融合 + 在场判定（照 qinl 调用图：PresenceFusion → PresenceState）。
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
                driving = (ev?.speedKnown == true && ev.speedKmh > 0) ||
                    (ev?.gearKnown == true && ev.gear != Gear.P),
                pocketOffsetDb = pocketOffset,
                fusionZone = fusion.zone.name,
                fusionConfidence = fusion.confidence,
            ),
        )

        // 3) 车内停留宽限：judged≥-60 持续时 LEAVING 延长 120s（qinl 实测语义）。
        val inCarRssiOk = judged != Int.MIN_VALUE && judged >= SceneGuard.IN_CAR_RSSI_DB
        if (inCarRssiOk) {
            leavingGraceUntil = now + IN_CAR_GRACE_MS
        }
        val leavingGraceActive = now < leavingGraceUntil

        // 4) 运动门（只读车况原始字段，判定自动动作是否放行）。
        val motion = MotionGate.check(snapshot)

        // 5) 决策（默认 NONE；所有自动化开关 OFF 时输出恒为 NONE 或 PAUSED）。
        val decision: Decision
        var sceneDecision: GuardDecision? = null
        var judgment = presence.reason
        var blockReason = ""

        // 暂停层：临时暂停 / 洗车暂停 / 充电暂停（暂停优先于一切自动动作）。
        decision = if (env.tempPaused) {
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
            val nearNow = judged != Int.MIN_VALUE &&
                judged >= PresenceState.enterDb - pocketOffset
            // 官方 farConfirm：判定值持续低于离开阈值 5s 才锁车（不再绑在 zone 上，
            // LEAVING latch 过期后 zone 变 UNKNOWN 会重置计时）。
            val leaveNow = judged != Int.MIN_VALUE &&
                judged <= PresenceState.exitDb
            nearSince = if (nearNow) if (nearSince == 0L) now else nearSince else 0L
            leaveSince = if (leaveNow) if (leaveSince == 0L) now else leaveSince else 0L
            val nearHoldOk = nearNow && now - nearSince >= NEAR_HOLD_MS
            val leaveHoldOk = leaveNow && now - leaveSince >= LEAVE_HOLD_MS

            // 场景守卫输入（由本 tick 实测数据装配，照 qinl 语义逐条）。
            val sgInput = SceneGuard.Input(
                charging = env.charging,
                tempPaused = env.tempPaused,
                vehicle = snapshot,
                lastRssi = judged,
                connected = env.connected,
                near = nearNow,
                leavingGraceActive = leavingGraceActive,
                powerValid = ev?.poweredKnown == true,
                vehicleFresh = isFresh(snapshot, now),
                relaxed = true,
                windowBlockEnabled = false,
                blockLockWhenPowered = false,
                pauseWhenCharging = sw.pauseWhenCharging,
                tempPark = sw.tempPark,
            )

            val d = when {
                // 失联 5min 补锁（无样本超时 + 自动锁车总开关 + 云端兜底开关 → 交给云端链处理）。
                judged == Int.MIN_VALUE && now - lastSampleAt > LOSS_LOCK_MS &&
                    sw.autoLock && sw.cloudFallback -> {
                    Decision.LOCK
                }

                // 锁车复核：上次锁车后 5s 车况未确认 locked → 补发复核（自动锁车总开关开启时）。
                lastLockAt > 0L && sw.autoLock &&
                    now - lastLockAt >= LOCK_RECHECK_MS &&
                    snapshot?.locked?.value != true -> {
                    Decision.LOCK_RECHECK
                }

                // 离开锁车（含锁车后熄火 / 锁车自动关窗的伴随决策）。
                leaveHoldOk && sw.autoLock -> {
                    if (!motion.allow) {
                        // 运动门拦截：行车/非 P/未知 → 不动作（拦截链由阶段 3 记录原因）。
                        blockReason = motion.reason
                        judgment = "运动门拦截：${motion.detail}"
                        Decision.NONE
                    } else {
                        lockChainDecision(sw, snapshot, now, sgInput, motion)
                    }
                }

                // 靠近解锁（临时下车模式不拦解锁，照 qinl 语义）。
                nearHoldOk -> nearUnlockDecision(sw, nearHoldOk, sgInput)
                // 其余无动作。
                else -> {
                    blockReason = ""
                    judgment = presence.reason
                    Decision.NONE
                }
            }
            if (blockReason.isEmpty()) {
                val pd = pendingSceneDecision
                blockReason = if (pd != null && !pd.allow) pd.reason.label else ""
            }
            judgment = judgment.ifEmpty { presence.reason }
            sceneDecision = pendingSceneDecision
            d
        }

        lastDecision = decision
        if (judged != Int.MIN_VALUE) sampleCount++
        lastTickZone = presence.zone.name
        lastTickFusion = fusion.zone.name
        lastTickBlockReason = blockReason
        lastTickAt = now
        RssiBus.setJudgment(judgment)
        return Tick(
            at = now,
            decision = decision,
            zone = presence.zone,
            fusionZone = fusion.zone,
            fusionConfidence = fusion.confidence,
            motion = motion,
            sceneDecision = sceneDecision,
            judgment = judgment,
            blockReason = blockReason,
        )
    }

    // ---- 内部：阈值 / 子决策 ----

    /**
     * 读当前阈值（guard_enter_db / guard_leave_db 均为字符串）。
     *
     * @return enter to leave；未绑定 store / 缺失 / 解析失败 / 越界 / enter≤leave 时回退官方默认。
     */
    private fun loadThresholds(): Pair<Int, Int> {
        val enter = readPref(ENTER_DB_KEY)?.trim()?.toIntOrNull()
        val leave = readPref(LEAVE_DB_KEY)?.trim()?.toIntOrNull()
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

    /** 安全读 prefs：历史 Int 值会让 getString 抛 ClassCastException，按缺失处理。 */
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
        val d = sceneGuard.decide(true, sgInput)
        pendingSceneDecision = d
        sceneGuard.syncScene(d.scene, d.reason)
        return if (d.allow) Decision.UNLOCK else Decision.NONE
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

        lastLockAt = now
        // 锁车伴随：先关窗再熄火（顺序照 qinl：先确保车窗关闭再熄火）。
        if (sw.autoCloseWindowsOnLock && anyWindowOpen(snapshot)) {
            return Decision.LOCK_CLOSE_WINDOWS
        }
        if (sw.flameoutOnLock) {
            // 熄火前置：IgnitionGate 拦截链在阶段 3 执行；此处只输出伴随决策。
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
        leavingGraceUntil = 0L
        nearSince = 0L
        leaveSince = 0L
        lastSampleAt = 0L
        lastJudged = Int.MIN_VALUE
        lastPocket = false
        lastDoorOpen = null
        lastLockAt = 0L
        washUntil = 0L
        pendingSceneDecision = null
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

    /** 记录一次锁车成功（锁车复核计时起点）。 */
    fun reportLockOk(now: Long) {
        lastLockAt = now
    }

    /** 最近一次决策。 */
    fun lastDecision(): Decision = lastDecision
}
