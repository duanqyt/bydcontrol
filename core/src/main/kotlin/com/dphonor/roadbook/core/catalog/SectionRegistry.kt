package com.dphonor.roadbook.core.catalog

import com.dphonor.roadbook.core.registry.Overflow
import com.dphonor.roadbook.core.registry.SectionSpec
import com.dphonor.roadbook.core.registry.UiSlot

/**
 * Stable section seeds for the two registry-driven pages. Every seed keeps the default
 * `visibleWhen = { true }`; runtime presenters decide whether a section has content.
 *
 * The blueprint lists `SectionRegistry` under `:designsystem`. T008 seeds the immutable
 * [SectionSpec] list in `:core` so it stays pure JVM; the UI module can expose the same object
 * through its own binding without duplicating section ids or order.
 */
object SectionRegistry {

    val all: List<SectionSpec> = listOf(
        SectionSpec(
            id = "home.hero",
            slot = UiSlot.HERO,
            order = 10,
            overflow = Overflow.COLLAPSE,
        ),
        SectionSpec(
            id = "home.primary",
            slot = UiSlot.PRIMARY,
            order = 20,
            maxItems = 1,
            overflow = Overflow.COLLAPSE,
        ),
        SectionSpec(
            id = "home.quick",
            slot = UiSlot.QUICK,
            order = 30,
            maxItems = 6,
            overflow = Overflow.MORE_SHEET,
        ),
        SectionSpec(
            id = "home.climate",
            slot = UiSlot.CLIMATE,
            order = 40,
            maxItems = 1,
            overflow = Overflow.COLLAPSE,
        ),
        SectionSpec(
            id = "home.safety",
            slot = UiSlot.SAFETY,
            order = 50,
            maxItems = 2,
            overflow = Overflow.COLLAPSE,
        ),
        SectionSpec(
            id = "home.details",
            slot = UiSlot.DETAILS,
            order = 60,
            overflow = Overflow.SCROLL,
        ),
        SectionSpec(
            id = "ble.header",
            slot = UiSlot.BLE_HEADER,
            order = 70,
            maxItems = 1,
            overflow = Overflow.COLLAPSE,
        ),
        SectionSpec(
            id = "ble.scenes",
            slot = UiSlot.BLE_SCENES,
            order = 80,
            maxItems = 3,
            overflow = Overflow.MORE_SHEET,
        ),
    )

    private val homeSlots = setOf(
        UiSlot.HERO,
        UiSlot.PRIMARY,
        UiSlot.QUICK,
        UiSlot.CLIMATE,
        UiSlot.SAFETY,
        UiSlot.DETAILS,
    )

    private val bleSlots = setOf(UiSlot.BLE_HEADER, UiSlot.BLE_SCENES)

    val byId: Map<String, SectionSpec> = all.associateBy { it.id }

    init {
        require(all.map { it.id }.distinct().size == all.size) { "duplicate section id" }
        require(all.map { it.order }.distinct().size == all.size) { "duplicate section order" }
        require(all.map { it.slot }.distinct().size == all.size) { "duplicate section slot" }
    }

    operator fun get(id: String): SectionSpec = byId.getValue(id)

    fun forSlot(slot: UiSlot): List<SectionSpec> =
        all.filter { it.slot == slot }.sortedBy { it.order }

    fun home(): List<SectionSpec> =
        all.filter { it.slot in homeSlots }.sortedBy { it.order }

    fun ble(): List<SectionSpec> =
        all.filter { it.slot in bleSlots }.sortedBy { it.order }
}
