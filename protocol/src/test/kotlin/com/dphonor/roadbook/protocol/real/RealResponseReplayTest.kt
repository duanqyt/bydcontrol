package com.dphonor.roadbook.protocol.real

import com.dphonor.bydguard.VehicleStatus
import com.dphonor.bydguard.watch.WatchVehicleFetcher
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.VehicleField
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * JVM 回放测试：把录制到的真实 P_RT_RES / P_STATUS_NOW 解密 JSON 喂进
 * [WatchVehicleFetcher.parse]（纯静态、不绑 Context）→ VehicleStatus →
 * [CloudStatusBridge.toPatch]，断言录到的真实车况值。
 *
 * fixture 缺失时（无设备/无录制环境）用 Assume 跳过，CI 不会红；
 * 有 fixture 时真实跑通，零设备零网络。
 *
 * fixture 由 MainActivity `--ez rawdump true` 经 adb pull 得到，存放于
 * protocol/src/test/resources/real/cloud_status_raw.json。
 */
class RealResponseReplayTest {

    private val fixtureName = "real/cloud_status_raw.json"

    /** 从 classpath 读 fixture；不存在返回 null（测试环境被 Assume 跳过）。 */
    private fun loadFixture(): String? =
        try {
            javaClass.classLoader.getResourceAsStream(fixtureName)?.use { it.readBytes() }
                ?.toString(Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }

    /** 从 fixture 文本里提取第一个含有效车况的 P_RT_RES JSON。 */
    private fun extractRtRes(fixture: String): JSONObject? {
        // fixture 形如：== P_RT_REQ ==\n{...}\n== P_RT_RES #0 ==\n{...}\n...== P_STATUS_NOW ==\n{...}
        for (block in fixture.split("== P_RT_RES")) {
            if (block.isBlank()) continue
            // 第一行是 " #0 ==\n" 之类标题，之后是 JSON
            val idx = block.indexOf('{')
            if (idx < 0) continue
            val jsonText = block.substring(idx)
            val o = runCatching { JSONObject(jsonText) }.getOrNull() ?: continue
            // 取 vehicleStatus 子对象（若存在），否则用整个对象
            val status = o.optJSONObject("vehicleStatus") ?: o.optJSONObject("status") ?: o
            if (status.length() > 0) return status
        }
        return null
    }

    @Test
    fun `replay real P_RT_RES into VehicleStatus and patch`() {
        val fixture = loadFixture()
        assumeTrue("fixture 不存在，跳过回放测试（无录制环境）", fixture != null)

        val rtRes = extractRtRes(fixture!!)
        assumeTrue("fixture 内无有效 P_RT_RES，跳过", rtRes != null)

        // 真实报文 → VehicleStatus（WatchVehicleFetcher.parse 纯静态）
        val status = WatchVehicleFetcher.parse(rtRes!!)
        assertNotNull(status)

        // ---- 真实值断言（来自 emulator-5556 录制，2026-11-29 第二次标定）----
        assertTrue("SOC known", status.isSocKnown)
        assertEquals(26, status.soc)
        assertEquals(6, status.rangeKm)
        assertEquals(42918L, status.totalKm)
        assertTrue("LOCKED known", status.isDoorLockKnown)
        assertTrue("LOCKED=true", status.isDoorLocked)
        // TIRE=262/257/262/260（kPa，顺序 左前/右前/左后/右后；262 kPa ≈ 2.62 bar 正常胎压）
        val tire = status.tirePressure4
        assertEquals(4, tire.size)
        assertEquals(262f, tire[0], 0.01f)
        assertEquals(257f, tire[1], 0.01f)
        assertEquals(262f, tire[2], 0.01f)
        assertEquals(260f, tire[3], 0.01f)
        assertTrue("ONLINE=true", status.isOnline)

        // ---- toPatch 端到端断言 ----
        val patch = CloudStatusBridge.toPatch(status, at = 42L)
        val f = patch.fields

        assertEquals(26, (f[VehicleField.BATTERY] as Field<*>).value)
        assertEquals(6, (f[VehicleField.EV_RANGE] as Field<*>).value)
        assertEquals(42918, (f[VehicleField.MILEAGE] as Field<*>).value)
        assertEquals(true, (f[VehicleField.LOCKED] as Field<*>).value)
        // 云端胎压字段单位已是 kPa，toPatch 直接透传（历史 bug 曾 ×100 显示 26200 kPa）
        assertEquals(262, (f[VehicleField.TIRE_0] as Field<*>).value)
        assertEquals(257, (f[VehicleField.TIRE_1] as Field<*>).value)
        assertEquals(262, (f[VehicleField.TIRE_2] as Field<*>).value)
        assertEquals(260, (f[VehicleField.TIRE_3] as Field<*>).value)
        // 来源与时间戳
        assertEquals(com.dphonor.roadbook.core.model.Source.CLOUD,
            (f[VehicleField.BATTERY] as Field<*>).source)
        assertEquals(42L, (f[VehicleField.BATTERY] as Field<*>).at)
    }
}
