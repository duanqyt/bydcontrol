package com.dphonor.roadbook.protocol.real

import android.content.SharedPreferences
import com.dphonor.bydguard.di.BydCloudClient
import com.dphonor.bydguard.di.BydCloudClient.BydCloudError
import com.dphonor.bydguard.watch.WatchVehicleFetcher
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.CommandArgs
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.Confirmation
import com.dphonor.roadbook.core.error.AppError
import com.dphonor.roadbook.core.model.VehiclePatch
import com.dphonor.roadbook.core.protocol.CloudChannel
import com.dphonor.roadbook.core.protocol.CloudState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

/**
 * Di 官方账号云通道（BydLocal 对齐）。
 *
 * 包装 [BydCloudClient] 实现 core 的 [CloudChannel]：
 *  - [login] 从 prefs 读 `di_identifier` / `di_password`，调用 [BydCloudClient.login] 拿会话并
 *    注入 [BydCloudClient.setSession]；不落盘，由调用方决定会话生命周期。
 *  - [execute] 走 remoteAwake → remoteControl → 轮询 remoteControlResult（`controlState==2` 或
 *    `res==1` 判成功）；唤醒失败仍尝试发送（车机可能已在线）。
 *  - [fetchSnapshot] 走 vehicleRealTimeRequest + Result（无就绪数据回落 statusNow），解析成
 *    [com.dphonor.bydguard.VehicleStatus] 后用 [CloudStatusBridge.toPatch] 的字段名约定映射。
 *
 * 语义来源全部照 BYD 逆向文档与 qinl 原版，不猜字段名；`VPDREMOTEPOWER` 等只返回「已受理/未确认」，
 * 绝不把受理当成功。
 */
class DiCloudChannel(
    private val prefs: SharedPreferences,
    private val vin: String,
    private val client: BydCloudClient = BydCloudClient(),
    private val pollIntervalMs: Long = 1500L,
    private val pollAttempts: Int = 10,
) : CloudChannel {

    private val _state = MutableStateFlow<CloudState>(CloudState.LoggedOut)
    override val state: StateFlow<CloudState> = _state.asStateFlow()

    override suspend fun login(): Result<Unit> = withContext(Dispatchers.IO) {
        _state.value = CloudState.LoggingIn
        val identifier = prefs.getString(KEY_IDENTIFIER, "").orEmpty()
        val password = prefs.getString(KEY_PASSWORD, "").orEmpty()
        if (identifier.isBlank() || password.isBlank()) {
            _state.value = CloudState.Degraded(AppError.CloudAuth)
            return@withContext Result.failure(IllegalStateException("无 Di 账号/密码"))
        }
        try {
            val session = client.login(identifier, password)
            client.setSession(session)
            if (session.signKey.isNullOrBlank()) {
                _state.value = CloudState.Degraded(AppError.CloudAuth)
                return@withContext Result.failure(IllegalStateException("Di 登录会话缺 signKey"))
            }
            _state.value = CloudState.Ready
            Result.success(Unit)
        } catch (e: BydCloudError) {
            _state.value = CloudState.Degraded(AppError.CloudAuth)
            Result.failure(e)
        } catch (e: Exception) {
            _state.value = CloudState.Degraded(AppError.CloudOffline)
            Result.failure(e)
        }
    }

    override suspend fun execute(request: CommandRequest): CommandResult {
        val commandType = commandTypeOf(request.action)
            ?: return CommandResult.Failed(request.id, Channel.CLOUD, AppError.Unsupported, retryable = false)
        val params = controlParamsFor(request)
        val serial = UUID.randomUUID().toString().replace("-", "").uppercase()
        val startedAt = System.currentTimeMillis()

        return withContext(Dispatchers.IO) {
            try {
                // 发控车指令前先唤醒 T-Box：失败仍尝试发送（车机可能已在线）。
                runCatching { client.remoteAwake(vin) }
                client.remoteControl(vin, serial, commandType, params)
            } catch (e: BydCloudError) {
                return@withContext CommandResult.Failed(
                    request.id, Channel.CLOUD, mapError(e), retryable = !e.isAuthError(),
                )
            } catch (e: Exception) {
                return@withContext CommandResult.Failed(
                    request.id, Channel.CLOUD, AppError.CloudOffline, retryable = true,
                )
            }

            // 轮询 remoteControlResult：controlState==2 或 res==1 判成功；耗尽即「已发送/未确认」。
            val outcome = client.pollControlResult(vin, serial, commandType)
            when {
                outcome.confirmed -> CommandResult.Confirmed(
                    request.id, Channel.CLOUD, Confirmation.CLOUD_RESULT,
                    System.currentTimeMillis() - startedAt,
                )
                else -> CommandResult.Failed(
                    request.id, Channel.CLOUD, AppError.NoAck, retryable = true,
                )
            }
        }
    }

    override suspend fun fetchSnapshot(): Result<VehiclePatch> = withContext(Dispatchers.IO) {
        try {
            val json = fetchStatusJson()
            val status = WatchVehicleFetcher.parse(json)
            status.rawJson = json.toString()
            Result.success(CloudStatusBridge.toPatch(status))
        } catch (e: BydCloudError) {
            _state.value = CloudState.Degraded(AppError.CloudOffline)
            Result.failure(e)
        } catch (e: Exception) {
            _state.value = CloudState.Degraded(AppError.CloudOffline)
            Result.failure(e)
        }
    }

    /** ActionId → 云端 commandType（与 [BydCloudClient.commandTypeOf] 同源映射）。 */
    fun commandTypeOf(action: ActionId): String? = BydCloudClient.commandTypeOf(action)

    /**
     * 实时车况拉取：优先 vehicleRealTimeRequest + Result（异步任务，拿 requestSerial 后轮询），
     * 拿不到就绪数据时回落同步快照 statusNow。
     */
    private suspend fun fetchStatusJson(): JSONObject {
        val trigger = client.vehicleRealTimeRequest(vin)
        val serial = trigger.optString("requestSerial", "").ifBlank {
            trigger.optString("uuid", "")
        }
        if (serial.isNotEmpty()) {
            repeat(pollAttempts) {
                if (it > 0) delay(pollIntervalMs)
                val result = client.vehicleRealTimeResult(vin, serial)
                if (hasVehicleFields(result)) return result
            }
        }
        return client.statusNow(vin)
    }

    /** 至少命中一个已知车况字段才认为该响应可解析，避免把未就绪的空壳当真实车况。 */
    private fun hasVehicleFields(o: JSONObject?): Boolean {
        if (o == null) return false
        return VEHICLE_MARKER_KEYS.any { o.has(it) }
    }

    /**
     * Ac 参数：官方 5 键集（与 WatchCloud 通道同构）。
     * t = coerce(tempC, 17, 33) - 16；档位 1~5 = 10/15/20/25/30 分钟。
     * cycleMode=2、remoteMode=4 为固定值。
     */
    private fun controlParamsFor(request: CommandRequest): String = when (val args = request.args) {
        is CommandArgs.Ac -> JSONObject()
            .put("copilotSettingTemp", acTempCode(args.tempC))
            .put("mainSettingTemp", acTempCode(args.tempC))
            .put("cycleMode", 2)
            .put("remoteMode", 4)
            .put("timeSpan", acTimeSpan(args.minutes))
            .toString()
        else -> "{}"
    }

    private fun acTempCode(tempC: Double): Int = tempC.coerceIn(17.0, 33.0).toInt() - 16

    private fun acTimeSpan(minutes: Int): Int = when {
        minutes <= 10 -> 1
        minutes <= 15 -> 2
        minutes <= 20 -> 3
        minutes <= 25 -> 4
        else -> 5
    }

    private fun BydCloudError.toAppError(): AppError =
        if (message?.contains("缺登录会话") == true) AppError.CloudAuth else AppError.CloudOffline

    private fun BydCloudError.isAuthError(): Boolean =
        message?.contains("缺登录会话") == true

    private fun mapError(e: BydCloudError): AppError = e.toAppError()

    companion object {
        const val KEY_IDENTIFIER = "di_identifier"
        const val KEY_PASSWORD = "di_password"

        private val VEHICLE_MARKER_KEYS = listOf(
            "elecPercent", "oilPercent", "evEndurance", "totalMileage",
            "leftFrontTirepressure", "powerGear", "onlineState",
        )
    }
}
