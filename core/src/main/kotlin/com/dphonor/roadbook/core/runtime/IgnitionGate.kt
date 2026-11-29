package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.model.VehicleSnapshot

/**
 * v4.0-R：0x09 熄火独立门（移植自 qinl runtime/IgnitionGate.kt:25-123）。
 *
 * 锁车只改变门锁；0x09 改变“车还动不动”，风险不对称，必须单独判定。
 * v4.0.1 增加一条针对「车型不上报挡位」的等价证明：
 *  - 已下电/已熄火 → 跳过发送（ALREADY_OFF），仅复查；
 *  - 服务端样本 ≤5s + 同快照 P 挡 + 车速≤0.5 → 允许发送；
 *  - 服务端样本 ≤120s + 车速≤0.5 + **PresenceState 明确车外/离开中** → 允许发送
 *    （挡位未知时也可用；用于宋 L DM-i 这类云端不报 gear 的车型）；
 *  - 充电中 → 禁止发送（不中断充电）。
 *
 * 没有服务端样本时间时，自动 0x09 一律不发；只锁车并提示。
 * 绝不把 System.currentTimeMillis() 当成云端样本时间。
 *
 * 适配：原 qinl 的 VehicleStatus 三态字段，这里统一走 [SnapshotEvidence]，语义照抄。
 */
object IgnitionGate {

    enum class Proof {
        ALREADY_OFF,
        P_PLUS_ZERO_SERVER,
        OUTSIDE_SPEED_ZERO_SERVER,
        NONE,
    }

    data class Result(
        val allowSend: Boolean,
        val skip: Boolean,
        val proof: Proof,
        val reason: String,
    )

    private const val PROOF_MAX_AGE_MS = 5_000L
    private const val OUTSIDE_PROOF_MAX_AGE_MS = 120_000L

    /** v4.2：ALREADY_OFF 也不能拿几小时前的样本判断“已熄火”。 */
    private const val ALREADY_OFF_MAX_AGE_MS = 120_000L

    fun evaluate(
        snapshot: VehicleSnapshot?,
        lockConfirmed: Boolean,
        now: Long,
        outsidePresence: Boolean = false,
    ): Result {
        val vehicle = snapshot?.let { SnapshotEvidence.of(it) }
        if (vehicle == null) {
            return Result(false, false, Proof.NONE, "无车况，禁止自动熄火")
        }
        // 已下电/已熄火：不重复发 0x09，只做复查。
        // 注意：云端 engineOn=false 在 DM-i 纯电行驶时也可能出现（engineStatus=0），
        // 所以只有“电源态未确认上电”时才把 engineOff 当成已熄火；若 poweredOn=true，
        // 仍按整车电源态处理，避免把 EV 行驶误判为已熄火。
        val poweredOnKnown = vehicle.poweredKnown && vehicle.poweredOn
        val poweredOff = vehicle.poweredKnown && !vehicle.poweredOn
        val engineOff = vehicle.engineKnown && !vehicle.engineOn
        if (poweredOff || (engineOff && !poweredOnKnown)) {
            // v4.2：不能用一小时前的“已熄火”样本跳过 0x09；
            // 只有 120 秒内的服务端样本才允许 ALREADY_OFF。
            if (!vehicle.hasSample) {
                return Result(false, false, Proof.NONE, "无服务端样本时间，不能确认已熄火")
            }
            val offAge = now - vehicle.serverSampleAt
            if (offAge < 0L || offAge > ALREADY_OFF_MAX_AGE_MS) {
                return Result(false, false, Proof.NONE, "车况样本超过 120s，不能确认已熄火")
            }
            return Result(false, true, Proof.ALREADY_OFF, "车况显示已下电/已熄火，跳过 0x09")
        }
        // v4.0-R：充电中禁止 0x09（02-SAFETY §5.3）。字段缺失时 charging=false，不误拦。
        if (vehicle.charging) {
            return Result(false, false, Proof.NONE, "充电中，禁止自动熄火")
        }
        if (!lockConfirmed) {
            return Result(false, false, Proof.NONE, "锁车未确认，禁止熄火")
        }
        if (!vehicle.hasSample) {
            return Result(false, false, Proof.NONE, "无服务端样本时间，禁止自动熄火")
        }
        val age = now - vehicle.serverSampleAt
        if (age < 0L) {
            return Result(false, false, Proof.NONE, "服务端样本时间在未来，禁止自动熄火")
        }
        val gearP = vehicle.isGearP()
        val speedZero = vehicle.speedIsZero()

        // 原有严格路径：5s 内 + P + 0。
        if (age <= PROOF_MAX_AGE_MS && gearP && speedZero) {
            return Result(true, false, Proof.P_PLUS_ZERO_SERVER, "新鲜服务端 P+0，允许 0x09")
        }

        // v4.0.1：车型不报挡位时的等价证明。
        // 车外/离开中 + 服务端 120s 内 + 车速 0：人已下车且车静止，允许 0x09；
        // 挡位若已知则仍必须是 P，已知非 P 一律拒绝。
        if (outsidePresence) {
            if (age > OUTSIDE_PROOF_MAX_AGE_MS) {
                return Result(false, false, Proof.NONE, "车况样本超过 120s，禁止自动熄火")
            }
            if (vehicle.gearKnown && !gearP) {
                return Result(false, false, Proof.NONE, "挡位不是 P，禁止熄火")
            }
            if (!speedZero) {
                return Result(false, false, Proof.NONE, "车速未确认 ≤0.5km/h，禁止熄火")
            }
            return Result(
                true,
                false,
                Proof.OUTSIDE_SPEED_ZERO_SERVER,
                "车外/离开中 + 车速 0 + 120s 内服务端样本，允许 0x09",
            )
        }

        if (age > PROOF_MAX_AGE_MS) {
            return Result(false, false, Proof.NONE, "车况样本超过 5s，禁止自动熄火")
        }
        if (!gearP) {
            return Result(false, false, Proof.NONE, "挡位不是 P，禁止熄火")
        }
        if (!speedZero) {
            return Result(false, false, Proof.NONE, "车速未确认 ≤0.5km/h，禁止熄火")
        }
        return Result(true, false, Proof.P_PLUS_ZERO_SERVER, "新鲜服务端 P+0，允许 0x09")
    }
}
