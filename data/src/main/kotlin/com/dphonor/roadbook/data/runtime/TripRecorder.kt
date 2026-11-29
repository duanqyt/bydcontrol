package com.dphonor.roadbook.data.runtime

import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.runtime.KeyValueStore
import com.dphonor.roadbook.core.runtime.MiniJson

/**
 * 行程记录（v2.5，移植自 qinl runtime/TripRecorder.kt:23-266）。
 *
 * 规则：按「上电 → 熄火」记一次行程，里程取两次总里程之差。
 * - 上电判定：整车电源态（PowerState 非 OFF）；
 * - 熄火判定：PowerState.OFF；
 * - 能耗：记录行程开始/结束的 SOC 与油量，用差值 × 电池容量/油箱容量估算；
 * - 最近 N 公里平均能耗由 [windowEnergy] 按里程窗口汇总。
 *
 * 记录时机 = 车况刷新（车辆页/守护后台轮询）——App 或守护在跑期间自动记录。
 * 持久化：走 [KeyValueStore] 的 JSON 数组，最多保留 200 条。
 *
 * 适配：原 qinl 用 SharedPreferences + VehicleStatus 直接驱动；本项目改为构造注入
 * [KeyValueStore] + 时钟（纯 Kotlin/JVM 可测），入口 [onStatus] 由后续车况刷新驱动。
 * VehicleSnapshot 的电源态用 [PowerState]（OFF/ACC/ON/READY），ACC/READY 视同上电；
 * VehicleSnapshot 无 HEV 里程字段，行程的 hev 字段恒为 -1（保留字段以兼容 qinl 数据格式）。
 */
class TripRecorder(
    private val store: KeyValueStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    data class Trip(
        val startTs: Long,
        val endTs: Long,
        val km: Float,
        val startTotalKm: Long,
        val endTotalKm: Long,
        val startSoc: Int = -1,
        val endSoc: Int = -1,
        val startOil: Int = -1,
        val endOil: Int = -1,
        /** 云端 HEV 累计里程；-1=旧行程没有该字段。适配：本项目模型无 HEV 里程，恒为 -1。 */
        val startHevKm: Int = -1,
        val endHevKm: Int = -1,
    )

    /**
     * 最近 N 公里的平均能耗（kWh/100km、L/100km）。
     *
     * v3.4：电耗分母改为「本次窗口内的纯电里程」，油耗分母改为「混动里程增量」。
     * 旧算法把 SOC 差直接除以总里程，HEV 行驶时会把电耗算低、油耗算高；
     * 字段缺失时还会拿 0 当真实值，出现离谱数字。
     */
    data class WindowEnergy(
        val km: Float,
        val evKm: Float,
        val hevKm: Float,
        val evKwh100: Float?,
        val fuelL100: Float?,
    )

    /** 宋 L DM-i 25 款常用容量；仅用于把 SOC/油量差换算成能耗，常量见 companion。 */

    /** 最近行程（新的在前）。 */
    var trips: List<Trip> = emptyList()
        private set

    var openTrip: Trip? = null
        private set

    private val lock = Any()

    init {
        load()
    }

    /** 车况到达时驱动行程状态机。 */
    fun onStatus(snapshot: VehicleSnapshot) {
        // 电源态未知时不动作，避免把未知状态当成下电收行程。
        val power = snapshot.power.value
        if (power == null || power == PowerState.UNKNOWN) return
        // 总里程缺失（0）时开行程会把整段表显里程算进来，直接跳过。
        val totalKm = snapshot.totalMileageKm.value?.toLong() ?: 0L
        if (totalKm <= 0L) return
        val now = clock()

        val poweredOn = power != PowerState.OFF
        if (poweredOn) {
            if (openTrip == null) {
                openTrip = Trip(
                    startTs = now,
                    endTs = 0,
                    km = 0f,
                    startTotalKm = totalKm,
                    endTotalKm = 0,
                    startSoc = socOf(snapshot),
                    endSoc = -1,
                    startOil = oilOf(snapshot),
                    endOil = -1,
                    startHevKm = -1,
                    endHevKm = -1,
                )
                persistOpen()
            }
        } else {
            val open = openTrip ?: return
            val endTotal = if (totalKm > 0) totalKm else open.startTotalKm
            val km = ((endTotal - open.startTotalKm).coerceAtLeast(0L)).toFloat()
            val closed = open.copy(
                endTs = now,
                km = km,
                endTotalKm = endTotal,
                endSoc = socOf(snapshot),
                endOil = oilOf(snapshot),
                endHevKm = -1,
            )
            openTrip = null
            // 只记录真正跑起来的行程（避免上电吹空调产生 0km 记录）。
            synchronized(lock) {
                if (km >= 0.5f) {
                    trips = (listOf(closed) + trips).take(MAX_KEEP)
                }
            }
            persistList()
            persistOpen()
        }
    }

    /** 最近 [windowKm] 公里的平均能耗；按行程倒序累计，跨窗口的行程按比例折算。 */
    fun windowEnergy(
        source: List<Trip>,
        windowKm: Float,
        batteryKwh: Float = BATTERY_KWH,
        tankL: Float = TANK_L,
    ): WindowEnergy {
        var km = 0f
        var evKm = 0f
        var hevKm = 0f
        var evKwh = 0f
        var fuelL = 0f
        for (t in source.asSequence().filter { it.endTs > 0 && it.km > 0f }.sortedByDescending { it.endTs }) {
            if (km >= windowKm) break
            val take = minOf(t.km, windowKm - km)
            val ratio = if (t.km > 0f) take / t.km else 0f
            km += take

            // HEV 里程增量：优先用云端累计 HEV 里程差。
            // 旧行程没有该字段时，若首尾油量都有且没掉，按纯电行程处理（油量整数百分比，
            // 会把极短混动行程记成 0，但比把整段都算成混动更接近真实）。
            val hevDelta = when {
                t.startHevKm >= 0 && t.endHevKm >= t.startHevKm ->
                    (t.endHevKm - t.startHevKm).toFloat().coerceIn(0f, t.km)
                t.startHevKm < 0 && t.startOil in 0..100 && t.endOil in 0..100 &&
                    t.endOil >= t.startOil -> 0f
                else -> null
            } ?: continue

            val tripEvKm = (t.km - hevDelta).coerceAtLeast(0f)
            evKm += tripEvKm * ratio
            hevKm += hevDelta * ratio

            if (tripEvKm > 0.05f && t.startSoc in 0..100 && t.endSoc in 0..100) {
                val d = (t.startSoc - t.endSoc).coerceAtLeast(0)
                evKwh += d / 100f * batteryKwh * ratio
            }
            if (hevDelta > 0.05f && t.startOil in 0..100 && t.endOil in 0..100) {
                val d = (t.startOil - t.endOil).coerceAtLeast(0)
                fuelL += d / 100f * tankL * ratio
            }
        }
        return WindowEnergy(
            km = km,
            evKm = evKm,
            hevKm = hevKm,
            // 少于 20km 的样本会被整数 SOC/油量放大成离谱值，宁可不显示。
            evKwh100 = if (evKm >= MIN_SAMPLE_KM) evKwh / evKm * 100f else null,
            fuelL100 = if (hevKm >= MIN_SAMPLE_KM) fuelL / hevKm * 100f else null,
        )
    }

    /** 清空全部记录（含未结束行程）。 */
    fun clear() {
        synchronized(lock) {
            openTrip = null
            trips = emptyList()
        }
        persistList()
        persistOpen()
    }

    private fun socOf(snapshot: VehicleSnapshot): Int {
        val soc = snapshot.batteryPercent.value
        return if (soc != null && soc in 1..100) soc else -1
    }

    private fun oilOf(snapshot: VehicleSnapshot): Int {
        val oil = snapshot.fuelPercent.value
        return if (oil != null && oil in 0..100) oil else -1
    }

    // ---- 持久化 ----

    private fun load() {
        val listRaw = store.read(KEY_LIST)
        val tripsList = decode(listRaw)
        val open = decodeOpen(store.read(KEY_OPEN))
        // 旧版本可能留下永不闭合的行程；超过 24h 直接丢弃。
        val now = clock()
        openTrip = if (open != null && now - open.startTs <= MAX_OPEN_AGE_MS) {
            open
        } else {
            null
        }
        if (open != null && openTrip == null) persistOpen()
        trips = tripsList
    }

    private fun persistList() {
        val list = trips.map { t ->
            mapOf(
                "s" to t.startTs, "e" to t.endTs, "km" to t.km.toDouble(),
                "st" to t.startTotalKm, "et" to t.endTotalKm,
                "ss" to t.startSoc, "es" to t.endSoc,
                "so" to t.startOil, "eo" to t.endOil,
                "sh" to t.startHevKm, "eh" to t.endHevKm,
            )
        }
        store.write(KEY_LIST, MiniJson.encode(list))
    }

    private fun persistOpen() {
        val open = openTrip?.let {
            mapOf(
                "s" to it.startTs, "st" to it.startTotalKm,
                "ss" to it.startSoc, "so" to it.startOil,
                "sh" to it.startHevKm,
            )
        }
        store.write(KEY_OPEN, open?.let { MiniJson.encode(it) })
    }

    private fun decode(s: String?): List<Trip> {
        val decoded = MiniJson.decode(s) ?: return emptyList()
        val arr = decoded as? List<*> ?: return emptyList()
        return arr.mapNotNull { item ->
            item as? Map<*, *> ?: return@mapNotNull null
            Trip(
                startTs = num(item, "s"),
                endTs = num(item, "e"),
                km = ((item["km"] as? Number)?.toDouble() ?: 0.0).toFloat(),
                startTotalKm = num(item, "st"),
                endTotalKm = num(item, "et"),
                startSoc = (item["ss"] as? Number)?.toInt() ?: -1,
                endSoc = (item["es"] as? Number)?.toInt() ?: -1,
                startOil = (item["so"] as? Number)?.toInt() ?: -1,
                endOil = (item["eo"] as? Number)?.toInt() ?: -1,
                startHevKm = (item["sh"] as? Number)?.toInt() ?: -1,
                endHevKm = (item["eh"] as? Number)?.toInt() ?: -1,
            )
        }
    }

    private fun decodeOpen(s: String?): Trip? {
        val decoded = MiniJson.decode(s) ?: return null
        val o = decoded as? Map<*, *> ?: return null
        return Trip(
            startTs = num(o, "s"),
            endTs = 0,
            km = 0f,
            startTotalKm = num(o, "st"),
            endTotalKm = 0,
            startSoc = (o["ss"] as? Number)?.toInt() ?: -1,
            startOil = (o["so"] as? Number)?.toInt() ?: -1,
            startHevKm = (o["sh"] as? Number)?.toInt() ?: -1,
        )
    }

    private fun num(map: Map<*, *>, key: String): Long =
        (map[key] as? Number)?.toLong() ?: 0L

    companion object {
        /** 宋 L DM-i 25 款常用容量；仅用于把 SOC/油量差换算成能耗，可在后续版本做车型配置。 */
        const val BATTERY_KWH = 18.3f
        const val TANK_L = 60f

        private const val KEY_LIST = "trip_list"
        private const val KEY_OPEN = "trip_open"
        private const val MAX_KEEP = 200
        private const val MAX_OPEN_AGE_MS = 24 * 60 * 60 * 1000L

        /** 电/油分项统计的最小样本里程（km）。 */
        private const val MIN_SAMPLE_KM = 20f
    }
}
