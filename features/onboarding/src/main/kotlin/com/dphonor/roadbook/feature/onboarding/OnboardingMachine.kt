package com.dphonor.roadbook.feature.onboarding

import android.content.Context
import android.content.SharedPreferences

/**
 * Onboarding 状态机 + 首启检测（ROADMAP F11）。
 *
 * 5 步流程（FEATURE-PARITY「首次使用/异常态」行 + 任务口径）：
 *  1. WELCOME — 欢迎页；
 *  2. PERMISSIONS — 权限引导（BLE 扫描/连接、定位、通知）；
 *  3. QR_AUTH — 扫码授权（入口提示，扫码流程走既有账户页链路）；
 *  4. AUTOMATION — 自动化开关说明（默认全关 + 行车中零自动的语义）；
 *  5. DONE — 完成（写 onboarded 标记）。
 *
 * 首启检测：prefs("onboarding") 的 `onboarded` 标记（默认 false）。
 * MainActivity 接线归 app 模块（不归本 agent），本轮提供 [shouldShow] /
 * [markDone] 纯逻辑 + [OnboardingActivity] 独立入口；MainActivity 入口接线
 * 只留 TODO（见 docs/HANDOFF 或报告）。
 *
 * 状态机纯逻辑（[OnboardingMachine]）可脱离 Android 单测：
 *  next() 只能顺序前进；skip() 允许跳过 PERMISSIONS/AUTOMATION（扫码授权不可跳过，
 *  但允许用户延后——DONE 步不强制 key 存在，标记完成即可，与「异常态可见」口径一致）。
 */
object OnboardingPrefs {

    const val PREFS_NAME = "onboarding"
    const val KEY_ONBOARDED = "onboarded"
    const val ONBOARDED_DEFAULT = false

    fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 是否已 onboarded（默认 false → 首启应展示）。 */
    fun isOnboarded(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ONBOARDED, ONBOARDED_DEFAULT)

    /** 写完成标记。 */
    fun markOnboarded(context: Context) {
        prefs(context).edit().putBoolean(KEY_ONBOARDED, true).apply()
    }

    /** 重置（测试/调试用）。 */
    fun reset(context: Context) {
        prefs(context).edit().putBoolean(KEY_ONBOARDED, ONBOARDED_DEFAULT).apply()
    }
}

/** 5 步流程枚举（顺序即流程）。 */
enum class OnboardingStep {
    WELCOME,
    PERMISSIONS,
    QR_AUTH,
    AUTOMATION,
    DONE,
}

/**
 * 步骤状态机（纯逻辑）。
 *  - [next]：顺序前进，DONE 之后停留；
 *  - [skip]：仅 PERMISSIONS / AUTOMATION 可跳过（扫码授权可延后，不强制）；
 *  - [canSkip] / [progress]：UI 进度条与跳过按钮可见性。
 */
class OnboardingMachine(
    start: OnboardingStep = OnboardingStep.WELCOME,
) {
    var step: OnboardingStep = start
        private set

    /** 顺序前进到下一步；DONE 为终态。 */
    fun next(): OnboardingStep {
        val order = OnboardingStep.entries
        val idx = order.indexOf(step)
        step = order.getOrNull(idx + 1) ?: OnboardingStep.DONE
        return step
    }

    /** 跳过当前步（只有 [OnboardingStep.PERMISSIONS] / [OnboardingStep.AUTOMATION] 允许）。 */
    fun skip(): Boolean {
        if (!canSkip()) return false
        return next() != null
    }

    /** 当前步是否可跳过。 */
    fun canSkip(): Boolean = step == OnboardingStep.PERMISSIONS || step == OnboardingStep.AUTOMATION

    /** 是否完成（到达 DONE）。 */
    fun isDone(): Boolean = step == OnboardingStep.DONE

    /** 进度（0~1），用于进度条。 */
    fun progress(): Float =
        (OnboardingStep.entries.indexOf(step) + 1f) / OnboardingStep.entries.size
}
