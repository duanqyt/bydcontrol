package com.dphonor.roadbook.core.runtime.presence

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window

/**
 * 场景守卫（WP5）：控车动作（UNLOCK/LOCK）触发前的判定闸门。
 *
 * 设计目标（照抄 qinl runtime/SceneGuard.kt）：
 *  - 纯 Kotlin、无 Android 依赖，便于单测；只做“判定”，不持有任何计时器/线程。
 *  - 计时相关（车内停留宽限、上电未行驶的持续判据）由调用方（守护服务）按
 *    实际事件流维护，把结果以参数传入 [decide]，保持本类可重入、无副作用。
 *  - 未开启场景守卫或所有判据均满足时，[decide] 一律返回“放行”，与既有行为完全兼容。
 *
 * 决策返回值 [GuardDecision]：是否放行、拦截原因码、用户可见提示。
 * 最近一次判定结果写入 [state]，供 UI/日志消费。
 *
 * 适配：原 qinl 的 [com.dphonor.bydguard.VehicleStatus] 用 boolean + known 标记三态，
 * 本项目改用 [VehicleSnapshot] 的 [com.dphonor.roadbook.core.model.Field] 三态
 * （value=null 即未知）。派生判据（挡位/车窗/门锁/后备箱/引擎盖）在此按 qinl 语义
 * 逐条从 [VehicleSnapshot] 读取，拦截链与 qinl 一致。
 */
class SceneGuard {

    /** 场景枚举（供 UI 消费/日志）。 */
    enum class Scene(val label: String) {
        IDLE("空闲"),
        APPROACHING("靠近中"),
        IN_CAR("车内停留"),
        LEAVING("离开中"),
        DRIVING("行车"),
        CHARGING("充电中"),
        PAUSED("已暂停"),
        BLOCKED("被拦截"),
    }

    /** 拦截原因码。 */
    enum class BlockReason(val label: String) {
        NONE(""),
        DRIVING("行车中，禁止自动锁车/解锁"),
        STATE_UNKNOWN("车况未知（车速/档位/门窗），自动动作已拦截"),
        CHARGING("充电中，自动控制已暂停"),
        TEMP_PAUSED("守护已暂停"),
        TEMP_PARK("临时下车模式，暂不自动锁车/熄火"),
        POWERED_ON("车辆未下电，暂不自动锁车"),
        UNLOCK_ALREADY("车辆已解锁，跳过解锁"),
        WINDOW_OPEN("车窗未关，无法锁车"),
        DOOR_OPEN("车门未关，无法锁车"),
        TRUNK_OPEN("后备箱未关，无法锁车"),
        HOOD_OPEN("引擎盖未关，无法锁车"),
        KEY_IN_CAR("钥匙在车内，无法锁车"),
    }

    /**
     * 当前场景状态（对外只读快照，供 UI 消费）。
     * [scene] 当前场景；[blockReason] 禁止动作原因；[lastResult] 最近一次控车动作结果。
     */
    data class SceneState(
        val scene: Scene = Scene.IDLE,
        val blockReason: BlockReason = BlockReason.NONE,
        val lastResult: ActionResult? = null,
    )

    /** 最近一次控车动作结果（ok/resultCode/detail）。 */
    data class ActionResult(
        val ok: Boolean,
        val resultCode: Int,
        val detail: String,
        val action: String = "",   // "UNLOCK" / "LOCK"
    )

    /**
     * 判定输入（由守护服务按当前实测数据装配）。
     * 字段均为“当前瞬时值/已维护好的持续判据”，避免本类引入计时器。
     *
     * @param charging        手机是否充电（WP5.3）
     * @param tempPaused      通知栏是否临时暂停（WP5.4）
     * @param vehicle         车况（可为 null=无车况）。行车/车窗/钥匙判据来源（WP5.1/5.5）
     * @param lastRssi        最近一次实测 RSSI（dBm），-999=无样本
     * @param connected       BLE 直连是否已连接
     * @param near            引擎当前是否处于 NEAR 状态
     * @param leavingGraceActive 是否处于车内停留宽限（RSSI 持续≥阈值已确认，WP5.2）
     * @param powerValid      车况 powerGear 是否有效（非 "--"/空，WP5.6）
     */
    data class Input(
        val charging: Boolean = false,
        val tempPaused: Boolean = false,
        val vehicle: VehicleSnapshot? = null,
        val lastRssi: Int = -999,
        val connected: Boolean = false,
        val near: Boolean = false,
        val leavingGraceActive: Boolean = false,
        val powerValid: Boolean = false,
        /** 车况是否新鲜（observedAt 在有效期内）；false 时自动动作 fail-closed。 */
        val vehicleFresh: Boolean = false,
        /**
         * 信号优先模式（v2.1，v3.6 起也覆盖「未下电但静止」）：
         * 车况新鲜时，挡位/车速字段缺失不再阻止自动动作；但「已知行车」
         * 「已知门窗/后备箱/引擎盖开启」仍然硬拦截。车况缺失/过期仍 fail-closed。
         * 适用于「车辆未下电、仅锁车」以及车型不上报挡位/车速的场景。
         */
        val relaxed: Boolean = false,
        /**
         * 车窗未关时是否禁止自动锁车（v2.3）。默认 false：允许锁车（车窗开着锁车是常见需求），
         * 车门/后备箱/引擎盖开启仍然硬拦截。
         */
        val windowBlockEnabled: Boolean = false,
        /**
         * v3.0：车辆未下电时是否禁止自动锁车。
         * v3.6 起默认关闭：实测「未下电仅锁车」是高频场景，默认拦掉会让离车锁车
         * 看起来「完全没反应」。需要原语义的用户仍可在蓝牙页打开。
         */
        val blockLockWhenPowered: Boolean = false,
        /** v3.0：手机充电时是否暂停自动控车（默认关；车内无线充电很常见，旧默认会让人以为“没反应”）。 */
        val pauseWhenCharging: Boolean = false,
        /** v3.3：临时下车模式（只拦自动锁车/熄火，走近仍解锁）。 */
        val tempPark: Boolean = false,
    ) {
        /** 整车下电可保守视为 P 档（powerGear==1），避免无挡位字段时永远无法自动锁车。 */
        val parkedByEngineOff: Boolean
            get() = vehicle != null && isPoweredKnown && !isPoweredOn

        /** 有效挡位：显式挡位优先；熄火推导 P；否则 null=未知。 */
        val effectiveGear: Gear?
            get() {
                val g = gearValue
                if (g != null) return g
                return if (parkedByEngineOff) Gear.P else null
            }

        val speedKnown: Boolean
            get() = vehicle != null && vehicle.speedKph.value != null

        val gearKnown: Boolean
            get() = effectiveGear != null

        private val gearValue: Gear?
            get() = vehicle?.gear?.value?.takeIf { it != Gear.UNKNOWN }

        private val speedValue: Int
            get() = vehicle?.speedKph?.value ?: 0

        /**
         * v3.3：停放证明。自动动作只允许在「整车已下电」或「P 挡 + 车速 0」时执行。
         * 这是比 relax 更高的安全门：车速/挡位未知时，宁可不动。
         */
        val parkedProof: Boolean
            get() {
                if (parkedByEngineOff) return true
                return effectiveGear == Gear.P && speedKnown && speedValue <= 0
            }

        /** 行车：已确认下电则不是行车；否则车速>0 或挡位非 P。 */
        val driving: Boolean
            get() {
                if (parkedByEngineOff) return false
                if (speedKnown && speedValue > 0) return true
                val g = effectiveGear
                return g != null && g != Gear.P
            }

        /**
         * v3.6：车况/停放证明判定。
         * - 无车况或车况过期：仍然 fail-closed（此时无法判断是否在行车，宁可不动）；
         * - 车况新鲜且未确认行车：只要开启信号优先（默认开启），不再强制要求
         *   「已下电」或「P 挡 + 0 速」。
         */
        val stateUnknown: Boolean
            get() = vehicle == null || !vehicleFresh || (!relaxed && !parkedProof)

        /** v3.6：车况新鲜、未确认行车，但挡位/车速不足以下「停放证明」——按信号优先放行。 */
        val parkedUnknownRelaxed: Boolean
            get() = relaxed && vehicle != null && vehicleFresh && !parkedProof && !driving

        /** 车窗是否未关（仅在已知时成立）。 */
        val windowOpen: Boolean
            get() = vehicle != null && isWindowKnown && !isWindowClosed

        val windowUnknown: Boolean
            get() = vehicle == null || !isWindowKnown

        /** 车门是否打开（仅在已知时成立）。 */
        val doorOpen: Boolean
            get() = vehicle != null && isDoorOpenKnown && isDoorOpen

        val doorUnknown: Boolean
            get() = vehicle == null || !isDoorOpenKnown

        /** 车门可确认已关：四门开合已知且全关，或门锁已全部锁上（全锁即门不可能开着）。 */
        val doorClosedKnown: Boolean
            get() = vehicle != null &&
                ((isDoorOpenKnown && !isDoorOpen) || (isDoorLockKnown && isDoorLocked))

        /** 后备箱/引擎盖：缺字段视为未知。 */
        val trunkOpen: Boolean
            get() = vehicle != null && isTrunkKnown && isTrunkOpen

        val trunkUnknown: Boolean
            get() = vehicle == null || !isTrunkKnown

        val hoodOpen: Boolean
            get() = vehicle != null && isHoodKnown && isHoodOpen

        val hoodUnknown: Boolean
            get() = vehicle == null || !isHoodKnown

        /** 车况是否显示车门已解锁（locked=false，且门锁状态已知）。 */
        val doorUnlockedByVehicle: Boolean
            get() = vehicle != null && isDoorLockKnown && !isDoorLocked

        val doorLockUnknown: Boolean
            get() = vehicle == null || !isDoorLockKnown

        /** 车况是否显示钥匙在车内（门未锁且 RSSI 高）。 */
        val keyInCar: Boolean
            get() = doorUnlockedByVehicle && lastRssi >= IN_CAR_RSSI_DB

        /** 车已上电（powerValid 为旧口径；新代码优先用 [poweredOn]）。 */
        val powered: Boolean
            get() = powerValid

        /** v3.0：整车电源态（非 OFF/UNKNOWN）。 */
        val poweredOn: Boolean
            get() = vehicle != null && isPoweredKnown && isPoweredOn

        /** 电源态是否已知（对应 qinl isPoweredKnown）。 */
        val isPoweredKnown: Boolean
            get() {
                val p = vehicle?.power?.value ?: return false
                return p != PowerState.UNKNOWN
            }

        val isPoweredOn: Boolean
            get() {
                val p = vehicle?.power?.value ?: return false
                return p != PowerState.OFF && p != PowerState.UNKNOWN
            }

        /** 四门（FL/FR/RL/RR）全已知才算 doorOpenKnown；任一为真即开门。 */
        val isDoorOpenKnown: Boolean
            get() {
                val v = vehicle ?: return false
                return Door.entries
                    .filter { it != Door.HOOD && it != Door.TRUNK }
                    .all { v.doorsOpen[it]?.value != null }
            }

        val isDoorOpen: Boolean
            get() = Door.entries
                .filter { it != Door.HOOD && it != Door.TRUNK }
                .any { vehicle?.doorsOpen[it]?.value == true }

        /** 适配：qinl 的 doorLockKnown/doorLocked 独立字段，本项目只有 locked 单字段，
         *  以其 value 是否已知 / 是否为 true 对应。 */
        val isDoorLockKnown: Boolean
            get() = vehicle?.locked?.value != null

        val isDoorLocked: Boolean
            get() = vehicle?.locked?.value == true

        /** 车窗：四窗全已知才算 known；任一为真即未全关。 */
        val isWindowKnown: Boolean
            get() {
                val v = vehicle ?: return false
                return Window.entries.all { v.windowsOpen[it]?.value != null }
            }

        val isWindowClosed: Boolean
            get() = Window.entries.none { vehicle?.windowsOpen[it]?.value == true }

        val isTrunkKnown: Boolean
            get() = vehicle?.trunkOpen?.value != null

        val isTrunkOpen: Boolean
            get() = vehicle?.trunkOpen?.value == true

        val isHoodKnown: Boolean
            get() = vehicle?.doorsOpen?.get(Door.HOOD)?.value != null

        val isHoodOpen: Boolean
            get() = vehicle?.doorsOpen?.get(Door.HOOD)?.value == true
    }

    companion object {
        /** 车内停留判定 RSSI 阈值（dBm）。 */
        const val IN_CAR_RSSI_DB = -60
    }

    /** 场景状态快照（最近一次判定后更新）。 */
    @Volatile
    private var currentState: SceneState = SceneState()

    /** 当前场景状态（供 UI 直接暴露）。 */
    fun state(): SceneState = currentState

    /**
     * 判定是否放行一次控车动作。
     *
     * @param action true=UNLOCK / false=LOCK
     * @param input 当前场景输入
     * @return [GuardDecision]：放行与否、原因、提示
     */
    fun decide(action: Boolean, input: Input): GuardDecision {
        // 1) 临时暂停：暂停期间一切自动动作拦截。
        if (input.tempPaused) {
            return block(BlockReason.TEMP_PAUSED, input.sceneOf(action))
        }
        // 2) 充电暂停：仅在用户显式开启时生效（v3.0 默认关，避免车内无线充电导致完全没反应）。
        if (input.charging && input.pauseWhenCharging) {
            return block(BlockReason.CHARGING, input.sceneOf(action))
        }
        // 3) 行车禁用：车速>0 或挡位非 P，UNLOCK/LOCK 全部拦截（M1）。
        if (input.driving) {
            return block(BlockReason.DRIVING, Scene.DRIVING)
        }
        // 4) 车速/挡位未知：只对“锁车/熄火”fail-closed；解锁不会让车动，
        //    车况缺失时不能把用户锁在车外（弱网/冷启动实测会完全不解锁）。
        if (input.stateUnknown && !action) {
            return block(BlockReason.STATE_UNKNOWN, Scene.BLOCKED,
                "车速/挡位未知，自动锁车已拦截，请手动确认")
        }
        // 5) 动作互斥之外的“语义跳过/拦截”按动作方向区分（WP5.5 车况融合）。
        if (action) {
            // UNLOCK：门锁状态未知 → 无法确认“车已锁”，按未知拦截（信号优先模式放行）。
            if (input.doorLockUnknown && !input.relaxed) {
                return block(BlockReason.STATE_UNKNOWN, Scene.BLOCKED,
                    "门锁状态未知，自动解锁已拦截")
            }
            // UNLOCK：车况已显示解锁 → 跳过，不发帧。
            if (input.doorUnlockedByVehicle) {
                return GuardDecision(
                    allow = false,
                    reason = BlockReason.UNLOCK_ALREADY,
                    scene = input.sceneOf(action),
                    message = "车辆已解锁，跳过解锁",
                    silent = true,   // 静默跳过，无需告警
                )
            }
        } else {
            // v3.3：临时下车模式——只拦自动锁车/熄火，走近仍解锁。
            if (input.tempPark) {
                return block(
                    BlockReason.TEMP_PARK,
                    input.sceneOf(action),
                    "临时下车模式：暂不自动锁车/熄火",
                )
            }
            // LOCK：车辆未下电时暂不自动锁车（qinl「临时下车」语义）。
            if (input.poweredOn && input.blockLockWhenPowered) {
                return block(
                    BlockReason.POWERED_ON,
                    input.sceneOf(action),
                    "车辆未下电，暂不自动锁车（避免锁车后车辆仍在运行）",
                )
            }
            // LOCK：车门/后备箱/引擎盖/车窗，任一开启或未知都拦截（M3）。
            if (input.doorOpen) {
                return block(BlockReason.DOOR_OPEN, input.sceneOf(action))
            }
            if (input.trunkOpen) {
                return block(BlockReason.TRUNK_OPEN, input.sceneOf(action))
            }
            if (input.hoodOpen) {
                return block(BlockReason.HOOD_OPEN, input.sceneOf(action))
            }
            if (input.windowOpen && input.windowBlockEnabled) {
                return block(BlockReason.WINDOW_OPEN, input.sceneOf(action))
            }
            if (input.doorUnknown && !input.doorClosedKnown && !input.relaxed) {
                return block(BlockReason.STATE_UNKNOWN, Scene.BLOCKED,
                    "车门状态未知，自动锁车已拦截")
            }
            if (input.trunkUnknown && !input.relaxed) {
                return block(BlockReason.STATE_UNKNOWN, Scene.BLOCKED,
                    "后备箱状态未知，自动锁车已拦截")
            }
            // 引擎盖未知不阻断：多数车型不上报 hood，未知时只作为信息缺口；
            // 已知开启才拦截（hoodOpen 分支）。
            if (input.windowUnknown && !input.relaxed && input.windowBlockEnabled) {
                return block(BlockReason.STATE_UNKNOWN, Scene.BLOCKED,
                    "车窗状态未知，自动锁车已拦截")
            }
            // LOCK：钥匙在车内 → 禁止自动锁车（WP5.5）。
            if (input.keyInCar) {
                return block(BlockReason.KEY_IN_CAR, input.sceneOf(action))
            }
        }
        // 6) 车已上电未启动：锁车判据保持“持续低于退出阈值”即可，不额外拦截（WP5.6）。
        return GuardDecision(
            allow = true,
            reason = BlockReason.NONE,
            scene = resolveScene(input),
            message = "",
        )
    }

    /** 记录一次动作的最终结果（供 UI/日志消费）。 */
    fun recordResult(action: Boolean, ok: Boolean, resultCode: Int, detail: String) {
        currentState = currentState.copy(
            lastResult = ActionResult(
                ok = ok,
                resultCode = resultCode,
                detail = detail,
                action = if (action) "UNLOCK" else "LOCK",
            ),
        )
    }

    /**
     * 外部（守护服务）在每次判定后同步场景快照——将最近一次决定的场景/原因
     * 反映到 [state]，供 UI 实时展示。
     */
    fun syncScene(scene: Scene, reason: BlockReason) {
        currentState = currentState.copy(scene = scene, blockReason = reason)
    }

    // ---- 内部辅助 ----

    private fun block(reason: BlockReason, scene: Scene, message: String = reason.label): GuardDecision =
        GuardDecision(allow = false, reason = reason, scene = scene, message = message)

    /** 根据输入推断一个合理的场景标签（不拦截，仅用于展示）。 */
    private fun resolveScene(input: Input): Scene {
        if (input.tempPaused) return Scene.PAUSED
        if (input.charging) return Scene.CHARGING
        if (input.driving) return Scene.DRIVING
        if (input.leavingGraceActive) return Scene.IN_CAR
        if (input.near) return Scene.APPROACHING
        return Scene.IDLE
    }

    /** 依据动作/输入给一个默认场景标签（拦截路径使用）。 */
    private fun Input.sceneOf(action: Boolean): Scene =
        if (tempPaused) Scene.PAUSED
        else if (charging) Scene.CHARGING
        else if (driving) Scene.DRIVING
        else if (action) Scene.APPROACHING else Scene.LEAVING
}

/**
 * 一次场景守卫判定的结论。
 *
 * @param allow  是否放行执行控制动作
 * @param reason 拦截原因码（放行时为 [SceneGuard.BlockReason.NONE]）
 * @param scene  判定后的场景标签（供 UI 展示）
 * @param message 用户可见提示（放行且无异常时为空串；silent 拦截可为空）
 * @param silent true=静默跳过（如已解锁跳过），不弹告警/不写拦截日志告警级
 */
data class GuardDecision(
    val allow: Boolean,
    val reason: SceneGuard.BlockReason,
    val scene: SceneGuard.Scene,
    val message: String,
    val silent: Boolean = false,
)
