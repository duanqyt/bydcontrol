package com.dphonor.roadbook.protocol.rpa

/**
 * RPA 10 字节位域帧的信号常量表。
 *
 * 来源：`docs/reverse/data/byd_ble_commands.json` 的 `rpa_frame_10b` 节
 * （原始资产 `assets/ads_ble_protocol/S.json`，官方原始资产，证据等级 A）；
 * 语义对照 `docs/reverse/02-蓝牙控车协议.md` §6 与
 * `docs/reverse/BYD-reverse-analysis.md` §3.7。
 *
 * 位序约定：Intel/DBC 小端位编号——bit0 = 字节 0 的最低位，信号从 [Spec.startBit]
 * 起按 [Spec.bitLength] 向高位伸展，跨字节连续。按此约定逐信号核算：
 * 7 个信号的位区间分别落在 bit 11-18 / 23-24 / 34-37 / 41-44 / 45-48 / 73-75 / 76-77，
 * 全部在 10 字节（bit 0-79）之内且互不重叠，该约定自洽（02 文档 §6 提示的
 * 「bit 编号与 10 字节长度不是严格字节对齐」经核验不构成本表的矛盾）。
 *
 * `values` 表之外的业务取值不存在：组帧/解析一律以本表为准，严禁猜码值。
 */
object RpaSignals {

    /** S.json 定义的控制帧总长度（字节）。 */
    const val FRAME_BYTES: Int = 10

    /** 10 字节帧的总位数。 */
    const val FRAME_BITS: Int = FRAME_BYTES * 8

    /** 单个信号的静态定义（alias / 中文名 / 位域 / 合法取值表）。 */
    data class Spec(
        val alias: String,
        val nameZh: String,
        val startBit: Int,
        val bitLength: Int,
        /** 合法业务取值 → 含义。空表表示无枚举约束（见 [HEARTBEAT] 的 0-255 计数）。 */
        val values: Map<Int, String> = emptyMap(),
    )

    /** RPA 心跳滚动计数：0 表示无，1-255 为滚动计数（S.json，证据等级 A）。 */
    val HEARTBEAT = Spec(
        alias = "blePhoneRPAOnlineOrNot",
        nameZh = "RPA 心跳滚动计数",
        startBit = 11,
        bitLength = 8,
        values = emptyMap(),
    )

    /** 1 已授权确认；2 未授权；3 未知（S.json，证据等级 A）。 */
    val AUTHN_CFM = Spec(
        alias = "bleParkAuthnCfm",
        nameZh = "泊车授权确认",
        startBit = 23,
        bitLength = 2,
        values = mapOf(
            1 to "phone_authorized_confirm",
            2 to "phone_authorized_unconfirm",
            3 to "phone_authorized_unknown",
        ),
    )

    /** 1 开始；2 暂停；3 恢复；4 返回原位；5 结束（S.json，证据等级 A）。 */
    val POLICY_REQ = Spec(
        alias = "bleReqtPolicyInfo",
        nameZh = "泊车策略请求",
        startBit = 34,
        bitLength = 4,
        values = mapOf(
            1 to "start",
            2 to "pause",
            3 to "resume",
            4 to "return_to_origin",
            5 to "finish",
        ),
    )

    /** 1 左平行；2 右平行；3 垂直前；4/5 斜前；6/7 斜后；8 垂直后（S.json，证据等级 A）。 */
    val DIR_SEL = Spec(
        alias = "bleParkDirSel",
        nameZh = "泊车方向选择",
        startBit = 41,
        bitLength = 4,
        values = mapOf(
            1 to "parallel_left",
            2 to "parallel_right",
            3 to "perpendicular_forward",
            4 to "perpendicular_left_forward",
            5 to "perpendicular_right_forward",
            6 to "perpendicular_left_back",
            7 to "perpendicular_right_back",
            8 to "perpendicular_back",
        ),
    )

    /** 1 前；2 后；3 左转；4 右转；5 前左；6 前右；7 后左；8 后右；9 回正（S.json，证据等级 A）。 */
    val DRIVE_REQ = Spec(
        alias = "bleRpaRemDrvgReq",
        nameZh = "遥控驾驶请求（bits 45-48，跨字节）",
        startBit = 45,
        bitLength = 4,
        values = mapOf(
            1 to "forward",
            2 to "backward",
            3 to "turn_left",
            4 to "turn_right",
            5 to "forward_left",
            6 to "forward_right",
            7 to "backward_left",
            8 to "backward_right",
            9 to "straighten",
        ),
    )

    /** 1 上电；2 下电；3 上 Ready；4 下 Ready（S.json，证据等级 A）。 */
    val POWER_REQ = Spec(
        alias = "bleRemPwrOnOffReq",
        nameZh = "远程上下电请求",
        startBit = 73,
        bitLength = 3,
        values = mapOf(
            1 to "power_on",
            2 to "power_off",
            3 to "ready_on",
            4 to "ready_off",
        ),
    )

    /** 1 锁车；2 解锁（S.json，证据等级 A）。 */
    val LOCK_REQ = Spec(
        alias = "bleLockRequest",
        nameZh = "锁车请求",
        startBit = 76,
        bitLength = 2,
        values = mapOf(
            1 to "lock",
            2 to "unlock",
        ),
    )

    /** S.json 全部 7 个信号，按 startBit 升序排列。 */
    val ALL: List<Spec> = listOf(
        HEARTBEAT, AUTHN_CFM, POLICY_REQ, DIR_SEL, DRIVE_REQ, POWER_REQ, LOCK_REQ,
    )
}
