package com.dphonor.roadbook.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ROADMAP F11：备份白名单/恢复 roundtrip/敏感字段拒绝 单测。
 */
class BackupExporterTest {

    private val now = 1_764_000_000_000L

    private fun snapshots(
        guard: Map<String, String> = mapOf(
            com.dphonor.roadbook.core.runtime.GuardEngine.SwitchKeys.AUTO_UNLOCK to "true",
            com.dphonor.roadbook.core.runtime.GuardEngine.SwitchKeys.AUTO_LOCK to "false",
            com.dphonor.roadbook.data.automation.AutomationSettings.ENTER_DB_KEY to "-70",
            // 敏感键混入：必须被跳过。
            "ble_dk_key" to "0123456789ABCDEF",
            "ble_watch_session" to "{\"sign\":\"x\"}",
            "vin_bound" to "LGWEF4A7",
        ),
        prep: Map<String, String> = mapOf(
            com.dphonor.roadbook.data.prep.PrepPrefs.MODE_KEY to "SCHEDULE",
            com.dphonor.roadbook.data.prep.PrepPrefs.SCHEDULE_MIN_KEY to "480",
        ),
        charge: Map<String, String> = mapOf(
            com.dphonor.roadbook.data.charge.ChargePrefs.THRESHOLD_KEY to "80",
            com.dphonor.roadbook.data.charge.ChargePrefs.CLOUD_CONTROL_ENABLED_KEY to "false",
        ),
        beacon: Map<String, String> = mapOf(
            com.dphonor.roadbook.data.beacon.BeaconRegistry.KEY_REGISTRY to
                "{\"v\":1,\"beacons\":[]}",
            "identity_mac" to "AA:BB:CC",
        ),
        widget: Map<String, String> = mapOf(
            "slot_0_41" to "LOCK",
            "alpha_41" to "80",
        ),
        secret: Map<String, String> = mapOf("token_x" to "secret"), // 非白名单文件
    ) = mapOf(
        "guard" to guard,
        com.dphonor.roadbook.data.prep.PrepPrefs.PREFS_NAME to prep,
        com.dphonor.roadbook.data.charge.ChargePrefs.PREFS_NAME to charge,
        com.dphonor.roadbook.data.beacon.BeaconRegistry.PREFS_NAME to beacon,
        com.dphonor.roadbook.data.backup.BackupExporter.WIDGET_PREFS_FILE to widget,
        "secret_prefs" to secret, // 非白名单文件
    )

    // ---- 导出白名单 ----

    @Test
    fun `export keeps safe keys and drops sensitive keys`() {
        val (json, skipped) = BackupExporter.exportJson(snapshots(), now)
        assertTrue(json.contains("\"guard_auto_unlock\":\"true\""))
        assertTrue(json.contains("\"prep_schedule_min\":\"480\""))
        assertTrue(json.contains("\"byd_widget_config\""))
        assertFalse(json.contains("0123456789ABCDEF"))
        assertFalse(json.contains("vin_bound"))
        assertFalse(json.contains("identity_mac"))
        // 敏感键全部进了 skipped 列表。
        assertTrue(skipped.any { it.contains("ble_dk_key") })
        assertTrue(skipped.any { it.contains("vin_bound") })
        assertTrue(skipped.any { it.contains("identity_mac") })
        assertTrue(skipped.any { it.contains("file:secret_prefs") })
    }

    @Test
    fun `export json structure has version and timestamp`() {
        val (json, _) = BackupExporter.exportJson(snapshots(), now)
        assertTrue(json.contains("\"v\":1"))
        assertTrue(json.contains("\"exportedAt\":$now"))
    }

    @Test
    fun `non allowed file rejected entirely`() {
        val (json, skipped) = BackupExporter.exportJson(
            mapOf("byd_session_store" to mapOf("dk" to "x")),
            now,
        )
        assertFalse(json.contains("byd_session_store"))
        assertTrue(skipped.any { it == "file:byd_session_store" })
    }

    // ---- 恢复 ----

    @Test
    fun `restore roundtrip preserves safe keys`() {
        val (json, _) = BackupExporter.exportJson(snapshots(), now)
        val plan = BackupExporter.parseForRestore(json)
        val writes = plan.writes.associate { (file, key, value) -> "$file/$key" to value }
        assertEquals("true", writes["guard/${com.dphonor.roadbook.core.runtime.GuardEngine.SwitchKeys.AUTO_UNLOCK}"])
        assertEquals("480", writes["prep/${com.dphonor.roadbook.data.prep.PrepPrefs.SCHEDULE_MIN_KEY}"])
        assertEquals("80", writes["charge/${com.dphonor.roadbook.data.charge.ChargePrefs.THRESHOLD_KEY}"])
        assertEquals("LOCK", writes["byd_widget_config/slot_0_41"])
        // 敏感键不进恢复计划。
        assertFalse(plan.writes.any { BackupExporter.isSensitiveKey(it.second) })
    }

    @Test
    fun `restore rejects non allowed file`() {
        val raw = """{"v":1,"prefFiles":{"evil":{"auto_unlock":"true"}}}"""
        val plan = BackupExporter.parseForRestore(raw)
        assertTrue(plan.writes.isEmpty())
        assertTrue(plan.rejected.any { it == "file:evil" })
    }

    @Test
    fun `restore rejects sensitive keys even in allowed file`() {
        val raw = """{"v":1,"prefFiles":{"guard":{"ble_dk_key":"AAAA","AUTO_LOCK":"true"}}}"""
        val plan = BackupExporter.parseForRestore(raw)
        assertEquals(1, plan.writes.size)
        assertEquals("AUTO_LOCK", plan.writes[0].second)
        assertTrue(plan.rejected.any { it == "ble_dk_key" })
    }

    @Test
    fun `restore rejects wrong version`() {
        val raw = """{"v":9,"prefFiles":{}}"""
        val plan = BackupExporter.parseForRestore(raw)
        assertTrue(plan.writes.isEmpty())
    }

    @Test
    fun `restore rejects broken json`() {
        val plan = BackupExporter.parseForRestore("not-json")
        assertTrue(plan.writes.isEmpty())
    }

    // ---- 黑名单口径 ----

    @Test
    fun `sensitive key matcher covers common names`() {
        assertTrue(BackupExporter.isSensitiveKey("ble_dk_key"))
        assertTrue(BackupExporter.isSensitiveKey("ble_watch_session"))
        assertTrue(BackupExporter.isSensitiveKey("sign_token"))
        assertTrue(BackupExporter.isSensitiveKey("vin_bound"))
        assertTrue(BackupExporter.isSensitiveKey("identity_mac"))
        assertTrue(BackupExporter.isSensitiveKey("ble_watch_pwd"))
        assertFalse(BackupExporter.isSensitiveKey("guard_auto_unlock"))
        assertFalse(BackupExporter.isSensitiveKey("prep_schedule_min"))
    }
}
