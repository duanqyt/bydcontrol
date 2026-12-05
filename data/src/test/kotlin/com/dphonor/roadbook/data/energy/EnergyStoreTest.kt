package com.dphonor.roadbook.data.energy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ROADMAP F11：能耗 store roundtrip + 空态契约单测。
 */
class EnergyStoreTest {

    @Test
    fun `parse structured text extracts value and unit`() {
        val s = EnergyStore.parse("5.7度/百公里", observedAt = 1000L)
        assertEquals("5.7度/百公里", s.consumptionText)
        assertEquals(5.7, s.value!!, 1e-9)
        assertEquals("度/百公里", s.unit)
        assertEquals(1000L, s.observedAt)
    }

    @Test
    fun `parse keeps text when not numeric`() {
        val s = EnergyStore.parse("能耗未知", observedAt = 1000L)
        assertEquals("能耗未知", s.consumptionText)
        assertNull(s.value)
        assertNull(s.unit)
    }

    @Test
    fun `empty text yields empty state`() {
        val s = EnergyStore.parse("", observedAt = 1000L)
        assertTrue(s.consumptionText.isEmpty())
        assertNull(s.value)
        assertEquals(1000L, s.observedAt)
    }

    @Test
    fun `json roundtrip preserves fields`() {
        val s = EnergyStore.parse("6.2L/100km", observedAt = 1764000000000L)
        val back = EnergyStore.decode(EnergyStore.encode(s))
        assertEquals(s, back)
    }

    @Test
    fun `decode invalid json yields empty state`() {
        val back = EnergyStore.decode("not-json")
        assertTrue(back.isEmpty)
        assertEquals(0L, back.observedAt)
    }

    @Test
    fun `decode wrong version yields empty state`() {
        val raw = """{"v":99,"consumptionText":"x","observedAt":1}"""
        val back = EnergyStore.decode(raw)
        assertTrue(back.isEmpty)
    }

    @Test
    fun `decode null yields empty state`() {
        assertTrue(EnergyStore.decode(null).isEmpty)
    }

    @Test
    fun `empty state not fabricating data`() {
        val s = EnergyStore.parse("", observedAt = 0L)
        assertTrue(s.isEmpty)
    }
}
