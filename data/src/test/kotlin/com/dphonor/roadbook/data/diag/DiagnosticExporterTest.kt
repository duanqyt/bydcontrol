package com.dphonor.roadbook.data.diag

import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.log.CommandLogEntry
import com.dphonor.roadbook.core.log.LogChannel
import com.dphonor.roadbook.core.log.LogOutcome
import com.dphonor.roadbook.core.log.LogPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 诊断包脱敏 / JSON 结构 / 7 天清理判断单测（ROADMAP E4）。 */
class DiagnosticExporterTest {

    private fun entry(
        at: Long,
        outcome: LogOutcome,
        title: String,
        evidence: String? = null,
        reason: String? = null,
    ) = CommandLogEntry(
        seq = 1,
        requestId = "req",
        at = at,
        channel = LogChannel.BLE,
        phase = LogPhase.RESULT,
        outcome = outcome,
        title = title,
        action = ActionId.LOCK,
        evidence = evidence,
        reasonCode = reason,
    )

    private fun inputs(
        operationLog: List<String> = emptyList(),
        commandLog: List<CommandLogEntry> = emptyList(),
        rssi: List<Pair<Long, Int>> = emptyList(),
        nowAt: Long = 1_000_000L,
    ) = DiagInputs(
        device = DiagBundle.DeviceInfo(
            model = "Pixel 8",
            androidVersion = "14",
            sdkInt = 34,
            appVersion = "1.2.3",
            appVersionCode = 42,
        ),
        bleState = "READY",
        rssiLast = rssi.lastOrNull()?.second ?: -160,
        rssiSamples = rssi.ifEmpty { listOf(0L to -160) },
        operationLog = operationLog,
        hasKey = true,
        cloudState = "READY",
        cloudValidityMask = DiagBundle.CloudDiag.MASK_SIGN or DiagBundle.CloudDiag.MASK_ENCRY,
        automation = DiagBundle.AutomationDiag(
            autoUnlock = true,
            autoLock = false,
            cloudFallback = false,
            pausedUntil = 0L,
        ),
        commandLog = commandLog,
        nowAt = nowAt,
    )

    // ---- 脱敏铁律 ----

    @Test
    fun `dk vin mac plate session tokens never appear in bundle`() {
        val bundle = DiagAssembler.assemble(
            inputs(
                operationLog = listOf(
                    "DK=DB49FB12ABCD9078 授权成功",
                    "VIN LSVAU2180N2185733 已绑定",
                    "车机 MAC AA:BB:CC:DD:EE:FF 连接",
                    "车牌 京A12345 拉取车况",
                    "session sign_token=abcdef0123456789 写入",
                ),
                commandLog = listOf(
                    entry(
                        at = 900_000L,
                        outcome = LogOutcome.FAILED,
                        title = "锁车失败",
                        evidence = "auth=112233445566778899aabbccddeeff00 vin=LSVAU2180N2185733",
                        reason = "E_AUTH",
                    ),
                ),
            ),
        )
        val json = DiagJson.toJson(bundle)
        // DK hex / VIN / 完整 MAC / 车牌 / token 全文都不得出现在包里。
        assertFalse(json.contains("DB49FB12ABCD9078", ignoreCase = true))
        assertFalse(json.contains("LSVAU2180N2185733", ignoreCase = true))
        assertFalse(json.contains("AA:BB:CC:DD:EE:FF", ignoreCase = true))
        assertFalse(json.contains("AABBCCDDEEFF", ignoreCase = true))
        assertFalse(json.contains("京A12345"))
        assertFalse(json.contains("abcdef0123456789"))
        assertFalse(json.contains("112233445566778899aabbccddeeff00"))
        // MAC 允许保留后 4 位掩码（…EEFF）。
        assertTrue(json.contains("…EEFF"))
    }

    @Test
    fun `maskMac keeps last four digits only`() {
        assertEquals("…EEFF", DiagMasking.maskMac("AA:BB:CC:DD:EE:FF"))
        assertEquals("…EEFF", DiagMasking.maskMac("AA-BB-CC-DD-EE-FF"))
        assertEquals("…EEFF", DiagMasking.maskMac("aabbccddeeff"))
        assertEquals("****", DiagMasking.maskMac("AB"))
    }

    @Test
    fun `operation log capped at 20 entries`() {
        val many = (1..30).map { "日志 $it 状态正常" }
        val bundle = DiagAssembler.assemble(inputs(operationLog = many))
        assertEquals(20, bundle.ble.operationLog.size)
        assertEquals("日志 11 状态正常", bundle.ble.operationLog.first().text)
        assertEquals("日志 30 状态正常", bundle.ble.operationLog.last().text)
    }

    @Test
    fun `rssi samples capped at 60`() {
        val samples = (1..100).map { (it * 1000L) to -(60 + it) }
        val bundle = DiagAssembler.assemble(inputs(rssi = samples))
        assertEquals(60, bundle.ble.rssiSamples.size)
        // stdlib takeLast(60) 的首样本是第 41 个（-101）；顺序与输入一致。
        assertEquals(-101, bundle.ble.rssiSamples.first().rssi)
        assertEquals(-160, bundle.ble.rssiSamples.last().rssi)
    }

    @Test
    fun `recent errors capped at 5 newest first`() {
        val errors = (1..8).map {
            entry(at = it * 1000L, outcome = LogOutcome.FAILED, title = "错误 $it", reason = "E$it")
        } + entry(at = 9_500L, outcome = LogOutcome.CONFIRMED, title = "成功", reason = null)
        val bundle = DiagAssembler.assemble(inputs(commandLog = errors, nowAt = 10_000L))
        assertEquals(5, bundle.recentErrors.size)
        assertEquals("错误 8", bundle.recentErrors.first().message)
        assertEquals("错误 4", bundle.recentErrors.last().message)
    }

    @Test
    fun `confirmed entries are not errors`() {
        val bundle = DiagAssembler.assemble(
            inputs(commandLog = listOf(entry(1L, LogOutcome.CONFIRMED, "成功"), entry(2L, LogOutcome.BLOCKED, "被拦"))),
        )
        assertEquals(1, bundle.recentErrors.size)
        assertEquals("BLOCKED", bundle.recentErrors.first().outcome)
    }

    // ---- JSON 结构 ----

    @Test
    fun `json roundtrip keeps structure`() {
        val bundle = DiagAssembler.assemble(
            inputs(
                operationLog = listOf("锁车 已确认（120ms）"),
                commandLog = listOf(entry(1L, LogOutcome.FAILED, "解锁失败", reason = "E_BUSY")),
                rssi = listOf(1L to -70, 2L to -68),
            ),
        )
        val json = DiagJson.toJson(bundle)
        val parsed = DiagJson.fromJson(json)
        assertNotNull(parsed)
        parsed!!.let { p ->
            assertEquals(bundle.device.model, p.device.model)
            assertEquals(bundle.device.sdkInt, p.device.sdkInt)
            assertEquals(bundle.ble.state, p.ble.state)
            assertEquals(bundle.ble.rssiSamples.size, p.ble.rssiSamples.size)
            assertEquals(bundle.ble.operationLog.size, p.ble.operationLog.size)
            assertEquals(bundle.cloud.validityMask, p.cloud.validityMask)
            assertEquals(bundle.automation.autoUnlock, p.automation.autoUnlock)
            assertEquals(bundle.recentErrors.size, p.recentErrors.size)
            assertEquals(bundle.recentErrors.first().reasonCode, p.recentErrors.first().reasonCode)
        }
    }

    @Test
    fun `json contains schema and section keys`() {
        val json = DiagJson.toJson(DiagAssembler.assemble(inputs()))
        assertTrue(json.contains("\"schema\":1"))
        assertTrue(json.contains("\"device\""))
        assertTrue(json.contains("\"ble\""))
        assertTrue(json.contains("\"cloud\""))
        assertTrue(json.contains("\"automation\""))
        assertTrue(json.contains("\"recentErrors\""))
        assertTrue(json.contains("\"validityMask\""))
    }

    @Test
    fun `json decode rejects malformed input`() {
        assertNull(DiagJson.fromJson("not json"))
        assertNull(DiagJson.fromJson(""))
        assertNull(DiagJson.fromJson("{\"schema\":1}"))
    }

    // ---- 7 天清理判断 ----

    @Test
    fun `retention boundary - 7 days plus 1ms expired`() {
        val createdAt = 1_000_000L
        val keep = DiagRetention.KEEP_DAYS * 24L * 60L * 60L * 1000L
        val fileName = DiagRetention.fileNameFor(createdAt, 1)
        assertFalse(DiagRetention.isExpired(fileName, createdAt + keep))
        assertTrue(DiagRetention.isExpired(fileName, createdAt + keep + 1))
    }

    @Test
    fun `retention - fresh file kept`() {
        val fileName = DiagRetention.fileNameFor(1_000_000L, 2)
        assertFalse(DiagRetention.isExpired(fileName, 1_000_000L + 60_000L))
    }

    @Test
    fun `unparsable file names are treated as expired`() {
        assertTrue(DiagRetention.isExpired("garbage.txt", 10L))
        assertTrue(DiagRetention.isExpired("diag-abc-1.json", 10L))
        assertTrue(DiagRetention.isExpired("diag-0-1.json", 10L))
        assertFalse(DiagRetention.isExpired("diag-1000000-3.json", 1_000_000L))
    }
}
