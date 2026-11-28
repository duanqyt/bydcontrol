package com.dphonor.roadbook.core.domain

import com.dphonor.roadbook.core.model.CapabilityKey
import com.dphonor.roadbook.core.model.Cycle
import com.dphonor.roadbook.core.model.VehicleCapabilities
import com.dphonor.roadbook.core.model.VehicleSnapshot
import java.util.UUID

enum class ActionId {
    UNLOCK, LOCK, TRUNK_OPEN, TRUNK_CLOSE, FLASH, FIND,
    WINDOWS_CLOSE, WINDOWS_VENT, SUNROOF_CLOSE, SUNROOF_OPEN,
    ENGINE_START, ENGINE_STOP, AC_ON, AC_OFF, SEAT_CLIMATE,
}

enum class ActionSlot { PRIMARY, QUICK, MORE, WIDGET, AUTOMATION }
enum class ActionGroup { SECURITY, ACCESS, CLIMATE, DRIVE, INFO }
enum class ChannelPolicy { BLE_FIRST, BLE_ONLY, CLOUD_ONLY, AUTO }
enum class ConfirmMode { NONE, OPTIONAL, ALWAYS }
enum class Readback { ACK_ONLY, STATE_REQUIRED, NONE }
enum class TriggerSource { UI, WIDGET, AUTOMATION, NOTIFICATION, TEST }

enum class ParamType { INT, DOUBLE, BOOL, ENUM, TEXT }
enum class Channel { BLE, CLOUD, CACHE }

data class ParamSpec(
    val key: String,
    val type: ParamType,
    val min: Double? = null,
    val max: Double? = null,
    val step: Double? = null,
    val default: Any? = null,
    val unit: String? = null,
)

sealed interface CommandArgs {
    data object None : CommandArgs
    data class Ac(val tempC: Double, val minutes: Int, val cycle: Cycle) : CommandArgs
    data class Seat(val heat: Int, val vent: Int, val wheel: Boolean) : CommandArgs
}

data class ActionSpec(
    val id: ActionId,
    val labelRes: Int,
    val iconKey: String,
    val group: ActionGroup,
    val order: Int,
    val slot: ActionSlot,
    val policy: ChannelPolicy = ChannelPolicy.BLE_FIRST,
    val confirm: ConfirmMode = ConfirmMode.NONE,
    val danger: Boolean = false,
    val required: Set<CapabilityKey> = emptySet(),
    val params: List<ParamSpec> = emptyList(),
    val bleCode: Int? = null,
    val cloudType: String? = null,
    val readback: Readback = Readback.STATE_REQUIRED,
    val visibleWhen: (VehicleSnapshot, VehicleCapabilities) -> Boolean = { _, _ -> true },
    val enabledWhen: (VehicleSnapshot, VehicleCapabilities) -> Boolean = { _, _ -> true },
)

data class CommandRequest(
    val id: String = UUID.randomUUID().toString(),
    val action: ActionId,
    val args: CommandArgs = CommandArgs.None,
    val policy: ChannelPolicy = ChannelPolicy.BLE_FIRST,
    val trigger: TriggerSource,
    val createdAt: Long,
    val idempotencyKey: String = id,
    val attempt: Int = 1,
)

enum class Confirmation { ACK_0X24, STATE_0X3D, STATE_SUB, CLOUD_RESULT, NONE }

sealed interface CommandResult {
    data class Sent(
        val requestId: String,
        val channel: Channel,
        val latencyMs: Long,
    ) : CommandResult

    data class Confirmed(
        val requestId: String,
        val channel: Channel,
        val by: Confirmation,
        val latencyMs: Long,
    ) : CommandResult

    data class Failed(
        val requestId: String,
        val channel: Channel?,
        val error: com.dphonor.roadbook.core.error.AppError,
        val retryable: Boolean,
    ) : CommandResult
}

enum class ActionPhase { IDLE, QUEUED, SENDING, ACKED, CONFIRMED, FAILED, UNKNOWN }

data class ActionUiState(
    val action: ActionId,
    val phase: ActionPhase,
    val channel: Channel? = null,
    val startedAt: Long = 0L,
    val message: String? = null,
    val error: com.dphonor.roadbook.core.error.AppError? = null,
)
