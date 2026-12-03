package com.dphonor.roadbook.protocol.real

import android.content.SharedPreferences
import com.dphonor.bydguard.watch.WatchApiClient
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 纯 JVM 单测：不联网。通过覆写 [RecordingClient.post] 隔离 HTTP，
 * 只验证 session restore、commandType 映射、tbox_version/auto_type 会话读取、Ac 参数、轮询语义。
 *
 * 字段映射已不再在本类猜测，统一走 WatchVehicleFetcher + CloudStatusBridge（见 RealResponseReplayTest）。
 */
class CloudControlChannelTest {

    private fun lockReq() = com.dphonor.roadbook.core.domain.CommandRequest(
        action = com.dphonor.roadbook.core.domain.ActionId.LOCK,
        trigger = com.dphonor.roadbook.core.domain.TriggerSource.TEST,
        createdAt = 0L,
    )

    private fun acReq(tempC: Double, minutes: Int) = com.dphonor.roadbook.core.domain.CommandRequest(
        action = com.dphonor.roadbook.core.domain.ActionId.AC_ON,
        args = com.dphonor.roadbook.core.domain.CommandArgs.Ac(
            tempC = tempC, minutes = minutes, cycle = com.dphonor.roadbook.core.model.Cycle.FRESH,
        ),
        trigger = com.dphonor.roadbook.core.domain.TriggerSource.TEST,
        createdAt = 0L,
    )

    /** 可编程 fake：post() 返回预设 JSON，并记录全部请求。 */
    private class RecordingClient(
        private val responses: MutableMap<String, String> = mutableMapOf(),
    ) : WatchApiClient() {
        val posts = mutableListOf<Pair<String, String>>()
        val controlSerials = mutableListOf<String>()
        val controlTypes = mutableListOf<String>()
        val controlParams = mutableListOf<String>()
        var resultPayload: JSONObject = JSONObject().put("controlState", 2)
        var awakeCount = 0

        override fun post(path: String, bodyJson: String, serviceTime: String): String {
            posts.add(path to bodyJson)
            return responses[path] ?: "{}"
        }

        override fun remoteControl(
            vin: String, tboxVersion: String, requestSerial: String, autoType: String,
            commandPwd: String, commandType: String, controlParamsMap: String,
            version: String, deviceType: String,
        ): JSONObject {
            controlSerials.add(requestSerial)
            controlTypes.add(commandType)
            controlParams.add(controlParamsMap)
            return JSONObject().put("uuid", requestSerial)
        }

        override fun remoteControlResult(
            vin: String, tboxVersion: String, requestSerial: String,
            commandType: String, version: String, deviceType: String,
        ): JSONObject = resultPayload

        override fun remoteAwake(vin: String): JSONObject {
            awakeCount++
            return JSONObject()
        }
    }

    private fun sessionJson(
        tboxVersion: String = "",
        autoType: String = "",
        passWord: String = "",
    ): String = JSONObject()
        .put("watch_imei", "test-imei-32bytes-base64==")
        .put("sign_token", "sign-token-abc")
        .put("encry_token", "encry-token-xyz")
        .put("app_channel", "100001")
        .put("identifier", "user-123")
        .put("identifier_type", "1")
        .put("objective", "LGXV1234567890")
        .put("vehicle_brand", "BYD")
        .put("app_version", "470")
        .put("soft_type", "0")
        .put("terminal_type", "1002")
        .put("pass_word", passWord)
        .put("support", "")
        .put("time_base", java.lang.Long.valueOf(0L))
        .apply {
            if (tboxVersion.isNotEmpty()) put("tbox_version", tboxVersion)
            if (autoType.isNotEmpty()) put("auto_type", autoType)
        }
        .toString()

    private fun fakePrefs(json: String?): SharedPreferences {
        val store = HashMap<String, String?>()
        store[CloudControlChannel.SESSION_KEY] = json
        return object : SharedPreferences {
            override fun getAll(): MutableMap<String, *> = HashMap<String, Any?>(store)
            override fun getString(key: String, defValue: String?): String? = store[key] ?: defValue
            override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = defValues
            override fun getInt(key: String, defValue: Int): Int = defValue
            override fun getLong(key: String, defValue: Long): Long = defValue
            override fun getFloat(key: String, defValue: Float): Float = defValue
            override fun getBoolean(key: String, defValue: Boolean): Boolean = defValue
            override fun contains(key: String): Boolean = store.containsKey(key)
            override fun edit(): SharedPreferences.Editor = throw IllegalStateException("read-only fake")
            override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
            override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        }
    }

    private fun channelWith(client: RecordingClient, json: String = sessionJson()) =
        CloudControlChannel(fakePrefs(json), "VIN", client = client)

    // ---- 1. session restore + tbox_version/auto_type ----

    @Test
    fun `login restores session into WatchApiClient`() = runTest {
        val client = RecordingClient()
        val channel = channelWith(client)

        val result = channel.login()

        assertTrue(result.isSuccess)
        assertEquals("sign-token-abc", client.getSignToken())
        assertEquals("encry-token-xyz", client.getEncryToken())
        assertEquals("100001", client.getAppChannel())
        assertEquals("user-123", client.getIdentifier())
        assertEquals("LGXV1234567890", client.getObjective())
        assertEquals("BYD", client.getVehicleBrand())
        assertTrue(channel.state.value is com.dphonor.roadbook.core.protocol.CloudState.Ready)
    }

    @Test
    fun `requestSerial is dashless uppercase`() = runTest {
        val client = RecordingClient()
        val channel = channelWith(client)
        channel.login()
        channel.execute(lockReq())

        val serial = client.controlSerials[0]
        // 去横线 + 大写 → 32 位 hex
        assertEquals(32, serial.length)
        assertEquals(serial.uppercase(), serial)
        assertTrue(!serial.contains("-"))
    }

    @Test
    fun `login without session fails and degrades`() = runTest {
        val channel = CloudControlChannel(fakePrefs(null), "VIN", client = RecordingClient())

        val result = channel.login()

        assertTrue(result.isFailure)
        assertTrue(channel.state.value is com.dphonor.roadbook.core.protocol.CloudState.Degraded)
    }

    @Test
    fun `login with corrupt session json fails`() = runTest {
        val channel = CloudControlChannel(fakePrefs("{not-json"), "VIN", client = RecordingClient())

        val result = channel.login()

        assertTrue(result.isFailure)
        assertTrue(channel.state.value is com.dphonor.roadbook.core.protocol.CloudState.Degraded)
    }

    // ---- 2. commandType 映射 ----

    @Test
    fun `action to commandType mapping`() {
        val client = RecordingClient()
        val channel = channelWith(client)

        assertEquals("OPENDOOR", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.UNLOCK))
        assertEquals("LOCKDOOR", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.LOCK))
        assertEquals("OPENAIR", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.AC_ON))
        assertEquals("CLOSEAIR", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.AC_OFF))
        assertEquals("OPENTRUNK", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.TRUNK_OPEN))
        assertEquals("CLOSETRUNK", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.TRUNK_CLOSE))
        assertEquals("FLASHLIGHTNOWHISTLE", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.FLASH))
        assertEquals("FINDCAR", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.FIND))
        assertEquals("CLOSEWINDOW", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.WINDOWS_CLOSE))
        assertEquals("DOWNWINDOW", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.WINDOWS_VENT))
        assertEquals("RUNENGINENODRIVE", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.ENGINE_START))
        // ENGINE_STOP(VPDREMOTEPOWER) defaults to disabled (unverified assumption, P1-9).
        assertNull(channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.ENGINE_STOP))
        assertNull(channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.SEAT_CLIMATE))
    }

    @Test
    fun `engine stop cloud command gated by runtime switch`() {
        val client = RecordingClient()
        val enabledPrefs = object : SharedPreferences by fakePrefs(sessionJson()) {
            override fun getBoolean(key: String, defValue: Boolean): Boolean =
                if (key == CloudControlChannel.ENGINE_STOP_ENABLED_KEY) true else defValue
        }
        val channel = CloudControlChannel(enabledPrefs, "VIN", client = client)

        // With cloud.engine_stop.enabled explicitly on, VPDREMOTEPOWER is allowed.
        assertEquals(
            "VPDREMOTEPOWER",
            channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.ENGINE_STOP),
        )
    }

    // ---- 3. Ac 参数 5 键集 ----

    @Test
    fun `ac params use official 5 key set`() = runTest {
        val client = RecordingClient()
        client.resultPayload = JSONObject().put("controlState", 2)
        val channel = channelWith(client)
        channel.login()
        channel.execute(acReq(tempC = 24.0, minutes = 20))

        val p = JSONObject(client.controlParams[0])
        // t = coerce(24,17,33)-16 = 8
        assertEquals(8, p.optInt("copilotSettingTemp"))
        assertEquals(8, p.optInt("mainSettingTemp"))
        assertEquals(2, p.optInt("cycleMode"))
        assertEquals(4, p.optInt("remoteMode"))
        // 20min → 档位 3
        assertEquals(3, p.optInt("timeSpan"))
        // 只含 5 键，不猜多余字段
        assertEquals(5, p.keys().asSequence().toList().size)
    }

    @Test
    fun `ac temp code clamps to range`() = runTest {
        val client = RecordingClient()
        client.resultPayload = JSONObject().put("controlState", 2)
        val channel = channelWith(client)
        channel.login()
        channel.execute(acReq(tempC = 50.0, minutes = 30))

        val p = JSONObject(client.controlParams[0])
        // coerce(50,17,33)=33 → 33-16=17
        assertEquals(17, p.optInt("mainSettingTemp"))
        // 30min → 档位 5
        assertEquals(5, p.optInt("timeSpan"))
    }

    // ---- 4. 轮询成功判定 controlState==2 / res==1 ----

    @Test
    fun `poll success on controlState 2`() = runTest {
        val client = RecordingClient()
        client.resultPayload = JSONObject().put("controlState", 2)
        val channel = channelWith(client)
        channel.login()

        val r = channel.execute(lockReq())

        assertTrue(r is com.dphonor.roadbook.core.domain.CommandResult.Confirmed)
    }

    @Test
    fun `poll success on res 1 without controlState`() = runTest {
        val client = RecordingClient()
        // 废外层 result 字段：只有 res=1
        client.resultPayload = JSONObject().put("res", 1)
        val channel = channelWith(client)
        channel.login()

        val r = channel.execute(lockReq())

        assertTrue(r is com.dphonor.roadbook.core.domain.CommandResult.Confirmed)
    }

    @Test
    fun `outer result field is ignored`() = runTest {
        val client = RecordingClient()
        // 外层 result=0 不再是成功判据，controlState 缺失且 res 缺失 → 不确认
        client.resultPayload = JSONObject().put("result", 0)
        val channel = CloudControlChannel(
            fakePrefs(sessionJson()), "VIN", client = client, pollAttempts = 2, pollIntervalMs = 1,
        )
        channel.login()

        val r = channel.execute(lockReq())

        assertTrue(r is com.dphonor.roadbook.core.domain.CommandResult.Failed)
    }
}
