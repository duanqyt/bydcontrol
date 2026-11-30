package com.dphonor.bydguard.ble

/**
 * 0x3D 车况帧解析器（A 组「真实车况接入」）。
 *
 * 识别两类候选帧（均由 [BleDirectChannel.onCharacteristicChanged] 重组后的完整帧输入）：
 *  1. 明文定长帧：magic=0xA55A/0x5AA5，typeCode=0x3D；
 *  2. 加密 5BB5 帧：解密后 data12 首字节 0x3D（由调用方完成 CMAC 校验与解密）。
 *
 * 载荷字段布局现状：仓库内没有任何 0x3D 载荷偏移的确认资料
 * （docs/PARITY-AUDIT.md 明确「0x3D 状态帧未解析」；BleDirectChannel 中唯一确认的门位
 * 常量 0xC0=四门全锁属于 0x24 控车回执 data12[3]，不可移植）。
 * 按「能确认的才解析，不能确认的置 null」原则，默认只做帧身份识别与原文留存，
 * 全部业务字段置 null；已标定字段通过 [parseStatusPayload] 注入 [FieldOffsets] 启用。
 * [VehicleStatus.rawHex] / [VehicleStatus.plainHex]
 * 供后续真车抓帧人工标定后逐字段启用。
 *
 * data class 字段与 core VehicleSnapshot 对齐（doorsOpen/windowsOpen/tireKpa/ac
 * 由 VehicleStateCache.applyVehicleStatus 通过 VehicleStatusFields 契约读取）。
 */
object VehicleStatusFrameParser {

    /** 车况帧类型码（明文定长帧 typeCode / 5BB5 解密后 data12[0]）。 */
    const val TYPE_VEHICLE_STATUS = 0x3D

    /** data12 车况子载荷最小长度：首字节 0x3D + 至少 1 字节业务载荷。 */
    const val MIN_STATUS_DATA12_LEN = 2

    /**
     * 0x3D 车况解析结果。所有业务字段默认 null = 未确认。
     * [rawHex] 为识别出该帧时的原始帧 hex（含 magic/tail）；[plainHex] 为明文载荷
     * （明文帧=frame[3..17]；5BB5 帧=解密 data12），用于后续人工标定偏移。
     */
    data class VehicleStatus(
        val rawHex: String? = null,
        val plainHex: String? = null,
        // ---- 门/盖/门锁 ----
        val doorFlOpen: Boolean? = null,
        val doorFrOpen: Boolean? = null,
        val doorRlOpen: Boolean? = null,
        val doorRrOpen: Boolean? = null,
        val hoodOpen: Boolean? = null,
        val trunkOpen: Boolean? = null,
        override val locked: Boolean? = null,
        // ---- 窗/天窗 ----
        val windowFlOpen: Boolean? = null,
        val windowFrOpen: Boolean? = null,
        val windowRlOpen: Boolean? = null,
        val windowRrOpen: Boolean? = null,
        val skylightOpen: Boolean? = null,
        // ---- 电量/续航/里程/充电 ----
        override val batteryPercent: Int? = null,
        override val evRangeKm: Int? = null,
        override val totalMileageKm: Int? = null,
        override val charging: Boolean? = null,
        override val chargePowerKw: Double? = null,
        override val chargeRemainMin: Int? = null,
        // ---- 胎压 ×4 (kPa) ----
        val tireFlKpa: Int? = null,
        val tireFrKpa: Int? = null,
        val tireRlKpa: Int? = null,
        val tireRrKpa: Int? = null,
        // ---- 温度 ----
        override val insideTempC: Double? = null,
        override val outsideTempC: Double? = null,
        // ---- 空调 ----
        override val acOn: Boolean? = null,
        override val acTargetTempC: Double? = null,
        // ---- 电源/行驶 ----
        val powerState: PowerState? = null,
        override val speedKph: Int? = null,
        val gear: Gear? = null,
        // ---- TCD 故障（bt_jni_exports.txt isTcdErrorHappen* 分类；位偏移待真车抓帧标定） ----
        val tcdErrorKind: TcdErrorKind? = null,
    ) : com.dphonor.roadbook.core.state.VehicleStateCache.VehicleStatusFields {
        override val doorOpenMap: Map<com.dphonor.roadbook.core.state.VehicleStateCache.VehicleStatusFields.DoorSlot, Boolean?>
            get() = mapOf(
                com.dphonor.roadbook.core.state.VehicleStateCache.VehicleStatusFields.DoorSlot.FL to doorFlOpen,
                com.dphonor.roadbook.core.state.VehicleStateCache.VehicleStatusFields.DoorSlot.FR to doorFrOpen,
                com.dphonor.roadbook.core.state.VehicleStateCache.VehicleStatusFields.DoorSlot.RL to doorRlOpen,
                com.dphonor.roadbook.core.state.VehicleStateCache.VehicleStatusFields.DoorSlot.RR to doorRrOpen,
                com.dphonor.roadbook.core.state.VehicleStateCache.VehicleStatusFields.DoorSlot.HOOD to hoodOpen,
                com.dphonor.roadbook.core.state.VehicleStateCache.VehicleStatusFields.DoorSlot.TRUNK to trunkOpen,
            )
        override val windowOpenMap: Map<com.dphonor.roadbook.core.state.VehicleStateCache.VehicleStatusFields.WindowSlot, Boolean?>
            get() = mapOf(
                com.dphonor.roadbook.core.state.VehicleStateCache.VehicleStatusFields.WindowSlot.FL to windowFlOpen,
                com.dphonor.roadbook.core.state.VehicleStateCache.VehicleStatusFields.WindowSlot.FR to windowFrOpen,
                com.dphonor.roadbook.core.state.VehicleStateCache.VehicleStatusFields.WindowSlot.RL to windowRlOpen,
                com.dphonor.roadbook.core.state.VehicleStateCache.VehicleStatusFields.WindowSlot.RR to windowRrOpen,
                com.dphonor.roadbook.core.state.VehicleStateCache.VehicleStatusFields.WindowSlot.SUNROOF to skylightOpen,
            )
        override val tireKpaList: List<Int?>
            get() = listOf(tireFlKpa, tireFrKpa, tireRlKpa, tireRrKpa)
        override val powerStateName: String?
            get() = powerState?.name
        override val gearName: String?
            get() = gear?.name
    }

    /** 电源状态（与 core PowerState 语义对齐；UNKNOWN=帧内无法确认）。 */
    enum class PowerState { OFF, ACC, ON, READY, UNKNOWN }

    /** 挡位（与 core Gear 语义对齐；UNKNOWN=帧内无法确认）。 */
    enum class Gear { P, R, N, D, UNKNOWN }

    /**
     * 明文定长帧入口：BleDirectChannel.dispatch 内对 CRC 通过的帧调用。
     * 非 0x3D、CRC 未通过、短帧一律返回 null。
     */
    @JvmStatic
    fun parseFixedFrame(frame: ByteArray?): VehicleStatus? {
        if (frame == null || frame.size < BydFrameCodec.FIXED_FRAME_LEN) return null
        val magic = ((frame[0].toInt() and 0xFF) shl 8) or (frame[1].toInt() and 0xFF)
        if (magic != BydFrameCodec.MAGIC_A55A && magic != BydFrameCodec.MAGIC_5AA5) return null
        if (((frame[18].toInt() and 0xFF) shl 8) or (frame[19].toInt() and 0xFF)
            != BydFrameCodec.TAIL_MAGIC
        ) return null
        val crcOk = (BydFrameCodec.crc8(frame, 0, 16).toInt() and 0xFF) == (frame[17].toInt() and 0xFF)
        if (!crcOk) return null
        val type = frame[2].toInt() and 0xFF
        if (type != TYPE_VEHICLE_STATUS) return null
        return build(frame, frame.copyOfRange(3, 17))
    }

    /**
     * 5BB5 加密帧入口：调用方先经 WatchBleCrypto.decodeInbound5bb5 解密并确认 CMAC，
     * 再把明文 data12（首字节 0x3D = 车况帧）与本帧原文传入。
     * data12 为空/过短/首字节非 0x3D 一律返回 null。
     */
    @JvmStatic
    fun parseEncrypted5bb5(rawFrame: ByteArray?, data12: ByteArray?): VehicleStatus? {
        if (rawFrame == null || data12 == null || data12.size < MIN_STATUS_DATA12_LEN) return null
        if ((data12[0].toInt() and 0xFF) != TYPE_VEHICLE_STATUS) return null
        return build(rawFrame, data12.copyOfRange(1, data12.size))
    }

    /**
     * 帧身份已确认。载荷布局未标定时只留原文；若调用方通过 [parseStatusPayload]
     * 注入了已标定的 [FieldOffsets]，则按偏移逐字段启用解码。
     */
    private fun build(rawFrame: ByteArray, plainPayload: ByteArray): VehicleStatus {
        return VehicleStatus(
            rawHex = hex(rawFrame),
            plainHex = hex(plainPayload),
        )
    }

    /**
     * 0x3D 载荷字段偏移与解码规则（全部由调用方注入，仓库内无已确认资料）。
     *
     * 每个字段独立开关：null = 该字段偏移未标定，不解析（结果保持 null）。
     * 已确认值表（仅这两项有文档背书）：
     *  - vehGear 值映射：0 保留/1 P/2 R/3 N/4 D（docs/reverse/05-测试用例与行车安全.md §F），
     *    由 [VehGearDecoder] 固定解码，无需注入值表；
     *  - TCD 故障分类命名：bt_jni_exports.txt isTcdErrorHappen* 8 种，由 [TcdErrorKind] 固定。
     * 其余一切（电源模式原始值语义、TCD 故障字节位偏移）未记载，必须注入映射表，
     * 缺表即不解析或解码为 UNKNOWN，绝不硬编码猜测。
     */
    data class FieldOffsets(
        /** vehGear 字段在载荷内的字节偏移；null=不解析挡位。 */
        val gearOffset: Int? = null,
        /** 电源模式原始值字节偏移；null=不解析电源模式。 */
        val powerStateOffset: Int? = null,
        /** 电源模式原始值 → [PowerState] 的映射表；未覆盖的原始值 → UNKNOWN（fail-closed）。 */
        val powerStateValueMap: Map<Int, PowerState>? = null,
        /** TCD 故障字节偏移；null=不解析 TCD 故障。 */
        val tcdErrorByteOffset: Int? = null,
        /** TCD 故障位 → [TcdErrorKind] 映射表；空表/未覆盖命中位 → UNKNOWN（fail-closed）。 */
        val tcdBitToKindMap: Map<Int, TcdErrorKind>? = null,
    )

    /**
     * 可注入偏移版车况载荷解析入口。
     *
     * @param plainPayload 0x3D 明文子载荷（不含 0x3D 类型字节，与 [plainHex] 同一原文）
     * @param offsets 调用方注入的字段偏移与映射表；null 或全 null 字段=不解析任何业务字段，
     *   结果与「未标定」状态一致（业务字段全 null，不猜码值）。
     *   载荷短于某字段偏移所需长度时该字段按未知处理（不抛异常，不猜）。
     */
    @JvmStatic
    fun parseStatusPayload(plainPayload: ByteArray?, offsets: FieldOffsets? = null): VehicleStatus {
        if (plainPayload == null || offsets == null) {
            return VehicleStatus(plainHex = plainPayload?.let { hex(it) })
        }
        fun byteAt(offset: Int): Int? =
            if (offset in plainPayload.indices) plainPayload[offset].toInt() and 0xFF else null

        val gear = offsets.gearOffset?.let { byteAt(it) }?.let { VehGearDecoder.decode(it) }
        val power = offsets.powerStateOffset?.let { byteAt(it) }?.let { raw ->
            // 电源模式原始值语义未记载：无映射表或值未覆盖 → UNKNOWN（fail-closed）。
            offsets.powerStateValueMap?.get(raw) ?: PowerState.UNKNOWN
        }
        val tcd = offsets.tcdErrorByteOffset?.let { byteAt(it) }?.let { errorByte ->
            TcdErrorKind.fromErrorByte(errorByte, offsets.tcdBitToKindMap ?: emptyMap())
        }
        return VehicleStatus(
            plainHex = hex(plainPayload),
            powerState = power,
            gear = gear,
            tcdErrorKind = tcd,
        )
    }

    private fun hex(b: ByteArray): String {
        val sb = StringBuilder(b.size * 2)
        for (x in b) {
            sb.append(String.format("%02X", x.toInt() and 0xFF))
        }
        return sb.toString()
    }
}
