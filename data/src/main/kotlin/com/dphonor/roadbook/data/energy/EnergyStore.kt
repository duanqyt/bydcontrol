package com.dphonor.roadbook.data.energy

import android.content.Context
import android.content.SharedPreferences

/**
 * 能耗数据 store（ROADMAP F11 · 契约空态口径）。
 *
 * 云端协议现有可解析的能耗字段只有文本型 `totalConsumption`（WatchVehicleFetcher
 * 已映射到 VehicleStatus.consumption，如 "5.7度/百公里"）。结构化数值能耗
 * （近 50km / 平均 / 趋势）字段在协议层**尚不存在**。
 *
 * 本 store 负责把现有可得的能耗字段落盘为轻量快照（Trips 页已有能耗区，
 * UI 接线由 features/trips 后续接入，features/trips 本轮不可动）：
 *  - [EnergySnapshot.consumptionText]：云端文本，空 = 空态（不造假数据）；
 *  - [EnergySnapshot.observedAt]：本机观测时间。
 *
 * 解析口径：只在文本形如 `数字 + 单位` 时提取数值与单位；解析失败保持空态。
 */
object EnergyStore {

    const val PREFS_NAME = "energy"
    const val KEY_JSON = "energy_json_v1"

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // ---- 纯逻辑（可脱离 Android 单测）----

    data class EnergySnapshot(
        /** 云端能耗文本（如 "5.7度/百公里"）；空串 = 空态。 */
        val consumptionText: String = "",
        /** 提取的能耗数值（文本可解析时才有值；不猜）。 */
        val value: Double? = null,
        /** 提取的单位（度/百公里、L/百公里 等）；解析失败保持 null。 */
        val unit: String? = null,
        /** 本机观测时间（ms；0 = 空态）。 */
        val observedAt: Long = 0L,
    ) {
        val isEmpty: Boolean get() = consumptionText.isBlank() && observedAt == 0L
    }

    /**
     * 从云端文本解析快照。数值提取规则：
     * `^\s*(-?\d+(\.\d+)?)\s*([^0-9].*)$` → 数值 + 单位。
     * 不匹配 → 数值/单位 null，但文本保留（空态判定看 observedAt）。
     */
    fun parse(consumptionText: String, observedAt: Long): EnergySnapshot {
        val text = consumptionText.trim()
        if (text.isEmpty()) return EnergySnapshot(observedAt = observedAt)
        val m = Regex("^(-?\\d+(?:\\.\\d+)?)\\s*([^0-9].*)$").find(text)
        return if (m != null) {
            EnergySnapshot(
                consumptionText = text,
                value = m.groupValues[1].toDoubleOrNull(),
                unit = m.groupValues[2].trim().ifEmpty { null },
                observedAt = observedAt,
            )
        } else {
            EnergySnapshot(consumptionText = text, observedAt = observedAt)
        }
    }

    /** JSON 编码（MiniJson 口径）。 */
    fun encode(s: EnergySnapshot): String = com.dphonor.roadbook.core.runtime.MiniJson.encode(
        mapOf(
            "v" to 1,
            "consumptionText" to s.consumptionText,
            "value" to s.value,
            "unit" to s.unit,
            "observedAt" to s.observedAt,
        ),
    )

    /** JSON 解码；失败/版本不符 → 空态（不抛异常）。 */
    fun decode(json: String?): EnergySnapshot {
        if (json.isNullOrBlank()) return EnergySnapshot()
        val root = com.dphonor.roadbook.core.runtime.MiniJson.decode(json) as? Map<*, *>
            ?: return EnergySnapshot()
        if ((root["v"] as? Number)?.toInt() != 1) return EnergySnapshot()
        return EnergySnapshot(
            consumptionText = (root["consumptionText"] as? String).orEmpty(),
            value = (root["value"] as? Number)?.toDouble(),
            unit = root["unit"] as? String,
            observedAt = (root["observedAt"] as? Number)?.toLong() ?: 0L,
        )
    }

    // ---- Android 入口 ----

    /** 写入（云端拉取后调用；observedAt 由调用方传入本机时间）。 */
    fun save(context: Context, snapshot: EnergySnapshot) {
        prefs(context).edit().putString(KEY_JSON, encode(snapshot)).apply()
    }

    /** 读取（无数据/损坏 → 空态）。 */
    fun load(context: Context): EnergySnapshot =
        decode(prefs(context).getString(KEY_JSON, null))
}
