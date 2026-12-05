package com.dphonor.roadbook.service

import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.data.prep.PrepDecision
import com.dphonor.roadbook.data.prep.PrepMode
import com.dphonor.roadbook.data.prep.PrepSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ROADMAP F4：备车决策单测（时刻计算/季节判定/联锁）。
 *
 * 纯 JVM：[PrepDecision] / [PrepScheduler.isParkOrIdle] / [PrepScheduler.isFresh]
 * / [PrepScheduler.actionsFor] 均不依赖 Android 运行时；联锁口径与
 * BLUEPRINT §8.2 「行车中零自动动作」对齐。
 */
class PrepSchedulerTest {

    private val now = 1_764_000_000_000L // 固定时钟
    private val schedule = PrepSnapshot(
        mode = PrepMode.SCHEDULE,
        scheduleMin = 480, // 08:00
        acOn = true,
        acTempC = 24,
        acMinutes = 15,
    )
    private val seasonal = PrepSnapshot(
        mode = PrepMode.SEASONAL,
        seasonStartMin = 420,
        seasonEndMin = 540,
        seasonThresholdC = 5,
        acOn = true,
        acTempC = 26,
        acMinutes = 20,
    )

    private fun input(
        minute: Int,
        temp: Double? = 3.0,
        inPark: Boolean = true,
        snapshot: PrepSnapshot = schedule,
        lastActionAt: Long = 0L,
    ) = PrepDecision.Input(
        minuteOfDay = minute,
        outsideTempC = temp,
        inParkOrIdle = inPark,
        lastActionAt = lastActionAt,
        nowAt = now,
        snapshot = snapshot,
    )

    // ---- 时刻计算 ----

    @Test
    fun `schedule triggers exactly at minute`() {
        val out = PrepDecision.evaluate(input(minute = 480))
        assertTrue(out.isAction)
        assertEquals(PrepDecision.Kind.AC_ON, out.kind)
        assertEquals(24, out.tempC)
        assertEquals(15, out.minutes)
    }

    @Test
    fun `schedule does not trigger one minute before or after`() {
        assertFalse(PrepDecision.evaluate(input(minute = 479)).isAction)
        assertFalse(PrepDecision.evaluate(input(minute = 481)).isAction)
    }

    @Test
    fun `manual mode never auto triggers`() {
        val out = PrepDecision.evaluate(
            input(minute = 480, snapshot = schedule.copy(mode = PrepMode.MANUAL)),
        )
        assertFalse(out.isAction)
        assertEquals(PrepDecision.DenyReason.MANUAL_MODE, out.denyReason)
    }

    // ---- 季节判定 ----

    @Test
    fun `seasonal cold below threshold triggers`() {
        val out = PrepDecision.evaluate(input(minute = 480, temp = 2.0, snapshot = seasonal))
        assertTrue(out.isAction)
        assertEquals(PrepDecision.Kind.AC_ON, out.kind)
        assertEquals(26, out.tempC)
        assertEquals(20, out.minutes)
    }

    @Test
    fun `seasonal at threshold does not trigger`() {
        // 严格低于阈值才触发；等于阈值不触发。
        assertFalse(PrepDecision.evaluate(input(minute = 480, temp = 5.0, snapshot = seasonal)).isAction)
    }

    @Test
    fun `seasonal outside window does not trigger`() {
        assertFalse(PrepDecision.evaluate(input(minute = 300, temp = 2.0, snapshot = seasonal)).isAction)
    }

    @Test
    fun `seasonal window invalid when start equals end`() {
        val s = seasonal.copy(seasonStartMin = 480, seasonEndMin = 480)
        assertFalse(PrepDecision.windowHit(480, s.seasonStartMin, s.seasonEndMin))
    }

    @Test
    fun `seasonal window crosses midnight`() {
        // start=23:00 end=01:00：00:30 命中，12:00 不命中。
        assertTrue(PrepDecision.windowHit(30, 23 * 60, 60))
        assertFalse(PrepDecision.windowHit(12 * 60, 23 * 60, 60))
    }

    @Test
    fun `seasonal unknown temperature fail closed`() {
        val out = PrepDecision.evaluate(input(minute = 480, temp = null, snapshot = seasonal))
        assertFalse(out.isAction)
        assertEquals(PrepDecision.DenyReason.TEMPERATURE_UNKNOWN, out.denyReason)
    }

    @Test
    fun `seasonal same day dedupe`() {
        // 当日已执行（lastActionAt 距 now < 24h）→ 不重复触发。
        val out = PrepDecision.evaluate(
            input(minute = 480, temp = 2.0, snapshot = seasonal, lastActionAt = now - 3600_000L),
        )
        assertFalse(out.isAction)
    }

    // ---- 联锁（行车中不放行）----

    @Test
    fun `driving blocks auto prep`() {
        val out = PrepDecision.evaluate(
            input(minute = 480, temp = 2.0, snapshot = seasonal, inPark = false),
        )
        assertFalse(out.isAction)
        assertEquals(PrepDecision.DenyReason.DRIVING, out.denyReason)
    }

    @Test
    fun `isParkOrIdle true on P gear low speed`() {
        val s = VehicleSnapshot(
            gear = Field(Gear.P, at = now),
            speedKph = Field(0, at = now),
        )
        assertTrue(PrepScheduler.isParkOrIdle(s))
    }

    @Test
    fun `isParkOrIdle true on power off low speed`() {
        val s = VehicleSnapshot(
            power = Field(PowerState.OFF, at = now),
            speedKph = Field(0, at = now),
        )
        assertTrue(PrepScheduler.isParkOrIdle(s))
    }

    @Test
    fun `isParkOrIdle false when driving`() {
        val s = VehicleSnapshot(
            gear = Field(Gear.D, at = now),
            speedKph = Field(80, at = now),
        )
        assertFalse(PrepScheduler.isParkOrIdle(s))
    }

    @Test
    fun `isParkOrIdle false when speed unknown`() {
        val s = VehicleSnapshot(gear = Field(Gear.P, at = now))
        // 车速未知（null）按保守处理：不放行。
        assertFalse(PrepScheduler.isParkOrIdle(s))
    }

    @Test
    fun `isFresh fail closed on stale old snapshot`() {
        val s = VehicleSnapshot(stale = true, fetchAt = now - 120_000L)
        assertFalse(PrepScheduler.isFresh(s, now))
    }

    @Test
    fun `isFresh true within window`() {
        val s = VehicleSnapshot(stale = true, fetchAt = now - 30_000L)
        assertTrue(PrepScheduler.isFresh(s, now))
    }

    // ---- 动作映射 ----

    @Test
    fun `ac_on output maps to service action`() {
        val out = PrepDecision.evaluate(input(minute = 480))
        assertEquals(listOf("AC_ON"), PrepScheduler.actionsFor(out))
    }

    @Test
    fun `no action maps to empty list`() {
        val out = PrepDecision.evaluate(input(minute = 300))
        assertTrue(PrepScheduler.actionsFor(out).isEmpty())
    }
}
