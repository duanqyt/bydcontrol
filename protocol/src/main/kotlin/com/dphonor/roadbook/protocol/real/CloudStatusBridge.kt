package com.dphonor.roadbook.protocol.real

import android.content.Context
import com.dphonor.bydguard.VehicleStatus
import com.dphonor.bydguard.watch.WatchVehicleFetcher
import com.dphonor.roadbook.core.model.AcState
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleField
import com.dphonor.roadbook.core.model.VehiclePatch

/**
 * 云端车况拉取：直接复用 qinl 移植的 [WatchVehicleFetcher]，
 * 字段名（elecPercent/evEndurance/totalMileage/…）全部来自原版逆向，
 * 不做任何猜测。返回 null 表示「本轮拿不到真实车况」，调用方不写状态。
 */
object CloudStatusBridge {

    fun fetch(context: Context): VehicleStatus? = WatchVehicleFetcher.fetch(context)

    fun toPatch(v: VehicleStatus, at: Long = System.currentTimeMillis()): VehiclePatch {
        val fields = LinkedHashMap<VehicleField, Field<*>>()
        fun put(field: VehicleField, value: Any?) {
            if (value != null) fields[field] = Field(value, Source.CLOUD, at)
        }

        if (v.isDoorLockKnown) put(VehicleField.LOCKED, v.isDoorLocked)
        if (v.isEngineKnown) put(VehicleField.ENGINE_ON, v.isEngineOn)
        if (v.isWindowKnown) {
            put(VehicleField.WIN_FL, !v.isWindowClosed)
            put(VehicleField.WIN_FR, !v.isWindowClosed)
            put(VehicleField.WIN_RL, !v.isWindowClosed)
            put(VehicleField.WIN_RR, !v.isWindowClosed)
        }
        if (v.isTrunkKnown) put(VehicleField.TRUNK, v.isTrunkOpen)
        if (v.isSkylightKnown) put(VehicleField.SKYLIGHT, v.isSkylightOpen)
        if (v.isSocKnown) put(VehicleField.BATTERY, v.soc)
        if (v.rangeKm > 0) put(VehicleField.EV_RANGE, v.rangeKm)
        if (v.isFuelKnown) put(VehicleField.FUEL, v.fuelPercent)
        if (v.fuelRangeKm > 0) put(VehicleField.FUEL_RANGE, v.fuelRangeKm)
        // 充电状态：只有明确 known 才写，未知保持 --（不把 chargeState=15 猜成未充电）。
        if (v.isChargeKnown) put(VehicleField.CHARGING, v.isCharging)
        // 充电功率：优先 chargingPower（已由 fetcher 归一化到 chargeRate），>0 才写。
        if (v.chargeRate > 0f) put(VehicleField.CHARGE_POWER, v.chargeRate.toDouble())
        if (v.chargeLeftMin > 0) put(VehicleField.CHARGE_REMAIN, v.chargeLeftMin)
        if (v.totalKm > 0) put(VehicleField.MILEAGE, v.totalKm.toInt())
        if (v.isSpeedKnown) put(VehicleField.SPEED, v.speedKmh.toInt())
        // 档位：只认 P/R/N/D；unknown/空串不写，绝不把 powerGear(3=上电) 当档位。
        if (v.isGearKnown) {
            val gear = when (v.gear?.trim()?.uppercase()) {
                "P" -> Gear.P
                "R" -> Gear.R
                "N" -> Gear.N
                "D" -> Gear.D
                else -> null
            }
            if (gear != null) put(VehicleField.GEAR, gear)
        }
        // 云端胎压字段单位 = kPa（实测 262 kPa ≈ 2.62 bar 正常胎压），直接透传，
        // 不做 bar→kPa 换算（历史 bug：×100 导致首页显示 26200 kPa）。
        val tire = v.tirePressure4
        val tireKpa = Array(4) { i -> tire[i].toInt().takeIf { tire[i] > 0f } }
        tireKpa.forEachIndexed { i, value ->
            put(
                when (i) {
                    0 -> VehicleField.TIRE_0
                    1 -> VehicleField.TIRE_1
                    2 -> VehicleField.TIRE_2
                    else -> VehicleField.TIRE_3
                },
                value,
            )
        }
        // 温度 0℃ 是合法值；known 由 fetcher 的“字段是否存在”决定，缺失才不写。
        if (v.isInCarTempKnown) put(VehicleField.INSIDE_TEMP, v.inCarTemp.toDouble())
        if (v.isOutCarTempKnown) put(VehicleField.OUTSIDE_TEMP, v.outCarTemp.toDouble())
        if (v.isAcOn || v.acSetTemp > 0) {
            put(
                VehicleField.AC,
                AcState(
                    on = v.isAcOn,
                    targetC = v.acSetTemp.takeIf { it > 0 }?.toDouble(),
                ),
            )
        }
        if (v.isPoweredKnown) put(VehicleField.POWER, poweredState(v))
        // 样本时间用服务端/车端时间；0 表示未知，由落盘层回退本机时间。
        return VehiclePatch(fields, sampleAt = v.serverSampleAt)
    }

    private fun poweredState(v: VehicleStatus): com.dphonor.roadbook.core.model.PowerState =
        when {
            v.isPoweredOn -> com.dphonor.roadbook.core.model.PowerState.ON
            else -> com.dphonor.roadbook.core.model.PowerState.OFF
        }
}
