package com.dphonor.roadbook.service

import com.dphonor.roadbook.data.beacon.BeaconRegistry

/**
 * 多信标引擎（ROADMAP F6）。
 *
 * 职责（纯逻辑，可脱离 Android 单测）：
 *  1. **RSSI 流分发**：一次扫描样本（mac/rssi）按注册表匹配信标，逐信标维护
 *     最近 RSSI（[sample]）；
 *  2. **车内外判定**：任一注册信标 RSSI ≥ 该信标 enterDb → 判「车边/车内」；
 *     最强信号信标的 RSSI ≤ 该信标 leaveDb → 判「已离车」；最强信号信标
 *     决定唯一判定基准（任务口径：车内外判定用最强信号信标）；
 *  3. **抑制增强**：任一注册且启用信标 RSSI ≥ 其 enterDb → 近场抑制成立
 *     （[anyNear]）。BydControlService 把该值作为额外抑制输入，命中即停采
 *     （与 SamplingSuppressor 的 WiFi/定时停采共用「只停采样，绝不禁锁车」语义）。
 *
 * 注册表为空 → 引擎空转（不产生判定、不抑制），行为与单信标时代完全一致。
 */
class BeaconEngine(
    /** 初始注册表快照（可随时 [replaceRegistry] 更新）。 */
    beacons: List<BeaconRegistry.Beacon> = emptyList(),
) {

    private val registry = LinkedHashMap<String, BeaconRegistry.Beacon>()
    private val latestRssi = LinkedHashMap<String, Int>()

    init {
        replaceRegistry(beacons)
    }

    /** 用新注册表替换当前表（UI 保存后调用）；MAC 键唯一。 */
    fun replaceRegistry(next: List<BeaconRegistry.Beacon>) {
        synchronized(this) {
            registry.clear()
            next.forEach { b ->
                if (b.isValid && b.enabled) registry[b.normalizedMac] = b
            }
        }
    }

    /** 当前生效注册表（仅启用且校验通过的信标）。 */
    fun registered(): List<BeaconRegistry.Beacon> =
        synchronized(this) { registry.values.toList() }

    /** 一次扫描样本：地址匹配任一注册信标即更新该信标 RSSI。 */
    fun sample(mac: String, rssi: Int) {
        val normalized = mac.trim().uppercase()
        synchronized(this) {
            if (!registry.containsKey(normalized)) return
            latestRssi[normalized] = rssi
        }
    }

    /** 注册表为空（无信标配置）→ 引擎不参与判定/抑制。 */
    fun isEmpty(): Boolean = synchronized(this) { registry.isEmpty() }

    /**
     * 最强信号信标判定：最新 RSSI 最大的启用信标。
     * 无样本 → null（车内/外判定不可用，调用方回退到单信标链路）。
     */
    fun strongest(): StrongestResult? {
        synchronized(this) {
            var best: BeaconRegistry.Beacon? = null
            var bestRssi = Int.MIN_VALUE
            latestRssi.forEach { (mac, rssi) ->
                val b = registry[mac] ?: return@forEach
                if (rssi > bestRssi) {
                    best = b
                    bestRssi = rssi
                }
            }
            return best?.let { StrongestResult(it, bestRssi) }
        }
    }

    /**
     * 车内外判定（任务口径：用最强信号信标）：
     *  - rssi ≥ best.enterDb → [Zone.NEAR]（车边/车内）；
     *  - rssi ≤ best.leaveDb → [Zone.OUTSIDE]（已离车）；
     *  - 中间滞回带 → [Zone.HYSTERESIS]（维持上一状态）。
     */
    fun zone(): Zone {
        val best = strongest() ?: return Zone.UNKNOWN
        return when {
            best.rssi >= best.beacon.enterDb -> Zone.NEAR
            best.rssi <= best.beacon.leaveDb -> Zone.OUTSIDE
            else -> Zone.HYSTERESIS
        }
    }

    /**
     * 抑制增强：任一注册且启用信标 RSSI ≥ 其 enterDb → true。
     * BydControlService 把该值并入停采判定（近场任一信标即停采）。
     */
    fun anyNear(): Boolean {
        synchronized(this) {
            latestRssi.forEach { (mac, rssi) ->
                val b = registry[mac] ?: return@forEach
                if (rssi >= b.enterDb) return true
            }
            return false
        }
    }

    /** 清空样本（断链/停采时调用，避免旧 RSSI 继续参与判定）。 */
    fun resetSamples() {
        synchronized(this) { latestRssi.clear() }
    }

    /** 最强信号信标快照。 */
    data class StrongestResult(val beacon: BeaconRegistry.Beacon, val rssi: Int)

    enum class Zone { UNKNOWN, NEAR, OUTSIDE, HYSTERESIS }
}
