package com.dphonor.roadbook.protocol.rpa

/**
 * RPA（遥控泊车）10 字节位域控制帧的组帧与解析。
 *
 * 信号布局与取值表见 [RpaSignals]（来源
 * `docs/reverse/data/byd_ble_commands.json` `rpa_frame_10b`，原始资产
 * `assets/ads_ble_protocol/S.json`，证据等级 A——官方原始资产；
 * 语义对照 02 文档 §6 / 05 文档 §F 组门限说明）。
 *
 * 位序约定：Intel/DBC 小端位编号——bit0 = 字节 0 的最低位，信号从
 * startBit 起按 bitLength 向高位伸展，跨字节连续。已用 7 个信号实际
 * 数值验证该约定自洽：位区间 11-18 / 23-24 / 34-37 / 41-44 / 45-48
 * （跨字节）/ 73-75 / 76-77 全部落在 10 字节（80 bit）内且互不重叠，
 * 见 [RpaSignals] KDoc 与单元测试 round-trip 断言。
 *
 * 帧内其余位（未定义区域）组帧时清零、解析时忽略。
 * CRC/校验位没有任何资料，不做伪校验；[parseFrame] 只做长度与取值校验。
 * 本类为纯逻辑，不 import Android 类，不接 BleDirectChannel/服务/UI。
 */
object RpaFrameCodec {

    /** S.json RPA 控制帧长度（10 字节 / 80 bit）。 */
    const val FRAME_BYTES: Int = RpaSignals.FRAME_BYTES

    /** 一次 RPA 控制请求的 7 组信号取值。 */
    data class RpaFrame(
        /** RPA 心跳滚动计数：0 无；1-255 滚动计数（S.json）。 */
        val heartbeat: Int,
        /** 泊车授权确认：1 已授权；2 未授权；3 未知（S.json）。 */
        val authnCfm: Int,
        /** 泊车策略请求：1 开始；2 暂停；3 恢复；4 返回原位；5 结束（S.json）。 */
        val policyReq: Int,
        /** 泊车方向选择：1-8，见 [RpaSignals.DIR_SEL]（S.json）。 */
        val dirSel: Int,
        /** 遥控驾驶请求：1-9，见 [RpaSignals.DRIVE_REQ]（S.json）。 */
        val driveReq: Int,
        /** 远程上下电请求：1 上电；2 下电；3 上 Ready；4 下 Ready（S.json）。 */
        val powerReq: Int,
        /** 锁车请求：1 锁车；2 解锁（S.json）。 */
        val lockReq: Int,
    )

    /** 组帧：按 Intel 位序写入 7 个信号，返回 10 字节帧；其余位清零。 */
    fun encode(frame: RpaFrame): ByteArray {
        val bytes = ByteArray(FRAME_BYTES)
        insertValidated(bytes, RpaSignals.HEARTBEAT, frame.heartbeat)
        insertValidated(bytes, RpaSignals.AUTHN_CFM, frame.authnCfm)
        insertValidated(bytes, RpaSignals.POLICY_REQ, frame.policyReq)
        insertValidated(bytes, RpaSignals.DIR_SEL, frame.dirSel)
        insertValidated(bytes, RpaSignals.DRIVE_REQ, frame.driveReq)
        insertValidated(bytes, RpaSignals.POWER_REQ, frame.powerReq)
        insertValidated(bytes, RpaSignals.LOCK_REQ, frame.lockReq)
        return bytes
    }

    /**
     * 解析：长度必须为 10 字节，7 个信号取值必须在 S.json values 表内
     * （heartbeat 为 0-255 计数）。任一校验失败返回 null。
     * 帧内未定义区域被忽略；CRC/校验位无资料，不做伪校验。
     */
    fun parseFrame(bytes: ByteArray?): RpaFrame? {
        if (bytes == null || bytes.size != FRAME_BYTES) return null
        val heartbeat = extractValidated(bytes, RpaSignals.HEARTBEAT) ?: return null
        val authnCfm = extractValidated(bytes, RpaSignals.AUTHN_CFM) ?: return null
        val policyReq = extractValidated(bytes, RpaSignals.POLICY_REQ) ?: return null
        val dirSel = extractValidated(bytes, RpaSignals.DIR_SEL) ?: return null
        val driveReq = extractValidated(bytes, RpaSignals.DRIVE_REQ) ?: return null
        val powerReq = extractValidated(bytes, RpaSignals.POWER_REQ) ?: return null
        val lockReq = extractValidated(bytes, RpaSignals.LOCK_REQ) ?: return null
        return RpaFrame(heartbeat, authnCfm, policyReq, dirSel, driveReq, powerReq, lockReq)
    }

    // ---- 内部位域原语（Intel/DBC 小端：bit0 = 字节0最低位，向高位跨字节连续） ----

    private fun extract(bytes: ByteArray, startBit: Int, bitLength: Int): Int {
        var value = 0
        for (i in 0 until bitLength) {
            value = value or (readBit(bytes, startBit + i) shl i)
        }
        return value
    }

    private fun insert(bytes: ByteArray, startBit: Int, bitLength: Int, value: Int) {
        for (i in 0 until bitLength) {
            writeBit(bytes, startBit + i, (value shr i) and 1)
        }
    }

    private fun readBit(frame: ByteArray, bitIndex: Int): Int {
        val byteIndex = bitIndex ushr 3
        val bitInByte = bitIndex and 7
        return (frame[byteIndex].toInt() ushr bitInByte) and 1
    }

    private fun writeBit(frame: ByteArray, bitIndex: Int, bitValue: Int) {
        val byteIndex = bitIndex ushr 3
        val bitInByte = bitIndex and 7
        val mask = 1 shl bitInByte
        frame[byteIndex] =
            if (bitValue == 1) (frame[byteIndex].toInt() or mask).toByte()
            else (frame[byteIndex].toInt() and mask.inv()).toByte()
    }

    // ---- 带语义校验的读写入口 ----

    private fun insertValidated(bytes: ByteArray, spec: RpaSignals.Spec, value: Int) {
        require(value in specValidRange(spec)) {
            "signal ${spec.alias} value $value outside allowed set ${allowedDescription(spec)}"
        }
        insert(bytes, spec.startBit, spec.bitLength, value)
    }

    private fun extractValidated(bytes: ByteArray, spec: RpaSignals.Spec): Int? {
        val value = extract(bytes, spec.startBit, spec.bitLength)
        return if (value in specValidRange(spec)) value else null
    }

    /**
     * 信号合法取值区间：有 values 表则取表中键集合；无表（heartbeat）
     * 则为 0..(2^bitLength - 1) 的完整无符号范围（S.json：0 无，1-255 滚动计数）。
     */
    private fun specValidRange(spec: RpaSignals.Spec): IntRange =
        if (spec.values.isEmpty()) {
            0 until (1 shl spec.bitLength)
        } else {
            // values 键均为连续正整数枚举，用区间表达以支持高效包含判断；
            // 若未来出现离散键，改为显式集合判断即可（本表 7 组信号均为连续枚举）。
            val keys = spec.values.keys
            (keys.min() as Int)..(keys.max() as Int)
        }

    private fun allowedDescription(spec: RpaSignals.Spec): String =
        if (spec.values.isEmpty()) "0..${(1 shl spec.bitLength) - 1}"
        else spec.values.keys.sorted().joinToString(prefix = "values ", separator = "/") { it.toString() }
}
