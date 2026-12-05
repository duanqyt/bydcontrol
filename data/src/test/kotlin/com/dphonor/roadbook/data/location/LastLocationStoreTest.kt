package com.dphonor.roadbook.data.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ROADMAP F11：定位 store / 空态契约单测。
 * GAP 口径：没有字段不做假地图——非法坐标必须回空态。
 */
class LastLocationStoreTest {

    @Test
    fun `valid coordinates produce snapshot`() {
        val s = LastLocationStore.of(34.24, 108.94, 1764000000000L)
        assertEquals(34.24, s.lat, 1e-9)
        assertEquals(108.94, s.lng, 1e-9)
        assertFalse(s.isEmpty)
    }

    @Test
    fun `invalid lat range rejected`() {
        assertTrue(LastLocationStore.of(95.0, 100.0, 1L).isEmpty)
        assertTrue(LastLocationStore.of(-95.0, 100.0, 1L).isEmpty)
    }

    @Test
    fun `invalid lng range rejected`() {
        assertTrue(LastLocationStore.of(34.0, -190.0, 1L).isEmpty)
        assertTrue(LastLocationStore.of(34.0, 190.0, 1L).isEmpty)
    }

    @Test
    fun `zero zero placeholder rejected`() {
        assertTrue(LastLocationStore.of(0.0, 0.0, 1L).isEmpty)
    }

    @Test
    fun `zero observedAt rejected`() {
        assertTrue(LastLocationStore.of(34.0, 108.0, 0L).isEmpty)
    }

    @Test
    fun `json roundtrip preserves coordinates`() {
        val s = LastLocationStore.of(34.24, 108.94, 1764000000000L)
        val back = LastLocationStore.decode(LastLocationStore.encode(s))
        assertEquals(s, back)
    }

    @Test
    fun `decode invalid json yields empty`() {
        assertTrue(LastLocationStore.decode("broken").isEmpty)
    }

    @Test
    fun `decode wrong version yields empty`() {
        val raw = """{"v":9,"lat":34.0,"lng":108.0,"observedAt":1}"""
        assertTrue(LastLocationStore.decode(raw).isEmpty)
    }

    @Test
    fun `decode zero zero yields empty`() {
        val raw = """{"v":1,"lat":0,"lng":0,"observedAt":5}"""
        assertTrue(LastLocationStore.decode(raw).isEmpty)
    }

    @Test
    fun `decode null yields empty`() {
        assertTrue(LastLocationStore.decode(null).isEmpty)
    }
}
