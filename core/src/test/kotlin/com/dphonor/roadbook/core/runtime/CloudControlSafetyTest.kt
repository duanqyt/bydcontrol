package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CloudControlSafety 单测（改编自 qinl CloudControlSafetyTest.kt 与 CloudControlSafetyV45Test.kt）。
 * 适配：原 VehicleStatus 三态字段，这里用 VehicleSnapshot Field；speedKph 为整型 km/h。
 */
class CloudControlSafetyTest {

    private val now = 1_700_000_000_000L

    private val allActions = listOf(
        "云解锁", "云锁车", "云关窗", "云透气", "云开后备箱", "云关后备箱",
        "云闪灯", "云寻车", "云启动", "云熄火", "云开空调", "云关空调",
    )

    private fun status(
        ageMs: Long = 1_000L,
        locked: Boolean = false,
        speed: Int = 0,
        speedKnown: Boolean = true,
        gear: Gear = Gear.P,
        gearKnown: Boolean = true,
        poweredOn: Boolean = false,
        doorOpen: Boolean = false,
        hoodOpen: Boolean = false,
        trunkOpen: Boolean = false,
        charging: Boolean = false,
        acOn: Boolean = false,
    ): VehicleSnapshot {
        val at = now - ageMs
        val doorField = if (doorOpen) Field(true, Source.CLOUD, at) else Field(false, Source.CLOUD, at)
        val hoodField = if (hoodOpen) Field(true, Source.CLOUD, at) else Field(false, Source.CLOUD, at)
        val trunkField = if (trunkOpen) Field(true, Source.CLOUD, at) else Field(false, Source.CLOUD, at)
        val winField = Field(false, Source.CLOUD, at)
        return VehicleSnapshot(
            locked = Field(locked, Source.CLOUD, at),
            power = Field(if (poweredOn) PowerState.ON else PowerState.OFF, Source.CLOUD, at),
            gear = if (gearKnown) Field(gear, Source.CLOUD, at) else Field(),
            speedKph = if (speedKnown) Field(speed, Source.CLOUD, at) else Field(),
            charging = Field(charging, Source.CLOUD, at),
            ac = Field(com.dphonor.roadbook.core.model.AcState(on = acOn), Source.CLOUD, at),
            doorsOpen = mapOf(
                Door.FL to doorField, Door.FR to doorField,
                Door.RL to doorField, Door.RR to doorField,
                Door.HOOD to hoodField,
            ),
            windowsOpen = Window.entries.associateWith { winField },
            trunkOpen = trunkField,
            observedAt = at,
        )
    }

    private fun allowed(action: String, s: VehicleSnapshot, outside: Boolean = true): Boolean =
        CloudControlSafety.check(action, s, now, outside).allowed

    @Test
    fun noStatus_allowsManualLockSwitch_butBlocksDangerousActions() {
        assertTrue(CloudControlSafety.check("云解锁", null, now, false).allowed)
        assertTrue(CloudControlSafety.check("云锁车", null, now, false).allowed)
        assertFalse(CloudControlSafety.check("云关窗", null, now, false).allowed)
        assertFalse(CloudControlSafety.check("云熄火", null, now, false).allowed)
    }

    @Test
    fun staleStatus_allowsManualUnlock() {
        val s = status(ageMs = 180_000L, locked = true)
        assertTrue(CloudControlSafety.check("云解锁", s, now, false).allowed)
    }

    @Test
    fun moving_blocksCloudLock() {
        assertFalse(
            CloudControlSafety.check("云锁车", status(speed = 3), now, false).allowed,
        )
    }

    @Test
    fun gearD_speedZero_allowsManualCloudUnlock_butBlocksWindow() {
        val s = status(locked = true, speed = 0, gear = Gear.D, gearKnown = true)
        assertTrue(CloudControlSafety.check("云解锁", s, now, false).allowed)
        assertFalse(CloudControlSafety.check("云关窗", s, now, false).allowed)
    }

    @Test
    fun alreadyLocked_stillAllowsManualRelock() {
        assertTrue(
            CloudControlSafety.check("云锁车", status(locked = true), now, false).allowed,
        )
    }

    @Test
    fun doorOpen_blocksCloudLock() {
        assertFalse(
            CloudControlSafety.check("云锁车", status(locked = false, doorOpen = true), now, false).allowed,
        )
    }

    @Test
    fun hoodOpen_blocksCloudLock() {
        assertFalse(
            CloudControlSafety.check("云锁车", status(locked = false, hoodOpen = true), now, false).allowed,
        )
    }

    @Test
    fun trunkOpen_blocksCloudLock() {
        assertFalse(
            CloudControlSafety.check("云锁车", status(locked = false, trunkOpen = true), now, false).allowed,
        )
    }

    @Test
    fun cloudPowerOff_requiresLockConfirmed() {
        assertFalse(
            CloudControlSafety.check("云熄火", status(locked = false, poweredOn = true), now, true).allowed,
        )
    }

    @Test
    fun cloudPowerOff_pPlusZero_allows() {
        val s = status(locked = true, poweredOn = true)
        // 电源态已知 + P + 0 + 5s 内
        assertTrue(
            CloudControlSafety.check("云熄火", s, now, false).allowed,
        )
    }

    @Test
    fun cloudPowerOff_gearUnknownOutside_speedZero_allows() {
        val s = status(
            ageMs = 20_000L,
            locked = true,
            poweredOn = true,
            speed = 0,
            gearKnown = false,
        )
        assertTrue(
            CloudControlSafety.check("云熄火", s, now, true).allowed,
        )
    }

    @Test
    fun cloudWindows_doorOpen_blocks() {
        assertFalse(
            CloudControlSafety.check("云关窗", status(doorOpen = true), now, false).allowed,
        )
    }

    @Test
    fun nullStatus_onlyManualLockSwitchAllowed() {
        allActions.forEach { action ->
            val expected = action == "云解锁" || action == "云锁车"
            assertTrue(
                "$action 应${if (expected) "放行" else "拦截"}",
                CloudControlSafety.check(action, null, now, false).allowed == expected,
            )
        }
    }

    @Test
    fun movingBlocksEveryAction() {
        allActions.forEach { action ->
            assertFalse("$action 在行驶中必须拦截", allowed(action, status(speed = 3)))
        }
    }

    @Test
    fun nonPBlocksNonManualActions() {
        val s = status(gear = Gear.D)
        assertTrue(allowed("云解锁", s))
        assertTrue(allowed("云锁车", s))
        listOf("云关窗", "云透气", "云开后备箱", "云闪灯", "云寻车", "云启动", "云开空调")
            .forEach { action ->
                assertFalse("$action 在 D 挡必须拦截", allowed(action, s))
            }
    }

    @Test
    fun freshParkedStatus_opensComfortAndTrunkActions() {
        assertTrue(allowed("云关窗", status()))
        assertTrue(allowed("云透气", status()))
        assertTrue(allowed("云开后备箱", status()))
        assertTrue(allowed("云关后备箱", status(trunkOpen = true)))
        assertTrue(allowed("云闪灯", status()))
        assertTrue(allowed("云寻车", status()))
        assertTrue(allowed("云启动", status(poweredOn = false)))
        assertTrue(allowed("云开空调", status(acOn = false)))
        assertTrue(allowed("云关空调", status(acOn = true)))
    }

    @Test
    fun startBlockedWhileCharging() {
        assertFalse(allowed("云启动", status(charging = true)))
    }

    @Test
    fun startBlockedWhenAlreadyPowered() {
        assertFalse(allowed("云启动", status(poweredOn = true)))
    }

    @Test
    fun trunkOpenBlockedWhenAlreadyOpen() {
        assertFalse(allowed("云开后备箱", status(trunkOpen = true)))
    }

    @Test
    fun trunkCloseBlockedWhenAlreadyClosed() {
        assertFalse(allowed("云关后备箱", status(trunkOpen = false)))
    }

    @Test
    fun acRepeatedActionBlocked() {
        assertFalse(allowed("云开空调", status(acOn = true)))
        assertFalse(allowed("云关空调", status(acOn = false)))
    }

    @Test
    fun ventAllowedEvenWhenWindowsClosed() {
        assertTrue(allowed("云透气", status()))
    }

    @Test
    fun flameoutRequiresLockAndPoweredOn() {
        assertFalse(allowed("云熄火", status(locked = false, poweredOn = true)))
        assertTrue(allowed("云熄火", status(locked = true, poweredOn = true)))
    }

    @Test
    fun staleStatusBlocksNonManualActions() {
        val s = status(ageMs = 180_000L)
        listOf("云关窗", "云透气", "云开后备箱", "云闪灯", "云开空调").forEach { action ->
            assertFalse("$action 车况过期必须拦截", allowed(action, s))
        }
        assertTrue(allowed("云解锁", s))
        assertTrue(allowed("云锁车", s))
    }

    @Test
    fun unknownAction_isBlocked() {
        assertFalse(CloudControlSafety.check("云未知动作", status(), now, false).allowed)
    }
}
