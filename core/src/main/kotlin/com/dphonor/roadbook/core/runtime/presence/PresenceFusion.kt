package com.dphonor.roadbook.core.runtime.presence

import com.dphonor.roadbook.core.runtime.KeyValueStore
import com.dphonor.roadbook.core.runtime.MiniJson
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * v3.9：多证据融合（指纹 + IMU + 车况）。
 *
 * 研究结论：单靠 BLE RSSI 无法稳定区分车内/车外，尤其手机在口袋时会出现 15~30dB
 * 的人体遮挡。这里不再用一个全局阈值，而是：
 *  1) 每台车/每部手机做一次「学车」指纹（门边/车内/车外 3m 的 RSSI 分布）；
 *  2) 用贝叶斯打分融合 RSSI 指纹、IMU 静止/步行、车辆上电/挡位、口袋状态；
 *  3) 用一阶状态转移和两帧滞回抑制抖动，输出 FAR/OUTSIDE/DOOR/IN_CAR/LEAVING。
 *
 * 没有指纹时退回启发式打分，仍可与 v3.8.2 的门控配合；有指纹后精度明显更好。
 *
 * 适配：原 qinl runtime/PresenceFusion.kt 直接用 SharedPreferences + org.json 落地模型，
 * 本项目 core 是纯 Kotlin/JVM（无 Android、无 org.json），改为依赖 [KeyValueStore] 抽象
 * （接线时由 app 层提供 SharedPreferences 实现，单测用内存实现）+ [MiniJson] 编解码。
 * 判定常量、打分公式、滞回阈值与 qinl 逐条一致。
 */
object PresenceFusion {

    enum class Zone(val label: String) {
        FAR("远处"),
        OUTSIDE("车外"),
        DOOR("门边"),
        IN_CAR("车内"),
        LEAVING("离开中"),
    }

    data class Model(val mean: Float, val std: Float, val count: Int)

    data class Observation(
        val rssi: Int,
        val walking: Boolean,
        val steps: Int,
        val poweredOn: Boolean,
        val gearP: Boolean,
        val connected: Boolean,
        val pocket: Boolean,
    )

    data class Result(
        val zone: Zone,
        val confidence: Float,
        val probabilities: Map<Zone, Float>,
    )

    private const val PREF = "presence_fusion"
    private const val KEY_MODELS = "zone_models"
    private const val MIN_SAMPLES = 10
    /** v3.9.2：口袋/身体遮挡补偿；只对弱信号生效，避免把门边 -62 误当成车内 -52。 */
    private const val POCKET_SHIFT_DB = 10f
    private const val POCKET_SHIFT_BELOW_DB = -68
    /** v3.9.2：真实使用中人体/多径会让同一位置波动 10~20dB，模型方差不能小于 6dB。 */
    private const val MIN_MODEL_STD_DB = 6.0f

    private val models = java.util.concurrent.ConcurrentHashMap<Zone, Model>()

    private var current = Zone.FAR
    private var candidate = Zone.FAR
    private var candidateCount = 0

    /** 最近一次融合结果。 */
    @Volatile
    var lastResult = Result(Zone.FAR, 0f, emptyMap())
        private set

    // ---------------- 持久化 ----------------

    /**
     * 从 [store] 载入指纹模型。
     * 适配：原 qinl 用 SharedPreferences，这里统一走 [KeyValueStore]。
     */
    fun load(store: KeyValueStore) {
        try {
            val raw = store.read(KEY_MODELS) ?: ""
            if (raw.isEmpty()) return
            val o = MiniJson.decode(raw) as? Map<*, *> ?: return
            for (z in Zone.entries) {
                val m = o[z.name] as? Map<*, *> ?: continue
                models[z] = Model(
                    mean = (m["mean"] as? Number)?.toFloat() ?: 0.0f,
                    std = (m["std"] as? Number)?.toFloat() ?: 6.0f,
                    count = (m["count"] as? Number)?.toInt() ?: 0,
                )
            }
        } catch (ignore: Exception) {
        }
    }

    private fun save(store: KeyValueStore) {
        try {
            val map = LinkedHashMap<String, Map<String, Any?>>()
            for ((z, m) in models) {
                map[z.name] = linkedMapOf<String, Any?>(
                    "mean" to m.mean,
                    "std" to m.std,
                    "count" to m.count,
                )
            }
            store.write(KEY_MODELS, MiniJson.encode(map))
        } catch (ignore: Exception) {
        }
    }

    /**
     * 保存一次学车采样（至少 10 个有效 RSSI）。
     *
     * @return 生成的模型；有效样本不足 [MIN_SAMPLES] 时返回 null（不写入）。
     */
    fun setModel(store: KeyValueStore, zone: Zone, samples: List<Int>): Model? {
        val valid = samples.filter { it in -120..0 }
        if (valid.size < MIN_SAMPLES) return null
        val mean = valid.average().toFloat()
        val varSum = valid.sumOf {
            val d = (it - mean).toDouble()
            d * d
        }
        val std = sqrt(varSum / valid.size).toFloat().coerceAtLeast(2.5f)
        val m = Model(mean, std, valid.size)
        models[zone] = m
        save(store)
        return m
    }

    fun model(zone: Zone): Model? = models[zone]

    /** 清空模型与状态，并从 [store] 删除持久化数据。 */
    fun clear(store: KeyValueStore) {
        models.clear()
        current = Zone.FAR
        candidate = Zone.FAR
        candidateCount = 0
        lastResult = Result(Zone.FAR, 0f, emptyMap())
        store.write(KEY_MODELS, null)
    }

    /** 仅复位融合状态机（不清模型），供断链重连后重置滞回。 */
    fun resetState() {
        current = Zone.FAR
        candidate = Zone.FAR
        candidateCount = 0
    }

    // ---------------- 融合 ----------------

    fun update(obs: Observation): Result {
        val raw = classify(models, obs, current)
        val best = raw.zone
        val bestProb = raw.probabilities[best] ?: 0f
        if (best == current) {
            candidate = current
            candidateCount = 0
        } else {
            if (best == candidate) candidateCount++ else {
                candidate = best
                candidateCount = 1
            }
            // 连续两帧且概率足够才切换，避免一次 RSSI 毛刺把状态打飞。
            if (candidateCount >= 2 && bestProb >= 0.45f) {
                current = best
                candidateCount = 0
            }
        }
        val conf = raw.probabilities[current] ?: 0f
        val result = Result(current, conf, raw.probabilities)
        lastResult = result
        return result
    }

    /**
     * 纯打分函数（无 Android 依赖，便于单测）。
     * 返回概率最高的区域；调用方负责滞回。
     */
    fun classify(
        modelMap: Map<Zone, Model>,
        obs: Observation,
        current: Zone,
    ): Result {
        val scores = LinkedHashMap<Zone, Float>()
        // v3.9.2：口袋内信号通常低 10~15dB，只在弱信号段补偿，避免门边强信号被误抬进车内。
        val rssiForModel = if (obs.pocket && obs.rssi < POCKET_SHIFT_BELOW_DB) {
            obs.rssi + POCKET_SHIFT_DB
        } else {
            obs.rssi.toFloat()
        }
        for (z in Zone.entries) {
            var s = 0f
            val m = modelMap[z]
            if (m != null && m.count >= MIN_SAMPLES) {
                val std = max(m.std, MIN_MODEL_STD_DB)
                val d = (rssiForModel - m.mean) / std
                s += -0.5f * d * d - ln(std)
            } else {
                s += heuristic(z, obs)
            }
            s += prior(z, obs)
            s += transition(current, z)
            scores[z] = s
        }
        val maxScore = scores.values.maxOrNull() ?: 0f
        var sum = 0f
        val exps = LinkedHashMap<Zone, Float>()
        for ((z, s) in scores) {
            val e = exp((s - maxScore).toDouble()).toFloat()
            exps[z] = e
            sum += e
        }
        val probs = LinkedHashMap<Zone, Float>()
        if (sum <= 0f) {
            for (z in Zone.entries) probs[z] = 1f / Zone.entries.size
        } else {
            for ((z, e) in exps) probs[z] = e / sum
        }
        val best = probs.maxByOrNull { it.value }?.key ?: Zone.FAR
        return Result(best, probs[best] ?: 0f, probs)
    }

    private fun heuristic(z: Zone, obs: Observation): Float = when (z) {
        Zone.FAR -> when {
            obs.rssi <= -88 -> 1.2f
            obs.rssi <= -82 -> 0.4f
            else -> -1.2f
        }
        Zone.OUTSIDE -> when (obs.rssi) {
            in -90..-76 -> 1.0f
            in -95..-70 -> 0.2f
            else -> -0.8f
        }
        Zone.DOOR -> when {
            obs.rssi in -84..-50 -> 1.2f
            obs.rssi >= -88 -> 0.2f
            else -> -1.0f
        }
        Zone.IN_CAR -> when {
            obs.rssi >= -74 -> 1.2f
            obs.rssi >= -84 -> 0.3f
            else -> -1.0f
        }
        Zone.LEAVING -> when {
            obs.walking && obs.rssi <= -78 -> 1.5f
            obs.walking -> 0.6f
            else -> -0.8f
        }
    }

    private fun prior(z: Zone, obs: Observation): Float = when (z) {
        Zone.FAR -> (if (!obs.walking) 0.2f else 0f) +
            (if (obs.poweredOn && obs.rssi > -88) -2.0f else 0f)
        Zone.OUTSIDE -> if (obs.walking) 0.1f else 0f
        Zone.DOOR -> (if (!obs.walking) 0.6f else -0.2f) + (if (obs.pocket) 0.3f else 0f)
        Zone.IN_CAR -> (if (obs.poweredOn) 2.0f else 0f) +
            (if (obs.gearP) 0.4f else 0f) +
            (if (!obs.walking) 0.6f else -1.5f)
        // v3.9.2：没有步行证据时绝不能判「离开中」，这是车内休息误锁的直接来源。
        Zone.LEAVING -> if (obs.walking) 1.2f else -3.0f
    }

    private fun transition(from: Zone, to: Zone): Float {
        if (from == to) return 1.0f
        val adjacent = when (from) {
            Zone.FAR -> to == Zone.OUTSIDE
            Zone.OUTSIDE -> to == Zone.FAR || to == Zone.DOOR
            Zone.DOOR -> to == Zone.OUTSIDE || to == Zone.IN_CAR || to == Zone.LEAVING
            Zone.IN_CAR -> to == Zone.DOOR || to == Zone.LEAVING
            Zone.LEAVING -> to == Zone.IN_CAR || to == Zone.FAR || to == Zone.OUTSIDE
        }
        return if (adjacent) 0.2f else -0.8f
    }
}
