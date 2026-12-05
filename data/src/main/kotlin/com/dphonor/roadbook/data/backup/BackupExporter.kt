package com.dphonor.roadbook.data.backup

import android.content.Context
import android.content.SharedPreferences

/**
 * 配置备份/恢复（ROADMAP F11）。
 *
 * **白名单导出**（任务口径）：
 *  - 自动化开关（guard prefs 的 SwitchKeys + 阈值 + 采样开关）；
 *  - 备车配置（prep prefs 全量用户字段）；
 *  - widget 配置（byd_widget_config 的每个实例槽位/透明度/二次确认/亮屏）；
 *  - 信标注册表（beacon prefs）；
 *  - 充电阈值提醒配置（charge prefs 的提醒部分）。
 *
 * **绝不导出**（安全铁律，恢复侧也拒绝写入）：
 *  - DK（ble_dk_key 等任何钥匙密钥字段）；
 *  - token / session（ble_watch_session 等）；
 *  - VIN / 车牌 / MAC（identityMac 等绑定字段）；
 *  - PIN。
 *
 * JSON 双路：剪贴板（String）+ SAF（ContentResolver 由 UI 层调用，data 层只产 JSON）。
 * 格式：`{"v":1,"exportedAt":...,"prefFiles":{"guard":{key:value,...},"prep":{...}}}`。
 * 恢复：只写白名单文件的白名单键（按 [SENSITIVE_KEY_HINTS] 黑名单二次过滤）。
 */
object BackupExporter {

    const val VERSION = 1

    /** 允许备份的 prefs 文件名白名单。
     *  widget prefs 文件名常量无法直接引用（data 不依赖 widget，避免模块环），
     *  按 WidgetConfigPrefs.PREFS_NAME = "byd_widget_config" 固定写入并注释对齐来源；
     *  若 widget 侧改名，需同步本白名单（测试覆盖文件名常量）。
     */
    val ALLOWED_PREF_FILES = setOf(
        com.dphonor.roadbook.data.automation.AutomationSettings.GUARD_PREFS, // "guard"
        com.dphonor.roadbook.data.prep.PrepPrefs.PREFS_NAME,                // "prep"
        com.dphonor.roadbook.data.beacon.BeaconRegistry.PREFS_NAME,         // "beacon"
        com.dphonor.roadbook.data.charge.ChargePrefs.PREFS_NAME,            // "charge"
        WIDGET_PREFS_FILE,                                                  // "byd_widget_config"
    )

    /** widget 配置 prefs 文件名（与 com.dphonor.roadbook.widget.WidgetConfigPrefs.PREFS_NAME 对齐）。 */
    const val WIDGET_PREFS_FILE = "byd_widget_config"

    /**
     * 明文敏感键黑名单（恢复时命中即拒绝写入该键，导出时跳过并计数）。
     * 覆盖 DK/token/session/VIN/密码/MAC 的常见命名；未列出的键仍要求在白名单文件内。
     */
    val SENSITIVE_KEY_HINTS = listOf(
        "dk", "ble_dk", "key", "token", "session", "vin", "plate",
        "password", "pwd", "pin", "mac", "identity", "imei", "secret",
    )

    /** 自动化/备车/widget 等已知非敏感键示例（导出校验用，不要求枚举全量）。 */
    val KNOWN_SAFE_KEYS = setOf(
        com.dphonor.roadbook.core.runtime.GuardEngine.SwitchKeys.AUTO_UNLOCK,
        com.dphonor.roadbook.core.runtime.GuardEngine.SwitchKeys.AUTO_LOCK,
        com.dphonor.roadbook.data.automation.AutomationSettings.ENTER_DB_KEY,
        com.dphonor.roadbook.data.automation.AutomationSettings.LEAVE_DB_KEY,
        com.dphonor.roadbook.data.prep.PrepPrefs.MODE_KEY,
        com.dphonor.roadbook.data.prep.PrepPrefs.SCHEDULE_MIN_KEY,
        com.dphonor.roadbook.data.charge.ChargePrefs.THRESHOLD_KEY,
    )

    fun prefs(context: Context, fileName: String): SharedPreferences =
        context.applicationContext.getSharedPreferences(fileName, Context.MODE_PRIVATE)

    /** 键是否疑似敏感（黑名单匹配）。 */
    fun isSensitiveKey(key: String): Boolean {
        val k = key.lowercase()
        return SENSITIVE_KEY_HINTS.any { k.contains(it) }
    }

    /** 文件是否在白名单内。 */
    fun isAllowedFile(fileName: String): Boolean = fileName in ALLOWED_PREF_FILES

    // ---- 纯逻辑（可脱离 Android 单测）----

    /** 从 prefs 快照构造白名单 JSON（跳过敏感键，返回 (json, skippedKeys)）。 */
    fun exportJson(
        snapshots: Map<String, Map<String, String>>,
        nowAt: Long,
    ): Pair<String, List<String>> {
        val skipped = mutableListOf<String>()
        val files = LinkedHashMap<String, Map<String, String>>()
        snapshots.forEach { (fileName, kv) ->
            if (!isAllowedFile(fileName)) {
                skipped += "file:$fileName"
                return@forEach
            }
            val safe = LinkedHashMap<String, String>()
            kv.forEach { (k, v) ->
                if (isSensitiveKey(k)) skipped += k else safe[k] = v
            }
            files[fileName] = safe
        }
        val json = com.dphonor.roadbook.core.runtime.MiniJson.encode(
            mapOf(
                "v" to VERSION,
                "exportedAt" to nowAt,
                "prefFiles" to files,
            ),
        )
        return json to skipped
    }

    /** 恢复校验：解析 JSON 并返回「可写入的 (文件, 键, 值)」列表；非法条目被拒绝。 */
    fun parseForRestore(json: String): RestorePlan {
        val root = com.dphonor.roadbook.core.runtime.MiniJson.decode(json) as? Map<*, *>
            ?: return RestorePlan(emptyList(), listOf("root:not-json"))
        if ((root["v"] as? Number)?.toInt() != VERSION) {
            return RestorePlan(emptyList(), listOf("root:version"))
        }
        val files = root["prefFiles"] as? Map<*, *> ?: return RestorePlan(emptyList(), listOf("root:no-files"))
        val writes = mutableListOf<Triple<String, String, String>>()
        val rejected = mutableListOf<String>()
        files.forEach { (fileName, kvAny) ->
            val file = fileName as? String ?: return@forEach
            if (!isAllowedFile(file)) {
                rejected += "file:$file"
                return@forEach
            }
            (kvAny as? Map<*, *>)?.forEach { (kAny, vAny) ->
                val key = kAny as? String ?: return@forEach
                val value = vAny?.toString() ?: return@forEach
                if (isSensitiveKey(key)) {
                    rejected += key
                    return@forEach
                }
                writes += Triple(file, key, value)
            }
        }
        return RestorePlan(writes, rejected)
    }

    data class RestorePlan(
        val writes: List<Triple<String, String, String>>,
        val rejected: List<String>,
    )

    // ---- Android 入口 ----

    /** 采集当前 prefs 快照（仅白名单文件；value 统一转 String，SharedPreferences 全类型安全）。 */
    fun collectSnapshots(context: Context): Map<String, Map<String, String>> =
        ALLOWED_PREF_FILES.associateWith { file ->
            val p = prefs(context, file)
            p.all.mapValues { (_, v) -> v?.toString() ?: "" }
        }

    /** 导出：返回 (JSON, 被跳过的敏感键列表)。 */
    fun export(context: Context, nowAt: Long = System.currentTimeMillis()): Pair<String, List<String>> =
        exportJson(collectSnapshots(context), nowAt)

    /** 恢复：按白名单+黑名单写入；返回 (写入条数, 拒绝列表)。 */
    fun restore(context: Context, json: String): Pair<Int, List<String>> {
        val plan = parseForRestore(json)
        plan.writes.forEach { (file, key, value) ->
            prefs(context, file).edit().putString(key, value).apply()
        }
        return plan.writes.size to plan.rejected
    }
}
