package com.dphonor.roadbook.core.runtime.presence

import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.runtime.SnapshotEvidence

/**
 * 独立运动门（G02/G05）。
 *
 * 只读车况原始字段（车速/挡位），判定自动 UNLOCK/LOCK 是否放行，
 * 与 qinl GuardService.motionGate() 的判定顺序逐条一致：
 * 先确认是否行车（车速 > 0.5 或挡位非 P），再给出「P+0」完整停放证明；
 * 车速/挡位双未知时 fail-closed（不允许自动动作）。
 *
 * 适配：原 qinl MotionGate 是 GuardService 内的私有方法，读 [com.dphonor.bydguard.VehicleStatus]
 * 的 boolean + known 三态字段；本项目改用 [VehicleSnapshot] + [SnapshotEvidence] 的 Field 三态。
 * 速度口径：本项目 speedKph 为整型 km/h，qinl 的「0.5km/h 边界」在整型下等价于「> 0」。
 *
 * 注意：本门只判运动/停放，门窗/后备箱/钥匙等语义拦截由 [SceneGuard] 负责。
 */
object MotionGate {

    /** 运动状态码（供 UI/日志消费）。 */
    enum class State(val label: String) {
        PARKED("P 挡 + 车速 0"),
        PARTIAL_P("P 挡，速度未知"),
        PARTIAL_ZERO("车速 0，挡位未知"),
        DRIVING("行车中"),
        NOT_PARK("挡位非 P"),
        MOTION_UNKNOWN("速度/挡位双未知"),
    }

    /** 一次运动门判定的结论。 */
    data class Check(
        val allow: Boolean,
        val driving: Boolean,
        val state: State,
        val reason: String,
        val detail: String,
    )

    private const val SPEED_KMH_FLOAT_LIMIT = 0.5f

    /**
     * 对车况做一次运动门判定。
     *
     * @param snapshot 车况快照，可为 null=无车况。
     */
    fun check(snapshot: VehicleSnapshot?): Check {
        if (snapshot == null) {
            return Check(false, false, State.MOTION_UNKNOWN, "MOTION_UNKNOWN",
                "无车况，速度/挡位双未知")
        }
        val ev = SnapshotEvidence.of(snapshot)

        // 适配：qinl 用 Float.isNaN 防御，本项目 speedKph 为 Int 且已知时才取值，
        // 已知即有效，不存在 NaN 情形。
        val speedKnown = ev.speedKnown
        val speed = ev.speedKmh
        val gearKnown = ev.gearKnown
        val gear = ev.gear
        val gearP = gearKnown && gear == Gear.P

        // 行车：车速 > 0.5km/h（整型口径即 > 0）。
        if (speedKnown && speed.toFloat() > SPEED_KMH_FLOAT_LIMIT) {
            return Check(false, true, State.DRIVING, "DRIVING", "车速 $speed > 0.5")
        }
        if (gearKnown && !gearP) {
            return Check(false, true, State.NOT_PARK, "NOT_PARK",
                "挡位 ${ev.gear} 非 P")
        }
        if (gearP && speedKnown && speed.toFloat() <= SPEED_KMH_FLOAT_LIMIT) {
            return Check(true, false, State.PARKED, "ALLOW_PARKED", "P 挡 + 车速 0")
        }
        if (gearP) {
            return Check(true, false, State.PARTIAL_P, "ALLOW_PARTIAL_P", "P 挡，速度未知")
        }
        if (speedKnown && speed.toFloat() <= SPEED_KMH_FLOAT_LIMIT) {
            return Check(true, false, State.PARTIAL_ZERO, "ALLOW_PARTIAL_ZERO", "车速 0，挡位未知")
        }
        return Check(false, false, State.MOTION_UNKNOWN, "MOTION_UNKNOWN", "速度/挡位双未知")
    }
}
