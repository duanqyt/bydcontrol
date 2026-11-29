package com.dphonor.roadbook.core.runtime.presence

/**
 * 纯 Kotlin 运动事件窗口（对应 qinl runtime/MotionSense.kt 的 MotionTracker）。
 *
 * 运动语义（MOTION_ANY 与 DEPARTURE 分开）：
 *  - MOTION_ANY：窗口内任意事件，只做辅助，不能单独当“下车”证据；
 *  - DEPARTURE：窗口内累计 [departureMinEvents] 个事件才置位，保持 [departureLatchMs]；
 *  - isWalking：窗口内累计 [walkingMinEvents] 个事件（沿用 v3 语义）。
 *
 * 适配：原 qinl MotionSense.kt 内含 Android 传感器接线（STEP_DETECTOR/ACCEL 注册），
 * 本类只移植纯逻辑部分，传感器接线由守护服务接线时自行喂入 [onEvent]。
 * 默认参数与 qinl 常量逐条一致（10s 窗口 / 5 步判步行 / 2 事件触发下车 / 30s 保持）。
 */
class MotionTracker(
    private val eventWindowMs: Long = 10_000L,
    private val walkingMinEvents: Int = 5,
    private val departureMinEvents: Int = 2,
    private val departureLatchMs: Long = 30_000L,
) {

    private val lock = Any()
    private val events = ArrayDeque<Long>()
    private var departureUntil = 0L

    /** 最近一次运动事件时间（ms，0=未知）。 */
    @Volatile
    var lastEventAt = 0L
        private set

    /** 记录一次运动事件（step/accel 峰值）。 */
    fun onEvent(now: Long) {
        synchronized(lock) {
            lastEventAt = now
            events.addLast(now)
            trim(now)
            if (events.size >= departureMinEvents) {
                departureUntil = now + departureLatchMs
            }
        }
    }

    /** MOTION_ANY：窗口内任意事件。 */
    fun isMotionAny(now: Long): Boolean = synchronized(lock) {
        trim(now)
        events.isNotEmpty()
    }

    /** DEPARTURE：latch 是否仍有效。 */
    fun isDepartureActive(now: Long): Boolean = synchronized(lock) {
        departureUntil > now
    }

    /** 窗口内事件数是否达到步行阈值。 */
    fun isWalking(now: Long): Boolean = synchronized(lock) {
        trim(now)
        events.size >= walkingMinEvents
    }

    fun eventCount(now: Long): Int = synchronized(lock) {
        trim(now)
        events.size
    }

    fun departureLatchUntil(): Long = synchronized(lock) { departureUntil }

    fun reset() {
        synchronized(lock) {
            events.clear()
            departureUntil = 0L
            lastEventAt = 0L
        }
    }

    private fun trim(now: Long) {
        while (events.isNotEmpty() && now - events.first() > eventWindowMs) {
            events.removeFirst()
        }
    }
}
