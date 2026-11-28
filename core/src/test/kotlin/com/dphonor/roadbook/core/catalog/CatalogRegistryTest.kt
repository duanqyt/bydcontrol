package com.dphonor.roadbook.core.catalog

import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.ConfirmMode
import com.dphonor.roadbook.core.domain.Readback
import com.dphonor.roadbook.core.model.CapabilityKey
import com.dphonor.roadbook.core.model.VehicleCapabilities
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.registry.UiContext
import com.dphonor.roadbook.core.registry.UiSlot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CatalogRegistryTest {

    private val confirmable = setOf(ConfirmMode.ALWAYS, ConfirmMode.OPTIONAL)

    private val dangerousIds = setOf(
        ActionId.TRUNK_OPEN,
        ActionId.TRUNK_CLOSE,
        ActionId.SUNROOF_CLOSE,
        ActionId.SUNROOF_OPEN,
        ActionId.ENGINE_START,
        ActionId.ENGINE_STOP,
    )

    @Test
    fun `action ids are unique and complete`() {
        val required = setOf(
            ActionId.UNLOCK,
            ActionId.LOCK,
            ActionId.TRUNK_OPEN,
            ActionId.TRUNK_CLOSE,
            ActionId.FLASH,
            ActionId.FIND,
            ActionId.WINDOWS_CLOSE,
            ActionId.WINDOWS_VENT,
            ActionId.SUNROOF_CLOSE,
            ActionId.SUNROOF_OPEN,
            ActionId.ENGINE_START,
            ActionId.ENGINE_STOP,
            ActionId.AC_ON,
            ActionId.AC_OFF,
            ActionId.SEAT_CLIMATE,
        )
        val ids = ActionCatalog.all.map { it.id }

        assertEquals(ids.size, ids.distinct().size, "action ids must be unique")
        assertEquals(ids.size, ActionCatalog.byId.size, "byId must not collapse actions")
        assertEquals(required, ids.toSet(), "every required action seed must exist")

        ActionCatalog.all.forEach { spec ->
            assertEquals(0, spec.labelRes, "${spec.id} labelRes must be the UI placeholder")
            assertTrue(spec.iconKey.isNotBlank(), "${spec.id} needs a stable icon key")
        }
    }

    @Test
    fun `action and section orders are unique`() {
        val actionOrders = ActionCatalog.all.map { it.order }
        assertEquals(
            actionOrders.size,
            actionOrders.distinct().size,
            "action orders must be unique",
        )

        val sectionOrders = SectionRegistry.all.map { it.order }
        assertEquals(
            sectionOrders.size,
            sectionOrders.distinct().size,
            "section orders must be unique",
        )
        assertEquals(
            SectionRegistry.all.size,
            SectionRegistry.byId.size,
            "section ids must be unique",
        )
        assertEquals(
            listOf(
                UiSlot.HERO,
                UiSlot.PRIMARY,
                UiSlot.QUICK,
                UiSlot.CLIMATE,
                UiSlot.SAFETY,
                UiSlot.DETAILS,
            ),
            SectionRegistry.home().map { it.slot },
        )
        assertEquals(
            listOf(UiSlot.BLE_HEADER, UiSlot.BLE_SCENES),
            SectionRegistry.ble().map { it.slot },
        )

        val defaultContext = UiContext(
            snapshot = VehicleSnapshot(),
            capabilities = VehicleCapabilities(),
        )
        assertTrue(
            SectionRegistry.all.all { it.visibleWhen(defaultContext) },
            "section seeds must be visible by default",
        )
    }

    @Test
    fun `dangerous actions require confirmation`() {
        val dangerousSpecs = ActionCatalog.all.filter { it.danger }
        assertEquals(
            dangerousIds,
            dangerousSpecs.map { it.id }.toSet(),
            "danger flags must match the high-risk action set",
        )
        dangerousSpecs.forEach { spec ->
            assertTrue(
                spec.confirm in confirmable,
                "${spec.id} is dangerous and must confirm before execution",
            )
        }

        val stateRequired = setOf(
            ActionId.LOCK,
            ActionId.UNLOCK,
            ActionId.TRUNK_OPEN,
            ActionId.TRUNK_CLOSE,
            ActionId.WINDOWS_CLOSE,
            ActionId.WINDOWS_VENT,
        )
        stateRequired.forEach { id ->
            assertEquals(
                Readback.STATE_REQUIRED,
                ActionCatalog[id].readback,
                "$id must read vehicle state back",
            )
        }

        assertEquals(
            setOf(CapabilityKey.POWER_TRUNK),
            ActionCatalog[ActionId.TRUNK_OPEN].required,
        )
        assertEquals(
            setOf(CapabilityKey.SUNROOF),
            ActionCatalog[ActionId.SUNROOF_OPEN].required,
        )
        assertEquals(
            setOf(CapabilityKey.REMOTE_START),
            ActionCatalog[ActionId.ENGINE_START].required,
        )
    }

    @Test
    fun `settings keys are unique`() {
        val keys = SettingsRegistry.all.map { it.key }
        assertEquals(keys.size, keys.distinct().size, "settings keys must be unique")
        assertEquals(
            SettingsRegistry.all.size,
            SettingsRegistry.byKey.size,
            "byKey must not collapse settings",
        )

        val userKnobs = SettingsRegistry.all.filterNot { it.advanced }
        assertEquals(8, userKnobs.size, "the seed must expose eight user knobs")
        assertEquals(
            SettingsRegistry.userKnobKeys,
            userKnobs.map { it.key }.toSet(),
            "only the documented user knobs may be non-advanced",
        )
        assertEquals(
            SettingsRegistry.all.size - 8,
            SettingsRegistry.all.count { it.advanced },
            "every other seed setting must be advanced",
        )
        SettingsRegistry.all.forEach { spec ->
            assertEquals(0, spec.titleRes, "${spec.key} titleRes must be the UI placeholder")
        }
    }
}
