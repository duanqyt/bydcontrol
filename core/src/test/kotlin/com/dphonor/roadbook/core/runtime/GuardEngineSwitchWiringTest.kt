package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import com.dphonor.roadbook.core.runtime.presence.PresenceFusion
import org.junit.Before
import org.junit.Test
import kotlin.test.assertEquals

/**
 * 收敛冲刺验收：「UI 写开关 → 引擎读到」。
 *
 * UI 层（AutomationSettings）与判定层（GuardEngine）共享同一组键
 * [GuardEngine.SwitchKeys] 与同一 prefs("guard")。本测试模拟同一路径：
 * 按 SwitchKeys 写入（等价于 UI 打开走近解锁），GuardEngine 从同一 store
 * 读开关并跑 tick，应产出 UNLOCK 决策。
 */
class GuardEngineSwitchWiringTest {

    private val t0 = 1_764_000_000_000L

    @Before
    fun setUp() {
        PresenceFusion.resetState()
    }

    /** 构造一份「已下电、P 挡、静止、门关窗关、已锁」的干净车况。 */
    private fun cleanVehicle(): VehicleSnapshot {
        val doors = Door.entries.associateWith { Field(false, Source.CLOUD, t0) }
        val windows = Window.entries.associateWith { Field(false, Source.CLOUD, t0) }
        return VehicleSnapshot(
            locked = Field(true, Source.CLOUD, t0),
            doorsOpen = doors,
            windowsOpen = windows,
            speedKph = Field(0, Source.CLOUD, t0),
            gear = Field(Gear.P, Source.CLOUD, t0),
            observedAt = t0,
        )
    }

    @Test
    fun uiWriteViaSwitchKeys_engineReadsAndProducesUnlock() {
        val store = InMemoryKeyValueStore()
        // UI 路径：AutomationSettings.setSwitch(AUTO_UNLOCK, true) 最终调用
        // SwitchKeys.write(store, switches.copy(autoUnlock = true))。
        GuardEngine.SwitchKeys.write(store, GuardEngine.Switches().copy(autoUnlock = true))
        // 引擎路径：BydControlService 用同一 prefs 构造 GuardEngine。
        val eng = GuardEngine(store)
        // 信号强（-50 ≥ enter -72），滞回 1.6s 满，车况干净 → 应产出 UNLOCK。
        eng.tick(t0, -50, cleanVehicle())
        val tick = eng.tick(t0 + 1_600, -50, cleanVehicle())
        assertEquals(GuardEngine.Decision.UNLOCK, tick.decision)
    }

    @Test
    fun uiWritesOff_engineStaysNone() {
        val store = InMemoryKeyValueStore()
        // 开关默认 OFF（安全铁律）：写默认值（等价首次安装）→ 引擎不动。
        GuardEngine.SwitchKeys.write(store, GuardEngine.Switches())
        val eng = GuardEngine(store)
        eng.tick(t0, -50, cleanVehicle())
        val tick = eng.tick(t0 + 1_600, -50, cleanVehicle())
        assertEquals(GuardEngine.Decision.NONE, tick.decision)
    }
}
