package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** LockReview 锁车复核三态契约单测（阶段 3）。 */
class LockReviewTest {

    private fun snapshot(
        locked: Boolean? = null,
        power: PowerState? = null,
        observedAt: Long = 0L,
        windowsOpen: Map<Window, Field<Boolean>> = Window.entries.associateWith { Field() },
        doorsOpen: Map<Door, Field<Boolean>> = Door.entries.associateWith { Field() },
        trunkOpen: Boolean? = null,
        skylightOpen: Boolean? = null,
        acOn: Boolean? = null,
    ) = VehicleSnapshot(
        locked = Field(locked, Source.CLOUD, observedAt),
        power = Field(power, Source.CLOUD, observedAt),
        windowsOpen = windowsOpen.mapValues { (_, f) -> Field(f.value, Source.CLOUD, observedAt) },
        doorsOpen = doorsOpen.mapValues { (_, f) -> Field(f.value, Source.CLOUD, observedAt) },
        trunkOpen = Field(trunkOpen, Source.CLOUD, observedAt),
        skylightOpen = Field(skylightOpen, Source.CLOUD, observedAt),
        ac = Field(com.dphonor.roadbook.core.model.AcState(on = acOn), Source.CLOUD, observedAt),
        observedAt = observedAt,
        stale = false,
    )

    @Test
    fun confirmedLockedOff() {
        val now = System.currentTimeMillis()
        val r = LockReview.review(
            LockReview.Action.LOCK,
            snapshot(locked = true, power = PowerState.OFF, observedAt = now),
            actionAt = now - 1_000,
            now = now,
        )
        assertTrue(r.confirmed)
        assertEquals(LockReview.LABEL_LOCKED_OFF, r.label)
    }

    @Test
    fun confirmedLockedStillPowered() {
        val now = System.currentTimeMillis()
        val r = LockReview.review(
            LockReview.Action.LOCK,
            snapshot(locked = true, power = PowerState.READY, observedAt = now),
            actionAt = now - 1_000,
            now = now,
        )
        assertTrue(r.confirmed)
        assertEquals(LockReview.LABEL_LOCKED_POWERED, r.label)
    }

    @Test
    fun staleSnapshotBeforeAction_unconfirmed() {
        val actionAt = 10_000L
        // 车况样本时间早于动作时刻：拒绝旧缓存报成功
        val r = LockReview.review(
            LockReview.Action.LOCK,
            snapshot(locked = true, power = PowerState.OFF, observedAt = actionAt - 5_000),
            actionAt = actionAt,
            now = actionAt,
        )
        assertTrue(r.unconfirmed)
        assertEquals(LockReview.LABEL_LOCK_UNCONFIRMED, r.label)
    }

    @Test
    fun nullSnapshot_unconfirmed() {
        val r = LockReview.review(LockReview.Action.LOCK, null, actionAt = 1L, now = 2L)
        assertTrue(r.unconfirmed)
        assertEquals(LockReview.LABEL_LOCK_UNCONFIRMED, r.label)
    }

    @Test
    fun expiredSnapshot_unconfirmed() {
        val actionAt = 1_000L
        val now = actionAt + 60_000L
        val r = LockReview.review(
            LockReview.Action.LOCK,
            snapshot(locked = true, power = PowerState.OFF, observedAt = now - 59_000),
            actionAt = actionAt,
            now = now,
        )
        assertTrue(r.unconfirmed)
        assertEquals(LockReview.LABEL_LOCK_UNCONFIRMED, r.label)
    }

    @Test
    fun contradicted_lockNotAchieved() {
        val now = System.currentTimeMillis()
        val r = LockReview.review(
            LockReview.Action.LOCK,
            snapshot(locked = false, power = PowerState.OFF, observedAt = now),
            actionAt = now - 1_000,
            now = now,
        )
        // 车况明确显示未锁车：不宣称成功，且必须给出明确的失败文案。
        assertFalse(r.confirmed)
        assertTrue(r.contradicted)
        assertEquals(LockReview.LABEL_LOCK_CONTRADICTED, r.label)
    }

    @Test
    fun confirmedUnlockedOff() {
        val now = System.currentTimeMillis()
        val r = LockReview.review(
            LockReview.Action.UNLOCK,
            snapshot(locked = false, power = PowerState.OFF, observedAt = now),
            actionAt = now - 1_000,
            now = now,
        )
        assertTrue(r.confirmed)
        assertEquals(LockReview.LABEL_UNLOCKED_OFF, r.label)
    }
}
