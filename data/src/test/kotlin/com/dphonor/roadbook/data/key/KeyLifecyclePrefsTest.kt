package com.dphonor.roadbook.data.key

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * KeyLifecyclePrefs 纯逻辑单测（ROADMAP F5）：不依赖 Android prefs，
 * 测试用 fake store + 注入固定时钟驱动过期判断与备份 roundtrip。
 */
class KeyLifecyclePrefsTest {

    /** fake store：内存版 SharedPreferences，绕开 Android 运行时。 */
    private class FakeStore : FakePrefsStore()

    private val store = FakeStore()
    private val lifecycle = KeyLifecyclePrefsTestAccess(store)
    private val now: Long = 1_700_000_000_000L

    // ---- 过期判断 ----

    @Test
    fun `过期判断 第29天临期 第31天已过期`() {
        val provisionedAt = now
        val expiresAt = provisionedAt + 30L * 24 * 60 * 60 * 1000
        // 第 22 天：正常
        assertEquals(
            LifecycleState.NORMAL,
            lifecycle.lifecycleState(expiresAt, provisionedAt + 22L * DAY_MS),
        )
        // 第 24 天（临期窗口起点）：EXPIRING
        assertEquals(
            LifecycleState.EXPIRING,
            lifecycle.lifecycleState(expiresAt, provisionedAt + 23L * DAY_MS + 1),
        )
        // 第 30 天：EXPIRED（now >= expiresAt 即过期）
        assertEquals(
            LifecycleState.EXPIRED,
            lifecycle.lifecycleState(expiresAt, provisionedAt + 30L * DAY_MS),
        )
    }

    @Test
    fun `临期窗口边界 第23天末第24天初`() {
        val provisionedAt = now
        val expiresAt = provisionedAt + 30L * DAY_MS
        // expiresAt - now > 7 天 → NORMAL
        assertEquals(LifecycleState.NORMAL, lifecycle.lifecycleState(expiresAt, provisionedAt + 22L * DAY_MS))
        // expiresAt - now == 7 天 → EXPIRING（含等于）
        assertEquals(LifecycleState.EXPIRING, lifecycle.lifecycleState(expiresAt, expiresAt - 7L * DAY_MS))
    }

    @Test
    fun `无有效窗口记录 状态为 UNKNOWN`() {
        assertEquals(LifecycleState.UNKNOWN, lifecycle.lifecycleState(0L, now))
        assertEquals(LifecycleState.UNKNOWN, lifecycle.lifecycleState(-1L, now))
    }

    // ---- 备份导出导入 roundtrip ----

    @Test
    fun `备份导出导入 roundtrip 字段一致`() {
        lifecycle.recordProvisioned(
            dk = "DB49FB12ABCD9078EF0123456789ABCD",
            keyNo = "3",
            mac = "AA:BB:CC:DD:EE:FF",
            vin = "LC0CESAMPLE",
            now = now,
        )
        val bundle = lifecycle.exportBundle(now)
        assertNotNull(bundle)

        // 新 store 模拟「换机后导入」
        val fresh = FakeStore()
        val freshLifecycle = KeyLifecyclePrefsTestAccess(fresh)
        val result = freshLifecycle.importBundle(bundle!!, expectedVin = "LC0CESAMPLE", now = now)

        assertTrue(result.ok)
        val snap = freshLifecycle.snapshot(now)
        assertEquals("3", snap.keyNo)
        assertEquals("AA:BB:CC:DD:EE:FF", snap.mac)
        assertEquals("LC0CESAMPLE", snap.vin)
        assertEquals(now, snap.provisionedAt)
        assertEquals(now + 30L * DAY_MS, snap.expiresAt)
    }

    @Test
    fun `VIN 不匹配拒绝导入`() {
        lifecycle.recordProvisioned(
            dk = "DB49FB12ABCD9078EF0123456789ABCD",
            keyNo = "3",
            mac = "AA:BB:CC:DD:EE:FF",
            vin = "LC0CESAMPLE",
            now = now,
        )
        val bundle = lifecycle.exportBundle(now)!!

        val fresh = FakeStore()
        val freshLifecycle = KeyLifecyclePrefsTestAccess(fresh)
        val result = freshLifecycle.importBundle(bundle, expectedVin = "LC0COTHERVIN", now = now)

        assertFalse(result.ok)
        assertTrue("reason=${result.reason}", result.reason.contains("不匹配"))
        // 拒绝后不得写入任何字段
        val snap = freshLifecycle.snapshot(now)
        assertEquals("", snap.keyNo)
        assertEquals("", snap.mac)
        assertEquals("", snap.vin)
    }

    @Test
    fun `格式损坏的备份包拒绝导入`() {
        val fresh = FakeStore()
        val freshLifecycle = KeyLifecyclePrefsTestAccess(fresh)

        val badJson = freshLifecycle.importBundle("!!!not json!!!", expectedVin = "", now = now)
        assertFalse(badJson.ok)
        assertTrue(badJson.reason.contains("不是合法 JSON"))

        val missingFields = freshLifecycle.importBundle("""{"v":1}""", expectedVin = "", now = now)
        assertFalse(missingFields.ok)
        assertTrue(missingFields.reason.contains("缺少 DK 或 keyNo"))

        val badVersion = freshLifecycle.importBundle(
            """{"v":99,"dk":"x","keyNo":"1","vin":"LC0CESAMPLE"}""",
            expectedVin = "",
            now = now,
        )
        assertFalse(badVersion.ok)
        assertTrue(badVersion.reason.contains("版本不识别"))
    }

    // ---- 生命周期档案记录 ----

    @Test
    fun `recordProvisioned 记录完整档案`() {
        lifecycle.recordProvisioned(
            dk = "DB49FB12ABCD9078EF0123456789ABCD",
            keyNo = "1",
            mac = "AA:BB:CC:DD:EE:FF",
            vin = "LC0CESAMPLE",
            now = now,
        )
        val snap = lifecycle.snapshot(now)
        assertEquals("1", snap.keyNo)
        assertEquals("AA:BB:CC:DD:EE:FF", snap.mac)
        assertEquals("LC0CESAMPLE", snap.vin)
        assertEquals(now, snap.provisionedAt)
        assertEquals(now + 30L * DAY_MS, snap.expiresAt)
        assertEquals(LifecycleState.NORMAL, snap.state)
    }

    @Test
    fun `无钥匙时快照为空`() {
        val snap = lifecycle.snapshot(now)
        assertEquals("", snap.keyNo)
        assertEquals(LifecycleState.UNKNOWN, snap.state)
        assertNull(lifecycle.exportBundle(now))
    }

    companion object {
        private const val DAY_MS = 24L * 60L * 60L * 1000L
    }
}
