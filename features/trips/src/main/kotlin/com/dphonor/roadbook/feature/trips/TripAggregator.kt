package com.dphonor.roadbook.feature.trips

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 行程聚合（纯逻辑，无 Android 依赖，可直接在 JVM 单测中验证）。
 *
 * 输入是 [TripRecord] 列表（新的在前），输出日 / 周 / 最近三条聚合结果，
 * 供行程页各分区直接取用。所有「当前时间」都以参数 [nowMs] 传入，保证结果可测。
 *
 * 过滤规则：
 * - 只统计已结束的行程（[TripRecord.endTs] > 0，未收尾的行程不计入任何分区）；
 * - 里程低于 [MIN_KM] 的行程直接丢弃（与 [com.dphonor.roadbook.data.runtime.TripRecorder]
 *   落库时的 0.5km 门槛保持一致，做二次防御，避免历史脏数据被统计）。
 */
object TripAggregator {

    /** 最小有效行程里程（km）；低于此值不参与统计。 */
    const val MIN_KM = 0.5f

    /** 本周统计覆盖的天数（含今天，共 7 天）。 */
    const val WEEK_DAYS = 7

    /** 最近行程区默认展示条数。 */
    const val RECENT_LIMIT = 8

    /**
     * 单日聚合：当天的里程合计与行程段数。
     */
    data class DayStat(
        val dayStartMs: Long,
        val km: Float,
        val count: Int,
    )

    /**
     * 今日汇总。
     */
    data class TodaySummary(
        val km: Float,
        val count: Int,
    )

    /**
     * 本周汇总：按 [WEEK_DAYS] 天从早到晚给出每日 [DayStat]，外加周里程、段数、平均段里程。
     */
    data class WeekSummary(
        val days: List<DayStat>,
        val totalKm: Float,
        val tripCount: Int,
        val avgKmPerTrip: Float,
    )

    /** 取当天 0 点（系统时区）的毫秒时间戳。 */
    fun dayStartMs(ts: Long): Long {
        val zone = ZoneId.systemDefault()
        return LocalDate.from(Instant.ofEpochMilli(ts).atZone(zone))
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli()
    }

    /** 只保留已结束且里程达标的行程。 */
    fun valid(records: List<TripRecord>): List<TripRecord> =
        records.filter { it.endTs > 0L && it.km >= MIN_KM }

    /** 今日汇总：按 [nowMs] 所在自然日聚合。 */
    fun today(records: List<TripRecord>, nowMs: Long): TodaySummary {
        val start = dayStartMs(nowMs)
        val end = start + DAY_MS
        val day = valid(records).filter { it.endTs in start until end }
        return TodaySummary(
            km = day.sumOf { it.km.toDouble() }.toFloat(),
            count = day.size,
        )
    }

    /** 本周汇总：近 [WEEK_DAYS] 天（今天往前数 6 天到今天）逐日里程 + 周统计。 */
    fun week(records: List<TripRecord>, nowMs: Long): WeekSummary {
        val valid = valid(records)
        val todayStart = dayStartMs(nowMs)
        val days = (WEEK_DAYS - 1 downTo 0).map { offset ->
            val start = todayStart - offset * DAY_MS
            val end = start + DAY_MS
            val day = valid.filter { it.endTs in start until end }
            DayStat(
                dayStartMs = start,
                km = day.sumOf { it.km.toDouble() }.toFloat(),
                count = day.size,
            )
        }
        val tripCount = days.sumOf { it.count }
        val totalKm = days.sumOf { it.km.toDouble() }.toFloat()
        return WeekSummary(
            days = days,
            totalKm = totalKm,
            tripCount = tripCount,
            avgKmPerTrip = if (tripCount > 0) totalKm / tripCount else 0f,
        )
    }

    /** 最近 [limit] 条行程（已结束、里程达标，新的在前，直接截取）。 */
    fun recent(records: List<TripRecord>, limit: Int = RECENT_LIMIT): List<TripRecord> =
        valid(records).take(limit.coerceAtLeast(0))

    private const val DAY_MS = 24L * 60 * 60 * 1000L
}
