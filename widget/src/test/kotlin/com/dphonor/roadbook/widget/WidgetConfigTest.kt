package com.dphonor.roadbook.widget

import com.dphonor.roadbook.core.catalog.ActionCatalog
import com.dphonor.roadbook.core.domain.ActionId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** WidgetConfig 槽位解析 / 默认布局 / AC 智能键解析单测（ROADMAP F7）。 */
class WidgetConfigTest {

    @Test
    fun `default slots per size match spec`() {
        assertEquals(listOf(ActionId.LOCK), WidgetConfig.defaultSlots(WidgetSize.W1X1))
        assertEquals(
            listOf(
                ActionId.UNLOCK, ActionId.LOCK, ActionId.TRUNK_OPEN, ActionId.FLASH,
            ),
            WidgetConfig.defaultSlots(WidgetSize.W4X1),
        )
        assertEquals(
            listOf(
                ActionId.UNLOCK, ActionId.LOCK, ActionId.TRUNK_OPEN,
                ActionId.AC_ON, ActionId.FLASH, ActionId.FIND,
            ),
            WidgetConfig.defaultSlots(WidgetSize.W4X2),
        )
        assertEquals(
            listOf(
                ActionId.UNLOCK, ActionId.LOCK, ActionId.TRUNK_OPEN, ActionId.TRUNK_CLOSE,
                ActionId.AC_ON, ActionId.AC_OFF, ActionId.FLASH, ActionId.FIND,
            ),
            WidgetConfig.defaultSlots(WidgetSize.W4X3),
        )
    }

    @Test
    fun `padded slots truncate and pad to size`() {
        val cfg = WidgetConfig(
            size = WidgetSize.W4X1,
            slots = listOf(ActionId.UNLOCK, ActionId.LOCK, ActionId.FLASH, ActionId.FIND, ActionId.AC_ON),
            backgroundAlpha = 0x33,
            confirmBeforeSend = false,
            keepScreenOnRefresh = false,
        )
        assertEquals(4, cfg.paddedSlots.size)
        assertEquals(ActionId.FIND, cfg.paddedSlots[3])
        assertNull(cfg.paddedSlots.getOrNull(4))

        val short = WidgetConfig(
            size = WidgetSize.W4X2,
            slots = listOf(ActionId.LOCK),
            backgroundAlpha = 0x33,
            confirmBeforeSend = false,
            keepScreenOnRefresh = false,
        )
        assertEquals(6, short.paddedSlots.size)
        assertEquals(ActionId.LOCK, short.paddedSlots[0])
        assertNull(short.paddedSlots[1])
    }

    @Test
    fun `resolve ac smart toggle flips on cached state`() {
        assertEquals("AC_OFF", resolveSlotCommand(ActionId.AC_ON, acCurrentlyOn = true))
        assertEquals("AC_ON", resolveSlotCommand(ActionId.AC_ON, acCurrentlyOn = false))
        assertEquals("LOCK", resolveSlotCommand(ActionId.LOCK, acCurrentlyOn = true))
        assertEquals("UNLOCK", resolveSlotCommand(ActionId.UNLOCK, acCurrentlyOn = false))
        assertEquals("TRUNK_OPEN", resolveSlotCommand(ActionId.TRUNK_OPEN, acCurrentlyOn = true))
    }

    @Test
    fun `all slot actions exist in ActionCatalog`() {
        WidgetSize.entries.forEach { size ->
            WidgetConfig.defaultSlots(size).forEach { action ->
                if (action != null) {
                    assertTrue(ActionCatalog.byId.containsKey(action))
                }
            }
        }
    }

    @Test
    fun `resizable legacy slots keep six button order`() {
        assertEquals(
            listOf(
                ActionId.UNLOCK, ActionId.LOCK, ActionId.TRUNK_OPEN,
                ActionId.AC_ON, ActionId.FLASH, ActionId.FIND,
            ),
            WidgetConfig.RESIZABLE_DEFAULT_SLOTS,
        )
    }
}
