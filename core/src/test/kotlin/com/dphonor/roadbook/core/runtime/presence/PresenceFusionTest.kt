package com.dphonor.roadbook.core.runtime.presence

import com.dphonor.roadbook.core.runtime.InMemoryKeyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [PresenceFusion] 单测（适配自 qinl PresenceFusionTest.kt + 持久化部分）。
 */
class PresenceFusionTest {

    private val models = mapOf(
        PresenceFusion.Zone.FAR to PresenceFusion.Model(-92f, 4f, 60),
        PresenceFusion.Zone.OUTSIDE to PresenceFusion.Model(-82f, 5f, 60),
        PresenceFusion.Zone.DOOR to PresenceFusion.Model(-62f, 4f, 60),
        PresenceFusion.Zone.IN_CAR to PresenceFusion.Model(-55f, 5f, 60),
        PresenceFusion.Zone.LEAVING to PresenceFusion.Model(-86f, 5f, 60),
    )

    @Before
    fun setUp() {
        PresenceFusion.resetState()
        PresenceFusion.clear(InMemoryKeyValueStore())
    }

    private fun obs(
        rssi: Int,
        walking: Boolean = false,
        steps: Int = 0,
        powered: Boolean = false,
        gearP: Boolean = false,
        connected: Boolean = true,
        pocket: Boolean = false,
    ) = PresenceFusion.Observation(rssi, walking, steps, powered, gearP, connected, pocket)

    @Test
    fun doorWinsAtDoorWhenStationary() {
        val r = PresenceFusion.classify(models, obs(-62, pocket = true), PresenceFusion.Zone.OUTSIDE)
        assertEquals(PresenceFusion.Zone.DOOR, r.zone)
        assertTrue(r.confidence > 0.35f)
    }

    @Test
    fun inCarWinsWhenPoweredAndStill() {
        val r = PresenceFusion.classify(
            models,
            obs(-55, powered = true, gearP = true),
            PresenceFusion.Zone.DOOR,
        )
        assertEquals(PresenceFusion.Zone.IN_CAR, r.zone)
        assertTrue(r.confidence > 0.35f)
    }

    @Test
    fun leavingWinsWhenWalkingAndWeak() {
        val r = PresenceFusion.classify(
            models,
            obs(-86, walking = true, steps = 8, powered = true),
            PresenceFusion.Zone.IN_CAR,
        )
        assertEquals(PresenceFusion.Zone.LEAVING, r.zone)
        assertTrue(r.confidence > 0.3f)
    }

    @Test
    fun farWinsWhenVeryWeakAndStill() {
        val r = PresenceFusion.classify(
            models,
            obs(-94, walking = false, connected = false),
            PresenceFusion.Zone.OUTSIDE,
        )
        assertEquals(PresenceFusion.Zone.FAR, r.zone)
    }

    @Test
    fun pocketShiftAppliesOnlyToWeakSignal() {
        // 弱信号 + 口袋：补偿后抬升，DOOR 仍应胜出（且分数高于不补偿）。
        val pocketed = PresenceFusion.classify(
            models, obs(-75, pocket = true), PresenceFusion.Zone.OUTSIDE,
        )
        val notPocketed = PresenceFusion.classify(
            models, obs(-75, pocket = false), PresenceFusion.Zone.OUTSIDE,
        )
        // 口袋补偿后 -75→-65，更靠近门边分布，概率应更高。
        assertTrue(pocketed.probabilities[PresenceFusion.Zone.DOOR]!! >
            notPocketed.probabilities[PresenceFusion.Zone.DOOR]!!)
    }

    @Test
    fun probabilitiesSumToOne() {
        val r = PresenceFusion.classify(models, obs(-70), PresenceFusion.Zone.FAR)
        val sum = r.probabilities.values.sum()
        assertTrue("概率应归一化到 1", sum in 0.99f..1.01f)
    }

    @Test
    fun setModelRequiresTenValidSamples() {
        val store = InMemoryKeyValueStore()
        // 有效样本不足 10 → 拒绝并返回 null。
        assertNull(PresenceFusion.setModel(store, PresenceFusion.Zone.DOOR, (1 until 9).map { -60 - it }))
        // 有效样本足够（10 个）→ 接受。
        val m = PresenceFusion.setModel(
            store, PresenceFusion.Zone.DOOR, (0 until 10).map { -60 - it },
        )
        assertNotNull(m)
        assertEquals(10, m!!.count)
    }

    @Test
    fun setModelFiltersOutInvalidRssi() {
        val store = InMemoryKeyValueStore()
        val m = PresenceFusion.setModel(
            store,
            PresenceFusion.Zone.DOOR,
            (0 until 11).map { -60 } + listOf(1, 2, -130, 5),
        )
        // 只有 -60 的 11 个是有效样本，>0 与 <-120 的被过滤。
        assertNotNull(m)
        assertEquals(11, m!!.count)
        assertEquals(-60f, m.mean, 0.01f)
    }

    @Test
    fun modelRoundTripsThroughStore() {
        val store = InMemoryKeyValueStore()
        PresenceFusion.setModel(store, PresenceFusion.Zone.DOOR, (0 until 10).map { -60 - it })
        // 重新载入：应恢复同一模型。
        PresenceFusion.load(store)
        val loaded = PresenceFusion.model(PresenceFusion.Zone.DOOR)
        assertNotNull(loaded)
        assertEquals(10, loaded!!.count)
    }

    @Test
    fun clearRemovesModelsAndState() {
        val store = InMemoryKeyValueStore()
        PresenceFusion.setModel(store, PresenceFusion.Zone.DOOR, (1 until 12).map { -60 - it })
        PresenceFusion.clear(store)
        assertNull(PresenceFusion.model(PresenceFusion.Zone.DOOR))
        assertNull(store.read("zone_models"))
        assertEquals(PresenceFusion.Zone.FAR, PresenceFusion.lastResult.zone)
    }

    @Test
    fun updateRequiresTwoFramesToSwitchZone() {
        PresenceFusion.resetState()
        // 起始为 FAR，单帧强车内证据只产生候选，不切换。
        PresenceFusion.update(obs(-55, powered = true, gearP = true))
        assertEquals("单帧不应切换状态", PresenceFusion.Zone.FAR, PresenceFusion.lastResult.zone)
        // 连续第二帧才真正切换。
        PresenceFusion.update(obs(-55, powered = true, gearP = true))
        assertEquals(PresenceFusion.Zone.IN_CAR, PresenceFusion.lastResult.zone)
    }

    @Test
    fun transitionAdjacencyAffectsScores() {
        // 从 DOOR 到 DOOR 是相邻转移（+1.0），从 FAR 到 DOOR 不相邻（-0.8），
        // 因此同一观测下，以 DOOR 为起点的 DOOR 概率应更高。
        val fromDoor = PresenceFusion.classify(
            models, obs(-62, powered = true, gearP = true), PresenceFusion.Zone.DOOR,
        )
        val fromFar = PresenceFusion.classify(
            models, obs(-62, powered = true, gearP = true), PresenceFusion.Zone.FAR,
        )
        assertTrue(fromDoor.probabilities[PresenceFusion.Zone.DOOR]!! >
            fromFar.probabilities[PresenceFusion.Zone.DOOR]!!)
    }
}
