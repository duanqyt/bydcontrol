package com.dphonor.roadbook.core.runtime.presence

import com.dphonor.roadbook.core.runtime.KeyValueStore

/**
 * v4.0-R 在场判定（纯 Kotlin，无 Android 依赖）。
 *
 * 设计原则（照抄 qinl runtime/PresenceState.kt）：
 *  - 只有正向证据才允许判 IN_CAR / LEAVING / OUTSIDE；没有正向证据就是 UNKNOWN。
 *  - UNKNOWN 完全不动（不自动锁、不 0x09）。
 *  - poweredOn / gearP / walking / steps=0 都不是“人在车内”的充分条件；
 *    入参刻意没有 connected：链路只证明“能不能发帧”，不证明“人在旁边”。
 *
 * 证据来源由守护服务组装：
 *  - departure：[MotionTracker] 的 DEPARTURE latch（2 个 step/accel 事件，保持 30s）；
 *  - walking：MOTION_ANY，只做辅助，不单独判下车；
 *  - recentDoorEvent / doorOpen：最近门开/关事件；
 *  - fusionZone / fusionConfidence：[PresenceFusion] 的连续输出，只作为一条证据；
 *  - seatOccupied：车型提供座椅占用时的强证据（没有就是 null）。
 *
 * OUTSIDE 的“两条独立证据”：
 *  1) judged <= exit(-82) 的空间证据，且 raw 不能比 judged 高 6dB 以上（尖峰门）；
 *  2) departure / 门关中至少一条“非 RSSI 推导”的独立证据。
 *     PresenceFusion 的 FAR/OUTSIDE 本身由 RSSI 推导，不能拿来和 judged 凑成两条证据。
 * 单条 -85/-90（即使融合层报 FAR）没有第二条独立证据时仍然只能是 UNKNOWN。
 *
 * 判定顺序：IN_CAR → OUTSIDE（信号已越过 exit 且有独立证据）→ LEAVING（死区内过渡）
 * → UNKNOWN。OUTSIDE 与 LEAVING 都只是“正向离车证据”，是否真的锁车仍由安全门决定。
 *
 * 适配：原 qinl 的在场策略（v4Policy）与手动补救（userInCarUntil / manualLockOkAt）
 * 散落在 GuardService 与 V4PresenceCard 中，本类把它们收拢成可测的纯逻辑状态：
 * 策略切换与手动补救都通过 [KeyValueStore] 持久化，阈值/滞回与 qinl 逐条一致。
 */
object PresenceState {

    enum class Zone(val label: String) {
        IN_CAR("车内"),
        LEAVING("离开中"),
        OUTSIDE("车外"),
        UNKNOWN("不确定"),
    }

    /** 策略：日常 / 车内可能留人（宠物）。 */
    enum class Policy(val label: String) {
        DAILY("日常"),
        PASSENGER("车内可能留人/宠物"),
    }

    /** 手动补救状态：用户明确确认离车可锁 / 用户确认在车内（30 分钟别锁）。 */
    enum class Remediation(val label: String) {
        NONE("无"),
        /** 车外锁车：手动锁车成功后的兜底状态，抑制自动补锁。 */
        LOCKED_OUTSIDE("已车外锁车"),
        /** 车内留人：用户点「车内留人，别锁」，保 30 分钟不自动锁车/熄火。 */
        HOLD_IN_CAR("车内留人，别锁"),
    }

    data class Evidence(
        val now: Long,
        val rssi: Int,
        val judged: Int,
        val walking: Boolean,
        val departure: Boolean,
        val recentDoorEvent: Boolean,
        val doorOpen: Boolean,
        val seatOccupied: Boolean?,
        val poweredOn: Boolean,
        val gearP: Boolean,
        /** 车速/挡位已明确显示车辆在行驶；这是比 RSSI 更强的“人在车内”证据。 */
        val driving: Boolean = false,
        /** 口袋遮挡补偿（dB）：仅放宽“靠近”方向阈值，离开阈值不补偿（官方 PocketSense）。 */
        val pocketOffsetDb: Int = 0,
        val fusionZone: String,
        val fusionConfidence: Float,
    )

    data class Result(
        val zone: Zone,
        val confidence: Float,
        val reason: String,
    )

    private const val PREF = "guard"
    private const val KEY_POLICY = "v4Policy"
    private const val KEY_USER_IN_CAR_UNTIL = "userInCarUntil"
    private const val KEY_MANUAL_LOCK_OK_AT = "manualLockOkAt"
    /** 「车内留人，别锁」的保持时长（qinl V4PresenceCard.IN_CAR_HOLD_MS）。 */
    const val IN_CAR_HOLD_MS = 30L * 60L * 1000L

    // 阈值唯一来源（收敛冲刺 P0-5）：-72/-82 与 data 模块 AutomationSettings
    // 的 ENTER_THRESHOLD_DB / LEAVE_THRESHOLD_DB 必须一致（core 不依赖 data，
    // 用注释锚定；UI 时序图阈值线读 AutomationSettings，判定读此处）。
    private const val ENTER_DB = -72
    private const val EXIT_DB = -82
    private const val STRONG_NEAR_RAW_DB = -70
    private const val MAX_RAW_JUDGED_SPIKE_DB = 6
    private const val FUSION_IN_CAR_MIN = 0.75f
    private const val FUSION_LEAVING_MIN = 0.60f
    private const val FUSION_FAR_MIN = 0.60f

    /** 当前生效阈值（由守护服务按标定/设置更新；默认 v4.0-R -72/-82）。 */
    @Volatile
    var enterDb: Int = ENTER_DB
        private set
    @Volatile
    var exitDb: Int = EXIT_DB
        private set

    /** 当前策略（持久化在 [store]）。 */
    @Volatile
    private var policy: Policy = Policy.DAILY

    /** 用户确认在车内的截止时刻（ms，0=未设置）。 */
    @Volatile
    private var userInCarUntil: Long = 0L

    /** 手动锁车成功时刻（ms，0=未发生）。 */
    @Volatile
    private var manualLockOkAt: Long = 0L

    private var store: KeyValueStore? = null

    /** 绑定持久化后端；未绑定时策略/补救状态只在内存中保留。 */
    fun bind(store: KeyValueStore) {
        this.store = store
        loadPersisted()
    }

    private fun loadPersisted() {
        val s = store ?: return
        policy = normalizePolicy(s.read(KEY_POLICY))
        userInCarUntil = s.read(KEY_USER_IN_CAR_UNTIL)?.toLongOrNull() ?: 0L
        manualLockOkAt = s.read(KEY_MANUAL_LOCK_OK_AT)?.toLongOrNull() ?: 0L
    }

    private fun persist() {
        val s = store ?: return
        s.write(KEY_POLICY, policy.name)
        s.write(KEY_USER_IN_CAR_UNTIL, userInCarUntil.toString())
        s.write(KEY_MANUAL_LOCK_OK_AT, manualLockOkAt.toString())
    }

    fun setThresholds(enter: Int, exit: Int) {
        if (enter in -120..-40 && exit in -120..-40 && enter > exit) {
            enterDb = enter
            exitDb = exit
        }
    }

    /** 当前策略。 */
    fun currentPolicy(): Policy = policy

    /**
     * 切换策略（日常 / 车内可能留人）。
     * 无效值忽略，保持原值。
     */
    fun setPolicy(value: String) {
        val next = normalizePolicy(value)
        if (next == policy) return
        policy = next
        persist()
    }

    /** 用户点「车内留人，别锁」：保 [IN_CAR_HOLD_MS] 不自动锁车/熄火；再点一次顺延。 */
    fun holdInCar(now: Long): Long {
        userInCarUntil = now + IN_CAR_HOLD_MS
        persist()
        return userInCarUntil
    }

    /** 撤销「车内留人」。 */
    fun clearHoldInCar() {
        if (userInCarUntil == 0L) return
        userInCarUntil = 0L
        persist()
    }

    /** 手动锁车成功：记录时刻，供守护抑制自动补锁。 */
    fun reportManualLockOk(now: Long) {
        manualLockOkAt = now
        persist()
    }

    /** 「车内留人」是否仍在有效期内。 */
    fun isHoldInCarActive(now: Long): Boolean = userInCarUntil > now

    /** 「车内留人」剩余毫秒；未生效时为 0。 */
    fun holdInCarRemainingMs(now: Long): Long =
        if (userInCarUntil > now) userInCarUntil - now else 0L

    /**
     * 当前手动补救状态。
     *
     * 判定顺序照抄 qinl：先「车内留人」有效期（USER_IN_CAR），再手动锁车兜底（车外锁车）。
     */
    fun remediation(now: Long): Remediation = when {
        isHoldInCarActive(now) -> Remediation.HOLD_IN_CAR
        manualLockOkAt > 0L -> Remediation.LOCKED_OUTSIDE
        else -> Remediation.NONE
    }

    fun evaluate(e: Evidence): Result {
        // 0) 车辆在行驶（车速/挡位已知且明确非 P）时，驾驶员一定在车内。
        //    这比 RSSI 更硬：既避免把“行车中”误判成车外，也保证自动锁车/熄火被
        //    MotionGate 之前的在场层就拦住。
        if (e.driving) {
            return Result(Zone.IN_CAR, 0.99f, "车速/挡位显示车辆在行驶")
        }
        // 1) 座椅占用是最强正向证据，不受信号强弱影响；乘客留车内时必须硬否决锁车/0x09。
        if (e.seatOccupied == true) {
            return Result(Zone.IN_CAR, 0.98f, "座椅占用（强正向证据）")
        }

        val rawKnown = e.rssi in -127..0
        val judgedKnown = e.judged in -127..0
        // walking 只是 MOTION_ANY，不参与四态判定；只有 departure latch 才是“下车运动”证据。
        val strongStableNear = rawKnown &&
            judgedKnown &&
            e.rssi >= STRONG_NEAR_RAW_DB - e.pocketOffsetDb &&
            e.judged >= enterDb - e.pocketOffsetDb
        // v4.0-R 尖峰门：raw 比 judged 高 6dB 以上时，这帧不能作为“离车”证据。
        val rawNotSpiking = !rawKnown || !judgedKnown ||
            kotlin.math.abs(e.rssi - e.judged) <= MAX_RAW_JUDGED_SPIKE_DB
        val doorClosedEvent = e.recentDoorEvent && !e.doorOpen
        val fusionInCar = zoneIs(e, "IN_CAR") && e.fusionConfidence >= FUSION_IN_CAR_MIN
        val fusionLeaving = zoneIs(e, "LEAVING") && e.fusionConfidence >= FUSION_LEAVING_MIN
        val fusionFar = (zoneIs(e, "FAR") || zoneIs(e, "OUTSIDE")) &&
            e.fusionConfidence >= FUSION_FAR_MIN

        // 2) IN_CAR 只有两条正向路径：座椅占用（上面已处理），或
        //    融合 IN_CAR 高置信 + 强稳定 RSSI + 无 departure/门事件。
        //    poweredOn/gearP 不作为条件，避免重演 19:25 的“上电=人在车内”。
        if (fusionInCar && strongStableNear && !e.departure && !e.recentDoorEvent) {
            return Result(
                Zone.IN_CAR,
                minOf(0.95f, maxOf(e.fusionConfidence, 0.80f)),
                "融合 IN_CAR 高置信 + 强稳定 RSSI + 无下车/门事件",
            )
        }

        // 3) OUTSIDE：信号已越过 exit，且至少还有一条“非 RSSI 推导”的独立证据。
        //    judged 本身只算第一条空间证据；departure/门关才是独立证据。
        //    融合 FAR/OUTSIDE 由 RSSI 推导，不能拿来和 judged 凑成两条独立证据。
        val signalOutside = judgedKnown && e.judged <= exitDb
        val independent = buildList {
            if (e.departure) add("下车运动")
            if (doorClosedEvent) add("车门关闭")
        }
        if (signalOutside && independent.isNotEmpty() && rawNotSpiking && !strongStableNear) {
            return Result(
                Zone.OUTSIDE,
                if (independent.size >= 2) 0.85f else 0.72f,
                "judged≤$exitDb + ${independent.joinToString("、")}",
            )
        }

        // 4) LEAVING：仍在死区内但已有正向离车证据。
        //    - departure latch 需要有信号走弱（≤enter），避免车内晃动被当成下车；
        //    - 门关事件同样需要信号走弱；
        //    - 融合 LEAVING 高置信可以作为独立证据，但不能与强近信号同时成立。
        if (e.departure && judgedKnown && e.judged <= enterDb - e.pocketOffsetDb && rawNotSpiking) {
            return Result(Zone.LEAVING, 0.85f, "下车运动 latch + 信号已走弱")
        }
        if (doorClosedEvent && judgedKnown && e.judged <= exitDb + 4 && rawNotSpiking) {
            return Result(Zone.LEAVING, 0.78f, "车门关闭 + 信号走弱")
        }
        if (fusionLeaving && judgedKnown && !strongStableNear && rawNotSpiking) {
            return Result(
                Zone.LEAVING,
                minOf(0.85f, maxOf(e.fusionConfidence, 0.65f)),
                "融合 LEAVING 高置信",
            )
        }

        // 5) 其余一律 UNKNOWN；不对 UNKNOWN 自动锁/熄火。
        val missing = buildList {
            if (!e.departure) add("无下车运动")
            if (!doorClosedEvent) add("无门关事件")
            if (!fusionFar && !fusionLeaving) add("融合无明确离车方向")
            if (!judgedKnown) add("judged未知")
            else if (e.judged > exitDb) add("judged未越过$exitDb")
        }.joinToString("、").ifEmpty { "仅单条信号，不足以判车外" }
        val reason = when {
            !judgedKnown -> "judged未知，不能判离车"
            !rawNotSpiking ->
                "raw-judged=${e.rssi - e.judged}dB，超过${MAX_RAW_JUDGED_SPIKE_DB}dB尖峰门；不判离车"
            fusionInCar -> "融合车内但缺少强稳定 RSSI，不能判 IN_CAR；也没有离车正向证据"
            fusionFar && signalOutside ->
                "judged≤$exitDb + 融合FAR，但融合由RSSI推导，缺独立下车/门关证据"
            else -> missing
        }
        return Result(Zone.UNKNOWN, 0f, reason)
    }

    private fun zoneIs(e: Evidence, zone: String): Boolean =
        e.fusionZone.equals(zone, ignoreCase = true)

    private fun normalizePolicy(raw: String?): Policy =
        if (raw.equals(Policy.PASSENGER.name, ignoreCase = true)) Policy.PASSENGER else Policy.DAILY
}
