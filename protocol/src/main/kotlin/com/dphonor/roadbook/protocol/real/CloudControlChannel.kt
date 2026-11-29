package com.dphonor.roadbook.protocol.real

import android.content.Context
import android.content.SharedPreferences
import com.dphonor.bydguard.watch.WatchApiClient
import com.dphonor.bydguard.watch.WatchApiError
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.CommandArgs
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.Confirmation
import com.dphonor.roadbook.core.error.AppError
import com.dphonor.roadbook.core.model.AcState
import com.dphonor.roadbook.core.model.Cycle
import com.dphonor.roadbook.core.model.Field
import com.dphonor.roadbook.core.model.Source
import com.dphonor.roadbook.core.model.VehicleField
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
 * Watch 云端控车通道（B 组「云端通道」）。
 *
 * 会话来自 WatchQrService.saveKey() 落盘的 `ble_watch_session` JSON（prefs "guard"），
 * login() 时 restore 到 [WatchApiClient]；execute() 映射 ActionId → 云端 commandType，
 * 走 remoteControl → 轮询 remoteControlResult；fetchSnapshot() 走 P_RT_REQ/P_RT_RES。
 */
class CloudControlChannel(
    private val prefs: SharedPreferences,
    private val vin: String,
    private val energyType: String = ENERGY_TYPE_EV,
    /** 控车 PIN：仅 CLEAR_PIN 需要时传，其余指令 qinl 语义下为空串。 */
    private val commandPwd: String = "",
    private val pollIntervalMs: Long = 2000,
    private val pollAttempts: Int = 8,
    private val client: WatchApiClient = WatchApiClient(),
    /** 仅测试注入用；生产路径传 null，init 用 null 时跳过（WatchChan 由调用方负责）。 */
    private val appContext: Context? = null,
) : CloudChannel {

    init {
        // Watch 表通道必须先 init（加载 assets/byd 加密表 + native so），否则所有请求报"通道未就绪"。
        if (appContext != null) {
            com.dphonor.bydguard.watch.WatchChan.init(appContext)
        }
    }

    private val _state = MutableStateFlow<CloudState>(CloudState.LoggedOut)
    override val state: StateFlow<CloudState> = _state.asStateFlow()

    // ---- 登录 / 会话恢复 ----

    override suspend fun login(): Result<Unit> = withContext(Dispatchers.IO) {
        _state.value = CloudState.LoggingIn
        val raw = prefs.getString(SESSION_KEY, null) ?: ""
        if (raw.isBlank()) {
            _state.value = CloudState.Degraded(AppError.CloudAuth)
            return@withContext Result.failure(IllegalStateException("无云端会话，请先扫码授权"))
        }
        val ok = try {
            val s = JSONObject(raw)
            client.setSession(
                s.optString(KEY_SIGN_TOKEN),
                s.optString(KEY_ENCRY_TOKEN),
                s.optString(KEY_WATCH_IMEI),
                s.optString(KEY_APP_CHANNEL),
                s.optString(KEY_IDENTIFIER),
                s.optString(KEY_IDENTIFIER_TYPE),
                s.optString(KEY_OBJECTIVE),
                s.optString(KEY_VEHICLE_BRAND),
                if (s.has(KEY_TIME_BASE)) s.optLong(KEY_TIME_BASE) else null,
                s.optString(KEY_APP_VERSION),
                s.optString(KEY_SOFT_TYPE),
                s.optString(KEY_TERMINAL_TYPE),
                s.optString(KEY_PASS_WORD),
                s.optString(KEY_SUPPORT),
            )
            !client.getEncryToken().isNullOrBlank()
        } catch (e: Exception) {
            false
        }
        if (!ok) {
            _state.value = CloudState.Degraded(AppError.CloudAuth)
            return@withContext Result.failure(IllegalStateException("云端会话恢复失败"))
        }
        _state.value = CloudState.Ready
        Result.success(Unit)
    }

    // ---- 云控指令 ----

    override suspend fun execute(request: CommandRequest): CommandResult {
        val commandType = commandTypeOf(request.action)
            ?: return CommandResult.Failed(request.id, Channel.CLOUD, AppError.Unsupported, retryable = false)
        val params = controlParamsFor(request)
        val serial = UUID.randomUUID().toString()
        val startedAt = System.currentTimeMillis()
        return withContext(Dispatchers.IO) {
            try {
                // 发控车指令前先唤醒 T-Box：车机休眠时直接发会回 code=2。
                client.remoteAwake(vin)
                client.remoteControl(
                    vin,
                    TBOX_VERSION,
                    serial,
                    AUTO_TYPE,
                    commandPwd,
                    commandType,
                    params,
                    PROTOCOL_VERSION,
                    DEVICE_TYPE,
                )
            } catch (e: WatchApiError) {
                return@withContext CommandResult.Failed(
                    request.id, Channel.CLOUD,
                    if (isAuthError(e)) AppError.CloudAuth else AppError.CloudRejected,
                    retryable = !isAuthError(e),
                )
            } catch (e: Exception) {
                return@withContext CommandResult.Failed(request.id, Channel.CLOUD, AppError.CloudOffline, retryable = true)
            }

            // 轮询 P_CONTROL_RESULT 拿执行结果
            repeat(pollAttempts) {
                delay(pollIntervalMs)
                try {
                    val r = client.remoteControlResult(
                        vin, TBOX_VERSION, serial, commandType, PROTOCOL_VERSION, DEVICE_TYPE,
                    )
                    val result = r.optInt("result", -1)
                    when (result) {
                        RESULT_SUCCESS -> return@withContext CommandResult.Confirmed(
                            request.id, Channel.CLOUD, Confirmation.CLOUD_RESULT,
                            System.currentTimeMillis() - startedAt,
                        )
                        RESULT_REJECTED -> return@withContext CommandResult.Failed(
                            request.id, Channel.CLOUD, AppError.CloudRejected, retryable = false,
                        )
                    }
                } catch (e: WatchApiError) {
                    if (isAuthError(e)) {
                        return@withContext CommandResult.Failed(request.id, Channel.CLOUD, AppError.CloudAuth, retryable = false)
                    }
                    // 单次查询失败继续轮询
                } catch (e: Exception) {
                    // 网络抖动继续轮询
                }
            }
            CommandResult.Failed(request.id, Channel.CLOUD, AppError.NoAck, retryable = true)
        }
    }

    // ---- 实时车况 ----

    override suspend fun fetchSnapshot(): Result<VehiclePatch> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        try {
            // 先发起实时请求（P_RT_REQ），再轮询 P_RT_RES 拿真实车况，最后 getStatusNow 补充。
            val rt = client.vehicleRealTimeRequest(vin, energyType, PROTOCOL_VERSION, TBOX_VERSION)
            val serial = rt.optString("requestSerial", "").ifBlank { rt.optString("uuid", "") }
            var merged = JSONObject()
            if (serial.isNotBlank()) {
                repeat(RT_RES_POLL_TIMES) {
                    delay(RT_RES_POLL_MS)
                    runCatching {
                        val res = client.vehicleRealTimeResult(
                            vin, energyType, TBOX_VERSION, serial,
                            PROTOCOL_VERSION, SUPPORT,
                        )
                        val fields = res.optJSONObject("vehicleStatus")
                            ?: res.optJSONObject("status")
                            ?: res
                        for (k in fields.keys()) {
                            if (!merged.has(k)) merged.put(k, fields.opt(k))
                        }
                    }
                    if (merged.length() > 5) return@repeat
                }
            }
            // statusNow 的 AC/座椅等字段总是回，作为兜底合并（不覆盖已有真实值）。
            runCatching {
                val now = client.statusNow(vin)
                for (k in now.keys()) {
                    if (!merged.has(k)) merged.put(k, now.opt(k))
                }
            }
            Result.success(mapPatch(merged, now))
        } catch (e: WatchApiError) {
            val err = if (isAuthError(e)) AppError.CloudAuth else AppError.CloudOffline
            _state.value = CloudState.Degraded(err)
            Result.failure(e)
        } catch (e: Exception) {
            _state.value = CloudState.Degraded(AppError.CloudOffline)
            Result.failure(e)
        }
    }

    // ---- 动作映射 ----

    /** 调试用：把 P_STATUS_NOW 原始解密响应落盘，用于车况字段名标定。 */
    suspend fun dumpRawStatus(vin: String, out: java.io.File) = withContext(Dispatchers.IO) {
        runCatching {
            val rt = client.vehicleRealTimeRequest(vin, energyType, PROTOCOL_VERSION, TBOX_VERSION)
            val serial = rt.optString("requestSerial", "").ifBlank { rt.optString("uuid", "") }
            val sb = StringBuilder()
            sb.append("== P_RT_REQ ==\n").append(rt.toString(2)).append('\n')
            if (serial.isNotBlank()) {
                repeat(3) {
                    delay(RT_RES_POLL_MS)
                    sb.append("== P_RT_RES #$it ==\n")
                    runCatching {
                        sb.append(
                            client.vehicleRealTimeResult(
                                vin, energyType, TBOX_VERSION, serial,
                                PROTOCOL_VERSION, SUPPORT,
                            ).toString(2)
                        ).append('\n')
                    }
                }
            }
            sb.append("== P_STATUS_NOW ==\n").append(client.statusNow(vin).toString(2)).append('\n')
            out.writeText(sb.toString())
        }
    }

    fun commandTypeOf(action: ActionId): String? = when (action) {
        ActionId.UNLOCK -> "OPENDOOR"
        ActionId.LOCK -> "LOCKDOOR"
        ActionId.AC_ON -> "OPENAIR"
        ActionId.AC_OFF -> "CLOSEAIR"
        ActionId.TRUNK_OPEN -> "OPENTRUNK"
        ActionId.FLASH -> "FLASHLIGHTNOWHISTLE"
        ActionId.FIND -> "FINDCAR"
        ActionId.WINDOWS_CLOSE -> "CLOSEWINDOW"
        else -> null
    }

    private fun controlParamsFor(request: CommandRequest): String = when (val args = request.args) {
        is CommandArgs.Ac -> JSONObject()
            .put("temp", args.tempC)
            .put("duration", args.minutes)
            .toString()
        else -> "{}"
    }

    // ---- 车况字段映射 ----

    internal fun mapPatch(o: JSONObject, at: Long): VehiclePatch {
        val fields = LinkedHashMap<VehicleField, Field<*>>()
        fun put(field: VehicleField, value: Any?) {
            if (value != null) fields[field] = Field(value, Source.CLOUD, at)
        }

        put(VehicleField.LOCKED, optBool(o, "doorLockStatus"))
        put(VehicleField.ENGINE_ON, optBool(o, "engineStatus"))
        put(VehicleField.CHARGING, optBool(o, "chargingState"))
        put(VehicleField.TRUNK, optBool(o, "trunkStatus"))
        put(VehicleField.SKYLIGHT, optBool(o, "skylightStatus"))
        put(VehicleField.BATTERY, optInt(o, "batteryPercent"))
        put(VehicleField.EV_RANGE, optInt(o, "evBatteryRange"))
        put(VehicleField.FUEL, optInt(o, "fuelPercent"))
        put(VehicleField.SPEED, optInt(o, "velocity"))
        put(VehicleField.MILEAGE, optInt(o, "odometer"))
        put(VehicleField.INSIDE_TEMP, optDouble(o, "interiorTemperature"))
        put(VehicleField.OUTSIDE_TEMP, optDouble(o, "externalTemperature"))

        optInt(o, "tirePressureFL")?.let { fields[VehicleField.TIRE_0] = Field(it, Source.CLOUD, at) }
        optInt(o, "tirePressureFR")?.let { fields[VehicleField.TIRE_1] = Field(it, Source.CLOUD, at) }
        optInt(o, "tirePressureRL")?.let { fields[VehicleField.TIRE_2] = Field(it, Source.CLOUD, at) }
        optInt(o, "tirePressureRR")?.let { fields[VehicleField.TIRE_3] = Field(it, Source.CLOUD, at) }

        val acOn = optBool(o, "acStatus")
        if (acOn != null) {
            fields[VehicleField.AC] = Field(
                AcState(on = acOn, targetC = optDouble(o, "acTargetTemp")),
                Source.CLOUD, at,
            )
        }
        return VehiclePatch(fields)
    }

    private fun optBool(o: JSONObject, key: String): Boolean? = when (o.optString(key, "")) {
        "1" -> true
        "0" -> false
        else -> null
    }

    private fun optInt(o: JSONObject, key: String): Int? =
        if (o.has(key) && !o.isNull(key)) {
            val v = o.optInt(key, Int.MIN_VALUE)
            if (v != Int.MIN_VALUE) v else null
        } else null

    private fun optDouble(o: JSONObject, key: String): Double? =
        if (o.has(key) && !o.isNull(key)) {
            val v = o.optDouble(key, Double.NaN)
            if (!v.isNaN()) v else null
        } else null

    private fun isAuthError(e: WatchApiError): Boolean =
        e.message?.contains("code=3") == true || e.message?.contains("token", ignoreCase = true) == true

    companion object {
        /** 与 WatchQrService.saveKey() 落盘键一致。 */
        const val SESSION_KEY = "ble_watch_session"
        const val ENERGY_TYPE_EV = "0"
        const val TBOX_VERSION = "3.3.3"
        const val PROTOCOL_VERSION = "1.1.0"
        const val AUTO_TYPE = "1"
        const val DEVICE_TYPE = "0"
        const val SUPPORT = "0"
        const val RT_RES_POLL_TIMES = 6
        const val RT_RES_POLL_MS = 2000L

        /** remoteControlResult result 语义：0=成功，其他=拒绝/失败。 */
        const val RESULT_SUCCESS = 0
        const val RESULT_REJECTED = 1

        private const val KEY_WATCH_IMEI = "watch_imei"
        private const val KEY_SIGN_TOKEN = "sign_token"
        private const val KEY_ENCRY_TOKEN = "encry_token"
        private const val KEY_APP_CHANNEL = "app_channel"
        private const val KEY_IDENTIFIER = "identifier"
        private const val KEY_IDENTIFIER_TYPE = "identifier_type"
        private const val KEY_OBJECTIVE = "objective"
        private const val KEY_VEHICLE_BRAND = "vehicle_brand"
        private const val KEY_APP_VERSION = "app_version"
        private const val KEY_SOFT_TYPE = "soft_type"
        private const val KEY_TERMINAL_TYPE = "terminal_type"
        private const val KEY_PASS_WORD = "pass_word"
        private const val KEY_SUPPORT = "support"
        private const val KEY_TIME_BASE = "time_base"

        /** 便捷构造：从 Context 拿 "guard" prefs。 */
        fun from(context: Context, vin: String): CloudControlChannel =
            CloudControlChannel(
                context.getSharedPreferences("guard", Context.MODE_PRIVATE),
                vin,
            )
    }
}
