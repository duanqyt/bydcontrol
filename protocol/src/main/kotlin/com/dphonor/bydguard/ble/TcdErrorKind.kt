package com.dphonor.bydguard.ble

/**
 * TCD（自动控车执行器）故障分类。
 *
 * 枚举成员来源（唯一已确认资料）：`docs/reverse/data/bt_jni_exports.txt`（官方 JNI 导出表）
 * 中 `BtJniUtils.isTcdErrorHappen*` 系列的 8 种故障命名：
 * AutoFault / AutoLowPower / AutoNotPGear / ManMadeOperation /
 * PowerSystemException / SlopeTooMuch / SpeedTooFast / TerrainPatternError。
 *
 * 安全口径（fail-closed）：
 * - [SpeedTooFast]、[AutoNotPGear]、[PowerSystemException] 明确阻断自动化；
 * - [UNKNOWN]（位未命中映射表/映射表未提供）一律阻断；
 * - 其余成员默认也返回 true（阻断），仅当上层真车抓帧确认其非阻断语义后，
 *   才允许由调用方通过「回调收窄」放行——本类不内置任何放行例外，
 *   收窄逻辑只能出现在调用方注入的判定回调里，不能改这里。
 */
enum class TcdErrorKind(val jniName: String) {
    AutoFault("isTcdErrorHappenAutoFault"),
    AutoLowPower("isTcdErrorHappenAutoLowPower"),
    AutoNotPGear("isTcdErrorHappenAutoNotPGear"),
    ManMadeOperation("isTcdErrorHappenManMadeOperation"),
    PowerSystemException("isTcdErrorHappenPowerSystemException"),
    SlopeTooMuch("isTcdErrorHappenSlopeTooMuch"),
    SpeedTooFast("isTcdErrorHappenSpeedTooFast"),
    TerrainPatternError("isTcdErrorHappenTerrainPatternError"),
    UNKNOWN("UNKNOWN");

    /**
     * 是否阻断自动化动作。
     * fail-closed：SpeedTooFast / AutoNotPGear / PowerSystemException / UNKNOWN 必须阻断；
     * 其余成员保守起见同样返回 true。等真车抓帧确认各故障位的实际语义后，
     * 调用方可用「回调收窄」方式把确认无风险的故障（如 ManMadeOperation）
     * 改为只提示不阻断——收窄回调由上层注入，本枚举保持保守默认。
     */
    fun isBlockingAutomation(): Boolean = true

    companion object {
        /**
         * 从故障字节解码 TCD 故障分类。
         *
         * @param errorByte 车况载荷中的 TCD 故障字节（字节本身的偏移由调用方已标定）
         * @param bitToKind 调用方提供的位 → 分类映射表（key = 位偏移 0-7，bit0 = 最低位）。
         *   仓库内没有任何 TCD 故障字节位偏移的确认资料（bt_jni_exports.txt 只给命名，
         *   不给位号），因此映射表必须由调用方注入：
         *   - 映射表为空（默认）时，只要有故障位置位一律返回 [UNKNOWN]；
         *   - 命中位未在映射表中时同样返回 [UNKNOWN]（fail-closed），绝不猜。
         * @return null = 无任何故障位置位（errorByte == 0，调用方仍应结合帧新鲜度决定是否采信）；
         *   非空 = 解码出的故障分类。
         */
        @JvmStatic
        fun fromErrorByte(errorByte: Int, bitToKind: Map<Int, TcdErrorKind> = emptyMap()): TcdErrorKind? {
            for (bit in 0 until 8) {
                if (errorByte and (1 shl bit) != 0) {
                    // 命中位但映射表未覆盖 → UNKNOWN（fail-closed），绝不猜。
                    return bitToKind[bit] ?: UNKNOWN
                }
            }
            return null
        }
    }
}
