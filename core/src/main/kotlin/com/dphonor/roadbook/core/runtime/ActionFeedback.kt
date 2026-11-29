package com.dphonor.roadbook.core.runtime

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 解锁/锁车动作反馈（v3.6，移植自 qinl runtime/ActionFeedback.kt）。
 *
 * 每次真正派发的控车动作都会生成一个可读的 actionId，并在结束后回写：
 * 动作、触发来源、当时 RSSI/判定值、BLE 回执、云端锁车/下电复核结果。
 * 用户可按 actionId 回查完整日志。
 *
 * 设计约束：
 *  - 只在内存里保留最近 40 条，避免长期运行无限增长；
 *  - 进程被杀导致 pending 永远不结束：超时后标记为结果未知，避免 UI 卡在“执行中”。
 *
 * 适配：原 qinl 用 object + SharedPreferences + Compose mutableStateOf + CSV 文件落地，
 * 本项目要求纯 Kotlin/JVM 可测：
 *  - 去掉 Android Context/SharedPreferences/CSV，改为构造注入 [KeyValueStore]（app 层接线时
 *    传 SharedPreferences 实现，单测用 [InMemoryKeyValueStore]）；
 *  - 去掉 Compose mutableStateOf，改为普通 `entries` 列表（UI 层自行观察）；
 *  - 持久化编解码用 [MiniJson]（原 org.json），字段名与 qinl 保持一致以便兼容旧数据。
 */
class ActionFeedback(
    private val store: KeyValueStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {

    companion object {
        const val ACTION_UNLOCK = "UNLOCK"
        const val ACTION_LOCK = "LOCK"

        const val TRIGGER_AUTO_APPROACH = "AUTO_APPROACH"
        const val TRIGGER_AUTO_LEAVE = "AUTO_LEAVE"
        const val TRIGGER_MANUAL = "MANUAL"
        const val TRIGGER_CONN_LOST = "CONN_LOST"
        const val TRIGGER_PENDING = "PENDING"

        private const val KEY = "action_feedback_json_v1"
        private const val MAX_ENTRIES = 40
        private const val PENDING_STALE_MS = 120_000L
    }

    /** rating：0=未评价，1=好用，-1=不好用。 */
    data class Entry(
        val id: String,
        val at: Long,
        val action: String,
        val trigger: String,
        val ok: Boolean,
        val pending: Boolean,
        val detail: String,
        val rssi: Int,
        val judged: Int,
        val rating: Int = 0,
        val verifiedLock: Boolean = false,
        val verifiedPowerOff: Boolean = false,
        val note: String = "",
    )

    /** 最近动作（新的在前）。 */
    var entries: List<Entry> = emptyList()
        private set

    private var seq = 0

    init {
        load()
    }

    /**
     * 动作真正派发前调用。返回 actionId，后续 finish/rate 都用它定位。
     */
    @Synchronized
    fun begin(
        action: String,
        trigger: String,
        note: String,
        rssi: Int,
        judged: Int,
    ): String {
        val now = clock()
        seq = (seq + 1) % 1000
        val id = "A" + SimpleDateFormat("MMdd-HHmmss", Locale.US).format(Date(now))
            .toString() + "-" + String.format(Locale.US, "%03d", seq)
        val e = Entry(
            id = id,
            at = now,
            action = action,
            trigger = trigger,
            ok = false,
            pending = true,
            detail = note.ifBlank { "已派发，等待车端回执" },
            rssi = rssi,
            judged = judged,
            note = note,
        )
        entries = (listOf(e) + entries).take(MAX_ENTRIES)
        persist()
        return id
    }

    /**
     * 动作结束/阶段结果回写。同一 id 可多次调用，最后一次为准。
     */
    @Synchronized
    fun finish(
        id: String,
        ok: Boolean,
        detail: String = "",
        verifiedLock: Boolean = false,
        verifiedPowerOff: Boolean = false,
    ) {
        val idx = entries.indexOfFirst { it.id == id }
        if (idx < 0) return
        val old = entries[idx]
        val e = old.copy(
            ok = ok,
            pending = false,
            detail = detail.ifBlank { if (ok) "已执行" else "执行失败" },
            verifiedLock = verifiedLock,
            verifiedPowerOff = verifiedPowerOff,
        )
        entries = entries.toMutableList().also { it[idx] = e }
        persist()
    }

    /** 用户反馈：good=true 好用，false 不好用。 */
    @Synchronized
    fun rate(id: String, good: Boolean) {
        val idx = entries.indexOfFirst { it.id == id }
        if (idx < 0) return
        val e = entries[idx].copy(rating = if (good) 1 else -1)
        entries = entries.toMutableList().also { it[idx] = e }
        persist()
    }

    /** 最近一条已完成、尚未评价的动作；没有则返回 null。 */
    fun latestUnrated(): Entry? = entries.firstOrNull { !it.pending && it.rating == 0 }

    fun recent(limit: Int = 6): List<Entry> = entries.take(limit)

    /** 供「导出蓝牙诊断」直接附在文本里。 */
    fun exportText(limit: Int = 12): String {
        val list = entries.take(limit)
        if (list.isEmpty()) return "（暂无动作记录）"
        return list.joinToString("\n") { e ->
            val rate = when (e.rating) {
                1 -> "好用"
                -1 -> "不好用"
                else -> "未评价"
            }
            val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)
            "${fmt.format(Date(e.at))}  ${e.id}  ${actionLabel(e.action)}  " +
                "${triggerLabel(e.trigger)}  ${if (e.ok) "OK" else "FAIL"}  $rate  " +
                "rssi=${e.rssi} judged=${e.judged}  ${e.detail}"
        }
    }

    /** 清空全部记录。 */
    @Synchronized
    fun clear() {
        entries = emptyList()
        store.write(KEY, null)
    }

    fun actionLabel(action: String): String =
        if (action == ACTION_UNLOCK) "解锁" else "锁车"

    fun triggerLabel(trigger: String): String = when (trigger) {
        TRIGGER_AUTO_APPROACH -> "自动靠近"
        TRIGGER_AUTO_LEAVE -> "自动离车"
        TRIGGER_MANUAL -> "手动"
        TRIGGER_CONN_LOST -> "失联补锁"
        TRIGGER_PENDING -> "条件满足补发"
        else -> trigger.ifBlank { "未知来源" }
    }

    // ---- 持久化 ----

    private fun load() {
        val raw = store.read(KEY) ?: return
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return
        // 正常写入是 JSON 数组；兼容手工写入/旧格式的单条对象。
        val decoded = MiniJson.decode(trimmed) ?: return
        val list = when (decoded) {
            is List<*> -> decoded
            is Map<*, *> -> listOf(decoded)
            else -> return
        }
        val now = clock()
        val result = ArrayList<Entry>(list.size)
        for (item in list) {
            if (item !is Map<*, *>) continue
            var e = Entry(
                id = item["id"]?.toString() ?: "",
                at = (item["at"] as? Number)?.toLong() ?: 0L,
                action = item["action"]?.toString() ?: ACTION_LOCK,
                trigger = item["trigger"]?.toString() ?: TRIGGER_MANUAL,
                ok = (item["ok"] as? Boolean) ?: false,
                pending = (item["pending"] as? Boolean) ?: false,
                detail = item["detail"]?.toString() ?: "",
                rssi = (item["rssi"] as? Number)?.toInt() ?: -999,
                judged = (item["judged"] as? Number)?.toInt() ?: -999,
                rating = (item["rating"] as? Number)?.toInt() ?: 0,
                verifiedLock = (item["verifiedLock"] as? Boolean) ?: false,
                verifiedPowerOff = (item["verifiedPowerOff"] as? Boolean) ?: false,
                note = item["note"]?.toString() ?: "",
            )
            // 进程被杀导致 pending 永远不结束：超时后标记为结果未知，避免 UI 卡在“执行中”。
            if (e.pending && now - e.at > PENDING_STALE_MS) {
                e = e.copy(pending = false, ok = false, detail = e.detail + "（结果未回写）")
            }
            if (e.id.isNotEmpty()) result.add(e)
        }
        entries = result.take(MAX_ENTRIES)
    }

    private fun persist() {
        val list = entries.map { e ->
            mapOf(
                "id" to e.id,
                "at" to e.at,
                "action" to e.action,
                "trigger" to e.trigger,
                "ok" to e.ok,
                "pending" to e.pending,
                "detail" to e.detail,
                "rssi" to e.rssi,
                "judged" to e.judged,
                "rating" to e.rating,
                "verifiedLock" to e.verifiedLock,
                "verifiedPowerOff" to e.verifiedPowerOff,
                "note" to e.note,
            )
        }
        store.write(KEY, MiniJson.encode(list))
    }
}
