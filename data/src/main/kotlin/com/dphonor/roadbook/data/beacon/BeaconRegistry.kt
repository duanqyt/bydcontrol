package com.dphonor.roadbook.data.beacon

import android.content.Context
import android.content.SharedPreferences

/**
 * 多信标注册表（ROADMAP F6）。
 *
 * 最多 [MAX_BEACONS] 个信标，每个信标独立配置：
 *  - [Beacon.mac]：广播地址或真身 MAC（唯一标识）；
 *  - [Beacon.name]：用户可读名称；
 *  - [Beacon.enterDb] / [Beacon.leaveDb]：该信标的进入/离开 RSSI 阈值；
 *  - [Beacon.enabled]：参与判定开关。
 *
 * 存储为单键 JSON（v1），格式：
 * `{"v":1,"beacons":[{"mac":"AA:BB:..","name":"车库","enter":-70,"leave":-80,"enabled":true},...]}`
 *
 * 纯 data 层：写入即生效，service 的 BeaconEngine 每 tick 读同一份。
 */
object BeaconRegistry {

    const val PREFS_NAME = "beacon"
    const val KEY_REGISTRY = "registry_json_v1"
    const val MAX_BEACONS = 4
    const val VERSION = 1

    /** RSSI 阈值合法区间（与 AutomationSettings 同口径）。 */
    const val THRESHOLD_MIN_DB = -100
    const val THRESHOLD_MAX_DB = -40
    /** 滞回死区下限：enter 至少高于 leave 4dB。 */
    const val MIN_HYSTERESIS_DB = 4

    data class Beacon(
        val mac: String,
        val name: String = "",
        val enterDb: Int = -70,
        val leaveDb: Int = -80,
        val enabled: Boolean = true,
    ) {
        /** MAC 归一化：大写、去空白。 */
        val normalizedMac: String get() = mac.trim().uppercase()

        /** 校验：MAC 非空、阈值区间、滞回 ≥4dB。 */
        val isValid: Boolean
            get() = normalizedMac.isNotEmpty() &&
                enterDb in THRESHOLD_MIN_DB..THRESHOLD_MAX_DB &&
                leaveDb in THRESHOLD_MIN_DB..THRESHOLD_MAX_DB &&
                enterDb >= leaveDb + MIN_HYSTERESIS_DB
    }

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // ---- JSON 编解码（纯逻辑，可脱离 Android 单测）----

    /** 编码信标列表 → JSON。空表返回 `{"v":1,"beacons":[]}`。 */
    fun encode(beacons: List<Beacon>): String {
        val items = beacons.take(MAX_BEACONS).joinToString(",") { b ->
            val macEsc = b.normalizedMac.replace("\\", "\\\\").replace("\"", "\\\"")
            val nameEsc = b.name.replace("\\", "\\\\").replace("\"", "\\\"")
            "{\"mac\":\"$macEsc\",\"name\":\"$nameEsc\"," +
                "\"enter\":${b.enterDb},\"leave\":${b.leaveDb},\"enabled\":${b.enabled}}"
        }
        return "{\"v\":$VERSION,\"beacons\":[$items]}"
    }

    /** 解析 JSON → 信标列表；格式错误/超量截断到 [MAX_BEACONS]。 */
    fun decode(json: String?): List<Beacon> {
        if (json.isNullOrBlank()) return emptyList()
        val root = com.dphonor.roadbook.core.runtime.MiniJson.decode(json) as? Map<*, *> ?: return emptyList()
        if ((root["v"] as? Number)?.toInt() != VERSION) return emptyList()
        val arr = root["beacons"] as? List<*> ?: return emptyList()
        return arr.take(MAX_BEACONS).mapNotNull { raw ->
            val m = raw as? Map<*, *> ?: return@mapNotNull null
            val mac = (m["mac"] as? String)?.trim()?.uppercase().orEmpty()
            if (mac.isEmpty()) return@mapNotNull null
            Beacon(
                mac = mac,
                name = (m["name"] as? String).orEmpty(),
                enterDb = (m["enter"] as? Number)?.toInt()?.coerceIn(THRESHOLD_MIN_DB, THRESHOLD_MAX_DB) ?: -70,
                leaveDb = (m["leave"] as? Number)?.toInt()?.coerceIn(THRESHOLD_MIN_DB, THRESHOLD_MAX_DB) ?: -80,
                enabled = (m["enabled"] as? Boolean) ?: true,
            )
        }
    }

    // ---- 读写入口（Android）----

    fun load(context: Context): List<Beacon> = decode(prefs(context).getString(KEY_REGISTRY, null))

    fun save(context: Context, beacons: List<Beacon>): Boolean {
        val valid = beacons.take(MAX_BEACONS)
        if (valid.any { !it.isValid }) return false
        prefs(context).edit().putString(KEY_REGISTRY, encode(valid)).apply()
        return true
    }

    // ---- 纯逻辑增删改（无 Context，UI 直接复用）----

    /** 新增信标：超过 [MAX_BEACONS] 拒绝（返回 null）；MAC 重复拒绝。 */
    fun add(current: List<Beacon>, beacon: Beacon): List<Beacon>? {
        if (!beacon.isValid) return null
        if (current.size >= MAX_BEACONS) return null
        if (current.any { it.normalizedMac == beacon.normalizedMac }) return null
        return current + beacon
    }

    /** 按 MAC 删除。 */
    fun remove(current: List<Beacon>, mac: String): List<Beacon> =
        current.filterNot { it.normalizedMac == mac.trim().uppercase() }

    /** 更新指定 MAC 的阈值/名称/开关；非法值拒绝（返回原表）。 */
    fun update(current: List<Beacon>, mac: String, next: Beacon): List<Beacon> {
        if (!next.isValid) return current
        return current.map { if (it.normalizedMac == mac.trim().uppercase()) next else it }
    }
}
