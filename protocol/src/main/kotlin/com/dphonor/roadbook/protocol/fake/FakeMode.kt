package com.dphonor.roadbook.protocol.fake

/**
 * BLE / Cloud 命令通道 fake 共用的结果模式；KeyProvisioner 不执行命令，不使用该枚举。
 *
 * 映射关系：SUCCESS → Confirmed，SENT_ONLY → Sent，FAIL → Failed(WriteFailed)，
 * TIMEOUT → Failed(NoAck)，REVOKED → Failed(SessionRevoked)。
 * 连接、登录、订阅等前置动作始终成功，便于 CommandRouter 直接覆盖 execute 分支。
 */
enum class FakeMode {
    SUCCESS,
    SENT_ONLY,
    FAIL,
    TIMEOUT,
    REVOKED,
}
