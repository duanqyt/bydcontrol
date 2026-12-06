package com.dphonor.roadbook.protocol.real

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.dphonor.bydguard.watch.WatchApiClient
import com.dphonor.bydguard.watch.WatchApiError
import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.ChannelPolicy
import com.dphonor.roadbook.core.domain.CommandArgs
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.Confirmation
import com.dphonor.roadbook.core.error.AppError
import com.dphonor.roadbook.core.log.CommandLogProvider
import com.dphonor.roadbook.core.log.CommandLogStore
import com.dphonor.roadbook.core.log.LogActor
import com.dphonor.roadbook.core.log.LogChannel
import com.dphonor.roadbook.core.log.logEvidence
import com.dphonor.roadbook.core.log.logLatencyMs
import com.dphonor.roadbook.core.log.logOutcome
import com.dphonor.roadbook.core.log.logPhase
import com.dphonor.roadbook.core.log.logReasonCode
import com.dphonor.roadbook.core.log.logRequestId
import com.dphonor.roadbook.core.log.logTitle
import com.dphonor.roadbook.core.log.toLogActor
import com.dphonor.roadbook.core.model.AcState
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
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID
import kotlin.coroutines.resume

/**
 * Watch 云端控车通道（B 组「云端通道」）。
 *
 * 会话来自 WatchQrService.saveKey() 落盘的 `ble_watch_session` JSON（prefs "guard"），
 * login() 时 restore 到 [WatchApiClient]；execute() 映射 ActionId → 云端 commandType，
 * 走 remoteControl → 轮询 remoteControlResult；fetchSnapshot() 走 WatchVehicleFetcher +
 * [CloudStatusBridge.toPatch]，字段名全部来自 qinl 原版逆向，不做任何猜测。
 *
 * qinl 语义对齐（全部有 qinl 源 file:line 背书，照抄不猜）：
 *  - commandType 见 [commandTypeOf]；VPDREMOTEPOWER 在 qinl watch 通道不存在、属未验证假设，
 *    保持「已发送/未确认」三态，绝不把受理当成功。
 *  - Ac 参数为官方 5 键集（WatchCloud.java:86-117）。
 *  - tbox_version / auto_type 取自会话（CloudControl.java:197-203），不硬编码。
 *  - 轮询成功判定 controlState==2 或 res==1（CloudControl.java:282-289），废外层 "result"。
 *  - 轮询节奏 10×1500ms，终态即返。
 *  - remoteAwake 失败仍尝试发送，code=2 二次唤醒重试（CloudControl.java:214-250）。
 *  - commandPwd 取 client.getPassWord()。
 */
class CloudControlChannel(
    private val prefs: SharedPreferences,
    private val vin: String,
    private val energyType: String = ENERGY_TYPE_EV,
    /** 控车 PIN：仅 CLEAR_PIN 需要时传；qinl 语义下实际取 client.getPassWord()。 */
    private val commandPwd: String = "",
    private val pollIntervalMs: Long = 1500,
    private val pollAttempts: Int = 10,
    private val client: WatchApiClient = WatchApiClient(),
    /** 仅测试注入用；生产路径传 null，init 用 null 时跳过（WatchChan 由调用方负责）。 */
    private val appContext: Context? = null,
    private val commandLog: CommandLogStore = CommandLogProvider.store,
) : CloudChannel {

    init {
        // Watch 表通道必须先 init（加载 assets/byd 加密表 + native so），否则所有请求报"通道未就绪"。
        if (appContext != null) {
            com.dphonor.bydguard.watch.WatchChan.init(appContext)
        }
    }

    private val _state = MutableStateFlow<CloudState>(CloudState.LoggedOut)
    override val state: StateFlow<CloudState> = _state.asStateFlow()

    /** 会话里的 tbox_version；缺省 "1"（与 CloudControl.java:197-199 一致）。 */
    private var tboxVersion: String = DEFAULT_TBOX_VERSION
    /** 会话里的 auto_type；可空串（qinl 拿不到时传空串，不是 "0"）。 */
    private var autoType: String = ""

    /** 云端指令队列 + 风控冷却（P0-4，复刻 qinl CloudCmdQueue）。 */
    val cloudCmdQueue = CloudCmdQueue()

    // ---- 登录 / 会话恢复 ----

    override suspend fun login(): Result<Unit> = withContext(Dispatchers.IO) {
        _state.value = CloudState.LoggingIn
        // ROADMAP S1：session 读取走 SecretPrefs（旧明文自动迁移，密文解密）；
        // appContext 为 null 时是测试注入路径，保持明文读取。
        val raw = if (appContext != null) {
            com.dphonor.bydguard.watch.SecretPrefs.getStringDecrypted(prefs, appContext, SESSION_KEY)
        } else {
            prefs.getString(SESSION_KEY, null) ?: ""
        }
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
            // tbox_version / auto_type 来自会话（CloudControl.java:197-203），不硬编码。
            tboxVersion = s.optString(KEY_TBOX_VERSION).ifBlank { DEFAULT_TBOX_VERSION }
            autoType = s.optString(KEY_AUTO_TYPE)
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
        val result = executeInternal(request)
        record(request, result)
        return result
    }

    private suspend fun executeInternal(request: CommandRequest): CommandResult {
        val commandType = commandTypeOf(request.action)
            ?: return CommandResult.Failed(request.id, Channel.CLOUD, AppError.Unsupported, retryable = false)
        val params = controlParamsFor(request)
        val startedAt = System.currentTimeMillis()

        // T027 语义对齐：App 进程（有 Context）时直接委托 CloudControl.send——
        // 它是真车验证过的 qinl 忠实移植（唤醒→400ms→下发→读回 requestSerial→先密后疏轮询
        // {0,500,600,700,800,900,1000,1000}→controlState==2||res==1→pending 语义）。
        // 之前的自实现丢了「读回 requestSerial 再轮询」这条关键语义，导致轮询永远查不到终态。
        val appCtx = appContext
        if (appCtx != null) {
            // 经云端指令队列串行化 + 风控冷却（P0-4），避免裸打触发 224 风控。
            val r = cloudSend(commandType, params) { ct, p ->
                val rr = withContext(Dispatchers.IO) {
                    com.dphonor.bydguard.watch.CloudControl.send(appCtx, ct, p)
                }
                CloudCmdQueue.SendResult(
                    ok = rr.ok,
                    code = if (rr.message.contains("code=224") || rr.message.contains("code=2")) {
                        if (rr.message.contains("code=224")) "224" else "2"
                    } else "",
                    note = rr.message,
                )
            }
            return when {
                r.ok -> CommandResult.Confirmed(
                    request.id, Channel.CLOUD, Confirmation.CLOUD_RESULT,
                    System.currentTimeMillis() - startedAt,
                )
                else -> CommandResult.Failed(
                    request.id, Channel.CLOUD,
                    if (r.note.contains("code=9001") || r.note.contains("会话")) AppError.CloudAuth
                    else AppError.CloudRejected,
                    retryable = !r.note.contains("code=9001") && !r.note.contains("会话"),
                )
            }
        }

        // 纯测试路径（无 Context，注入 client 的单测）：保留原实现。
        val serial = UUID.randomUUID().toString().replace("-", "").uppercase()
        return withContext(Dispatchers.IO) {
            try {
                // 发控车指令前先唤醒 T-Box：失败仍尝试发送（车机可能已在线）。
                runCatching { client.remoteAwake(vin) }
                try {
                    client.remoteControl(
                        vin,
                        tboxVersion,
                        serial,
                        autoType,
                        client.getPassWord().orEmpty(),
                        commandType,
                        params,
                        PROTOCOL_VERSION,
                        DEVICE_TYPE,
                    )
                } catch (e: WatchApiError) {
                    // code=2 网络繁忙：二次唤醒后重试一次（CloudControl.java:214-250）。
                    if (isBusyError(e)) {
                        runCatching { client.remoteAwake(vin) }
                        delay(RETRY_WAKE_MS)
                        client.remoteControl(
                            vin,
                            tboxVersion,
                            serial,
                            autoType,
                            client.getPassWord().orEmpty(),
                            commandType,
                            params,
                            PROTOCOL_VERSION,
                            DEVICE_TYPE,
                        )
                    } else {
                        throw e
                    }
                }
            } catch (e: WatchApiError) {
                // 诊断：把服务端业务 code/message 落 logcat（WatchApiClient.lastInner 为解包后业务内容）
                Log.i("CloudControlChannel", "云控被拒 $commandType serial=$serial err=${e.message} inner=${WatchApiClient.lastInner.take(200)}")
                return@withContext CommandResult.Failed(
                    request.id, Channel.CLOUD,
                    if (isAuthError(e)) AppError.CloudAuth else AppError.CloudRejected,
                    retryable = !isAuthError(e),
                )
            } catch (e: Exception) {
                return@withContext CommandResult.Failed(request.id, Channel.CLOUD, AppError.CloudOffline, retryable = true)
            }

            // 轮询 P_CONTROL_RESULT 拿执行结果：10×1500ms，终态即返。
            // 成功判定 controlState==2 或 res==1（CloudControl.java:282-289），废外层 "result" 字段。
            repeat(pollAttempts) {
                delay(pollIntervalMs)
                try {
                    val r = client.remoteControlResult(
                        vin, tboxVersion, serial, commandType, PROTOCOL_VERSION, DEVICE_TYPE,
                    )
                    val controlState = r.optInt("controlState", -1)
                    val res = r.optInt("res", -1)
                    when {
                        controlState == 2 || res == 1 -> return@withContext CommandResult.Confirmed(
                            request.id, Channel.CLOUD, Confirmation.CLOUD_RESULT,
                            System.currentTimeMillis() - startedAt,
                        )
                        controlState > 2 -> return@withContext CommandResult.Failed(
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
            // 指令已受理但未等到终态：保持「已发送/未确认」语义，绝不把受理当成功。
            CommandResult.Failed(request.id, Channel.CLOUD, AppError.NoAck, retryable = true)
        }
    }

    /** Every cloud attempt lands in the shared audit stream exactly once. */
    private fun record(request: CommandRequest, result: CommandResult) {
        commandLog.record(
            channel = LogChannel.CLOUD,
            outcome = result.logOutcome(),
            title = request.action.logTitle(),
            action = request.action,
            actor = if (
                request.policy == ChannelPolicy.BLE_FIRST ||
                request.policy == ChannelPolicy.AUTO
            ) {
                LogActor.FALLBACK
            } else {
                request.trigger.toLogActor()
            },
            requestId = result.logRequestId(),
            phase = result.logPhase(),
            reasonCode = result.logReasonCode(),
            evidence = result.logEvidence(),
            latencyMs = result.logLatencyMs(),
        )
    }

    /**
     * 经 [cloudCmdQueue] 串行下发一条云端指令，并等待回调结果。
     * 队列已满 / 风控冷却时直接返回失败（不发起请求）。
     */
    private suspend fun cloudSend(
        action: String,
        params: String,
        send: suspend (String, String) -> CloudCmdQueue.SendResult,
    ): CloudCmdQueue.SendResult = suspendCancellableCoroutine { cont ->
        val cb = object : CloudCmdQueue.Callback {
            override fun onDone(id: Int, ok: Boolean, note: String, detail: String, cancelled: Boolean, costMs: Long) {
                if (cont.isActive) {
                    cont.resume(CloudCmdQueue.SendResult(ok = ok, code = "", note = if (note.isBlank()) detail else note))
                }
            }

            override fun onQueued(id: Int, ahead: Int) {}
            override fun onRunning(id: Int) {}
        }
        cloudCmdQueue.submit(
            action,
            emptyMap(),
            object : CloudCmdQueue.SendAction {
                override suspend fun send(action: String, args: Map<String, String>): CloudCmdQueue.SendResult =
                    send(action, params)
            },
            cb,
        )
    }

    // ---- 实时车况 ----

    override suspend fun fetchSnapshot(): Result<VehiclePatch> = withContext(Dispatchers.IO) {
        // 走 qinl 移植的 WatchVehicleFetcher 解析 + CloudStatusBridge.toPatch，字段名原版逆向，不猜。
        // WatchVehicleFetcher.fetch 内部已处理会话恢复/轮询/落盘，失败返回 null。
        val appCtx = appContext
        if (appCtx == null) {
            _state.value = CloudState.Degraded(AppError.CloudOffline)
            return@withContext Result.failure(IllegalStateException("fetchSnapshot 需要 Context"))
        }
        val status = try {
            com.dphonor.bydguard.watch.WatchVehicleFetcher.fetch(appCtx)
        } catch (e: Exception) {
            _state.value = CloudState.Degraded(AppError.CloudOffline)
            return@withContext Result.failure(e)
        }
        if (status == null) {
            // WatchVehicleFetcher 返回 null = 会话缺失/通道未就绪等真错误 → 保持失败语义。
            _state.value = CloudState.Degraded(AppError.CloudOffline)
            return@withContext Result.failure(IllegalStateException("云端车况未就绪或会话失效"))
        }
        // qinl 空壳语义（WebBridge.isEmptyShell）：车醒但 TSP 缓存未就绪 / 轮询未就绪
        // 都由 fetcher 归一为 noDataResult 占位（updatedAt=0 且无 rawJson）→ 转空 patch
        // 成功返回，由 VehicleStatusRefresher/RefreshPolicy 按空壳退避，绝不报「刷新失败」。
        if (com.dphonor.bydguard.watch.WatchVehicleFetcher.isNoDataResult(status)) {
            _state.value = CloudState.Ready
            return@withContext Result.success(VehiclePatch(emptyMap()))
        }
        Result.success(CloudStatusBridge.toPatch(status))
    }

    // ---- 动作映射 ----

    /** 调试用：把 P_RT_REQ/P_RT_RES×3/P_STATUS_NOW 原始解密响应落盘，用于录制真实响应 fixture。 */
    suspend fun dumpRawStatus(vin: String, out: java.io.File) = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        try {
            val rt = client.vehicleRealTimeRequest(vin, energyType, PROTOCOL_VERSION, tboxVersion)
            val serial = rt.optString("requestSerial", "").ifBlank { rt.optString("uuid", "") }
            sb.append("== P_RT_REQ ==\n").append(rt.toString(2)).append('\n')
            if (serial.isNotBlank()) {
                repeat(3) {
                    delay(RT_RES_POLL_MS)
                    sb.append("== P_RT_RES #$it ==\n")
                    runCatching {
                        sb.append(
                            client.vehicleRealTimeResult(
                                vin, energyType, tboxVersion, serial,
                                PROTOCOL_VERSION, SUPPORT,
                            ).toString(2)
                        ).append('\n')
                    }
                }
            }
            sb.append("== P_STATUS_NOW ==\n").append(client.statusNow(vin).toString(2)).append('\n')
        } catch (e: Exception) {
            sb.append("== DUMP_ERR ==\n").append(e).append('\n')
        }
        out.writeText(sb.toString())
    }

    /**
     * ActionId → 云端 commandType（qinl WatchCloud 语义，全部有源 file:line 背书）。
     * VPDREMOTEPOWER 在 qinl watch 通道不存在、属未验证假设：默认禁用（prefs
     * `cloud.engine_stop.enabled`=false，真机确认前不启用），禁用时返回 null →
     * 调用方得到 Unsupported，绝不把未验证指令当可用能力。
     */
    fun commandTypeOf(action: ActionId): String? = when (action) {
        ActionId.UNLOCK -> "OPENDOOR"
        ActionId.LOCK -> "LOCKDOOR"
        ActionId.AC_ON -> "OPENAIR"
        ActionId.AC_OFF -> "CLOSEAIR"
        ActionId.TRUNK_OPEN -> "OPENTRUNK"
        ActionId.TRUNK_CLOSE -> "CLOSETRUNK"
        ActionId.FLASH -> "FLASHLIGHTNOWHISTLE"
        ActionId.FIND -> "FINDCAR"
        ActionId.WINDOWS_CLOSE -> "CLOSEWINDOW"
        ActionId.WINDOWS_VENT -> "DOWNWINDOW"
        ActionId.ENGINE_START -> "RUNENGINENODRIVE"
        ActionId.ENGINE_STOP -> if (engineStopEnabled()) "VPDREMOTEPOWER" else null
        else -> null
    }

    /**
     * 熄火云端指令运行时开关（P1-9，GAP §五.9）：读 guard prefs
     * `cloud.engine_stop.enabled`，默认 false——VPDREMOTEPOWER 是未验证假设
     * （CloudControlChannel.kt:55 注释自认，qinl watch 通道无此指令），真机确认前不启用。
     */
    private fun engineStopEnabled(): Boolean =
        prefs.getBoolean(ENGINE_STOP_ENABLED_KEY, ENGINE_STOP_ENABLED_DEFAULT)

    /**
     * Ac 参数：官方 5 键集（WatchCloud.java:86-117）。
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

    /** 温度 → 云端编码：coerce(tempC,17,33)-16。 */
    private fun acTempCode(tempC: Double): Int =
        tempC.coerceIn(17.0, 33.0).toInt() - 16

    /** 时长分钟 → 云端档位 1~5 = 10/15/20/25/30min；其余就近映射。 */
    private fun acTimeSpan(minutes: Int): Int = when {
        minutes <= 10 -> 1
        minutes <= 15 -> 2
        minutes <= 20 -> 3
        minutes <= 25 -> 4
        else -> 5
    }

    private fun isAuthError(e: WatchApiError): Boolean =
        e.message?.contains("code=3") == true || e.message?.contains("token", ignoreCase = true) == true

    /** 服务端「网络繁忙」多半是 T-Box 未就绪，可唤醒后重试（CloudControl.java:326-328）。 */
    private fun isBusyError(e: WatchApiError): Boolean {
        val m = e.message ?: ""
        return m.contains("code=2") || m.contains("网络繁忙") || m.contains("稍后再试")
    }

    companion object {
        /** 与 WatchQrService.saveKey() 落盘键一致。 */
        const val SESSION_KEY = "ble_watch_session"
        const val ENERGY_TYPE_EV = "0"
        /** tbox_version 缺省值（CloudControl.java:198-199）。 */
        const val DEFAULT_TBOX_VERSION = "1"
        const val PROTOCOL_VERSION = "1.1.0"
        const val DEVICE_TYPE = "0"
        const val SUPPORT = "0"
        const val RT_RES_POLL_MS = 2000L
        /** code=2 二次唤醒后等待重试的间隔（CloudControl.java:246）。 */
        private const val RETRY_WAKE_MS = 1200L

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
        private const val KEY_TBOX_VERSION = "tbox_version"
        private const val KEY_AUTO_TYPE = "auto_type"

        /** 便捷构造：从 Context 拿 "guard" prefs。 */
        fun from(context: Context, vin: String): CloudControlChannel =
            CloudControlChannel(
                context.getSharedPreferences("guard", Context.MODE_PRIVATE),
                vin,
                appContext = context.applicationContext,
            )

        /**
         * 熄火云端指令（VPDREMOTEPOWER）运行时开关键与默认值。
         * 未验证假设，真机确认前默认关闭（P1-9 / GAP §五.9）。
         */
        const val ENGINE_STOP_ENABLED_KEY = "cloud.engine_stop.enabled"
        const val ENGINE_STOP_ENABLED_DEFAULT = false
    }
}
