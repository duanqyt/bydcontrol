package com.dphonor.roadbook.protocol.real

import com.dphonor.bydguard.ble.BleDirectChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 状态订阅协调器（P0-3，复刻 qinl 0x28/0x32/0x36 订阅机制，规格书 §4.4）。
 *
 * 认证通过后向车端发送订阅指令，车端按 interval 持续推状态帧（档位/启停/车门/锁/车况），
 * 解决「问 0x3D 车机不答、被动等要 12.5 分钟一帧」的痛点，是自动锁车安全闸的数据基础。
 *
 * 部署细节（规格书 §4.4，直接照做）：
 *  - 默认订阅 0x28（辅助状态A）/0x32（锁状态）/0x36（车况），0x23 默认不订；
 *  - 车端回一次拒绝帧 → 自动永久停订该类型并写日志，链路不受影响；
 *  - 推送帧交给 [onPush] 消费（由 BleLiveController 写入 VehicleStateCache）。
 *
 * 载荷约定：BleDirectChannel 已把 [BleDirectChannel.StateSubscribeListener.onStatePush] 的 raw
 * 归一化为 qinl 的 `pl` 布局（[0]=帧类型；明文帧去掉 2 字节 magic，5BB5 帧取解密后的 data12）。
 * 0x32/0x36 的位域偏移来自 qinl 反编译确认，消费方用 StatusFrameParser 解析；
 * 0x23/0x28 仍依赖车机 so，原样保留、不做猜测。
 */
class StatusSubscriber(
    private val coordinator: LegacyBleCoordinator,
    private val onPush: (frameType: Int, raw: ByteArray) -> Unit,
    private val intervalMs: Int = DEFAULT_INTERVAL_MS,
) {

    /** 当前已订阅的帧类型集合。 */
    private val _subscribed = MutableStateFlow(DEFAULT_TYPES.toSet())
    val subscribed: StateFlow<Set<Int>> = _subscribed.asStateFlow()

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    private var started = false

    fun start() {
        if (started) return
        started = true
        coordinator.setStateSubscribeListener(object : BleDirectChannel.StateSubscribeListener {
            override fun onAuthReady() {
                // 认证通过：对每个已订阅类型发订阅指令。
                for (type in _subscribed.value) {
                    val ok = coordinator.sendSubscribe(true, intervalMs, type)
                    log("订阅指令 frameType=0x${type.toString(16)} on=true 写出=$ok")
                }
            }

            override fun onSubscribeSent(frameType: Int, on: Boolean) {
                log("订阅已下发 frameType=0x${frameType.toString(16)} on=$on")
            }

            override fun onSubscribeRejected(frameType: Int) {
                // 规格书 §4.4：车端回一次拒绝 → 永久停订该类型，链路不受影响。
                _subscribed.update { it - frameType }
                log("车端拒绝订阅 frameType=0x${frameType.toString(16)}，永久停订该类型")
            }

            override fun onStatePush(frameType: Int, raw: ByteArray) {
                log("收到订阅推送 frameType=0x${frameType.toString(16)} ${raw.size}B")
                try {
                    onPush(frameType, raw)
                } catch (t: Throwable) {
                    log("订阅推送消费异常：${t.message}")
                }
            }
        })
    }

    fun stop() {
        if (!started) return
        started = false
        coordinator.setStateSubscribeListener(null)
    }

    /** 手动订阅某类型（默认类型集之外）。 */
    fun subscribe(frameType: Int) {
        _subscribed.update { it + frameType }
        log("手动订阅 frameType=0x${frameType.toString(16)}")
        if (started) coordinator.sendSubscribe(true, intervalMs, frameType)
    }

    /** 手动退订某类型。 */
    fun unsubscribe(frameType: Int) {
        _subscribed.update { it - frameType }
        log("手动退订 frameType=0x${frameType.toString(16)}")
        if (started) coordinator.sendSubscribe(false, intervalMs, frameType)
    }

    private fun log(text: String) {
        _log.update { (listOf(text) + it).take(LOG_LIMIT) }
    }

    companion object {
        /** 默认订阅帧类型（规格书 §4.4）：0x28 辅助状态A / 0x32 锁状态 / 0x36 车况。 */
        val DEFAULT_TYPES = intArrayOf(0x28, 0x32, 0x36)
        /** 默认推送间隔（毫秒）；protocol 层按 qinl 的单字节“秒”字段换算后写入订阅帧。 */
        const val DEFAULT_INTERVAL_MS = 5_000
        private const val LOG_LIMIT = 40
    }
}
