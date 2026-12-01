package com.dphonor.roadbook.core.runtime.presence

/**
 * “广播厂商数据还原真身 MAC” —— 官方版 mfrIdentityMac。
 *
 * 车机 BLE 的广播地址会随机轮换（随机化 MAC），但部分官方广播的
 * Manufacturer Specific Data 中仍带有固定的“真身 MAC”片段，可用于
 * 稳定识别同一台车机。规则按逆向文档 06 §4.1：
 *
 *   payload 前 4 字节 + companyId 低 2 字节（小端：低字节在前）
 *
 * 其中 payload 来自 Android `ScanRecord.getManufacturerSpecificData(13460)`，
 * 即已去掉 2 字节公司 ID 的厂商数据本体。
 *
 * 纯 Kotlin/JVM，不依赖 Android，可在 core 单测与端侧共用。
 */
object BydMacIdentity {

    /** 比亚迪 BLE 公司 ID（0x3494）。 */
    const val COMPANY_ID = 13460 // 0x3494

    /** MAC 需要的前 4 个厂商数据字节。 */
    private const val PAYLOAD_PREFIX = 4

    /** 小写/大写十六进制字符表，避免 String.format 的 Locale 依赖。 */
    private val HEX = "0123456789ABCDEF".toCharArray()

    /**
     * 从厂商数据 payload（Android `ScanRecord.getManufacturerSpecificData(13460)`
     * 已去掉公司 ID）还原 6 字节“真身 MAC”。
     *
     * 规则按逆向文档 06 §4.1：取 payload 前 4 字节 + companyId 低 2 字节
     * （小端：低字节在前），输出大写冒号分隔 MAC，例如 `"12:34:56:78:94:34"`。
     *
     * @param payload 厂商数据本体，不可为空且至少 4 字节
     * @param companyId 公司 ID，默认 [COMPANY_ID]
     * @return 大写冒号分隔的 MAC；payload 为空或不足 4 字节时返回 null
     */
    fun fromManufacturerData(payload: ByteArray?, companyId: Int = COMPANY_ID): String? {
        if (payload == null || payload.size < PAYLOAD_PREFIX) return null

        // 6 字节 × 2 位十六进制 + 5 个冒号 = 17 字符
        val chars = CharArray(17)
        var out = 0
        for (i in 0 until PAYLOAD_PREFIX) {
            val b = payload[i].toInt() and 0xFF
            chars[out++] = HEX[b ushr 4]
            chars[out++] = HEX[b and 0x0F]
            chars[out++] = ':'
        }
        // companyId 低 2 字节，小端：低字节在前
        val low = companyId and 0xFF
        val high = (companyId ushr 8) and 0xFF
        chars[out++] = HEX[low ushr 4]
        chars[out++] = HEX[low and 0x0F]
        chars[out++] = ':'
        chars[out++] = HEX[high ushr 4]
        chars[out] = HEX[high and 0x0F]

        return String(chars)
    }
}
