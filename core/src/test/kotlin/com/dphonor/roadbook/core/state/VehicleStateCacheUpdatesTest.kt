package com.dphonor.roadbook.core.state

import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleField
import com.dphonor.roadbook.core.model.VehiclePatch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 控制反馈提速（2026-12-05）：VehicleStateCache.updates 变更流契约单测。
 *
 * 首页 UI collectAsStateWithLifecycle 订阅该流：推送帧到达 → applyVehicleStatus
 * 实际落盘 → 版本号更新 → UI 立即重组（不再等下一轮轮询回调才渲染）。
 */
class VehicleStateCacheUpdatesTest {

    /** 空帧桩：所有槽位显式 null（该接口的非 optional 集合槽必须提供）。 */
    private class EmptyStatus : VehicleStateCache.VehicleStatusFields {
        override val doorOpenMap =
            mapOf(
                VehicleStateCache.VehicleStatusFields.DoorSlot.FL to null,
                VehicleStateCache.VehicleStatusFields.DoorSlot.FR to null,
                VehicleStateCache.VehicleStatusFields.DoorSlot.RL to null,
                VehicleStateCache.VehicleStatusFields.DoorSlot.RR to null,
                VehicleStateCache.VehicleStatusFields.DoorSlot.HOOD to null,
                VehicleStateCache.VehicleStatusFields.DoorSlot.TRUNK to null,
            )

        override val windowOpenMap =
            mapOf(
                VehicleStateCache.VehicleStatusFields.WindowSlot.FL to null,
                VehicleStateCache.VehicleStatusFields.WindowSlot.FR to null,
                VehicleStateCache.VehicleStatusFields.WindowSlot.RL to null,
                VehicleStateCache.VehicleStatusFields.WindowSlot.RR to null,
                VehicleStateCache.VehicleStatusFields.WindowSlot.SUNROOF to null,
            )

        override val tireKpaList = listOf<Int?>(null, null, null, null)
    }

    /** 锁态帧桩：只写 locked（模拟 0x32 推送帧路径）。 */
    private class LockStatus(locked: Boolean) : VehicleStateCache.VehicleStatusFields {
        private val lockedValue = locked
        override val locked: Boolean? get() = lockedValue
        override val source = Source.BLE
        override val doorOpenMap = EmptyStatus().doorOpenMap
        override val windowOpenMap = EmptyStatus().windowOpenMap
        override val tireKpaList = EmptyStatus().tireKpaList
    }

    @Before
    fun resetCache() = VehicleStateCache.resetForTest()

    @Test
    fun initialVersion_isZero() {
        assertEquals(0L, VehicleStateCache.updates.value)
    }

    @Test
    fun firstWrite_versionStartsAtOne() {
        VehicleStateCache.applyVehicleStatus(LockStatus(locked = true))
        assertEquals(1L, VehicleStateCache.updates.value)
    }

    @Test
    fun replay_latestVersion_onNewSubscriber() = runTest {
        VehicleStateCache.applyVehicleStatus(LockStatus(locked = true))
        VehicleStateCache.applyVehicleStatus(LockStatus(locked = false))
        VehicleStateCache.applyVehicleStatus(LockStatus(locked = true))
        // StateFlow 语义 = 首次订阅 replay 最新一版。
        assertEquals(3L, VehicleStateCache.updates.first())
    }

    @Test
    fun emptyFrame_doesNotBumpVersion() {
        VehicleStateCache.applyVehicleStatus(EmptyStatus())
        // 空帧保护：无业务字段写入 → 不 bump（版本保持 0，UI 不无效重组）。
        assertEquals(0L, VehicleStateCache.updates.value)
    }

    @Test
    fun eachWrite_emitsMonotonicVersion_uiCanCollect() = runTest {
        val received = mutableListOf<Long>()
        // UnconfinedTestDispatcher：订阅立即激活（等同 UI collectAsStateWithLifecycle
        // 在主线程立即收集的语义）；StateFlow 新订阅先收到当前值 0，之后每次写入
        // 收到递增版本号 1/2/3。
        val job = launch(UnconfinedTestDispatcher(testScheduler)) {
            VehicleStateCache.updates.take(4).toList(received)
        }
        VehicleStateCache.applyVehicleStatus(LockStatus(locked = true))
        VehicleStateCache.applyVehicleStatus(LockStatus(locked = false))
        VehicleStateCache.applyVehicleStatus(LockStatus(locked = true))
        job.join()
        assertEquals(listOf(0L, 1L, 2L, 3L), received)
    }

    @Test
    fun burstWrites_fastestWritePath_neverSuspends() {
        // 20 连发（超出 0x36/0x32 5s/帧节奏的突发上界）：StateFlow.value 写入
        // 天然合并防背压，绝不挂起写线程。
        repeat(20) { idx -> VehicleStateCache.applyVehicleStatus(LockStatus(locked = idx % 2 == 0)) }
        assertEquals(20L, VehicleStateCache.updates.value)
    }

    @Test
    fun applyPatch_cloudWrite_alsoEmits() {
        val patch = VehiclePatch(
            fields = mapOf(VehicleField.LOCKED to Field(true, Source.CLOUD, 1_000L)),
        )
        VehicleStateCache.applyPatch(patch)
        assertEquals(1L, VehicleStateCache.updates.value)
    }

    @Test
    fun concurrentWrites_versionsRemainUnique() {
        // 并发去重：两线程同时写，AtomicLong 保证版本号不重不漏。
        val t1 = Thread { VehicleStateCache.applyVehicleStatus(LockStatus(locked = true)) }
        val t2 = Thread { VehicleStateCache.applyVehicleStatus(LockStatus(locked = false)) }
        t1.start(); t2.start()
        t1.join(5_000); t2.join(5_000)
        assertEquals(2L, VehicleStateCache.updates.value)
    }

    @Test
    fun lastPushAt_notePath_doesNotBumpVersion() {
        // notePushAt 只更新时间戳不写缓存字段 → 不触发 UI 重组（订阅者不受打扰）。
        VehicleStateCache.notePushAt(1_000L)
        assertEquals(0L, VehicleStateCache.updates.value)
        assertTrue(VehicleStateCache.lastPushAt == 1_000L)
    }
}
