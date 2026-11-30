package com.dphonor.roadbook.protocol.real

import android.content.SharedPreferences
import com.dphonor.roadbook.core.domain.ActionId
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DiCloudChannelTest {

    private fun fakePrefs(): SharedPreferences = object : SharedPreferences {
        override fun getAll(): MutableMap<String, *> = HashMap<String, Any?>()
        override fun getString(key: String, defValue: String?): String? = defValue
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String, defValue: Int): Int = defValue
        override fun getLong(key: String, defValue: Long): Long = defValue
        override fun getFloat(key: String, defValue: Float): Float = defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = defValue
        override fun contains(key: String): Boolean = false
        override fun edit(): SharedPreferences.Editor = throw IllegalStateException("read-only fake")
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    private val channel = DiCloudChannel(fakePrefs(), "VIN-1")

    @Test
    fun `commandType maps all twelve actions`() = runTest {
        val expected = mapOf(
            ActionId.UNLOCK to "OPENDOOR",
            ActionId.LOCK to "LOCKDOOR",
            ActionId.AC_ON to "OPENAIR",
            ActionId.AC_OFF to "CLOSEAIR",
            ActionId.TRUNK_OPEN to "OPENTRUNK",
            ActionId.TRUNK_CLOSE to "CLOSETRUNK",
            ActionId.FLASH to "FLASHLIGHTNOWHISTLE",
            ActionId.FIND to "FINDCAR",
            ActionId.WINDOWS_CLOSE to "CLOSEWINDOW",
            ActionId.WINDOWS_VENT to "DOWNWINDOW",
            ActionId.ENGINE_START to "RUNENGINENODRIVE",
            ActionId.ENGINE_STOP to "VPDREMOTEPOWER",
        )

        expected.forEach { (action, commandType) ->
            assertEquals(commandType, channel.commandTypeOf(action))
        }
    }

    @Test
    fun `commandType is null for unsupported actions`() = runTest {
        assertNull(channel.commandTypeOf(ActionId.SUNROOF_CLOSE))
        assertNull(channel.commandTypeOf(ActionId.SUNROOF_OPEN))
        assertNull(channel.commandTypeOf(ActionId.SEAT_CLIMATE))
    }
}
