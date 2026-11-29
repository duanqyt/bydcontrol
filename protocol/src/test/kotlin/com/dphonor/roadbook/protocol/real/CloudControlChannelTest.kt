package com.dphonor.roadbook.protocol.real

import android.content.SharedPreferences
import com.dphonor.bydguard.watch.WatchApiClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 纯 JVM 单测：不联网。通过覆写 [RecordingClient.post] 隔离 HTTP，
 * 只验证 session restore、commandType 映射、VehiclePatch 字段映射。
 */
class CloudControlChannelTest {

    /** 可编程 fake：post() 返回预设 JSON，并记录全部请求。 */
    private class RecordingClient(
        private val responses: MutableMap<String, String> = mutableMapOf(),
    ) : WatchApiClient() {
        val posts = mutableListOf<Pair<String, String>>()
        val controlSerials = mutableListOf<String>()
        val controlTypes = mutableListOf<String>()

        override fun post(path: String, bodyJson: String, serviceTime: String): String =
            responses[path] ?: "{}"

        override fun remoteControl(
            vin: String, tboxVersion: String, requestSerial: String, autoType: String,
            commandPwd: String, commandType: String, controlParamsMap: String,
            version: String, deviceType: String,
        ): JSONObject {
            controlSerials.add(requestSerial)
            controlTypes.add(commandType)
            return JSONObject().put("uuid", requestSerial)
        }

        override fun remoteControlResult(
            vin: String, tboxVersion: String, requestSerial: String,
            commandType: String, version: String, deviceType: String,
        ): JSONObject = JSONObject().put("result", 0)

        override fun remoteAwake(vin: String): JSONObject = JSONObject()
    }

    private fun sessionJson(): String = JSONObject()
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
        .put("pass_word", "")
        .put("support", "")
        .put("time_base", java.lang.Long.valueOf(0L))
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

    // ---- 1. session restore ----

    @Test
    fun `login restores session into WatchApiClient`() = kotlinx.coroutines.test.runTest {
        val client = RecordingClient()
        val channel = CloudControlChannel(fakePrefs(sessionJson()), "LGXV1234567890", client = client)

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
    fun `login without session fails and degrades`() = kotlinx.coroutines.test.runTest {
        val channel = CloudControlChannel(fakePrefs(null), "VIN", client = RecordingClient())

        val result = channel.login()

        assertTrue(result.isFailure)
        assertTrue(channel.state.value is com.dphonor.roadbook.core.protocol.CloudState.Degraded)
    }

    @Test
    fun `login with corrupt session json fails`() = kotlinx.coroutines.test.runTest {
        val channel = CloudControlChannel(fakePrefs("{not-json"), "VIN", client = RecordingClient())

        val result = channel.login()

        assertTrue(result.isFailure)
        assertTrue(channel.state.value is com.dphonor.roadbook.core.protocol.CloudState.Degraded)
    }

    // ---- 2. commandType 映射 ----

    @Test
    fun `action to commandType mapping`() {
        val client = RecordingClient()
        val channel = CloudControlChannel(fakePrefs(sessionJson()), "VIN", client = client)

        assertEquals("OPENDOOR", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.UNLOCK))
        assertEquals("LOCKDOOR", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.LOCK))
        assertEquals("OPENAIR", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.AC_ON))
        assertEquals("CLOSEAIR", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.AC_OFF))
        assertEquals("OPENTRUNK", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.TRUNK_OPEN))
        assertEquals("FLASHLIGHTNOWHISTLE", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.FLASH))
        assertEquals("FINDCAR", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.FIND))
        assertEquals("CLOSEWINDOW", channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.WINDOWS_CLOSE))
        assertNull(channel.commandTypeOf(com.dphonor.roadbook.core.domain.ActionId.SEAT_CLIMATE))
    }

    // ---- 3. VehiclePatch 字段映射 ----

    @Test
    fun `snapshot json maps to VehiclePatch`() {
        val client = RecordingClient()
        val channel = CloudControlChannel(fakePrefs(sessionJson()), "VIN", client = client)
        val o = JSONObject()
            .put("doorLockStatus", "1")
            .put("engineStatus", "0")
            .put("chargingState", "1")
            .put("trunkStatus", "0")
            .put("batteryPercent", 78)
            .put("evBatteryRange", 320)
            .put("fuelPercent", 55)
            .put("velocity", 0)
            .put("odometer", 12345)
            .put("interiorTemperature", 22.5)
            .put("externalTemperature", 18.0)
            .put("tirePressureFL", 250)
            .put("tirePressureFR", 251)
            .put("tirePressureRL", 248)
            .put("tirePressureRR", 249)
            .put("acStatus", "1")
            .put("acTargetTemp", 24.0)

        val patch = channel.mapPatch(o, at = 42L)
        val f = patch.fields

        assertEquals(true, (f[com.dphonor.roadbook.core.model.VehicleField.LOCKED]
            as com.dphonor.roadbook.core.model.Field<*>).value)
        assertEquals(false, (f[com.dphonor.roadbook.core.model.VehicleField.ENGINE_ON]
            as com.dphonor.roadbook.core.model.Field<*>).value)
        assertEquals(true, (f[com.dphonor.roadbook.core.model.VehicleField.CHARGING]
            as com.dphonor.roadbook.core.model.Field<*>).value)
        assertEquals(78, (f[com.dphonor.roadbook.core.model.VehicleField.BATTERY]
            as com.dphonor.roadbook.core.model.Field<*>).value)
        assertEquals(320, (f[com.dphonor.roadbook.core.model.VehicleField.EV_RANGE]
            as com.dphonor.roadbook.core.model.Field<*>).value)
        assertEquals(55, (f[com.dphonor.roadbook.core.model.VehicleField.FUEL]
            as com.dphonor.roadbook.core.model.Field<*>).value)
        assertEquals(12345, (f[com.dphonor.roadbook.core.model.VehicleField.MILEAGE]
            as com.dphonor.roadbook.core.model.Field<*>).value)
        assertEquals(22.5, (f[com.dphonor.roadbook.core.model.VehicleField.INSIDE_TEMP]
            as com.dphonor.roadbook.core.model.Field<*>).value)
        assertEquals(18.0, (f[com.dphonor.roadbook.core.model.VehicleField.OUTSIDE_TEMP]
            as com.dphonor.roadbook.core.model.Field<*>).value)
        assertEquals(250, (f[com.dphonor.roadbook.core.model.VehicleField.TIRE_0]
            as com.dphonor.roadbook.core.model.Field<*>).value)
        assertEquals(249, (f[com.dphonor.roadbook.core.model.VehicleField.TIRE_3]
            as com.dphonor.roadbook.core.model.Field<*>).value)
        val ac = (f[com.dphonor.roadbook.core.model.VehicleField.AC]
            as com.dphonor.roadbook.core.model.Field<*>).value
            as com.dphonor.roadbook.core.model.AcState
        assertEquals(true, ac.on)
        assertEquals(24.0, ac.targetC!!, 0.001)
        // 来源和时间戳
        assertEquals(com.dphonor.roadbook.core.model.Source.CLOUD,
            (f[com.dphonor.roadbook.core.model.VehicleField.LOCKED]
                as com.dphonor.roadbook.core.model.Field<*>).source)
        assertEquals(42L, (f[com.dphonor.roadbook.core.model.VehicleField.LOCKED]
            as com.dphonor.roadbook.core.model.Field<*>).at)
        // 缺失字段不出现
        assertNotNull(f[com.dphonor.roadbook.core.model.VehicleField.TRUNK])
        assertNull(f[com.dphonor.roadbook.core.model.VehicleField.DOOR_TRUNK])
    }

    @Test
    fun `snapshot unknown string values are dropped`() {
        val client = RecordingClient()
        val channel = CloudControlChannel(fakePrefs(sessionJson()), "VIN", client = client)
        val o = JSONObject().put("doorLockStatus", "unknown")

        val patch = channel.mapPatch(o, at = 1L)

        assertNull(patch.fields[com.dphonor.roadbook.core.model.VehicleField.LOCKED])
    }
}
