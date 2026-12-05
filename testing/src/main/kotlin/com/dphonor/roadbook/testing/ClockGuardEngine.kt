package com.dphonor.roadbook.testing

import com.dphonor.roadbook.core.runtime.GuardEngine
import com.dphonor.roadbook.core.runtime.InMemoryKeyValueStore
import com.dphonor.roadbook.core.runtime.KeyValueStore
import com.dphonor.roadbook.core.runtime.presence.MotionTracker
import com.dphonor.roadbook.core.runtime.presence.PresenceFusion

/**
 * 可注入确定性时间与时序脚本（sequence）的 GuardEngine 测试驱动。
 *
 * 目的（F9 自动化回归矩阵）：
 *  - GuardEngine.tick 自带 `now` 参数，本驱动把「时钟推进 + 500ms 节拍 tick」收拢成
 *    一个确定性循环，测试只声明「要跑多少拍 / 每拍喂什么」，不再手写 `at += 500`；
 *  - 所有自动回归用例共用同一节拍与净化链推进方式，保证场景矩阵可逐行对照；
 *  - 「杀进程恢复」等重建语义用同一份 [KeyValueStore]（对应服务重启后 prefs 不丢、
 *    内存判定状态全丢）配新实例复现；
 *  - [MotionTracker] 支持注入（离场证据 departure latch 需要 2 个运动事件才置位，
 *    默认实例的节拍喂入即可满足，但显式持有便于诊断）。
 *
 * 全局单例提示：PresenceFusion/PresenceState 是 core 内的进程级单例，测试前调用
 * [resetSingletons]（构造时自动调用一次），避免用例间串扰。
 */
class ClockGuardEngine(
    /** 同一份数据（guard prefs 的内存替身），跨实例共享可模拟进程重启。 */
    val store: KeyValueStore = InMemoryKeyValueStore(),
    /** 确定时钟起点（ms）。 */
    startAtMillis: Long = FakeClock.DEFAULT_START_AT_MILLIS,
    /** 运动事件追踪器（离场证据来源；与引擎实例绑定）。 */
    val motionTracker: MotionTracker = MotionTracker(),
) {

    /** 当前时刻（ms），由 [advanceTicks] 推进；测试可在 reset 后直接 set 校准（读快照口径）。 */
    var now: Long = startAtMillis
        internal set

    /** 引擎本体；每次 [recreate] 替换为新实例（同 [store] + 同 [motionTracker]）。 */
    var engine: GuardEngine = newEngine()
        private set

    /** 构造期自动复位 core 全局单例，保证每个用例独立。 */
    init {
        resetSingletons()
        rebindPresenceState()
    }

    /** 写开关（等价设置页写 guard prefs；实例重建后开关从 [store] 读回）。 */
    fun setSwitch(key: String, on: Boolean) {
        engine.setSwitch(key, on)
    }

    /**
     * 按固定 500ms 节拍连续 tick [ticks] 次，每次喂入相同的 [rssi] / [snapshot] / [env]。
     * 返回全部判定结果（含中间拍），供「过程中从未出现动作」类断言使用。
     */
    fun runTicks(
        ticks: Int,
        rssi: Int,
        snapshot: com.dphonor.roadbook.core.model.VehicleSnapshot?,
        env: GuardEngine.Env = GuardEngine.Env(),
    ): List<GuardEngine.Tick> {
        require(ticks >= 0) { "ticks must be >= 0, was $ticks" }
        val out = ArrayList<GuardEngine.Tick>(ticks)
        repeat(ticks) {
            now += TICK_MS
            out += engine.tick(now, rssi, snapshot, env)
        }
        return out
    }

    /** 推进时间但不 tick（模拟服务停摆/断采窗口），下次 runTicks 从新时刻开始。 */
    fun advanceTime(deltaMillis: Long) {
        require(deltaMillis >= 0) { "deltaMillis must be >= 0, was $deltaMillis" }
        now += deltaMillis
    }

    /**
     * 模拟杀进程后服务重启：新 [GuardEngine] 实例 + 同一份 [store]
     * （持久化的开关/阈值存活，内存判定状态如滞回/复核计数/布防全部丢失）。
     */
    fun recreate() {
        engine = newEngine()
    }

    /** 复位 core 全局单例（PresenceFusion/PresenceState 在测试间共享）。 */
    fun resetSingletons() {
        PresenceFusion.resetState()
        PresenceFusion.clear(store)
        com.dphonor.roadbook.core.runtime.presence.RssiBus.clear()
    }

    /**
     * 对齐 core PresenceStateTest 的初始化口径：重新绑定干净的 PresenceState 存储并
     * 设阈值 -72/-82。由于 PresenceState 是全局单例且无法通过公共 API 清空
     * 「车内留人/手动锁车」补救状态，测试用干净 store 重新 bind 等价于软复位。
     */
    fun rebindPresenceState() {
        com.dphonor.roadbook.core.runtime.presence.PresenceState.bind(store)
        com.dphonor.roadbook.core.runtime.presence.PresenceState.setThresholds(
            GuardEngine.DEFAULT_ENTER_DB,
            GuardEngine.DEFAULT_LEAVE_DB,
        )
    }

    private fun newEngine(): GuardEngine = GuardEngine(
        store = store,
        motionTracker = motionTracker,
    )

    companion object {
        /** 与 qinl GuardService / BydControlService 相同的判定节拍。 */
        const val TICK_MS = 500L
    }
}
