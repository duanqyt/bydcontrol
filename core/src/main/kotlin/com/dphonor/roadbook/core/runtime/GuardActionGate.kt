package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.runtime.presence.MotionGate
import com.dphonor.roadbook.core.runtime.presence.SceneGuard

/**
 * 自动化动作拦截链门（阶段 3：把 qinl 各自动化链的前置拦截组合收拢为纯逻辑）。
 *
 * 安全铁律 2：拦截链完整性 > 功能齐全性。每条自动化链在执行前必须全部通过：
 *  1) 场景守卫 [SceneGuard]（行车/车况未知/门窗/后备箱/引擎盖/钥匙/临时暂停/充电/临时下车）；
 *  2) 运动门 [MotionGate]（行车/非 P/双未知 fail-closed）；
 *  3) 云端链额外过 [CloudControlSafety]（120s 新鲜度/行驶拦/非 P 拦/门未关拦/未下电拦）；
 *  4) 熄火链额外过 [IgnitionGate]（已下电/P 挡/车速 0）。
 *
 * 本类只做「放行/拦截」判定，不发帧。动作执行与结果复核由 service 的执行器按
 * [Verdict] 走 [ControlVerifier] + [ActionFeedback] 完成。所有链默认由开关关闭
 * （开关在 [GuardEngine.Switches]，判定阶段已短路），本类在开关开启后才参与拦截。
 *
 * 适配：纯 Kotlin、无 Android 依赖，便于单测覆盖每条链的拦截矩阵。
 */
object GuardActionGate {

    /** 自动化链标识。 */
    enum class Chain(val label: String) {
        /** 走近解锁。 */
        APPROACH_UNLOCK("走近解锁"),
        /** 离开锁车。 */
        LEAVE_LOCK("离开锁车"),
        /** 锁车复核补发。 */
        LOCK_RECHECK("锁车复核"),
        /** 锁车自动关窗。 */
        LOCK_CLOSE_WINDOWS("锁车自动关窗"),
        /** 锁车后熄火。 */
        LOCK_FLAMEOUT("锁车后熄火"),
        /** 失联云端兜底锁车。 */
        CLOUD_FALLBACK_LOCK("失联云端兜底"),
    }

    /** 拦截链结果。 */
    data class Verdict(
        val chain: Chain,
        val allow: Boolean,
        /** 拦截原因码（放行时为空串）。 */
        val reason: String,
        /** 用户可见提示。 */
        val message: String,
        /** 是否为静默跳过（如已解锁，无需告警）。 */
        val silent: Boolean = false,
    )

    /**
     * 对一条自动化链做完整拦截链判定。
     *
     * @param chain    目标链
     * @param snapshot 当前车况（null=无车况）
     * @param now      当前时刻（ms）
     * @param sceneGuard 场景守卫实例（复用守护引擎的，保证状态一致）
     * @param charging 手机是否充电
     * @param tempPaused 是否临时暂停
     * @param tempPark 是否临时下车模式
     * @param cloudFallback 是否云端兜底链（决定是否追加 [CloudControlSafety]）
     * @param lastRssi 最近实测 RSSI（dBm），用于钥匙在车内等判据；无样本传 -999
     * @param outsidePresence 是否已确认车外/离开中（熄火链的等价证明；不能硬编码 true）
     */
    fun check(
        chain: Chain,
        snapshot: VehicleSnapshot?,
        now: Long,
        sceneGuard: SceneGuard,
        charging: Boolean = false,
        tempPaused: Boolean = false,
        tempPark: Boolean = false,
        cloudFallback: Boolean = false,
        lastRssi: Int = -999,
        outsidePresence: Boolean = false,
    ): Verdict {
        // 1) 场景守卫：锁车族（false）与解锁族（true）走不同语义拦截。
        val isLockFamily = chain != Chain.APPROACH_UNLOCK
        val sgInput = SceneGuard.Input(
            charging = charging,
            tempPaused = tempPaused,
            vehicle = snapshot,
            lastRssi = lastRssi,
            connected = true,
            near = !isLockFamily,
            leavingGraceActive = false,
            powerValid = snapshot?.power?.value != null,
            vehicleFresh = snapshot?.observedAt != null &&
                now - snapshot.observedAt <= VEHICLE_FRESH_MS,
            relaxed = true,
            // 车窗未关不能拦锁车/关窗链：否则“窗开→锁车+关窗”的自愈链永远走不到执行器。
            windowBlockEnabled = false,
            blockLockWhenPowered = false,
            pauseWhenCharging = false,
            tempPark = tempPark,
        )
        val sg = sceneGuard.decide(!isLockFamily, sgInput)
        if (!sg.allow && !sg.silent) {
            return Verdict(chain, false, sg.reason.label, sg.message, sg.silent)
        }
        // 静默跳过（如已解锁）：不继续，也无动作。
        if (!sg.allow && sg.silent) {
            return Verdict(chain, false, sg.reason.label, sg.message, silent = true)
        }

        // 2) 运动门：行车/非 P/双未知一律拦（熄火链要求更严，由 IgnitionGate 兜底）。
        val motion = MotionGate.check(snapshot)
        if (!motion.allow) {
            return Verdict(chain, false, motion.reason, motion.detail)
        }

        // 3) 云端兜底链：追加 CloudControlSafety（云锁车语义）。
        if (cloudFallback) {
            val cs = CloudControlSafety.check(
                action = "云锁车",
                snapshot = snapshot,
                now = now,
                outsidePresence = true,
            )
            if (!cs.allowed) {
                return Verdict(chain, false, "CLOUD_SAFETY", cs.reason)
            }
        }

        // 4) 熄火链：追加 IgnitionGate（锁车已确认 + 0x09 独立门）。
        // 预检按执行器的串行链语义：执行器会先锁车并复核，再发 0x09，
        // 因此这里用 lockConfirmed=true 做前置，不能因为“当前还未锁”把整条链拦掉。
        if (chain == Chain.LOCK_FLAMEOUT) {
            val ig = IgnitionGate.evaluate(
                snapshot = snapshot,
                lockConfirmed = true,
                now = now,
                outsidePresence = outsidePresence,
            )
            if (ig.skip || !ig.allowSend) {
                return Verdict(chain, false, "IGNITION_GATE", ig.reason)
            }
        }

        return Verdict(chain, true, "", "")
    }

    /** 车况新鲜度窗口（与 CloudControlSafety 口径一致）。 */
    private const val VEHICLE_FRESH_MS = 120_000L
}
