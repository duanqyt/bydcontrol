package com.dphonor.roadbook.data.key

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * 钥匙生命周期本机档案（ROADMAP F5）。
 *
 * 职责（新文件，data/key/，不触碰现有 data 文件）：
 *  - [recordProvisioned]：授权成功/刷新成功时记录本机有效窗口（provisionedAt / expiresAt）；
 *  - [stateOf]：按 [lifecycleState] 估算 NORMAL / EXPIRING / EXPIRED；
 *  - [needsRefresh]：过期前 7 天内 → 刷新入口可见；
 *  - [exportBundle] / [importBundle]：换机密文备份（DK+keyNo+MAC+VIN 加密包）roundtrip；
 *  - VIN 不匹配 / 格式损坏 / 字段缺失 → 拒绝导入（[ImportResult] 可解释原因）。
 *
 * 时基契约：[now] 参数由调用方注入（默认 System.currentTimeMillis），
 * 测试用固定时钟驱动边界（第 6 天 EXPIRING、第 8 天 EXPIRED）。
 * 授权有效期常量 [AUTH_VALIDITY_DAYS] 是本机估算口径：协议层无云端有效期字段，
 * 该值仅在无官方语义时作 UI 提示用，真机校准后覆盖。
 *
 * 导出包契约（v1，JSON）：{"v":1,"dk":...,"keyNo":...,"mac":...,"vin":...,
 * "provisionedAt":...,"expiresAt":...}。明文只在导出瞬间存在；调用方负责
 * 用 SecretStore 加密后交给剪贴板/文件 SAF。
 */
class KeyLifecyclePrefs(
    context: Context,
    private val prefsOverride: SharedPreferences? = null,
) {
    /** 生产构造器真实 prefs 来源：注入为 null 时用 context（生产路径），注入非 null 用注入值（测试路径）。 */
    private val prefs: SharedPreferences =
        prefsOverride
            ?: context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 授权成功/刷新成功：记录本机有效窗口（时间戳为 epoch millis）。 */
    fun recordProvisioned(dk: String, keyNo: String, mac: String, vin: String, now: Long) {
        val expiresAt = now + AUTH_VALIDITY_DAYS * 24L * 60L * 60L * 1000L
        prefs.edit()
            .putString(KEY_DK_CIPHER_PLACEHOLDER, dk)  // 占位：真实加密由调用方 SecretStore 落盘
            .putString(KEY_KEY_NO, keyNo)
            .putString(KEY_MAC, mac)
            .putString(KEY_VIN, vin)
            .putLong(KEY_PROVISIONED_AT, now)
            .putLong(KEY_EXPIRES_AT, expiresAt)
            .apply()
    }

    /** 只读生命周期快照（无钥匙 → 全空，state=NO_KEY）。 */
    fun snapshot(now: Long): LifecycleSnapshot {
        val dk = prefs.getString(KEY_DK_CIPHER_PLACEHOLDER, "").orEmpty()
        if (dk.isBlank()) return LifecycleSnapshot.empty()
        val provisionedAt = prefs.getLong(KEY_PROVISIONED_AT, 0L)
        val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L)
        return LifecycleSnapshot(
            keyNo = prefs.getString(KEY_KEY_NO, "0").orEmpty(),
            mac = prefs.getString(KEY_MAC, "").orEmpty(),
            vin = prefs.getString(KEY_VIN, "").orEmpty(),
            provisionedAt = provisionedAt,
            expiresAt = expiresAt,
            state = lifecycleState(expiresAt, now),
        )
    }

    /** 过期前 7 天内返回 true（EXPIRING 窗口，刷新入口可见）。 */
    fun needsRefresh(now: Long): Boolean = snapshot(now).state == LifecycleState.EXPIRING

    /**
     * 生命周期状态估算（边界口径）：
     *  - expiresAt==0（无记录）→ UNKNOWN（视为正常，UI 不告警）；
     *  - now >= expiresAt → EXPIRED；
     *  - expiresAt - now <= REFRESH_WINDOW_DAYS*86400_000 → EXPIRING；
     *  - 其余 → NORMAL。
     */
    fun lifecycleState(expiresAt: Long, now: Long): LifecycleState = when {
        expiresAt <= 0L -> LifecycleState.UNKNOWN
        now >= expiresAt -> LifecycleState.EXPIRED
        expiresAt - now <= REFRESH_WINDOW_DAYS * DAY_MS -> LifecycleState.EXPIRING
        else -> LifecycleState.NORMAL
    }

    /** 刷新窗口结束（钥匙已过期）后，保留档案但状态行显示已过期。 */
    fun markExpiredIfNeeded(now: Long) {
        val s = snapshot(now)
        if (s.state == LifecycleState.EXPIRED) {
            // 无独立字段：状态由 expiresAt 与 now 派生，此方法仅语义占位，保证调用侧明确。
        }
    }

    /**
     * 导出换机备份包（v1 JSON 明文）。
     * 调用方拿到明文后必须立即用 SecretStore.encrypt 加密（剪贴板/文件 SAF 均是密文）。
     */
    fun exportBundle(now: Long): String? {
        val s = snapshot(now)
        if (s.keyNo.isBlank() && s.mac.isBlank() && s.vin.isBlank()) return null
        val json = JSONObject()
            .put("v", 1)
            .put("dk", prefs.getString(KEY_DK_CIPHER_PLACEHOLDER, "").orEmpty())
            .put("keyNo", s.keyNo)
            .put("mac", s.mac)
            .put("vin", s.vin)
            .put("provisionedAt", s.provisionedAt)
            .put("expiresAt", s.expiresAt)
        return json.toString()
    }

    /**
     * 导入换机备份包：格式 + VIN 匹配双重校验，任一失败拒绝写入。
     * 返回 [ImportResult]（不抛异常，调用方展示 reason）。
     */
    fun importBundle(cipherBundleJson: String, expectedVin: String, now: Long): ImportResult {
        // 调用方先把密文解密成明文 JSON 再传进来；本方法只做格式+语义校验。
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
            return ImportResult(
                false,
                "备份包 VIN（$vin）与本机车辆 VIN（$expectedVin）不匹配，拒绝导入",
            )
        }
        prefs.edit()
            .putString(KEY_DK_CIPHER_PLACEHOLDER, dk)
            .putString(KEY_KEY_NO, keyNo)
            .putString(KEY_MAC, mac)
            .putString(KEY_VIN, vin)
            .putLong(KEY_PROVISIONED_AT, provisionedAt)
            .putLong(KEY_EXPIRES_AT, expiresAt)
            .apply()
        return ImportResult(true, "导入成功：keyNo=$keyNo vin=$vin")
    }

    /** 撤销/重授权：清空生命周期档案（钥匙本体由 provisioner.revoke 清）。 */
    fun clear() {
        prefs.edit().clear().apply()
    }

    /** 生命周期状态行（UI 直读）。 */
    fun stateLine(now: Long): LifecycleState = snapshot(now).state

    companion object {
        private const val PREFS_NAME = "key_lifecycle"
        private const val KEY_DK_CIPHER_PLACEHOLDER = "dk_ref"
        private const val KEY_KEY_NO = "key_no"
        private const val KEY_MAC = "mac"
        private const val KEY_VIN = "vin"
        private const val KEY_PROVISIONED_AT = "provisioned_at"
        private const val KEY_EXPIRES_AT = "expires_at"

        /** 授权有效期估算（天）：协议层无云端字段，本机口径（默认 30 天，真机校准后覆盖）。 */
        const val AUTH_VALIDITY_DAYS = 30L

        /** 临期刷新窗口（天）：过期前 7 天内显示刷新入口。 */
        const val REFRESH_WINDOW_DAYS = 7L

        private const val DAY_MS = 24L * 60L * 60L * 1000L
    }
}

/** 生命周期状态（UI 状态行用）。UNKNOWN = 无有效窗口记录，视为正常。 */
enum class LifecycleState { NORMAL, EXPIRING, EXPIRED, UNKNOWN }

/** 生命周期快照（keyNo/MAC/VIN/时间窗 + 派生状态）。 */
data class LifecycleSnapshot(
    val keyNo: String,
    val mac: String,
    val vin: String,
    val provisionedAt: Long,
    val expiresAt: Long,
    val state: LifecycleState,
) {
    companion object {
        fun empty(): LifecycleSnapshot = LifecycleSnapshot(
            keyNo = "", mac = "", vin = "",
            provisionedAt = 0L, expiresAt = 0L,
            state = LifecycleState.UNKNOWN,
        )
    }
}

/** 导入结果（reason 为可直接展示文案）。 */
data class ImportResult(val ok: Boolean, val reason: String)
