package com.dphonor.roadbook.service

import android.content.Context
import android.content.SharedPreferences
import android.net.wifi.WifiManager

/**
 * ROADMAP F3：停采完整链（WiFi SSID / 定时窗口）——任务板 T034 的 WiFi+定时部分。
 *
 * 存储口径（独立 prefs "sampling_suppress"，避免与 data 模块 AutomationSettings 的
 * 所有权冲突；key 定义放 data 需要改别人文件，本对象按任务说明自建独立文件名）：
 *  - [KEY_WIFI_SSIDS]：逗号分隔 SSID 白名单（空 = WiFi 停采不生效）；
 *  - [KEY_WIFI_START_MIN]/[KEY_WIFI_END_MIN]：定时窗口分钟数（0~1439，跨午夜按 end<start
 *    语义处理；start==end 表示窗口无效）；
 *  - 全部为 String 存储（与 guard prefs 字符串口径一致）。
 *
 * 判定逻辑（纯函数 [shouldSuppress]，可脱离 Android 单测）：
 *  - WiFi 命中：SSID 白名单非空且当前 SSID（含引号剥离）在名单内；
 *  - 时间窗命中：当前分钟数落在 [start, end) 窗口（跨午夜：分钟 >= start 或 < end）；
 *  - WiFi 命中或时间窗内 → 停采；否则恢复。
 *
 * 接线语义（由 [BydControlService] 每 tick 判断）：
 *  - 命中 → controller.setSamplingEnabled(false)；退出 → 恢复 true；
 *  - [DEBOUNCE_MS] 5min 防抖：状态切换后 5min 内不因瞬时波动来回翻转
 *    （WiFi 掉线重连/时间窗边界附近抖动）；
 *  - **绝不禁锁车**：samplingEnabled 只影响扫描采样；GuardEngine 判定链不动，
 *    锁车复核/云兜底由引擎按既有时钟独立运作（停采期间 rssi=MIN_VALUE 进引擎）。
 */
object SamplingSuppressor {

    /** 独立 prefs 文件名（不与 guard/ui/data 文件混用）。 */
    const val PREFS_NAME = "sampling_suppress"

    /** WiFi SSID 白名单（逗号分隔；空 = WiFi 停采不生效）。 */
    const val KEY_WIFI_SSIDS = "wifi_ssids"

    /** 定时窗口开始（分钟数 0~1439，含）。 */
    const val KEY_WIFI_START_MIN = "wifi_start"

    /** 定时窗口结束（分钟数 0~1439，含；end==start 视为窗口无效）。 */
    const val KEY_WIFI_END_MIN = "wifi_end"

    /** 状态切换防抖窗口（ms）：5min 内不因瞬时波动来回翻转。 */
    const val DEBOUNCE_MS = 5L * 60L * 1000L

    /** 每天分钟数上限（0~1439）。 */
    const val MINUTES_PER_DAY = 24 * 60

    /** 一次停采判定输入（由服务装配；wifiSsid 由系统 API 提供，可为 null=未知）。 */
    data class Input(
        /** 当前连接 WiFi 的 SSID（系统返回常带引号，判定前剥离）；null = 未连 WiFi/无权限。 */
        val wifiSsid: String?,
        /** 当前时刻对应的每天分钟数（0~1439）。 */
        val minuteOfDay: Int,
        /** prefs 键值快照（由服务读入；纯函数不直接依赖 SharedPreferences）。 */
        val ssidsRaw: String,
        val startMin: Int,
        val endMin: Int,
    )

    /**
     * 纯逻辑判定：WiFi 命中或时间窗内 → 停采。
     * WiFi 名单为空时 WiFi 分支不生效；start==end 时定时窗不生效。
     */
    fun shouldSuppress(input: Input): Boolean {
        val wifiHit = wifiHit(input.wifiSsid, input.ssidsRaw)
        val windowHit = windowHit(input.minuteOfDay, input.startMin, input.endMin)
        return wifiHit || windowHit
    }

    /** WiFi 判定：SSID 剥引号后与名单任一项精确匹配。 */
    fun wifiHit(ssid: String?, ssidsRaw: String): Boolean {
        if (ssid.isNullOrBlank() || ssidsRaw.isBlank()) return false
        val current = ssid.removeSurrounding("\"").trim()
        if (current.isEmpty()) return false
        return ssidsRaw.split(',')
            .map { it.trim().removeSurrounding("\"") }
            .any { it.isNotEmpty() && it == current }
    }

    /**
     * 时间窗判定：[start, end) 窗口（同日）；end<start 视为跨午夜（minute >= start 或 < end）。
     * start==end → 窗口无效（恒 false）。非法分钟数按 false 处理。
     */
    fun windowHit(minuteOfDay: Int, startMin: Int, endMin: Int): Boolean {
        if (minuteOfDay !in 0 until MINUTES_PER_DAY) return false
        if (startMin !in 0 until MINUTES_PER_DAY) return false
        if (endMin !in 0 until MINUTES_PER_DAY) return false
        if (startMin == endMin) return false
        return if (startMin < endMin) {
            minuteOfDay >= startMin && minuteOfDay < endMin
        } else {
            minuteOfDay >= startMin || minuteOfDay < endMin
        }
    }

    /** 读取独立 prefs（首次调用初始化空表）。 */
    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 读当前 SSID 白名单（逗号分隔原始串）。 */
    fun wifiSsids(context: Context): String =
        prefs(context).getString(KEY_WIFI_SSIDS, "") ?: ""

    /** 读定时窗口开始分钟（缺省 0）。 */
    fun startMinute(context: Context): Int =
        prefs(context).getString(KEY_WIFI_START_MIN, null)?.trim()?.toIntOrNull()?.coerceIn(0, MINUTES_PER_DAY - 1) ?: 0

    /** 读定时窗口结束分钟（缺省 0=无效窗口）。 */
    fun endMinute(context: Context): Int =
        prefs(context).getString(KEY_WIFI_END_MIN, null)?.trim()?.toIntOrNull()?.coerceIn(0, MINUTES_PER_DAY - 1) ?: 0

    /**
     * 当前系统连接的 WiFi SSID（无权限/未连接返回 null）。
     * ACCESS_WIFI_STATE 是 normal 权限（manifest 已含 INTERNET/NETWORK_STATE 家族），
     * Android 8~11 需要 Location 权限才能拿到真实 SSID；拿不到时按 null 处理（不命中）。
     */
    fun currentSsid(context: Context): String? = runCatching {
        @Suppress("DEPRECATION")
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return null
        @Suppress("DEPRECATION")
        val info = wifi.connectionInfo ?: return null
        val ssid = info.ssid
        if (ssid.isNullOrBlank() || ssid == "<unknown ssid>") null else ssid
    }.getOrNull()

    /**
     * 带防抖的停采状态机：服务每 tick 调用。
     *
     * @param now 当前时刻（ms）
     * @param suppressedNow 本 tick 的即时判定结果
     * @param current 当前生效状态（服务持有）
     * @param lastSwitchAt 最近一次状态切换时刻（服务持有；0=从未切换）
     * @return (目标状态, 新的 lastSwitchAt)：防抖期内保持 [current]，超窗才允许翻转
     */
    fun debounced(
        now: Long,
        suppressedNow: Boolean,
        current: Boolean,
        lastSwitchAt: Long,
    ): Pair<Boolean, Long> {
        if (suppressedNow == current) return current to lastSwitchAt
        // 状态要翻转：防抖期内（距上次切换 < 5min）保持现状态，不翻转。
        if (lastSwitchAt > 0L && now - lastSwitchAt < DEBOUNCE_MS) return current to lastSwitchAt
        return suppressedNow to now
    }
}
