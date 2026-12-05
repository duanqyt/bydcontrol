package com.dphonor.roadbook.protocol.real

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * E5 订阅节拍自适应单测：模式切换语义 / 同模式不重发 / 未 start 只记忆不下发。
 * 用假 sender 记录调用，不依赖真实 GATT/Android。
 */
class StatusSubscriberIntervalTest {

    /** 记录型假发送通道：返回固定写出结果。 */
    private class RecordingSender : SubscribeSender {
        data class Call(val on: Boolean, val intervalMs: Int, val frameType: Int)

        val calls = mutableListOf<Call>()
        var ok = true

        override fun send(on: Boolean, intervalMs: Int, frameType: Int): Boolean {
            calls += Call(on, intervalMs, frameType)
            return ok
        }

        /** 只取订阅（on=true）的调用。 */
        fun subscribes(): List<Call> = calls.filter { it.on }
    }

    private fun subscriber(
        sender: RecordingSender,
        started: Boolean,
    ): StatusSubscriber {
        val sub = StatusSubscriber(
            coordinator = null,
            onPush = { _, _ -> },
            sender = sender,
        )
        if (started) sub.start()
        return sub
    }

    @Test
    fun setDynamicInterval_modeSwitch_resendsSubscriptions() {
        val sender = RecordingSender()
        val sub = subscriber(sender, started = true)
        // ACTIVE 是默认模式；切到 BACKGROUND：对默认 3 类型各重发一次 on=true、30s
        sub.setDynamicInterval(SubscribeIntervalMode.BACKGROUND)
        val subs = sender.subscribes()
        assertEquals(3, subs.size)
        assertTrue(subs.all { it.intervalMs == 30_000 })
        assertEquals(setOf(0x28, 0x32, 0x36), subs.map { it.frameType }.toSet())
        assertEquals(SubscribeIntervalMode.BACKGROUND, sub.intervalMode.value)
    }

    @Test
    fun setDynamicInterval_sameMode_noResend() {
        val sender = RecordingSender()
        val sub = subscriber(sender, started = true)
        sender.calls.clear()
        // 同模式重复调用：不重发（车端已按该节拍推帧）
        sub.setDynamicInterval(SubscribeIntervalMode.ACTIVE)
        assertEquals(0, sender.calls.size)
        // BACKGROUND → BACKGROUND 同样不重发
        sub.setDynamicInterval(SubscribeIntervalMode.BACKGROUND)
        assertEquals(3, sender.calls.size)
        sender.calls.clear()
        sub.setDynamicInterval(SubscribeIntervalMode.BACKGROUND)
        assertEquals(0, sender.calls.size)
    }

    @Test
    fun setDynamicInterval_beforeStart_memorizesOnly() {
        val sender = RecordingSender()
        val sub = subscriber(sender, started = false)
        sub.setDynamicInterval(SubscribeIntervalMode.PAUSED)
        assertEquals(0, sender.calls.size)
        assertEquals(SubscribeIntervalMode.PAUSED, sub.intervalMode.value)
        // start 只挂监听（无 coordinator 时为 no-op），不主动发帧；
        // 真实链路的下发时机是 BleDirectChannel 回调 onAuthReady。
        sub.start()
        assertEquals(0, sender.calls.size)
    }

    @Test
    fun setDynamicInterval_paused_stillSubscribed_notUnsubscribed() {
        val sender = RecordingSender()
        val sub = subscriber(sender, started = true)
        sub.setDynamicInterval(SubscribeIntervalMode.PAUSED)
        // 停采语义 = 60s 慢推，不是退订：on 全为 true，帧类型集不变
        val subs = sender.subscribes()
        assertEquals(3, subs.size)
        assertTrue(subs.all { it.intervalMs == 60_000 })
        assertEquals(setOf(0x28, 0x32, 0x36), sub.subscribed.value)
    }

    @Test
    fun subscribe_usesCurrentIntervalMode() {
        val sender = RecordingSender()
        val sub = subscriber(sender, started = true)
        sub.setDynamicInterval(SubscribeIntervalMode.BACKGROUND)
        sender.calls.clear()
        sub.subscribe(0x23)
        val last = sender.calls.last()
        assertTrue(last.on)
        assertEquals(30_000, last.intervalMs)
        assertEquals(0x23, last.frameType)
    }

    @Test
    fun intervalModes_carryQinlSeconds() {
        // 底层 buildSubscribeFrame 按 ms/1000 写入单字节秒字段，60s 在 0xFF 内
        assertEquals(5, SubscribeIntervalMode.ACTIVE.intervalMs / 1000)
        assertEquals(30, SubscribeIntervalMode.BACKGROUND.intervalMs / 1000)
        assertEquals(60, SubscribeIntervalMode.PAUSED.intervalMs / 1000)
    }
}
