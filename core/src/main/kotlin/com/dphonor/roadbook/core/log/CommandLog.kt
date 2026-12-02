package com.dphonor.roadbook.core.log

import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.Confirmation
import com.dphonor.roadbook.core.domain.TriggerSource
import com.dphonor.roadbook.core.error.AppError
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Operation-log channel. This is the only filter dimension the account page
 * exposes; it is intrinsic to an entry and never changes after the write.
 */
enum class LogChannel { BLE, CLOUD }

/**
 * How far an attempt got. BLOCKED + REQUEST means the command never left the
 * phone; BLOCKED + RESULT is reserved for a vehicle-side gate that can prove
 * receipt, so the two "未执行" cases stay distinguishable.
 */
enum class LogPhase { REQUEST, SENT, RESULT }

/** Terminal row state. Outcome is shown on the row, never used as a filter. */
enum class LogOutcome { CONFIRMED, SENT, FAILED, BLOCKED, EVENT }

/** Who initiated the attempt; kept for audit, not for filtering. */
enum class LogActor { MANUAL, AUTOMATION, FALLBACK, SYSTEM }

/**
 * One append-only audit entry. [seq] is assigned by [CommandLogStore] and is
 * the global reading order; [requestId] ties the BLE attempt and its cloud
 * fallback into one chain.
 */
data class CommandLogEntry(
    val seq: Long,
    val requestId: String,
    val at: Long,
    val channel: LogChannel,
    val phase: LogPhase,
    val outcome: LogOutcome,
    val title: String,
    val action: ActionId? = null,
    val actor: LogActor = LogActor.SYSTEM,
    val reasonCode: String? = null,
    val evidence: String? = null,
    val latencyMs: Long? = null,
) {
    val isError: Boolean get() = outcome == LogOutcome.FAILED || outcome == LogOutcome.BLOCKED
}

/**
 * Thread-safe, in-memory audit stream shared by every channel. Entries are
 * prepended so consumers read newest first; [seq] stays monotonic so the order
 * survives filtering and export.
 */
class CommandLogStore(
    private val limit: Int = 200,
    private val clock: () -> Long = System::currentTimeMillis,
    private val idFactory: () -> String = { UUID.randomUUID().toString() },
) {
    private val guard = Any()
    private val _entries = MutableStateFlow<List<CommandLogEntry>>(emptyList())
    val entries: StateFlow<List<CommandLogEntry>> = _entries.asStateFlow()

    private var nextSeq = 1L

    fun record(
        channel: LogChannel,
        outcome: LogOutcome,
        title: String,
        action: ActionId? = null,
        actor: LogActor = LogActor.SYSTEM,
        requestId: String? = null,
        phase: LogPhase = defaultPhase(outcome),
        reasonCode: String? = null,
        evidence: String? = null,
        latencyMs: Long? = null,
        at: Long = clock(),
    ): CommandLogEntry = synchronized(guard) {
        val entry = CommandLogEntry(
            seq = nextSeq++,
            requestId = requestId?.takeIf { it.isNotBlank() } ?: idFactory(),
            at = at,
            channel = channel,
            phase = phase,
            outcome = outcome,
            title = title,
            action = action,
            actor = actor,
            reasonCode = reasonCode?.takeIf { it.isNotBlank() }
                ?: if (outcome == LogOutcome.BLOCKED) "E_UNKNOWN" else null,
            evidence = evidence,
            latencyMs = latencyMs,
        )
        _entries.value = (listOf(entry) + _entries.value).take(limit)
        entry
    }

    fun clear() {
        synchronized(guard) { _entries.value = emptyList() }
    }

    companion object {
        fun defaultPhase(outcome: LogOutcome): LogPhase = when (outcome) {
            LogOutcome.BLOCKED -> LogPhase.REQUEST
            LogOutcome.SENT -> LogPhase.SENT
            else -> LogPhase.RESULT
        }
    }
}

/** Process-wide stream used by the app shell and the channels it owns. */
object CommandLogProvider {
    val store: CommandLogStore by lazy { CommandLogStore() }
}

/** Maps the transport enum to the two loggable channels; CACHE is not a command. */
fun Channel.toLogChannel(): LogChannel? = when (this) {
    Channel.BLE -> LogChannel.BLE
    Channel.CLOUD -> LogChannel.CLOUD
    Channel.CACHE -> null
}

fun TriggerSource.toLogActor(): LogActor = when (this) {
    TriggerSource.UI, TriggerSource.WIDGET -> LogActor.MANUAL
    TriggerSource.AUTOMATION -> LogActor.AUTOMATION
    TriggerSource.NOTIFICATION, TriggerSource.TEST -> LogActor.SYSTEM
}

/**
 * A command that never reached the vehicle is reported as BLOCKED (未执行),
 * not FAILED. This keeps "没做" distinguishable from "做了但被拒绝".
 */
fun AppError.toLogOutcome(): LogOutcome = when (this) {
    AppError.NoKey,
    AppError.BleOff,
    AppError.BleConnect,
    AppError.BleBusy,
    AppError.AuthFailed,
    AppError.SessionRevoked,
    AppError.CloudOffline,
    AppError.CloudAuth,
    AppError.PinRequired,
    AppError.PinLocked,
    AppError.Unsupported,
    AppError.SafetyBlocked -> LogOutcome.BLOCKED

    else -> LogOutcome.FAILED
}

fun CommandResult.logOutcome(): LogOutcome = when (this) {
    is CommandResult.Confirmed -> LogOutcome.CONFIRMED
    is CommandResult.Sent -> LogOutcome.SENT
    is CommandResult.Failed -> error.toLogOutcome()
}

fun CommandResult.logPhase(): LogPhase = when (this) {
    is CommandResult.Sent -> LogPhase.SENT
    is CommandResult.Failed ->
        if (error.toLogOutcome() == LogOutcome.BLOCKED) LogPhase.REQUEST else LogPhase.RESULT
    is CommandResult.Confirmed -> LogPhase.RESULT
}

fun CommandResult.logReasonCode(): String? =
    (this as? CommandResult.Failed)?.error?.code

fun CommandResult.logRequestId(): String = when (this) {
    is CommandResult.Confirmed -> requestId
    is CommandResult.Sent -> requestId
    is CommandResult.Failed -> requestId
}

fun CommandResult.logLatencyMs(): Long? = when (this) {
    is CommandResult.Confirmed -> latencyMs
    is CommandResult.Sent -> latencyMs
    is CommandResult.Failed -> null
}

fun CommandResult.logEvidence(): String? = when (this) {
    is CommandResult.Confirmed -> "$latencyMs ms · ${by.logLabel()}"
    is CommandResult.Sent -> "$latencyMs ms · 已发出，等待回执"
    is CommandResult.Failed -> error.userMessage
}

fun Confirmation.logLabel(): String = when (this) {
    Confirmation.ACK_0X24 -> "0x24 ACK"
    Confirmation.STATE_0X3D -> "0x3D 状态帧"
    Confirmation.STATE_SUB -> "状态子帧"
    Confirmation.CLOUD_RESULT -> "云端结果"
    Confirmation.NONE -> "无回执"
}

fun ActionId.logTitle(): String = when (this) {
    ActionId.UNLOCK -> "解锁"
    ActionId.LOCK -> "锁车"
    ActionId.TRUNK_OPEN -> "开后备箱"
    ActionId.TRUNK_CLOSE -> "关后备箱"
    ActionId.FLASH -> "闪灯"
    ActionId.FIND -> "寻车"
    ActionId.WINDOWS_CLOSE -> "关车窗"
    ActionId.WINDOWS_VENT -> "车窗透气"
    ActionId.SUNROOF_CLOSE -> "关天窗"
    ActionId.SUNROOF_OPEN -> "开天窗"
    ActionId.ENGINE_START -> "启动发动机"
    ActionId.ENGINE_STOP -> "熄火"
    ActionId.AC_ON -> "开空调"
    ActionId.AC_OFF -> "关空调"
    ActionId.SEAT_CLIMATE -> "座椅加热通风"
}
