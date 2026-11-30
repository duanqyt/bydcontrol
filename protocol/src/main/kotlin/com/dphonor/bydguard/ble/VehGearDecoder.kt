package com.dphonor.bydguard.ble

/**
 * vehGear 整数值 → 挡位枚举映射。
 *
 * 值域来源（唯一已确认资料）：`docs/reverse/05-测试用例与行车安全.md` §F 组实现门限，
 * 官方 R.json 的 `vehGear` 字段：0 保留 / 1 P / 2 R / 3 N / 4 D。
 *
 * 安全口径：0（保留值）与 0-4 之外的任何未记载值一律解码为 UNKNOWN，
 * 交由 SceneGuard/MotionGate 按「挡位未知」fail-closed 处理。
 */
object VehGearDecoder {

    /** 官方 vehGear 值（05 文档 §F 门限 1 记载）。 */
    const val VEH_GEAR_RESERVED = 0
    const val VEH_GEAR_P = 1
    const val VEH_GEAR_R = 2
    const val VEH_GEAR_N = 3
    const val VEH_GEAR_D = 4

    /** vehGear 整数值 → parser 挡位枚举。0=保留 → UNKNOWN；其余未记载值 → UNKNOWN。 */
    @JvmStatic
    fun decode(vehGear: Int): VehicleStatusFrameParser.Gear = when (vehGear) {
        VEH_GEAR_P -> VehicleStatusFrameParser.Gear.P
        VEH_GEAR_R -> VehicleStatusFrameParser.Gear.R
        VEH_GEAR_N -> VehicleStatusFrameParser.Gear.N
        VEH_GEAR_D -> VehicleStatusFrameParser.Gear.D
        else -> VehicleStatusFrameParser.Gear.UNKNOWN
    }

    /**
     * parser 挡位 → core 挡位（com.dphonor.roadbook.core.model.Gear）。
     * 两边枚举成员同名同义（P/R/N/D/UNKNOWN），逐成员映射；
     * null = 字段未解析（无偏移或越界），保持 null 交由安全门按未知处理。
     */
    @JvmStatic
    fun toCoreGear(gear: VehicleStatusFrameParser.Gear?): com.dphonor.roadbook.core.model.Gear? =
        when (gear) {
            VehicleStatusFrameParser.Gear.P -> com.dphonor.roadbook.core.model.Gear.P
            VehicleStatusFrameParser.Gear.R -> com.dphonor.roadbook.core.model.Gear.R
            VehicleStatusFrameParser.Gear.N -> com.dphonor.roadbook.core.model.Gear.N
            VehicleStatusFrameParser.Gear.D -> com.dphonor.roadbook.core.model.Gear.D
            VehicleStatusFrameParser.Gear.UNKNOWN -> com.dphonor.roadbook.core.model.Gear.UNKNOWN
            null -> null
        }
}
