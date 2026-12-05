package com.dphonor.roadbook.data.location

import android.content.Context
import android.content.SharedPreferences

/**
 * 最后位置 store（ROADMAP F11 · GAP 口径：没有字段不做假地图）。
 *
 * 云端协议现状：WatchVehicleFetcher 只把 `latitude/longitude` 拼成文本
 * `position`（如 "34.2, 108.9"），未暴露结构化字段。本 store 的契约：
 *  - 只有当调用方明确拿到结构化 lat/lng（数值、合法范围）才落盘；
 *  - 否则保持 [LastLocation.empty] 空态，UI 只显示「暂无位置」，**不接地图 SDK、
 *    不伪造坐标**。
 *
 * 合法范围校验：lat ∈ [-90, 90]，lng ∈ [-180, 180]，且 (0,0) 视为无效
 * （空字段占位常见值，绝不落盘）。
 */
object LastLocationStore {

    const val PREFS_NAME = "location"
    const val KEY_JSON = "last_location_json_v1"

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    data class LastLocation(
        val lat: Double = 0.0,
        val lng: Double = 0.0,
        val observedAt: Long = 0L,
    ) {
        val isEmpty: Boolean get() = observedAt == 0L
    }

    // ---- 纯逻辑（可脱离 Android 单测）----

    /** 合法性校验：范围 + (0,0) 占位拒绝。 */
    fun isValid(lat: Double, lng: Double): Boolean =
        lat in -90.0..90.0 && lng in -180.0..180.0 && !(lat == 0.0 && lng == 0.0)

    /** 构造快照；非法坐标 → 空态（不抛异常，调用方无需前置校验）。 */
    fun of(lat: Double, lng: Double, observedAt: Long): LastLocation =
        if (isValid(lat, lng)) LastLocation(lat, lng, observedAt) else LastLocation()

    /** JSON 编码。 */
    fun encode(s: LastLocation): String = com.dphonor.roadbook.core.runtime.MiniJson.encode(
        mapOf(
            "v" to 1,
            "lat" to if (s.isEmpty) 0.0 else s.lat,
            "lng" to if (s.isEmpty) 0.0 else s.lng,
            "observedAt" to s.observedAt,
        ),
    )

    /** JSON 解码；损坏/版本不符 → 空态。 */
    fun decode(json: String?): LastLocation {
        if (json.isNullOrBlank()) return LastLocation()
        val root = com.dphonor.roadbook.core.runtime.MiniJson.decode(json) as? Map<*, *>
            ?: return LastLocation()
        if ((root["v"] as? Number)?.toInt() != 1) return LastLocation()
        val lat = (root["lat"] as? Number)?.toDouble() ?: 0.0
        val lng = (root["lng"] as? Number)?.toDouble() ?: 0.0
        val at = (root["observedAt"] as? Number)?.toLong() ?: 0L
        if (at <= 0L || !isValid(lat, lng)) return LastLocation()
        return LastLocation(lat, lng, at)
    }

    // ---- Android 入口 ----

    /** 写入（非法坐标自动回空态）。 */
    fun save(context: Context, location: LastLocation) {
        val valid = if (location.isEmpty) location else of(location.lat, location.lng, location.observedAt)
        prefs(context).edit().putString(KEY_JSON, encode(valid)).apply()
    }

    /** 读取（无数据/损坏 → 空态）。 */
    fun load(context: Context): LastLocation =
        decode(prefs(context).getString(KEY_JSON, null))
}
