package com.dphonor.roadbook.protocol.rpa

/**
 * R.json 车辆状态回传表解析（Intel 小端 10 字节 + 线性换算）。
 *
 * 来源：02 文档 §6 与 BYD-reverse-analysis.md §3.7 —— `assets/ads_ble_protocol/R.json`
 * 是回传状态表（约 60 个信号），字段采用 Intel（小端）字节序，物理值
 * `PH = INT × resolution + offset`。已记载的值映射仅有 vehGear
 * （05 文档：0 保留 / 1 P / 2 R / 3 N / 4 D）。
 *
 * 其余信号（vehLockStatus / vehPowerMode / adsParkStMac 泊车状态机 /
 * 进度 / 剩余距离等）在现有资料中无 startBit/bitLength/resolution/offset，
 * 一律返回 null，待 R.json 抓包标定——绝不编造字段或码值。
 *
 * 解析入口按 [RpaStatusLayout] 参数化：拿到真实 R.json 后补充 layout 条目即可，
 * 本类逻辑无需改动。纯逻辑，不 import Android 类，不接执行链路。
 */
object RpaStatusParser {

    /**
     * vehGear 挡位值映射（05 文档，证据等级 B——文档记载，未抓包核验）。
     * 0 为保留值，不设枚举项：解析时返回 null gear，不猜语义。
     */
    enum class Gear(val code: Int, val labelZh: String) {
        P(1, "P"),
        R(2, "R"),
        N(3, "N"),
        D(4, "D"),
        ;

        companion object {
            /** 按原始码值取挡位；0（保留）与未知码值均返回 null（不猜语义）。 */
            fun fromCode(code: Int): Gear? = entries.firstOrNull { it.code == code }
        }
    }

    /**
     * 单个状态信号的静态定义。
     *
     * [resolution]/[offset] 为线性换算参数：`PH = INT × resolution + offset`
     * （BYD-reverse-analysis.md §3.7），结果进 [VehicleStatus.physical]。
     * [map] 为枚举码值映射（如 vehGear 0-4）：枚举信号不进 physical——
     * 命中与否都需要调用方按专用类型消费（vehGear → [VehicleStatus.gear]），
     * 未命中即静默省略，绝不编造语义。
     */
    data class SignalSpec(
        val alias: String,
        val startBit: Int,
        val bitLength: Int,
        val resolution: Double = 1.0,
        val offset: Double = 0.0,
        val map: Map<Int, String> = emptyMap(),
    )

    /** 解析结果：仅包含已标定 layout 中成功解析的信号，其余一律 null。 */
    data class VehicleStatus(
        /** 挡位：P/R/N/D；0 保留值与未知码值均为 null（不猜语义）。 */
        val gear: Gear? = null,
        /** 已标定信号的物理值（PH = INT × resolution + offset），按 alias 索引。 */
        val physical: Map<String, Double> = emptyMap(),
    )

    /**
     * 解析 10 字节状态帧。字节序 Intel 小端（bit0 = 字节0最低位，向高位跨字节连续）。
     * 长度不是 10 字节返回 null。
     *
     * @param layout 信号布局表。默认 layout 只含 vehGear（05 文档值映射），
     * 其余约 60 个 R.json 信号无资料，待 R.json 抓包标定。
     */
    fun parse(
        bytes: ByteArray?,
        layout: Map<String, SignalSpec> = DEFAULT_LAYOUT,
    ): VehicleStatus? {
        if (bytes == null || bytes.size != FRAME_BYTES) return null
        var gear: Gear? = null
        val physical = mutableMapOf<String, Double>()
        for ((alias, spec) in layout) {
            val raw = extractIntel(bytes, spec.startBit, spec.bitLength) ?: return null
            if (spec.map.isNotEmpty()) {
                // 枚举信号：不进 physical；vehGear 专用通道，其余映射信号静默省略（不编造语义）
                if (alias == GEAR_ALIAS) gear = Gear.fromCode(raw)
                continue
            }
            physical[alias] = raw * spec.resolution + spec.offset
        }
        return VehicleStatus(gear = gear, physical = physical)
    }

    /**
     * 默认 layout：仅 vehGear（05 文档值映射：0 保留 / 1 P / 2 R / 3 N / 4 D）。
     * startBit/bitLength 无资料，以下取值仅为让默认 layout 非空的最小占位
     * （bit 0-7），不是厂商布局；在真实 R.json 抓包标定前，不得将本 layout
     * 的输出用于任何控车判定。
     */
    val DEFAULT_LAYOUT: Map<String, SignalSpec> = mapOf(
        GEAR_ALIAS to SignalSpec(
            alias = GEAR_ALIAS,
            startBit = 0,
            bitLength = 8,
            map = Gear.entries.associate { it.code to it.labelZh },
        ),
    )

    const val GEAR_ALIAS: String = "vehGear"

    const val FRAME_BYTES: Int = 10

    // Intel/DBC 小端位域提取：bit0 = 字节0最低位，向高位跨字节连续（与 RpaFrameCodec 一致）
    private fun extractIntel(bytes: ByteArray, startBit: Int, bitLength: Int): Int? {
        if (startBit < 0 || bitLength < 1 || startBit + bitLength > bytes.size * 8) return null
        var value = 0
        for (i in 0 until bitLength) {
            val bitIndex = startBit + i
            val bit = (bytes[bitIndex ushr 3].toInt() ushr (bitIndex and 7)) and 1
            value = value or (bit shl i)
        }
        return value
    }
}
