package com.dphonor.roadbook.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * ROADMAP F2：[GuardNotification] 锁车失败告警通知单测（文案/去重/撤销逻辑）。
 *
 * NotificationManager 依赖 Android 运行时，这里只测可脱离 Context 的纯逻辑面：
 *  - 文案选择（锁车指令失败 vs 离车未锁车况异常）；
 *  - shouldNotify 过滤（成功/待确认/门态拦截已有专责链 → 不发）；
 *  - 去重窗口（同文案 60s 内第二次不发，跨窗口再发）；
 *  - 撤销语义（cancelIfActive 只对 NOTIF_ID 生效——通过常量与 API 契约断言）。
 * 真实 NotificationManager 行为由 BydControlService 接线后真机回归（ROADMAP V1）。
 */
class GuardNotificationTest {

    @Before
    fun resetState() {
        GuardNotification.resetDedupeState()
    }

    // ---- 文案选择 ----

    @Test
    fun `textFor lock command failure uses lock failed text`() {
        assertEquals(
            GuardNotification.TEXT_LOCK_FAILED,
            GuardNotification.textFor("失败：发送失败（BLE 未连接）"),
        )
        assertEquals(
            GuardNotification.TEXT_LOCK_FAILED,
            GuardNotification.textFor("失败：无 ACK（超时）"),
        )
    }

    @Test
    fun `textFor vehicle abnormal uses abnormal text`() {
        assertEquals(
            GuardNotification.TEXT_VEHICLE_ABNORMAL,
            GuardNotification.textFor("拦截：车门未关，无法锁车"),
        )
        assertEquals(
            GuardNotification.TEXT_VEHICLE_ABNORMAL,
            GuardNotification.textFor("失败：锁车未确认，车况矛盾（后备箱未关）"),
        )
    }

    @Test
    fun `two texts are distinct`() {
        assertNotEquals(GuardNotification.TEXT_LOCK_FAILED, GuardNotification.TEXT_VEHICLE_ABNORMAL)
    }

    // ---- 过滤逻辑 ----

    @Test
    fun `shouldNotify rejects success and pending`() {
        assertFalse(GuardNotification.shouldNotify(ok = true, pending = false, detail = "已确认"))
        assertFalse(GuardNotification.shouldNotify(ok = false, pending = true, detail = "待确认"))
    }

    @Test
    fun `shouldNotify rejects door-blocked reasons already covered by service chain`() {
        // 门态拦截已有 BydControlService.maybeNotifyLockBlocked 专责通知，不重复告警。
        assertFalse(GuardNotification.shouldNotify(false, false, "拦截：车门未关，无法锁车"))
        assertFalse(GuardNotification.shouldNotify(false, false, "拦截：后备箱未关，无法锁车"))
        assertFalse(GuardNotification.shouldNotify(false, false, "拦截：引擎盖未关，无法锁车"))
    }

    @Test
    fun `shouldNotify accepts lock chain terminal failure`() {
        assertTrue(GuardNotification.shouldNotify(false, false, "失败：发送失败（无 ACK）"))
        assertTrue(GuardNotification.shouldNotify(false, false, "失败：车况矛盾，锁车未确认"))
    }

    @Test
    fun `shouldNotify rejects unrelated failure detail`() {
        assertFalse(GuardNotification.shouldNotify(false, false, "已执行（无关 detail）"))
    }

    // ---- 去重逻辑 ----

    @Test
    fun `dedupe window suppresses same text within 60s`() {
        val now = 1_000_000L
        val first = GuardNotification.notifyLockFailedForTest(now, "失败：发送失败（无 ACK）")
        assertTrue(first.notified)
        val second = GuardNotification.notifyLockFailedForTest(now + 10_000L, "失败：发送失败（无 ACK）")
        assertFalse("60s 内同文案去重", second.notified)
        // 不同文案不受同文案去重影响。
        val other = GuardNotification.notifyLockFailedForTest(now + 10_000L, "拦截：车况异常")
        assertTrue(other.notified)
    }

    @Test
    fun `dedupe window expires after 60s`() {
        val now = 2_000_000L
        val first = GuardNotification.notifyLockFailedForTest(now, "失败：发送失败（无 ACK）")
        assertTrue(first.notified)
        val after = GuardNotification.notifyLockFailedForTest(now + GuardNotification.DEDUPE_MS + 1, "失败：发送失败（无 ACK）")
        assertTrue("跨过 60s 窗口应再次可发", after.notified)
    }

    @Test
    fun `dedupe snapshot records text timestamps`() {
        val now = 3_000_000L
        GuardNotification.notifyLockFailedForTest(now, "失败：发送失败（无 ACK）")
        val snap = GuardNotification.dedupeSnapshot()
        assertEquals(1, snap.size)
        assertEquals(now, snap[GuardNotification.TEXT_LOCK_FAILED])
    }

    // ---- 撤销语义 ----

    @Test
    fun `cancel uses dedicated notification id`() {
        // 撤销只作用于告警专用 ID，不影响前台(4101)/门态拦截(4102)。
        assertEquals(4103, GuardNotification.NOTIF_ID)
        assertTrue(GuardNotification.NOTIF_ID != 4101)
        assertTrue(GuardNotification.NOTIF_ID != 4102)
    }

    @Test
    fun `channel id matches spec`() {
        assertEquals("guard_alert", GuardNotification.CHANNEL_ID)
    }
}
