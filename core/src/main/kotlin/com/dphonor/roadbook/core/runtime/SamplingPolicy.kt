package com.dphonor.roadbook.core.runtime

/**
 * 后端采样模式（Wave 2）。
 *
 * 只描述「采集节奏」，不涉及 UI：
 *  - [ACTIVE] 正常采集（连接/扫描保持常开）；
 *  - [SPARSE] 息屏且未直连时稀疏扫描，降低后台功耗；
 *  - [PAUSED] 停采（临时下车 / 手动停采 / 充电停采）。
 */
enum class SamplingMode { ACTIVE, SPARSE, PAUSED }

/**
 * 采样决策输入。
 *
 * @param tempAway 临时下车暂停窗口内（AutomationSettings.pausedUntil）
 * @param manualPaused 手动停采开关
 * @param charging 当前是否充电
 * @param chargingPause 充电停采开关
 * @param screenOn 屏幕是否点亮（PowerManager.isInteractive）
 * @param connected BLE 是否已直连（BleState.Ready）
 */
data class SamplingInput(
    val tempAway: Boolean,
    val manualPaused: Boolean,
    val charging: Boolean,
    val chargingPause: Boolean,
    val screenOn: Boolean,
    val connected: Boolean,
)

/** 一次采样决策：模式 + 中文原因（PAUSED 时用于状态展示）。 */
data class SamplingDecision(val mode: SamplingMode, val reason: String)

/**
 * 按固定优先级给出采样决策：
 *  1. 临时下车 → 停采
 *  2. 手动停采 → 停采
 *  3. 充电 + 充电停采开关 → 停采
 *  4. 息屏且未直连 → 稀疏扫描
 *  5. 其余 → 正常采集
 *
 * 纯逻辑：不读 prefs、不碰控制器，便于单测与在 500ms tick 内复用。
 */
object SamplingPolicy {

    fun decide(input: SamplingInput): SamplingDecision = when {
        input.tempAway -> SamplingDecision(SamplingMode.PAUSED, "临时下车")
        input.manualPaused -> SamplingDecision(SamplingMode.PAUSED, "手动停采")
        input.charging && input.chargingPause -> SamplingDecision(SamplingMode.PAUSED, "充电停采")
        !input.screenOn && !input.connected -> SamplingDecision(SamplingMode.SPARSE, "息屏稀疏扫描")
        else -> SamplingDecision(SamplingMode.ACTIVE, "")
    }
}

/** 文件级入口，等价于 [SamplingPolicy.decide]。 */
fun decide(input: SamplingInput): SamplingDecision = SamplingPolicy.decide(input)
