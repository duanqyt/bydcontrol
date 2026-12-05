package com.dphonor.roadbook.protocol.real

/**
 * 0x36 富车况位域解析（E5 车况刷新策略，qinl 反编译确认）。
 *
 * 依据（thirdparty-20261128/jadx-out，qinl 3.26.105）：
 *  - `BleDirectSession.decode36`（位域表）与 `BleDirectSession.onAutoStateFrame type=54`
 *    （powerSrc=b1&7 → CarStateGate.recordPowerSrc36、gear=b2&15 → recordGear、
 *    trunk=decode36 车门码 (b12>>2)&3 → noteTrunkBle）；
 *  - `BtJniUtils.parseNTAutoTCPStateUploadResult` 的填充对象
 *    `NTAutoTcpStates`（字段全集：powerGear/startNE/startOil/door/tcpMode/tcpState/
 *    tcpType/tcpInfoNotice/tcpPause/tcpTerm/gear/keyLocation/outDirection/smallSwitch）。
 *
 * 载荷下标与 qinl `pl` 一致：[0]=帧类型 0x36，位域至少 13 字节。
 * ⚠ 电量/续航/温度/充电态 **不在 0x36 帧内**：qinl 那组字段属于 0x3D
 * （`BtJniUtils.parseCarConditionStatus`，so 实现，Java 层无偏移可读）。
 * 本解析器对未知偏移一律不猜测：真机抓包比对位域后再补（见 docs/REFRESH-STRATEGY-20261205.md
 * 「待真机标定清单」）。
 */
object Frame36RichParser {

    /** 0x36 帧类型字节。 */
    const val TYPE_36 = 0x36

    /** 位域表最小长度（qinl decode36：短于 13B 不解）。 */
    const val MIN_LEN = 13

    /** 0x36 富车况解析结果：电源/挡位/车门码 + 泊车辅助状态原文位。 */
    data class Frame36Rich(
        val powerRaw: Int?,
        /** 电源状态三档语义（qinl decode36 启动态 2 位）。 */
        val powerState: Power36?,
        /** 挡位态 1..4 = P/R/N/D；0/5..15 = null（不猜）。 */
        val gearName: String?,
        /** 车门码 (b12>>2)&3：null=未知 / 0=全关 / 1=尾门开 / 2=其他门开。 */
        val doorCode: Int?,
        val trunkOpen: Boolean?,
        /** 任意车门/尾门/引擎盖是否开启（含未知门 → null）。 */
        val anyDoorOpen: Boolean?,
        /** 充电中态：0x36 无此位域，恒 null（0x3D/云端才可能给）。 */
        val charging: Boolean? = null,
        // TODO(0x3D): 电量/续航/温度/充电态在 0x3D 车况帧（so parseCarConditionStatus），
        //  qinl Java 层只有字段名无偏移——偏移未确认，真机抓包后补；绝不从 0x36 位域猜测。
        // ---- 以下字段偏移已确认但当前缓存无对应槽位：保留原文供真机抓包比对 ----
        /** 钥匙位置 (b2>>4)&15。 */
        val keyPosRaw: Int?,
        /** 提示码 b3&63。 */
        val hintCodeRaw: Int?,
        /** 泊车 tcpMode (b4>>2)&3。 */
        val tcpModeRaw: Int?,
        /** 泊车暂停原因 (b4>>4)&15。 */
        val tcpPauseRaw: Int?,
        /** 泊车 tcpState b5&7（0 待机/1 搜索/2 激活/3 暂停/4 终止/5 完成/6 不可用/7 失联）。 */
        val tcpStateRaw: Int?,
        /** 泊车终止原因 b6&63。 */
        val tcpTermRaw: Int?,
        /** 泊车剩余距离 11 位（[8] | ([9]&3)<<8），单位 cm。 */
        val tcpRemainCm: Int?,
        /** 泊出方向 (b9>>2)&15。 */
        val tcpOutDirRaw: Int?,
        /** 泊车「进出」状态组合位（[10]>>6)&3 | ([11]&3)<<2。 */
        val tcpInOutRaw: Int?,
        /** 泊车不可用码 (b11>>2)&31。 */
        val tcpUnavailRaw: Int?,
    )
    // TODO(0x3D): 电量/续航/温度/充电态在 0x3D 车况帧（so parseCarConditionStatus），
    //  qinl Java 层只有字段名无偏移——偏移未确认，真机抓包后补；绝不从 0x36 位域猜测。

    /** 电源状态（qinl decode36 启动态 2 位）。 */
    enum class Power36(val label: String) {
        INIT("初始化"),
        OFF("OFF"),
        ON("ON"),
        CHARGING("充电中"),
        DISABLE("DISABLE"),
    }

    /**
     * 富车况位域解析入口。payload[0] 必须是 0x36 且 ≥13B，否则返回 null。
     * 未知/超出位域表的原始字节不猜测语义，只保留原始值供抓包比对。
     */
    @JvmStatic
    fun parse(payload: ByteArray?): Frame36Rich? {
        if (payload == null || payload.size < MIN_LEN) return null
        if ((payload[0].toInt() and 0xFF) != TYPE_36) return null
        val b1 = payload[1].toInt() and 0xFF
        val b2 = payload[2].toInt() and 0xFF
        val b3 = payload[3].toInt() and 0xFF
        val b4 = payload[4].toInt() and 0xFF
        val b5 = payload[5].toInt() and 0xFF
        val b6 = payload[6].toInt() and 0xFF
        val b8 = payload[8].toInt() and 0xFF
        val b9 = payload[9].toInt() and 0xFF
        val b10 = payload[10].toInt() and 0xFF
        val b11 = payload[11].toInt() and 0xFF
        val b12 = payload[12].toInt() and 0xFF

        val gearState = b2 and 0x0F
        val gearName = when (gearState) {
            1 -> "P"; 2 -> "R"; 3 -> "N"; 4 -> "D"
            else -> null
        }
        val doorCode = (b12 ushr 2) and 0x03
        val trunkOpen = when (doorCode) {
            1 -> true
            0, 2 -> false
            else -> null
        }
        val anyDoorOpen = when (doorCode) {
            0 -> false
            1, 2 -> true
            else -> null
        }
        return Frame36Rich(
            powerRaw = b1 and 0x07,
            powerState = when ((b1 ushr 3) and 0x03) {
                0 -> Power36.INIT
                1 -> Power36.OFF
                2 -> Power36.ON
                3 -> Power36.DISABLE
                else -> null
            },
            gearName = gearName,
            doorCode = doorCode,
            trunkOpen = trunkOpen,
            anyDoorOpen = anyDoorOpen,
            keyPosRaw = (b2 ushr 4) and 0x0F,
            hintCodeRaw = b3 and 0x3F,
            tcpModeRaw = (b4 ushr 2) and 0x03,
            tcpPauseRaw = (b4 ushr 4) and 0x0F,
            tcpStateRaw = b5 and 0x07,
            tcpTermRaw = b6 and 0x3F,
            tcpRemainCm = ((b9 and 0x03) shl 8) or b8,
            tcpOutDirRaw = (b9 ushr 2) and 0x0F,
            tcpInOutRaw = ((b10 ushr 6) and 0x03) or ((b11 and 0x03) shl 2),
            tcpUnavailRaw = (b11 ushr 2) and 0x1F,
        )
    }
}
