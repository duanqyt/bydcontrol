package com.dphonor.roadbook.protocol.real

import com.dphonor.bydguard.ble.BleDirectChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 订阅推送节拍（E5 车况刷新策略）：
 * - [ACTIVE] 5s：首页前台或人靠近（GuardEngine zone=IN_CAR）——官方「实时」的节奏；
 * - [BACKGROUND] 30s：退后台 + 离场（服务常驻兜底）；
 * - [PAUSED] 60s：停采场景（临时下车/手动停采/充电停采）——车端仍按 interval 推帧，
 *   只推得慢；停订会破坏走近解锁链路，因此用 60s 而不是 unsubscribe。
 */
enum class SubscribeIntervalMode(val intervalMs: Int, val label: String) {
    ACTIVE(5_000, "前台实时"),
    BACKGROUND(30_000, "后台兜底"),
    PAUSED(60_000, "停采慢推"),
}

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
 * E5 自适应节拍：[setDynamicInterval] 由服务 tick 按 SamplingPolicy/前台状态切换。
 * 模式变化才对已订阅类型重发订阅帧（合法 BLE 控制指令，只改推送节拍，不触发车控）；
 * 同模式重复调用不重发。[start] 前先切模式时只记日志，等认证后再按新模式下发。
 *
 * 载荷约定：BleDirectChannel 已把 [BleDirectChannel.StateSubscribeListener.onStatePush] 的 raw
 * 归一化为 qinl 的 `pl` 布局（[0]=帧类型；明文帧去掉 2 字节 magic，5BB5 帧取解密后的 data12）。
 * 0x32/0x36 的位域偏移来自 qinl 反编译确认，消费方用 StatusFrameParser 解析；
 * 0x23/0x28 仍依赖车机 so，原样保留、不做猜测。
 */
class StatusSubscriber(
    /** 真实链路的监听注册通道；单测传 null（只用注入的 [sender]）。 */
    private val coordinator: LegacyBleCoordinator?,
    private val onPush: (frameType: Int, raw: ByteArray) -> Unit,
    private val intervalMs: Int = DEFAULT_INTERVAL_MS,
    /** 订阅帧发送通道（测试注入用；默认走 coordinator，与旧行为一致）。 */
    private val sender: SubscribeSender = SubscribeSender { on, intervalSec, frameType ->
        coordinator?.sendSubscribe(on, intervalSec, frameType) ?: false
    },
) {

    /** 当前已订阅的帧类型集合。 */
    private val _subscribed = MutableStateFlow(DEFAULT_TYPES.toSet())
    val subscribed: StateFlow<Set<Int>> = _subscribed.asStateFlow()

    private val _log = MutableStateFlow<List<String>>(emptyList())
    val log: StateFlow<List<String>> = _log.asStateFlow()

    /** 当前动态节拍模式（E5）。 */
    private val _intervalMode = MutableStateFlow(SubscribeIntervalMode.ACTIVE)
    val intervalMode: StateFlow<SubscribeIntervalMode> = _intervalMode.asStateFlow()

    private var started = false

    fun start() {
        if (started) return
        started = true
        coordinator?.setStateSubscribeListener(object : BleDirectChannel.StateSubscribeListener {
            override fun onAuthReady() {
                // 认证通过：按当前动态节拍对每个已订阅类型发订阅指令。
                for (type in _subscribed.value) {
                    val ok = sender.send(true, _intervalMode.value.intervalMs, type)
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
        coordinator?.setStateSubscribeListener(null)
    }

    /**
     * E5：切换订阅推送节拍。只在模式变化时对已订阅类型重发订阅帧；
     * 未 start（未认证）时只记录模式，等 onAuthReady 后按新模式下发。
     */
    fun setDynamicInterval(mode: SubscribeIntervalMode) {
        val prev = _intervalMode.value
        if (mode == prev) return
        _intervalMode.value = mode
        if (!started) {
            log("订阅节拍 $mode（未认证，认证后按新节拍下发）")
            return
        }
        for (type in _subscribed.value) {
            val ok = sender.send(true, mode.intervalMs, type)
            log("订阅节拍切换 ${prev.name}→${mode.name} frameType=0x${type.toString(16)} 写出=$ok")
        }
    }

    /** 手动订阅某类型（默认类型集之外），按当前动态节拍下发。 */
    fun subscribe(frameType: Int) {
        _subscribed.update { it + frameType }
        log("手动订阅 frameType=0x${frameType.toString(16)}")
        if (started) sender.send(true, _intervalMode.value.intervalMs, frameType)
    }

    /** 手动退订某类型。 */
    fun unsubscribe(frameType: Int) {
        _subscribed.update { it - frameType }
        log("手动退订 frameType=0x${frameType.toString(16)}")
        if (started) sender.send(false, _intervalMode.value.intervalMs, frameType)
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

/** 订阅指令发送抽象（E5：让节拍切换可注入单测，不依赖真实 GATT 通道）。 */
fun interface SubscribeSender {
    /**
     * @param on true=订阅 / false=退订
     * @param intervalMs 推送间隔（毫秒；底层换算为 qinl 的单字节秒字段）
     * @param frameType 订阅的目标状态帧类型（0x28/0x32/0x36）
     * @return 车端是否写出成功
     */
    fun send(on: Boolean, intervalMs: Int, frameType: Int): Boolean
}
