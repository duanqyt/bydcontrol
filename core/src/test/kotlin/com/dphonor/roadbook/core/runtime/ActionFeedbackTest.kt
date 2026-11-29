package com.dphonor.roadbook.core.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ActionFeedback 单测（qinl 无同名测试，这里补核心路径）。
 * 覆盖：begin 生成 id、finish 回写、rate 评价、历史回查、持久化重载、pending 超时兜底。
 */
class ActionFeedbackTest {

    private var now = 1_700_000_000_000L
    private val store = InMemoryKeyValueStore()
    private val feedback = ActionFeedback(store = store, clock = { now })

    @Test
    fun begin_generatesIdAndRecordsPendingEntry() {
        val id = feedback.begin(
            action = ActionFeedback.ACTION_UNLOCK,
            trigger = ActionFeedback.TRIGGER_MANUAL,
            note = "手动解锁",
            rssi = -70,
            judged = 1,
        )
        assertTrue(id.startsWith("A"))
        val entry = feedback.entries.first()
        assertEquals(id, entry.id)
        assertTrue(entry.pending)
        assertFalse(entry.ok)
        assertEquals("手动解锁", entry.note)
        assertEquals(-70, entry.rssi)
    }

    @Test
    fun finish_updatesEntryAndClearsPending() {
        val id = feedback.begin(
            action = ActionFeedback.ACTION_LOCK,
            trigger = ActionFeedback.TRIGGER_MANUAL,
            note = "",
            rssi = -80,
            judged = 0,
        )
        feedback.finish(id, ok = true, verifiedLock = true)
        val entry = feedback.entries.first()
        assertFalse(entry.pending)
        assertTrue(entry.ok)
        assertTrue(entry.verifiedLock)
        assertEquals("已执行", entry.detail)
    }

    @Test
    fun finish_unknownId_isIgnored() {
        val before = feedback.entries.size
        feedback.finish("NOPE", ok = true, detail = "x")
        assertEquals(before, feedback.entries.size)
    }

    @Test
    fun rate_setsGoodOrBad() {
        val id = feedback.begin(
            action = ActionFeedback.ACTION_UNLOCK,
            trigger = ActionFeedback.TRIGGER_MANUAL,
            note = "",
            rssi = 0,
            judged = 0,
        )
        feedback.finish(id, ok = true)
        feedback.rate(id, good = true)
        assertEquals(1, feedback.entries.first().rating)

        feedback.rate(id, good = false)
        assertEquals(-1, feedback.entries.first().rating)
    }

    @Test
    fun latestUnrated_returnsFirstFinishedUnrated() {
        val id1 = feedback.begin(ActionFeedback.ACTION_LOCK, ActionFeedback.TRIGGER_MANUAL, "", 0, 0)
        feedback.finish(id1, ok = true)
        assertNotNullEntry(feedback.latestUnrated(), id1)

        feedback.rate(id1, good = true)
        assertNull(feedback.latestUnrated())
    }

    @Test
    fun persist_roundTripsThroughStore() {
        val id = feedback.begin(
            action = ActionFeedback.ACTION_UNLOCK,
            trigger = ActionFeedback.TRIGGER_AUTO_APPROACH,
            note = "靠近解锁",
            rssi = -65,
            judged = 1,
        )
        feedback.finish(id, ok = true, verifiedPowerOff = true)
        feedback.rate(id, good = true)

        // 用同一份 store 重新构造，验证持久化重载。
        val restored = ActionFeedback(store = store, clock = { now })
        assertEquals(1, restored.entries.size)
        val e = restored.entries.first()
        assertEquals(id, e.id)
        assertEquals("靠近解锁", e.note)
        assertEquals(-65, e.rssi)
        assertTrue(e.ok)
        assertTrue(e.verifiedPowerOff)
        assertEquals(1, e.rating)
        assertFalse(e.pending)
    }

    @Test
    fun pending_staleEntry_isMarkedUnknownOnLoad() {
        val staleAt = now - 200_000L
        val id = "A0101-000001"
        store.write(
            "action_feedback_json_v1",
            MiniJson.encode(
                listOf(
                    mapOf(
                        "id" to id,
                        "at" to staleAt,
                        "action" to ActionFeedback.ACTION_LOCK,
                        "trigger" to ActionFeedback.TRIGGER_MANUAL,
                        "ok" to false,
                        "pending" to true,
                        "detail" to "执行中",
                        "rssi" to -999,
                        "judged" to -999,
                    ),
                ),
            ),
        )
        val restored = ActionFeedback(store = store, clock = { now })
        val e = restored.entries.first()
        assertFalse(e.pending)
        assertFalse(e.ok)
        assertTrue(e.detail.contains("结果未回写"))
    }

    @Test
    fun maxEntries_capsAtForty() {
        for (i in 0 until 45) {
            val id = feedback.begin(
                action = ActionFeedback.ACTION_LOCK,
                trigger = ActionFeedback.TRIGGER_MANUAL,
                note = "#$i",
                rssi = 0,
                judged = 0,
            )
            feedback.finish(id, ok = true)
        }
        assertEquals(40, feedback.entries.size)
        // 最新的 40 条保留，最早的被挤出。
        assertEquals("#44", feedback.entries.first().note)
    }

    @Test
    fun exportText_rendersReadableLines() {
        val id = feedback.begin(
            action = ActionFeedback.ACTION_UNLOCK,
            trigger = ActionFeedback.TRIGGER_MANUAL,
            note = "手动解锁",
            rssi = -60,
            judged = 1,
        )
        feedback.finish(id, ok = true)
        val text = feedback.exportText()
        assertTrue(text.contains(id))
        assertTrue(text.contains("解锁"))
        assertTrue(text.contains("OK"))
        assertTrue(text.contains("rssi=-60"))
    }

    private fun assertNotNullEntry(entry: ActionFeedback.Entry?, id: String) {
        assertTrue("latestUnrated 应返回 id=$id", entry != null && entry.id == id)
    }
}
