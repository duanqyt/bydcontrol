package com.dphonor.roadbook.data.key

import org.json.JSONObject

/**
 * KeyLifecyclePrefs 的测试通道：绕开 Context（Android 运行时），
 * 直接用注入的 prefs（fake store）。生产代码不使用此类。
 */
class KeyLifecyclePrefsTestAccess(
    private val store: android.content.SharedPreferences,
) {
    private val prefs = store

    /** 授权成功/刷新成功：记录本机有效窗口（透传 KeyLifecyclePrefs 的同款逻辑）。 */
    fun recordProvisioned(dk: String, keyNo: String, mac: String, vin: String, now: Long) {
        val expiresAt = now + KeyLifecyclePrefs.AUTH_VALIDITY_DAYS * 24L * 60L * 60L * 1000L
        prefs.edit()
            .putString("dk_ref", dk)
            .putString("key_no", keyNo)
            .putString("mac", mac)
            .putString("vin", vin)
            .putLong("provisioned_at", now)
            .putLong("expires_at", expiresAt)
            .apply()
    }

    /** 只读生命周期快照。 */
    fun snapshot(now: Long): LifecycleSnapshot {
        val dk = prefs.getString("dk_ref", "").orEmpty()
        if (dk.isBlank()) return LifecycleSnapshot.empty()
        val expiresAt = prefs.getLong("expires_at", 0L)
        val provisionedAt = prefs.getLong("provisioned_at", 0L)
        val state = when {
            expiresAt <= 0L -> LifecycleState.UNKNOWN
            now >= expiresAt -> LifecycleState.EXPIRED
            expiresAt - now <= KeyLifecyclePrefs.REFRESH_WINDOW_DAYS * DAY_MS -> LifecycleState.EXPIRING
            else -> LifecycleState.NORMAL
        }
        return LifecycleSnapshot(
            keyNo = prefs.getString("key_no", "").orEmpty(),
            mac = prefs.getString("mac", "").orEmpty(),
            vin = prefs.getString("vin", "").orEmpty(),
            provisionedAt = provisionedAt,
            expiresAt = expiresAt,
            state = state,
        )
    }

    /** 导出 v1 JSON 备份包（明文；调用方 SecretStore 加密后才上剪贴板/文件）。 */
    fun exportBundle(now: Long): String? {
        val s = snapshot(now)
        if (s.keyNo.isBlank() && s.mac.isBlank() && s.vin.isBlank()) return null
        return JSONObject()
            .put("v", 1)
            .put("dk", prefs.getString("dk_ref", "").orEmpty())
            .put("keyNo", s.keyNo)
            .put("mac", s.mac)
            .put("vin", s.vin)
            .put("provisionedAt", s.provisionedAt)
            .put("expiresAt", s.expiresAt)
            .toString()
    }

    /** 导入 v1 JSON 备份包：格式 + VIN 匹配校验，任一失败拒绝写入。 */
    fun importBundle(cipherBundleJson: String, expectedVin: String, now: Long): ImportResult {
        val parsed = runCatching { JSONObject(cipherBundleJson) }.getOrNull()
            ?: return ImportResult(false, "备份包不是合法 JSON，格式损坏或已损坏")
        val version = parsed.optInt("v", -1)
        if (version != 1) return ImportResult(false, "备份包版本不识别（v=$version），拒绝导入")
        val dk = parsed.optString("dk", "")
        val keyNo = parsed.optString("keyNo", "")
        val mac = parsed.optString("mac", "")
        val vin = parsed.optString("vin", "")
        val provisionedAt = parsed.optLong("provisionedAt", 0L)
        val expiresAt = parsed.optLong("expiresAt", 0L)
        if (dk.isBlank() || keyNo.isBlank()) {
            return ImportResult(false, "备份包缺少 DK 或 keyNo，字段不完整")
        }
        if (expectedVin.isNotBlank() && vin != expectedVin) {
            return ImportResult(false, "备份包 VIN（$vin）与本机车辆 VIN（$expectedVin）不匹配，拒绝导入")
        }
        prefs.edit()
            .putString("dk_ref", dk)
            .putString("key_no", keyNo)
            .putString("mac", mac)
            .putString("vin", vin)
            .putLong("provisioned_at", provisionedAt)
            .putLong("expires_at", expiresAt)
            .apply()
        return ImportResult(true, "导入成功：keyNo=$keyNo vin=$vin")
    }

    /** 清空生命周期档案。 */
    fun clear() {
        prefs.edit().clear().apply()
    }

    /** 过期状态估算（与 KeyLifecyclePrefs.lifecycleState 同口径，供测试直接驱动边界）。 */
    fun lifecycleState(expiresAt: Long, now: Long): LifecycleState = when {
        expiresAt <= 0L -> LifecycleState.UNKNOWN
        now >= expiresAt -> LifecycleState.EXPIRED
        expiresAt - now <= KeyLifecyclePrefs.REFRESH_WINDOW_DAYS * DAY_MS -> LifecycleState.EXPIRING
        else -> LifecycleState.NORMAL
    }

    companion object {
        const val DAY_MS = 24L * 60L * 60L * 1000L
    }
}
