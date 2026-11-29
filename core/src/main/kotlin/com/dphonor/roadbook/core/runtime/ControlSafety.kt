package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.model.VehicleSnapshot

/**
 * 手动扩展动作的停放/安全门（纯函数，移植自 qinl runtime/ControlSafety.kt:13-70）。
 *
 * 只服务于车辆页新增的 BLE 动作；锁/解锁仍走各自的既有链路。
 * 没有新鲜车况时，车窗/尾箱/启动/空调一律不发；闪灯/寻车是低风险动作，
 * 只拦“已知行驶”。
 *
 * 适配：原 qinl 的 BleAction 枚举，这里用本项目 core 的 [ActionId]；
 * 原 VehicleStatus 三态字段走 [SnapshotEvidence]，判定语义照抄。
 */
object ControlSafety {

    data class Result(val allowed: Boolean, val reason: String)

    private const val STATUS_MAX_AGE_MS = 120_000L

    fun check(action: ActionId, snapshot: VehicleSnapshot?, now: Long): Result {
        // 低风险提示类：不依赖停放证明，但不能在已知行驶中发。
        if (action == ActionId.FLASH || action == ActionId.FIND) {
            val vehicle = snapshot?.let { SnapshotEvidence.of(it) }
            if (vehicle != null && vehicle.speedKnown && vehicle.speedKmh > 0) {
                return Result(false, "车辆行驶中，禁止远程${action.label}")
            }
            return Result(true, "")
        }

        val vehicle = snapshot?.let { SnapshotEvidence.of(it) }
        if (vehicle == null) return Result(false, "无车况，无法确认车辆已停放")
        if (!vehicle.hasSample) return Result(false, "车况没有服务端样本时间，禁止${action.label}")
        val age = now - vehicle.serverSampleAt
        if (age < 0L) return Result(false, "车况样本时间异常，禁止${action.label}")
        if (age > STATUS_MAX_AGE_MS) return Result(false, "车况样本超过 120s，禁止${action.label}")

        if (vehicle.speedKnown && vehicle.speedKmh > 0) {
            return Result(false, "车辆行驶中，禁止${action.label}")
        }
        if (vehicle.gearKnown && !vehicle.isGearP()) {
            return Result(false, "挡位不在 P，禁止${action.label}")
        }
        // 车速未知时，只有“已下电”才能当作停放证明；上电且未知一律拦。
        if (!vehicle.speedKnown && !(vehicle.poweredKnown && !vehicle.poweredOn)) {
            return Result(false, "车速未知且未确认下电，禁止${action.label}")
        }

        when (action) {
            ActionId.WINDOWS_CLOSE -> {
                if (vehicle.doorKnown && vehicle.doorOpen) {
                    return Result(false, "车门未关，禁止升窗")
                }
            }
            ActionId.TRUNK_OPEN -> {
                if (vehicle.trunkKnown && vehicle.trunkOpen) {
                    return Result(false, "后备箱已经打开")
                }
            }
            ActionId.TRUNK_CLOSE -> {
                if (vehicle.trunkKnown && !vehicle.trunkOpen) {
                    return Result(false, "后备箱已经关闭")
                }
            }
            ActionId.ENGINE_START -> {
                if (vehicle.charging) return Result(false, "充电中，禁止启动")
            }
            // 充电时允许原地开空调；这是舒适动作，不会让车辆行驶。
            ActionId.AC_ON -> Unit
            else -> Unit
        }
        return Result(true, "")
    }

    /** 人类可读动作名，适配：原 BleAction.label，这里从 ActionId 取。 */
    private val ActionId.label: String
        get() = when (this) {
            ActionId.FLASH -> "闪灯"
            ActionId.FIND -> "寻车"
            ActionId.WINDOWS_CLOSE -> "关窗"
            ActionId.TRUNK_OPEN -> "开后备箱"
            ActionId.TRUNK_CLOSE -> "关后备箱"
            ActionId.ENGINE_START -> "启动"
            ActionId.AC_ON -> "开空调"
            else -> toString()
        }
}
