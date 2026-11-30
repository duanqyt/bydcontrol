package com.dphonor.roadbook.protocol.real

import android.content.SharedPreferences
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.TriggerSource
import com.dphonor.roadbook.core.protocol.CloudChannel
import com.dphonor.roadbook.protocol.fake.FakeCloudChannel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudRouteTest {

    private fun fakePrefs(entries: Map<String, String> = emptyMap()): SharedPreferences {
        val store = HashMap<String, String?>(entries)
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

    private fun request() = com.dphonor.roadbook.core.domain.CommandRequest(
        action = ActionId.LOCK,
        trigger = TriggerSource.TEST,
        createdAt = 0L,
    )

    private fun route(
        prefs: SharedPreferences,
        di: CloudChannel,
        watch: CloudChannel,
    ): CloudRoute = CloudRoute(
        prefs = prefs,
        vin = "VIN-1",
        diFactory = { _, _ -> di },
        watchFactory = { _, _ -> watch },
    )

    @Test
    fun `hasAccount true selects Di channel`() = runTest {
        val prefs = fakePrefs(
            mapOf(
                DiCloudChannel.KEY_IDENTIFIER to "account",
                DiCloudChannel.KEY_PASSWORD to "pwd",
            ),
        )
        val di = FakeCloudChannel()
        val watch = FakeCloudChannel()
        val route = route(prefs, di, watch)

        assertTrue(route.hasAccount())

        route.execute(request())

        assertEquals(1, di.sent.size)
        assertTrue(watch.sent.isEmpty())
    }

    @Test
    fun `hasAccount false selects watch channel`() = runTest {
        val prefs = fakePrefs()
        val di = FakeCloudChannel()
        val watch = FakeCloudChannel()
        val route = route(prefs, di, watch)

        assertFalse(route.hasAccount())

        route.execute(request())

        assertTrue(di.sent.isEmpty())
        assertEquals(1, watch.sent.size)
    }

    @Test
    fun `hasAccount false when only identifier or only password present`() {
        val onlyId = fakePrefs(mapOf(DiCloudChannel.KEY_IDENTIFIER to "account"))
        val onlyPwd = fakePrefs(mapOf(DiCloudChannel.KEY_PASSWORD to "pwd"))

        assertFalse(route(onlyId, FakeCloudChannel(), FakeCloudChannel()).hasAccount())
        assertFalse(route(onlyPwd, FakeCloudChannel(), FakeCloudChannel()).hasAccount())
    }

    @Test
    fun `execute result is passed through from selected channel`() = runTest {
        val prefs = fakePrefs(
            mapOf(
                DiCloudChannel.KEY_IDENTIFIER to "account",
                DiCloudChannel.KEY_PASSWORD to "pwd",
            ),
        )
        val di = FakeCloudChannel()
        val route = route(prefs, di, FakeCloudChannel())
        val req = request()

        val result = route.execute(req)

        assertTrue(result is CommandResult.Confirmed)
        assertEquals(req.id, (result as CommandResult.Confirmed).requestId)
    }
}
