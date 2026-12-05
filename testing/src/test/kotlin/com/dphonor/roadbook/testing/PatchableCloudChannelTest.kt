package com.dphonor.roadbook.testing

import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.model.VehicleField
import com.dphonor.roadbook.core.model.VehiclePatch
import com.dphonor.roadbook.core.protocol.CloudState
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F9 fake 自检：[PatchableCloudChannel] 的补丁注入 / 结果注入语义与契约一致。
 * （保持 testing 模块「fake 也要有最小自检」的基建惯例，见 TestingToolsTest。）
 */
class PatchableCloudChannelTest {

    @Test
    fun defaultPatch_empty_andFetchAlwaysSucceeds() = runTest {
        val fake = PatchableCloudChannel()
        val patch = fake.fetchSnapshot().getOrThrow()
        assertTrue("默认补丁应为空", patch.fields.isEmpty())
        assertEquals(1, fake.fetchCount)
    }

    @Test
    fun patch_slotIsMutable_betweenFetches() = runTest {
        val fake = PatchableCloudChannel()
        val locked = fake.fetchSnapshot().getOrThrow()
        assertTrue(locked.fields.isEmpty())

        fake.patch(
            VehiclePatch(
                fields = mapOf(VehicleField.LOCKED to com.dphonor.roadbook.core.model.Field(true)),
                sampleAt = FakeClock.DEFAULT_START_AT_MILLIS,
            ),
        )
        val updated = fake.fetchSnapshot().getOrThrow()
        assertEquals(
            "补丁槽位应即时生效",
            true,
            (updated.fields[VehicleField.LOCKED] as? com.dphonor.roadbook.core.model.Field<Boolean>)?.value,
        )
        assertEquals(2, fake.fetchCount)
    }

    @Test
    fun patchFromSnapshot_carriesLockedGearSpeedCharging() = runTest {
        val fake = PatchableCloudChannel()
        val snap = TestData.snapshot(at = FakeClock.DEFAULT_START_AT_MILLIS)
        fake.patchFromSnapshot(snap, sampleAt = FakeClock.DEFAULT_START_AT_MILLIS)
        val patch = fake.fetchSnapshot().getOrThrow()
        assertEquals(
            VehicleField.LOCKED,
            patch.fields.keys.first(),
        )
        assertTrue(patch.sampleAt > 0L)
        // gear/speed/charging 也应被搬运（snapshot 基底里有值）。
        assertTrue(patch.fields.containsKey(VehicleField.GEAR))
        assertTrue(patch.fields.containsKey(VehicleField.SPEED))
        assertTrue(patch.fields.containsKey(VehicleField.CHARGING))
    }

    @Test
    fun execute_modes_recordRequests() = runTest {
        val success = PatchableCloudChannel(mode = PatchableCloudChannel.Mode.SUCCESS)
        success.login()
        val req = TestData.commandRequest(action = ActionId.LOCK)
        val confirmed = success.execute(req)
        assertTrue(confirmed is com.dphonor.roadbook.core.domain.CommandResult.Confirmed)
        assertEquals(listOf(req), success.sent)

        val rejected = PatchableCloudChannel(mode = PatchableCloudChannel.Mode.REJECT)
        rejected.login()
        val failed = rejected.execute(req)
        assertTrue(failed is com.dphonor.roadbook.core.domain.CommandResult.Failed)
        assertFalse((failed as com.dphonor.roadbook.core.domain.CommandResult.Failed).retryable)
    }

    @Test
    fun state_transitions_loggedOutToReadyOnLogin() = runTest {
        val fake = PatchableCloudChannel()
        assertEquals(CloudState.LoggedOut, fake.state.value)
        fake.login()
        assertEquals(CloudState.Ready, fake.state.value)
    }
}
