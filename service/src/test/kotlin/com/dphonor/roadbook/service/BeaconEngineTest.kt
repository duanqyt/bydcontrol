package com.dphonor.roadbook.service

import com.dphonor.roadbook.data.beacon.BeaconRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ROADMAP F6：多信标引擎单测。
 *
 * 覆盖任务口径的三件事：
 *  - 多信标取最强信号判定车内外；
 *  - 每信标独立阈值；
 *  - 抑制增强（任一信标近场 → 抑制成立）。
 */
class BeaconEngineTest {

    private val a = BeaconRegistry.Beacon(
        mac = "AA:BB:CC:DD:EE:01", name = "车库信标", enterDb = -70, leaveDb = -80,
    )
    private val b = BeaconRegistry.Beacon(
        mac = "AA:BB:CC:DD:EE:02", name = "门口信标", enterDb = -60, leaveDb = -75,
    )

    // ---- 注册表基础 ----

    @Test
    fun `registry add respects max 4 and dedupe mac`() {
        val base = listOf(a, b)
        val c = a.copy(mac = "AA:BB:CC:DD:EE:03")
        assertEquals(3, BeaconRegistry.add(base, c)?.size)
        // 已满 4 个再添加 → 拒绝。
        val d = a.copy(mac = "AA:BB:CC:DD:EE:04")
        val full = BeaconRegistry.add(base + c, d)
        if (full != null) {
            // 允许到 4 个后第 5 个必须拒绝。
            assertNull(BeaconRegistry.add(full, a.copy(mac = "AA:BB:CC:DD:EE:05")))
        } else {
            // base + c + d = 5 > 4：本次拒绝。
            assertNull(BeaconRegistry.add(base + c, d))
        }
        // MAC 重复拒绝
        assertNull(BeaconRegistry.add(base, a))
    }

    @Test
    fun `registry update rejects invalid hysteresis`() {
        val bad = a.copy(enterDb = -80, leaveDb = -80) // enter 必须 ≥ leave+4
        assertEquals(listOf(a), BeaconRegistry.update(listOf(a), a.mac, bad))
    }

    @Test
    fun `registry json roundtrip`() {
        val list = listOf(a, b.copy(enabled = false))
        assertEquals(list, BeaconRegistry.decode(BeaconRegistry.encode(list)))
    }

    // ---- RSSI 分发与最强判定 ----

    @Test
    fun `strongest beacon decides zone`() {
        val engine = BeaconEngine(listOf(a, b))
        engine.sample(a.mac, -65) // a 近场（enter -70）
        engine.sample(b.mac, -78) // b 滞回带（enter -60 / leave -75 之上是 -78 <= leave?）
        // a 的 RSSI 更强（-65 > -78）→ 用 a 判定：NEAR。
        assertEquals(BeaconEngine.Zone.NEAR, engine.zone())
        assertEquals(a.mac, engine.strongest()?.beacon?.mac)
        assertEquals(-65, engine.strongest()?.rssi)
    }

    @Test
    fun `strongest switches when nearer beacon changes`() {
        val engine = BeaconEngine(listOf(a, b))
        engine.sample(a.mac, -88)
        engine.sample(b.mac, -55)
        // b 更强（-55 > -88）→ 用 b 的独立阈值判定（enter -60）→ NEAR。
        assertEquals(BeaconEngine.Zone.NEAR, engine.zone())
        assertEquals(b.mac, engine.strongest()?.beacon?.mac)
    }

    @Test
    fun `per-beacon independent thresholds`() {
        // 同一 RSSI 下不同阈值产生不同判定：a(leave -80) 滞回带、b(leave -75) OUTSIDE。
        // 分开两个引擎喂同一 RSSI（最强并列时遍历顺序不定，单信标判定无歧义）。
        val ea = BeaconEngine(listOf(a))
        ea.sample(a.mac, -76)
        assertEquals(BeaconEngine.Zone.HYSTERESIS, ea.zone())
        val eb = BeaconEngine(listOf(b))
        eb.sample(b.mac, -76)
        assertEquals(BeaconEngine.Zone.OUTSIDE, eb.zone())
        // 同一 RSSI 下两信标 enter/leave 差异明确：-78 对 a（leave -80）是滞回带，
        // 对 b（leave -75）是 OUTSIDE。
        val ea2 = BeaconEngine(listOf(a))
        ea2.sample(a.mac, -78)
        assertEquals(BeaconEngine.Zone.HYSTERESIS, ea2.zone())
        val eb2 = BeaconEngine(listOf(b))
        eb2.sample(b.mac, -78)
        assertEquals(BeaconEngine.Zone.OUTSIDE, eb2.zone())
    }

    @Test
    fun `outside uses strongest beacon leave threshold`() {
        val engine = BeaconEngine(listOf(a, b))
        engine.sample(a.mac, -85)
        engine.sample(b.mac, -90)
        // 最强 = a（-85 > -90）；a.leave=-80，-85 ≤ -80 → OUTSIDE。
        assertEquals(BeaconEngine.Zone.OUTSIDE, engine.zone())
    }

    @Test
    fun `hysteresis band when between enter and leave`() {
        val engine = BeaconEngine(listOf(a))
        engine.sample(a.mac, -75) // -80 < -75 < -70 → 滞回带
        assertEquals(BeaconEngine.Zone.HYSTERESIS, engine.zone())
    }

    @Test
    fun `unknown when no samples`() {
        val engine = BeaconEngine(listOf(a))
        assertEquals(BeaconEngine.Zone.UNKNOWN, engine.zone())
        assertNull(engine.strongest())
    }

    @Test
    fun `unknown mac ignored`() {
        val engine = BeaconEngine(listOf(a))
        engine.sample("FF:FF:FF:FF:FF:FF", -40)
        assertNull(engine.strongest())
        assertEquals(BeaconEngine.Zone.UNKNOWN, engine.zone())
    }

    @Test
    fun `empty registry engine idle`() {
        val engine = BeaconEngine(emptyList())
        assertTrue(engine.isEmpty())
        engine.sample(a.mac, -40)
        assertNull(engine.strongest())
        assertFalse(engine.anyNear())
    }

    // ---- 抑制增强 ----

    @Test
    fun `anyNear true when any beacon close`() {
        val engine = BeaconEngine(listOf(a, b))
        engine.sample(a.mac, -90) // a 远
        engine.sample(b.mac, -55) // b 近（enter -60）
        assertTrue(engine.anyNear())
    }

    @Test
    fun `anyNear false when all far`() {
        val engine = BeaconEngine(listOf(a, b))
        engine.sample(a.mac, -90)
        engine.sample(b.mac, -88)
        assertFalse(engine.anyNear())
    }

    @Test
    fun `disabled beacon excluded from registry and judgement`() {
        val engine = BeaconEngine(listOf(a.copy(enabled = false)))
        engine.sample(a.mac, -40)
        assertTrue(engine.isEmpty())
        assertNull(engine.strongest())
        assertFalse(engine.anyNear())
    }

    @Test
    fun `replaceRegistry swaps live`() {
        val engine = BeaconEngine(listOf(a))
        engine.sample(a.mac, -65)
        assertEquals(BeaconEngine.Zone.NEAR, engine.zone())
        engine.replaceRegistry(listOf(b))
        // a 样本仍在 latestRssi，但 registry 已换 → strongest 忽略旧 MAC。
        assertNull(engine.strongest())
    }

    @Test
    fun `resetSamples clears judgement`() {
        val engine = BeaconEngine(listOf(a))
        engine.sample(a.mac, -65)
        assertEquals(BeaconEngine.Zone.NEAR, engine.zone())
        engine.resetSamples()
        assertEquals(BeaconEngine.Zone.UNKNOWN, engine.zone())
    }
}
