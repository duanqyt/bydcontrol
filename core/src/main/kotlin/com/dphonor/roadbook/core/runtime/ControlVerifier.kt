package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window

/**
 * 控车结果验证（纯函数，移植自 qinl runtime/ControlVerifier.kt:53-156）。
 *
 * 设计约束（与 qinl 一致）：
 *  - 车端回执 result=1 只代表“受理”，不代表“状态已变”；
 *  - 只有带服务端样本时间、且在允许时限内的车况，才能作为证据；
 *  - 字段缺失一律 UNCONFIRMED，不能把 null/默认 false 当成“已达成”；
 *  - 与具体 BLE/云端实现无关，便于单测和复用。
 *
 * 适配：原 qinl 的 VehicleStatus 用 boolean + known 标记三态，本项目 core 的
 * [VehicleSnapshot] 用 [com.dphonor.roadbook.core.model.Field]（value=null 即未知）表达三态，
 * 判定语义保持 qinl：unknown ≠ 证实。服务端样本时间取云端字段的 `at`（适配：原 qinl 的
 * serverSampleAt 字段；本项目由 CLOUD 来源字段的 at 提供，快照字段的 at 在
 * CloudStatusBridge.toPatch 中被写为拉取时刻，语义一致）。
 */
object ControlVerifier {

    enum class Action(val label: String) {
        UNLOCK("解锁"),
        LOCK("锁车"),
        WINDOWS_CLOSE("关车窗"),
        TRUNK_OPEN("开后备箱"),
        TRUNK_CLOSE("关后备箱"),
        AC_ON("开空调"),
        AC_OFF("关空调"),
        START("启动"),
        POWER_OFF("熄火/下电"),
    }

    enum class Verdict {
        /** 车况明确显示目标状态已达成。 */
        CONFIRMED,

        /** 车况明确显示目标状态未达成。 */
        CONTRADICTED,

        /** 没拿到可用车况，或字段缺失/过期；不能宣称成功，也不能断言失败。 */
        UNCONFIRMED,
    }

    data class Result(
        val verdict: Verdict,
        val detail: String,
        val proofAgeMs: Long = -1L,
    ) {
        val confirmed: Boolean get() = verdict == Verdict.CONFIRMED
        val contradicted: Boolean get() = verdict == Verdict.CONTRADICTED
        val unconfirmed: Boolean get() = verdict == Verdict.UNCONFIRMED
    }

    /**
     * @param maxAgeMs 车况服务端样本允许的最大年龄。锁/门/窗/尾箱默认 30s；
     *                 动力类动作应调用方另用 IgnitionGate 的 5s/120s 证明。
     */
    fun verify(
        action: Action,
        snapshot: VehicleSnapshot?,
        now: Long,
        maxAgeMs: Long = 30_000L,
    ): Result {
        if (snapshot == null) {
            return Result(Verdict.UNCONFIRMED, "无车况")
        }
        val serverSampleAt = snapshot.observedAt
        if (serverSampleAt <= 0L) {
            return Result(Verdict.UNCONFIRMED, "车况没有服务端样本时间")
        }
        val age = now - serverSampleAt
        if (age < 0L) {
            return Result(Verdict.UNCONFIRMED, "车况样本时间在未来", age)
        }
        if (age > maxAgeMs) {
            return Result(Verdict.UNCONFIRMED, "车况样本已过期（${age}ms）", age)
        }

        return when (action) {
            Action.LOCK -> {
                val locked = snapshot.locked.value
                if (locked == null) {
                    Result(Verdict.UNCONFIRMED, "门锁状态未知", age)
                } else if (locked) {
                    Result(Verdict.CONFIRMED, "车况显示已锁车", age)
                } else {
                    Result(Verdict.CONTRADICTED, "车况显示仍未锁车", age)
                }
            }

            Action.UNLOCK -> {
                val locked = snapshot.locked.value
                if (locked == null) {
                    Result(Verdict.UNCONFIRMED, "门锁状态未知", age)
                } else if (!locked) {
                    Result(Verdict.CONFIRMED, "车况显示已解锁", age)
                } else {
                    Result(Verdict.CONTRADICTED, "车况显示仍锁着", age)
                }
            }

            Action.WINDOWS_CLOSE -> {
                val anyOpen = snapshot.windowsOpen.values.any { it.value == true }
                if (snapshot.windowsOpen.values.all { it.value == null }) {
                    Result(Verdict.UNCONFIRMED, "车窗状态未知", age)
                } else if (anyOpen) {
                    Result(Verdict.CONTRADICTED, "车况显示车窗未全关", age)
                } else {
                    val skylight = snapshot.skylightOpen.value
                    if (skylight == true) {
                        Result(Verdict.CONTRADICTED, "车况显示天窗仍开启", age)
                    } else {
                        Result(Verdict.CONFIRMED, "车况显示车窗已全关", age)
                    }
                }
            }

            Action.TRUNK_OPEN -> {
                val open = snapshot.trunkOpen.value
                if (open == null) {
                    Result(Verdict.UNCONFIRMED, "后备箱状态未知", age)
                } else if (open) {
                    Result(Verdict.CONFIRMED, "车况显示后备箱已打开", age)
                } else {
                    Result(Verdict.CONTRADICTED, "车况显示后备箱仍关闭", age)
                }
            }

            Action.TRUNK_CLOSE -> {
                val open = snapshot.trunkOpen.value
                if (open == null) {
                    Result(Verdict.UNCONFIRMED, "后备箱状态未知", age)
                } else if (!open) {
                    Result(Verdict.CONFIRMED, "车况显示后备箱已关闭", age)
                } else {
                    Result(Verdict.CONTRADICTED, "车况显示后备箱仍打开", age)
                }
            }

            Action.AC_ON, Action.AC_OFF -> {
                // VehicleSnapshot 的 ac.on 为 null 时字段未知，
                // 缺字段不能据 null/默认 false 断言“已开/已关”。
                val acOn = snapshot.ac.value?.on
                if (acOn == null) {
                    Result(Verdict.UNCONFIRMED, "车况缺少空调有效性标记，只能确认已下发", age)
                } else {
                    val target = if (action == Action.AC_ON) true else false
                    if (acOn == target) {
                        Result(Verdict.CONFIRMED, "车况显示空调已开启/关闭", age)
                    } else {
                        Result(Verdict.CONTRADICTED, "车况显示空调状态与目标相反", age)
                    }
                }
            }

            Action.START -> {
                val poweredOn = snapshot.power.value
                if (poweredOn == null) {
                    Result(Verdict.UNCONFIRMED, "电源状态未知", age)
                } else if (poweredOn != com.dphonor.roadbook.core.model.PowerState.UNKNOWN &&
                    poweredOn != com.dphonor.roadbook.core.model.PowerState.OFF
                ) {
                    Result(Verdict.CONFIRMED, "车况显示已上电", age)
                } else {
                    Result(Verdict.CONTRADICTED, "车况显示仍未上电", age)
                }
            }

            Action.POWER_OFF -> {
                val poweredOn = snapshot.power.value
                if (poweredOn == null) {
                    Result(Verdict.UNCONFIRMED, "电源状态未知", age)
                } else if (poweredOn == com.dphonor.roadbook.core.model.PowerState.OFF) {
                    Result(Verdict.CONFIRMED, "车况显示已下电", age)
                } else {
                    Result(Verdict.CONTRADICTED, "车况显示仍在上电", age)
                }
            }
        }
    }
}
