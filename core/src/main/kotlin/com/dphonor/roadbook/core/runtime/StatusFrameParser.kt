package com.dphonor.roadbook.core.runtime

/**
 * qinl 0x32 / 0x36 状态订阅帧位域解析（纯 Kotlin/JVM，不依赖 Android）。
 *
 * 载荷下标与 qinl `BleDirectSession` 的 `pl` 完全一致：
 * [0] 为帧类型，后续为帧体。明文帧由 BleDirectChannel 去掉 2 字节 magic，
 * 5BB5 加密帧使用解密后的 data12，二者都满足该布局。
 *
 * 本文件只处理 0x32 / 0x36；0x23 / 0x28 依赖 so 解析，原样保留、不做猜测。
 */

/** 0x32 车况帧 B：锁 / 车窗 / 电源 / 挡位原始字节。缺失字段为 null。 */
data class Frame32(
    val lockRaw: Int?,
    val windowRaw: Int?,
    val powerRaw: Int?,
    val gearRaw: Int?,
)

/** 0x36 辅助状态 V3：电源 / 启动态 / 挡位态 / 钥匙位 / 车门码。 */
data class Frame36(
    val powerRaw: Int?,
    val startState: Int?,
    val gearState: Int?,
    val keyPos: Int?,
    val doorCode: Int?,
)

/** 0x32 / 0x36 位域解析入口（与项目内其他 FrameParser 一样以 object 暴露）。 */
object StatusFrameParser {

    /**
     * 解析 0x32 帧。
     *
     * 偏移来源（qinl `onAutoStateFrame` type=50 分支）：
     * lock=[2]、window=[3]、power=[4]&7、gear=[10]（仅 len>10 时存在）。
     * 帧体不足 5 字节时返回 null；gear 缺失时保留 null。
     */
    @JvmStatic
    fun parse32(payload: ByteArray): Frame32? {
        if (payload.size < 5 || (payload[0].toInt() and 0xFF) != 0x32) return null
        return Frame32(
            lockRaw = payload[2].toInt() and 0xFF,
            windowRaw = payload[3].toInt() and 0xFF,
            powerRaw = payload[4].toInt() and 0x07,
            gearRaw = if (payload.size > 10) payload[10].toInt() and 0xFF else null,
        )
    }

    /**
     * 解析 0x36 帧。
     *
     * 偏移来源（qinl `decode36`）：
     * power=[1]&7、start=([1]>>3)&3、gear=[2]&15、key=([2]>>4)&15、door=([12]>>2)&3。
     * qinl 要求位域表至少 13 字节，短帧返回 null。
     */
    @JvmStatic
    fun parse36(payload: ByteArray): Frame36? {
        if (payload.size < 13 || (payload[0].toInt() and 0xFF) != 0x36) return null
        val b1 = payload[1].toInt() and 0xFF
        val b2 = payload[2].toInt() and 0xFF
        val b12 = payload[12].toInt() and 0xFF
        return Frame36(
            powerRaw = b1 and 0x07,
            startState = (b1 ushr 3) and 0x03,
            gearState = b2 and 0x0F,
            keyPos = (b2 ushr 4) and 0x0F,
            doorCode = (b12 ushr 2) and 0x03,
        )
    }

    /** 0x36 挡位态映射：1=P、2=R、3=N、4=D，其余（含 0）返回 null。 */
    @JvmStatic
    fun gearNameFrom36(gearState: Int): String? = when (gearState) {
        1 -> "P"
        2 -> "R"
        3 -> "N"
        4 -> "D"
        else -> null
    }
}

/** 顶层入口：保持契约里的 `parse32(payload)` 直接调用形式。 */
fun parse32(payload: ByteArray): Frame32? = StatusFrameParser.parse32(payload)

/** 顶层入口：保持契约里的 `parse36(payload)` 直接调用形式。 */
fun parse36(payload: ByteArray): Frame36? = StatusFrameParser.parse36(payload)

/** 顶层入口：保持契约里的 `gearNameFrom36(gearState)` 直接调用形式。 */
fun gearNameFrom36(gearState: Int): String? = StatusFrameParser.gearNameFrom36(gearState)
