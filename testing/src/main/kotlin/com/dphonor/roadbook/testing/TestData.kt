package com.dphonor.roadbook.testing

import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.ChannelPolicy
import com.dphonor.roadbook.core.domain.CommandArgs
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.TriggerSource
import com.dphonor.roadbook.core.model.AcState
import com.dphonor.roadbook.core.model.Cycle
import com.dphonor.roadbook.core.model.Door
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Gear
import com.dphonor.roadbook.core.model.PowerState
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.model.Window

/**
 * Minimal deterministic fixtures for unit tests.
 *
 * [snapshot] describes a parked, locked, freshly observed car with all doors and
 * windows closed, so tests can start from a "nothing to worry about" state and
 * override only the field under test via `copy`.
 */
object TestData {

    /** Fixed epoch shared with [FakeClock.DEFAULT_START_AT_MILLIS]. */
    const val AT_MILLIS: Long = 1_700_000_000_000L
    const val VIN: String = "TESTVIN0000000000"
    const val REQUEST_ID: String = "test-request-1"
    const val IDEMPOTENCY_KEY: String = "test-idempotency-1"

    fun snapshot(
        at: Long = AT_MILLIS,
        stale: Boolean = false,
    ): VehicleSnapshot = VehicleSnapshot(
        vin = Field(VIN, Source.LOCAL, at),
        name = Field("Roadbook Test Car", Source.LOCAL, at),
        plate = Field("TEST0001", Source.LOCAL, at),
        online = Field(true, Source.CLOUD, at),
        locked = Field(true, Source.BLE, at),
        engineOn = Field(false, Source.BLE, at),
        power = Field(PowerState.OFF, Source.BLE, at),
        gear = Field(Gear.P, Source.BLE, at),
        speedKph = Field(0, Source.BLE, at),
        batteryPercent = Field(80, Source.BLE, at),
        evRangeKm = Field(420, Source.BLE, at),
        charging = Field(false, Source.BLE, at),
        totalMileageKm = Field(12_345, Source.BLE, at),
        doorsOpen = Door.entries.associateWith { Field(false, Source.BLE, at) },
        windowsOpen = Window.entries.associateWith { Field(false, Source.BLE, at) },
        trunkOpen = Field(false, Source.BLE, at),
        skylightOpen = Field(false, Source.BLE, at),
        tireKpa = List(4) { Field(250, Source.BLE, at) },
        insideTempC = Field(22.0, Source.BLE, at),
        outsideTempC = Field(18.5, Source.BLE, at),
        ac = Field(
            AcState(on = false, targetC = 24.0, cycle = Cycle.FRESH),
            Source.BLE,
            at,
        ),
        observedAt = at,
        stale = stale,
    )

    fun commandRequest(
        id: String = REQUEST_ID,
        action: ActionId = ActionId.LOCK,
        args: CommandArgs = CommandArgs.None,
        policy: ChannelPolicy = ChannelPolicy.BLE_FIRST,
        trigger: TriggerSource = TriggerSource.TEST,
        createdAt: Long = AT_MILLIS,
        idempotencyKey: String = IDEMPOTENCY_KEY,
        attempt: Int = 1,
    ): CommandRequest = CommandRequest(
        id = id,
        action = action,
        args = args,
        policy = policy,
        trigger = trigger,
        createdAt = createdAt,
        idempotencyKey = idempotencyKey,
        attempt = attempt,
    )
}
