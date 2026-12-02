package com.dphonor.roadbook.core.error

enum class Recovery {
    Retry, RetryOrCloud, OpenBluetooth, ProvisionKey, ReProvision, Login, EnterPin, None,
}

sealed class AppError(
    val code: String,
    val userMessage: String,
    val recovery: Recovery?,
) {
    data object NoKey : AppError("E_NO_KEY", "还没有可用的车钥匙", Recovery.ProvisionKey)
    data object BleOff : AppError("E_BLE_OFF", "蓝牙未打开", Recovery.OpenBluetooth)
    data object BleConnect : AppError("E_BLE_CONNECT", "连接车辆失败", Recovery.Retry)
    data object BleBusy : AppError("E_BLE_BUSY", "车辆通道忙，请稍后重试", Recovery.Retry)
    data object AuthFailed : AppError("E_AUTH", "钥匙认证失败", Recovery.ReProvision)
    data object SessionRevoked : AppError("E_REVOKED", "车辆拒绝了本次会话", Recovery.ReProvision)
    data object WriteFailed : AppError("E_WRITE", "指令没有发出去", Recovery.RetryOrCloud)
    data object NoAck : AppError("E_NO_ACK", "车辆未确认执行", Recovery.RetryOrCloud)
    data object CloudOffline : AppError("E_CLOUD_OFF", "云端不可用", Recovery.Retry)
    data object CloudAuth : AppError("E_CLOUD_AUTH", "云端登录失效", Recovery.Login)
    data object CloudRejected : AppError("E_CLOUD_REJECT", "车辆拒绝执行", Recovery.None)
    data object PinRequired : AppError("E_PIN", "需要控车 PIN", Recovery.EnterPin)
    data object PinLocked : AppError("E_PIN_LOCK", "PIN 尝试过多，已锁定", Recovery.None)
    data object Unsupported : AppError("E_UNSUPPORTED", "该车型不支持此功能", Recovery.None)
    data object SafetyBlocked : AppError("E_SAFETY", "当前状态禁止该动作", Recovery.None)
    data object Unknown : AppError("E_UNKNOWN", "未知错误", Recovery.Retry)
}
