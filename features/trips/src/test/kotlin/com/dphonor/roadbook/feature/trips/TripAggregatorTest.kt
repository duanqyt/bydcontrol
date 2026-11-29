package com.dphonor.roadbook.feature.trips

import com.dphonor.roadbook.data.runtime.TripRecorder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * [TripAggregator] 纯逻辑单测：日聚合 / 周聚合 / 最近 N 条，覆盖空列表、跨周、
 * 同日多条、0.5km 门槛过滤、未结束行程过滤等边界。
 */
class TripAggregatorTest {

    /** 基准「今天」的 0 点毫秒时间戳。 */
    private val todayStart: Long = LocalDate.of(2026, 11, 29)
        .atStartOfDay(ZoneId.systemDefault())
        .toInstant()
        .toEpochMilli()

    /** 基准「今天」中午，作为 nowMs 使用。 */
    private val nowMs: Long = LocalDate.of(2026, 11, 29)
        .atTime(12, 0)
        .atZone(ZoneId.systemDefault())
        .toInstant()
        .toEpochMilli()

    private val DAY = 24L * 60 * 60 * 1000L

    /** 构造一条已结束行程，[endTs] 落在指定时刻。 */
    private fun trip(endTs: Long, km: Float, durationMin: Long = 30L): TripRecord =
        TripRecorder.Trip(
            startTs = endTs - durationMin * 60_000L,
            endTs = endTs,
            km = km,
            startTotalKm = 1000L,
            endTotalKm = 1000L + km.toLong(),
        )

    // ---- 空列表 ----

    @Test
    fun `empty records yield zero summaries`() {
        val empty = emptyList<TripRecord>()
        assertEquals(0f, TripAggregator.today(empty, nowMs).km, EPS)
        assertEquals(0, TripAggregator.today(empty, nowMs).count)

        val week = TripAggregator.week(empty, nowMs)
        assertEquals(TripAggregator.WEEK_DAYS, week.days.size)
        assertEquals(0f, week.totalKm, EPS)
        assertEquals(0, week.tripCount)
        assertEquals(0f, week.avgKmPerTrip, EPS)

        assertTrue(TripAggregator.recent(empty).isEmpty())
    }

    // ---- 今日：同日多条累加 ----

    @Test
    fun `today sums multiple trips on the same day`() {
        val records = listOf(
            trip(endTs = todayStart + 3 * 60_000L, km = 3f),
            trip(endTs = todayStart + 10 * 60_000L, km = 2.5f),
        )
        val today = TripAggregator.today(records, nowMs)
        assertEquals(5.5f, today.km, EPS)
        assertEquals(2, today.count)
    }

    @Test
    fun `today excludes trips from other days`() {
        val yesterday = todayStart - DAY + 3 * 60_000L
        val records = listOf(
            trip(endTs = yesterday, km = 9f),
            trip(endTs = todayStart + 3 * 60_000L, km = 2f),
        )
        val today = TripAggregator.today(records, nowMs)
        assertEquals(2f, today.km, EPS)
        assertEquals(1, today.count)
    }

    // ---- 本周：跨周边界 ----

    @Test
    fun `week covers exactly seven days and sums them`() {
        // 今天 + 前 6 天各一条，全部落在本周窗口内。
        val records = (0 until 7).map { offset ->
            trip(endTs = todayStart - offset * DAY + 5 * 60_000L, km = 1f + offset)
        }
        val week = TripAggregator.week(records, nowMs)
        assertEquals(7, week.days.size)
        assertEquals(7, week.tripCount)
        // 1+2+3+4+5+6+7 = 28
        assertEquals(28f, week.totalKm, EPS)
        // 平均段里程 = 28 / 7 = 4
        assertEquals(4f, week.avgKmPerTrip, EPS)
    }

    @Test
    fun `week excludes trips older than seven days`() {
        val tooOld = todayStart - 8 * DAY + 5 * 60_000L // 第 8 天前，落在本周窗口外
        val records = listOf(
            trip(endTs = tooOld, km = 50f),
            trip(endTs = todayStart + 5 * 60_000L, km = 3f),
        )
        val week = TripAggregator.week(records, nowMs)
        assertEquals(1, week.tripCount)
        assertEquals(3f, week.totalKm, EPS)
    }

    @Test
    fun `week day order is oldest to newest`() {
        val records = listOf(
            trip(endTs = todayStart + 5 * 60_000L, km = 1f),
            trip(endTs = todayStart - 2 * DAY + 5 * 60_000L, km = 2f),
        )
        val week = TripAggregator.week(records, nowMs)
        val dayStarts = week.days.map { it.dayStartMs }
        assertTrue("天数应按时间升序", dayStarts == dayStarts.sorted())
        // 今天在最后一位，里程 1f；前天（offset 2）里程 2f。
        assertEquals(todayStart, week.days.last().dayStartMs)
        assertEquals(1f, week.days.last().km, EPS)
    }

    // ---- 过滤：0.5km 门槛 ----

    @Test
    fun `trips below half km are filtered out`() {
        val records = listOf(
            trip(endTs = todayStart + 5 * 60_000L, km = 0.4f), // 低于门槛
            trip(endTs = todayStart + 8 * 60_000L, km = 0.5f), // 恰好门槛，保留
            trip(endTs = todayStart + 11 * 60_000L, km = 3f),
        )
        val valid = TripAggregator.valid(records)
        assertEquals(2, valid.size)
        val today = TripAggregator.today(records, nowMs)
        assertEquals(3.5f, today.km, EPS)
        assertEquals(2, today.count)
    }

    // ---- 过滤：未结束行程 ----

    @Test
    fun `unfinished trips with zero endTs are excluded`() {
        val records = listOf(
            trip(endTs = 0L, km = 12f), // 未收尾
            trip(endTs = todayStart + 5 * 60_000L, km = 2f),
        )
        assertEquals(1, TripAggregator.valid(records).size)
        assertEquals(2f, TripAggregator.today(records, nowMs).km, EPS)
        assertTrue(TripAggregator.recent(records).none { it.endTs == 0L })
    }

    // ---- 最近 N 条 ----

    @Test
    fun `recent takes at most the requested limit in newest first order`() {
        // records 已是「新的在前」：i=1 endTs 最大，km=1f；i 越大越旧、km 越大。
        val records = (1..10).map { i ->
            trip(endTs = todayStart - (i - 1) * 60_000L, km = i.toFloat())
        }
        val recent = TripAggregator.recent(records, limit = 8)
        assertEquals(8, recent.size)
        // take(8) 保留前 8 条：最前 km=1f，最后 km=8f。
        assertEquals(1f, recent.first().km, EPS)
        assertEquals(8f, recent.last().km, EPS)
    }

    @Test
    fun `recent default limit is eight`() {
        val records = (1..12).map { i ->
            trip(endTs = todayStart - (i - 1) * 60_000L, km = 1f)
        }
        assertEquals(TripAggregator.RECENT_LIMIT, TripAggregator.recent(records).size)
    }

    // ---- dayStartMs ----

    @Test
    fun `dayStartMs truncates to local midnight`() {
        assertEquals(todayStart, TripAggregator.dayStartMs(nowMs))
        assertEquals(todayStart, TripAggregator.dayStartMs(todayStart + 23 * 3600_000L + 59 * 60_000L))
    }

    private companion object {
        const val EPS = 0.0001f
    }
}
