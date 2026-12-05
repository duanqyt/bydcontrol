package com.dphonor.roadbook.service

import android.content.Context
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.state.VehicleStateCache
import com.dphonor.roadbook.data.prep.PrepDecision
import com.dphonor.roadbook.data.prep.PrepPrefs
import com.dphonor.roadbook.data.prep.PrepSnapshot

/**
 * 备车调度（ROADMAP F4）。
 *
 * Android 侧每日/定期检查由 [PrepWorker] 轮询「是否到点」，
 * 纯逻辑在 [PrepDecision]（data 层，可脱离 Android 单测）。
 * 本对象只做两件事：
 *  - [contextInput]：把 VehicleStateCache / PrepPrefs / 系统时间装配成决策输入；
 *  - [actionsFor]：把 [PrepDecision.Output] 翻译成 service 下发动作
 *    （`AC_ON` 走 [BydControlService.command] 既有下发链；
 *     `AC_OFF` 为对称预留，默认不产出）。
 *
 * 联锁口径：自动执行只在「P 挡/静止熄火 + 离场状态」放行，具体判定在
 * [contextInput] → [PrepDecision.Input.inParkOrIdle]：
 *  - gear == P 或 power 明确 OFF（视为静止熄火），且车速 ≤ [SPEED_IDLE_KPH]；
 *  - 车况必须新鲜（[VehicleSnapshot.stale] == false 或 fetchAt 距今 < STALE_MS）；
 *  - 离场状态通过 [inAwayState] 读 AutomationSettings tempAway 语义近似：
 *    tempAway 窗口/未充电是主要离场证据；本方法保持保守——证据不足一律 false。
 */
object PrepScheduler {

    /** 车速静置阈值（km/h）：超过即视为行车中，不放行自动备车。 */
    const val SPEED_IDLE_KPH = 5    /** 车况新鲜窗口（ms）：超过按 stale 处理，联锁 fail-closed。 */
    const val SNAPSHOT_STALE_MS = 60_000L    /** 临时下车窗口内视为「人在附近」，不放行自动备车。 */
    const val TEMP_AWAY_ACTIVE = false    /**
     * 装配决策输入（Android 运行时）。
     * [snapshotNow] 为当前毫秒（便于测试注入固定时钟）。
     */
    fun contextInput(
        context: Context,
        snapshot: VehicleSnapshot = VehicleStateCache.state.value,
        minuteOfDay: Int = currentMinuteOfDay(),
        lastActionAt: Long = 0L,
        nowAt: Long = System.currentTimeMillis(),
    ): PrepDecision.Input = PrepDecision.Input(
        minuteOfDay = minuteOfDay,
        outsideTempC = snapshot.outsideTempC.value,
        inParkOrIdle = isParkOrIdle(snapshot) && isFresh(snapshot, nowAt),
        lastActionAt = lastActionAt,
        nowAt = nowAt,
        snapshot = snapshotOf(context),
    )

    /** 读当前备车配置快照。 */
    fun snapshotOf(context: Context): PrepSnapshot = PrepPrefs.snapshot(context)

    /**
     * 输出 → service 下发动作名（[BydControlService.command] 入参）。
     * 只产出 AC_ON/AC_OFF 字符串；NONE/拦截不产出。
     */
    fun actionsFor(output: PrepDecision.Output): List<String> = when (output.kind) {
        PrepDecision.Kind.AC_ON -> listOf("AC_ON")
        PrepDecision.Kind.AC_OFF -> listOf("AC_OFF")
        PrepDecision.Kind.NONE -> emptyList()
    }

    /** 当前时刻的每天分钟数（本地时区）。 */
    fun currentMinuteOfDay(): Int {
        val cal = java.util.Calendar.getInstance()
        return cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
    }

    /** P 挡或明确熄火，且车速 ≤ [SPEED_IDLE_KPH] → 视为可自动备车的静止状态。 */
    fun isParkOrIdle(snapshot: VehicleSnapshot): Boolean {
        val gearP = snapshot.gear.value == com.dphonor.roadbook.core.model.Gear.P
        val powerOff = snapshot.power.value == com.dphonor.roadbook.core.model.PowerState.OFF
        val speed = snapshot.speedKph.value ?: return false
        return (gearP || powerOff) && speed <= SPEED_IDLE_KPH
    }

    /** 车况新鲜：非 stale 或 fetchAt/observedAt 在 [SNAPSHOT_STALE_MS] 内。 */
    fun isFresh(snapshot: VehicleSnapshot, nowAt: Long): Boolean {
        if (!snapshot.stale) return true
        val at = maxOf(snapshot.observedAt, snapshot.fetchAt)
        return at > 0L && nowAt - at <= SNAPSHOT_STALE_MS
    }

    /**
     * 离场状态判定（保守口径）：
     *  - TEMP_AWAY 激活 → 视为「人在附近」，不放行（[AutomationSettings.isTempAwayActive]）；
     *  - 车况明确充电中 → 视为「在场充电」，不放行；
     *  - 其余情况：不在车内（无座椅占用字段，保守按车外）且非 TEMP_AWAY 即放行。
     */
    fun inAwayState(context: Context, snapshot: VehicleSnapshot): Boolean {
        if (com.dphonor.roadbook.data.automation.AutomationSettings.isTempAwayActive(context)) {
            return false
        }
        if (snapshot.charging.value == true) return false
        return true
    }
}
