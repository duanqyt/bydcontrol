package com.dphonor.roadbook.widget

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.dphonor.roadbook.core.domain.ActionId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** WidgetConfigPrefs roundtrip 单测（Robolectric 内存 SharedPreferences）。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetConfigPrefsTest {

    private fun prefs(): android.content.SharedPreferences =
        androidx.test.core.app.ApplicationProvider
            .getApplicationContext<Context>()
            .getSharedPreferences(WidgetConfigPrefs.PREFS_NAME, Context.MODE_PRIVATE)

    @Test
    fun `roundtrip keeps size slots alpha and switches`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = WidgetConfigPrefs(prefs())
        val cfg = WidgetConfig(
            size = WidgetSize.W4X3,
            slots = listOf(
                ActionId.UNLOCK, ActionId.LOCK, ActionId.TRUNK_OPEN, ActionId.TRUNK_CLOSE,
                ActionId.AC_ON, ActionId.AC_OFF, ActionId.FLASH, ActionId.FIND,
            ),
            backgroundAlpha = 0x99,
            confirmBeforeSend = true,
            keepScreenOnRefresh = true,
        )
        store.save(ctx, 42, cfg)
        val loaded = store.load(ctx, 42)
        assertEquals(cfg.size, loaded.size)
        assertEquals(cfg.slots, loaded.slots)
        assertEquals(0x99, loaded.backgroundAlpha)
        assertTrue(loaded.confirmBeforeSend)
        assertTrue(loaded.keepScreenOnRefresh)
    }

    @Test
    fun `default when no entry`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = WidgetConfigPrefs(prefs())
        val cfg = store.load(ctx, 7)
        assertEquals(WidgetConfig.defaultFor(WidgetSize.W4X2), cfg)
    }

    @Test
    fun `deleteFor clears keys`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = WidgetConfigPrefs(prefs())
        store.save(ctx, 9, WidgetConfig.defaultFor(WidgetSize.W1X1))
        assertTrue(prefs().contains(WidgetConfigPrefs.sizeKey(9)))
        store.deleteFor(9)
        assertNull(prefs().getString(WidgetConfigPrefs.sizeKey(9), null))
        assertNull(prefs().getString(WidgetConfigPrefs.slotKey(0, 9), null))
    }

    @Test
    fun `alpha clamped to valid range`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val store = WidgetConfigPrefs(prefs())
        val over = WidgetConfig(
            size = WidgetSize.W4X2,
            slots = WidgetConfig.defaultSlots(WidgetSize.W4X2),
            backgroundAlpha = 300,
            confirmBeforeSend = false,
            keepScreenOnRefresh = false,
        )
        store.save(ctx, 11, over)
        assertEquals(WidgetConfig.ALPHA_MAX, store.load(ctx, 11).backgroundAlpha)
        val under = over.copy(backgroundAlpha = -5)
        store.save(ctx, 11, under)
        assertEquals(WidgetConfig.ALPHA_MIN, store.load(ctx, 11).backgroundAlpha)
    }
}
