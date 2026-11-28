package com.dphonor.roadbook.core.protocol

import com.dphonor.roadbook.core.domain.ActionUiState
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.error.AppError
import com.dphonor.roadbook.core.model.VehicleCapabilities
import com.dphonor.roadbook.core.model.VehiclePatch
import com.dphonor.roadbook.core.model.VehicleSnapshot
import kotlinx.coroutines.flow.StateFlow

enum class ConnectReason { STARTUP, USER, AUTOMATION, RECOVERY, TEST }
enum class KeyFamily { DK, LEGACY, UNKNOWN }

data class QrSession(
    val id: String,
    val payload: String,
    val expiresAt: Long,
)

sealed interface KeyState {
    data object None : KeyState
    data object Provisioning : KeyState
    data class Ready(val family: KeyFamily, val keyNo: Int, val mac: String?) : KeyState
    data object Expired : KeyState
    data object Revoked : KeyState
}

sealed interface BleState {
    data object Disabled : BleState
    data object Idle : BleState
    data object Scanning : BleState
    data object Connecting : BleState
    data object Authenticating : BleState
    data object Ready : BleState
    data class Degraded(val error: AppError) : BleState
}

sealed interface CloudState {
    data object LoggedOut : CloudState
    data object LoggingIn : CloudState
    data object Ready : CloudState
    data class Degraded(val error: AppError) : CloudState
}

/** 唯一 GATT 所有者；所有写帧串行。 */
interface BleCoordinator {
    val state: StateFlow<BleState>
    suspend fun connect(reason: ConnectReason): Result<Unit>
    suspend fun execute(request: CommandRequest): CommandResult
    suspend fun subscribeState()
    fun close()
}

interface CloudChannel {
    val state: StateFlow<CloudState>
    suspend fun login(): Result<Unit>
    suspend fun execute(request: CommandRequest): CommandResult
    suspend fun fetchSnapshot(): Result<VehiclePatch>
}

interface KeyProvisioner {
    val state: StateFlow<KeyState>
    suspend fun createQr(): QrSession
    suspend fun poll(session: QrSession): KeyState
    suspend fun revoke(): Result<Unit>
}

/** 单写者；所有来源通过 apply(patch) 合并。 */
interface VehicleRepository {
    val snapshot: StateFlow<VehicleSnapshot>
    val capabilities: StateFlow<VehicleCapabilities>
    suspend fun refresh(force: Boolean = false)
    fun apply(patch: VehiclePatch)
}

interface CommandRouter {
    val operations: StateFlow<Map<String, ActionUiState>>
    suspend fun execute(request: CommandRequest): CommandResult
}
