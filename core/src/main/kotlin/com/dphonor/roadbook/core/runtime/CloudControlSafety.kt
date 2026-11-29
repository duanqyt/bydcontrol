package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.model.VehicleSnapshot

/**
 * 扫码云手动动作的安全门（纯函数，移植自 qinl runtime/CloudControlSafety.kt:18-139）。
 *
 * 云控不是“另一套安全策略”：解锁、锁车、关窗、透气、尾门、闪灯、寻车、
 * 启动、熄火、空调都必须先过这里。
 *
 * 边界：
 *  - 解锁/锁车是用户明确的救命动作。车况缺失或过期时仍放行，但已知行驶必拦；
 *  - 其余动作要求 120s 内的服务端车况，且已知挡位非 P 时拦截；
 *  - 启动额外要求非充电、未上电；熄火额外要求锁车确认 + IgnitionGate；
 *  - 扫码通道的 CLOSEAIR 只关空调，不是整车下电，本门不把它当熄火。
 *
 * 适配：原 qinl 的 VehicleStatus 三态字段走 [SnapshotEvidence]；
 * 原 qinl 的 BleAction.CLOSE_WINDOWS 在云关窗分支，这里用 [ActionId.WINDOWS_CLOSE] 走
 * [ControlSafety.check]，拦截链与 qinl 逐条一致。
 */
object CloudControlSafety {

    data class Result(val allowed: Boolean, val reason: String)

    private const val STATUS_MAX_AGE_MS = 120_000L
    private val manualActions = setOf("云解锁", "云锁车")

    fun check(
        action: String,
        snapshot: VehicleSnapshot?,
        now: Long,
        outsidePresence: Boolean,
    ): Result {
        val manual = action in manualActions
        val vehicle = snapshot?.let { SnapshotEvidence.of(it) }

        if (vehicle == null) {
            return if (manual) {
                Result(true, "")
            } else {
                Result(false, "无车况，禁止云端${label(action)}")
            }
        }
        if (!vehicle.hasSample) {
            return if (manual) {
                Result(true, "")
            } else {
                Result(false, "车况没有服务端样本时间，禁止云端${label(action)}")
            }
        }
        val age = now - vehicle.serverSampleAt
        if (age < 0L || age > STATUS_MAX_AGE_MS) {
            return if (manual) {
                Result(true, "")
            } else {
                Result(false, "车况样本不可用，禁止云端${label(action)}")
            }
        }
        if (vehicle.speedKnown && vehicle.speedKmh > 0) {
            return Result(false, "车辆行驶中，禁止云端${label(action)}")
        }
        // 解锁/锁车不因挡位字段滞后而拦；其余动作必须确认 P 挡。
        if (!manual && vehicle.gearKnown && !vehicle.isGearP()) {
            return Result(false, "挡位不在 P，禁止云端${label(action)}")
        }

        return when (action) {
            "云解锁" -> Result(true, "")
            "云锁车" -> {
                when {
                    vehicle.doorKnown && vehicle.doorOpen ->
                        Result(false, "车门未关，禁止云端锁车")
                    vehicle.trunkKnown && vehicle.trunkOpen ->
                        Result(false, "后备箱未关，禁止云端锁车")
                    vehicle.hoodKnown && vehicle.hoodOpen ->
                        Result(false, "前机盖未关，禁止云端锁车")
                    else -> Result(true, "")
                }
            }
            "云关窗" -> {
                val r = ControlSafety.check(ActionId.WINDOWS_CLOSE, snapshot, now)
                Result(r.allowed, r.reason)
            }
            "云透气" -> Result(true, "")
            "云开后备箱" -> {
                if (vehicle.trunkKnown && vehicle.trunkOpen) {
                    Result(false, "后备箱已打开，无需重复开启")
                } else {
                    Result(true, "")
                }
            }
            "云关后备箱" -> {
                if (vehicle.trunkKnown && !vehicle.trunkOpen) {
                    Result(false, "后备箱已关闭，无需重复关闭")
                } else {
                    Result(true, "")
                }
            }
            "云闪灯" -> Result(true, "")
            "云寻车" -> Result(true, "")
            "云启动" -> {
                when {
                    vehicle.charging -> Result(false, "充电中，禁止云端启动")
                    vehicle.poweredKnown && vehicle.poweredOn ->
                        Result(false, "车辆已上电，无需重复启动")
                    vehicle.engineKnown && vehicle.engineOn ->
                        Result(false, "发动机已启动，无需重复启动")
                    else -> Result(true, "")
                }
            }
            "云熄火" -> {
                val locked = snapshot.locked.value
                if (locked == null || !locked) {
                    return Result(false, "锁车未确认，禁止云端熄火")
                }
                val ig = IgnitionGate.evaluate(snapshot, true, now, outsidePresence)
                when {
                    ig.skip -> Result(false, "车况显示已熄火，无需再发")
                    ig.allowSend -> Result(true, "")
                    else -> Result(false, "云端熄火被安全门拦截：${ig.reason}")
                }
            }
            "云开空调" -> {
                if (vehicle.acOn == true) {
                    Result(false, "空调已开启，无需重复开启")
                } else {
                    Result(true, "")
                }
            }
            "云关空调" -> {
                if (vehicle.acOn == false) {
                    Result(false, "空调已关闭，无需重复关闭")
                } else {
                    Result(true, "")
                }
            }
            else -> Result(false, "未知云端动作：$action")
        }
    }

    private fun label(action: String): String = action.removePrefix("云")
}
