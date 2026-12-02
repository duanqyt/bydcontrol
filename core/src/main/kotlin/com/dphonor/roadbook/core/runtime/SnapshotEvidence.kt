package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window

/**
 * 从 [VehicleSnapshot] 抽取安全门所需的“已知/取值”证据（纯函数）。
 *
 * 适配：原 qinl 的 VehicleStatus 用 boolean + known 标记三态；本项目 core 用
 * [com.dphonor.roadbook.core.model.Field]（value=null 即未知）。本类把 Field 三态统一
 * 转成 qinl 语义的 known+value，供 IgnitionGate / ControlSafety / CloudControlSafety 共用，
 * 保证拦截链与 qinl 逐条一致。
 */
internal data class SnapshotEvidence(
    val serverSampleAt: Long,
    val hasSample: Boolean,
    val speedKnown: Boolean,
    val speedKmh: Int,
    val gearKnown: Boolean,
    val gear: Gear?,
    val poweredKnown: Boolean,
    val poweredOn: Boolean,
    val engineKnown: Boolean,
    val engineOn: Boolean,
    val charging: Boolean,
    val doorKnown: Boolean,
    val doorOpen: Boolean,
    val hoodKnown: Boolean,
    val hoodOpen: Boolean,
    val trunkKnown: Boolean,
    val trunkOpen: Boolean,
    val windowKnown: Boolean,
    val anyWindowOpen: Boolean,
    val skylightKnown: Boolean,
    val skylightOpen: Boolean,
    val acOn: Boolean?,
) {
    fun isGearP(): Boolean = gearKnown && gear == Gear.P

    /** 车速是否确认 ≤0.5km/h（本项目 speedKph 为整型 km/h，0 即静止）。 */
    fun speedIsZero(): Boolean = speedKnown && speedKmh <= 0

    companion object {
        fun of(snapshot: VehicleSnapshot): SnapshotEvidence {
            // 优先用车端/服务端样本时间；旧数据/旧测试没有 sampleAt 时回退 observedAt。
            val serverSampleAt = snapshot.sampleAt.takeIf { it > 0L } ?: snapshot.observedAt
            val hasSample = serverSampleAt > 0L

            // 车门：四门（FL/FR/RL/RR）全已知才算 doorKnown；任一为真即开门。
            val fourDoors = listOf(Door.FL, Door.FR, Door.RL, Door.RR)
            val doorFields = fourDoors.map { snapshot.doorsOpen[it] }
            val doorKnown = doorFields.all { it != null && it.value != null }
            val doorOpen = doorFields.any { it?.value == true }

            val hoodField = snapshot.doorsOpen[Door.HOOD]
            val hoodKnown = hoodField?.value != null
            val hoodOpen = hoodField?.value == true

            // 车窗：四窗全已知才算 windowKnown；任一为真即未全关。
            val fourWindows = listOf(Window.FL, Window.FR, Window.RL, Window.RR)
            val winFields = fourWindows.map { snapshot.windowsOpen[it] }
            val windowKnown = winFields.all { it != null && it.value != null }
            val anyWindowOpen = winFields.any { it?.value == true }

            val skylight = snapshot.skylightOpen.value
            val skylightKnown = skylight != null
            val skylightOpen = skylight == true

            val speed = snapshot.speedKph.value
            val speedKnown = speed != null

            val gear = snapshot.gear.value
            val gearKnown = gear != null && gear != Gear.UNKNOWN

            val power = snapshot.power.value
            val poweredKnown = power != null && power != PowerState.UNKNOWN
            val poweredOn = poweredKnown &&
                power != PowerState.OFF &&
                power != PowerState.UNKNOWN

            val engine = snapshot.engineOn.value
            val engineKnown = engine != null
            val engineOn = engine == true

            val charging = snapshot.charging.value == true

            val trunk = snapshot.trunkOpen.value
            val trunkKnown = trunk != null
            val trunkOpen = trunk == true

            val acOn = snapshot.ac.value?.on

            return SnapshotEvidence(
                serverSampleAt = serverSampleAt,
                hasSample = hasSample,
                speedKnown = speedKnown,
                speedKmh = speed ?: 0,
                gearKnown = gearKnown,
                gear = gear,
                poweredKnown = poweredKnown,
                poweredOn = poweredOn,
                engineKnown = engineKnown,
                engineOn = engineOn,
                charging = charging,
                doorKnown = doorKnown,
                doorOpen = doorOpen,
                hoodKnown = hoodKnown,
                hoodOpen = hoodOpen,
                trunkKnown = trunkKnown,
                trunkOpen = trunkOpen,
                windowKnown = windowKnown,
                anyWindowOpen = anyWindowOpen,
                skylightKnown = skylightKnown,
                skylightOpen = skylightOpen,
                acOn = acOn,
            )
        }
    }
}
