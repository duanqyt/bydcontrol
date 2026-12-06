package com.dphonor.roadbook.feature.home.refresher

import android.content.Context
import android.content.SharedPreferences
import com.dphonor.roadbook.core.model.VehiclePatch
import com.dphonor.roadbook.core.state.VehicleStateCache
import com.dphonor.roadbook.data.runtime.TripRecorder
import com.dphonor.roadbook.protocol.real.CloudControlChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 首页车况刷新器（阶段 2，照 qinl AppRuntime.refreshVehicle 语义）。
 *
 * 职责：
 *  - [refresh] 拉一次云端真实车况，经 [CloudControlChannel.fetchSnapshot] →
 *    [VehiclePatch] → [VehicleStateCache.applyPatch] 落盘；
 *  - fetching 防并发：同一时刻只允许一次拉取；
 *  - 失败只记 [Ui.statusError]，**不清缓存**（保留上一次真实车况，避免闪回未知态）；
 *  - 记录 [Ui.lastVehicleRefreshAt]，供锁车复核校验车况新鲜度；
 *  - code=9001（会话被顶下线）单独映射文案，引导重新扫码授权；
 *  - 成功后调 [TripRecorder.onStatus]，驱动行程状态机。
 *
 * 真实会话来自 WatchQrService 扫码（prefs "guard" 的 ble_watch_session）；
 * 未授权时 [refresh] 直接记「去授权」引导，不构造云通道。
 */
object VehicleStatusRefresher {

    private val _ui = MutableStateFlow(Ui())
    /** 刷新器 UI 态（首页订阅驱动旋转动画 / 错误条 / 授权引导）。 */
    val ui: StateFlow<Ui> = _ui.asStateFlow()

    /**
     * 刷新串行锁：同一时刻只执行一次拉取。
     *
     * 用 Mutex 而不是「忙则丢弃」：动作后的立即刷新、5s 前台轮询、下拉刷新
     * 可能同时到达；后到的请求排队执行，保证「操作后必有一次新车况」。
     */
    private val refreshMutex = Mutex()

    /** 刷新器 UI 模型。 */
    data class Ui(
        val fetching: Boolean = false,
        val statusError: String? = null,
        /** 最近一次成功拉取的时间戳；0=从未成功。锁车复核据此校验车况新鲜度。 */
        val lastVehicleRefreshAt: Long = 0L,
        /** 空壳退避感知（qinl 空壳语义）：最近一次拉取命中空结果（车醒但 TSP 缓存未就绪）。
         *  首页稳定档轮询据此放宽到 60s，避免过渡态反复打云；拿到真实车况自动清除。 */
        val emptyBackoff: Boolean = false,
    )

    /** 行程记录器；启动接线时注入（AppShell 构造 TripRecorder 后传入）。未注入时跳过行程驱动。 */
    @Volatile
    private var tripRecorder: TripRecorder? = null

    /** 行程更新回调：每次 [TripRecorder.onStatus] 之后触发，供行程页 records 流同步。 */
    @Volatile
    private var onTripUpdated: (() -> Unit)? = null

    /** 注入行程记录器与更新回调（一次性，应用启动时调用）。 */
    fun setTripRecorder(recorder: TripRecorder?, onUpdated: (() -> Unit)? = null) {
        tripRecorder = recorder
        onTripUpdated = onUpdated
    }

    /**
     * 取云端控车通道（进程内单例）：Home 页「云端」模式控制按钮共用，
     * 与 refresh() 的 fetchSnapshot 同一通道实现（CloudControlChannel）。
     * 未授权返回 null（调用方提示去扫码）。
     *
     * ROADMAP S4（审计 #14）：缓存键带 vin + session hash——换车/重新扫码后
     * vin 或 session 变化时强制重建通道，避免旧通道继续用失效会话/旧车 VIN。
     */
    fun cloudChannel(context: Context): CloudControlChannel? {
        val appCtx = context.applicationContext
        val prefs: SharedPreferences = appCtx.getSharedPreferences(GUARD_PREFS, Context.MODE_PRIVATE)
        val vin = prefs.getString(VIN_KEY, "").orEmpty()
        // session 只取 hash 做缓存键（会话 JSON 可能含 token，不落日志/不比较原文）。
        val session = prefs.getString(SESSION_KEY, "").orEmpty()
        if (session.isBlank() || vin.isBlank()) return null
        val sessionHash = session.hashCode()
        val cached = cloudChannelSingleton
        if (cached != null && vin == cachedVin && sessionHash == cachedSessionHash) {
            return cached
        }
        // vin 或 session 变化：重建通道并更新缓存键。
        val channel = CloudControlChannel(prefs, vin, appContext = appCtx)
        cloudChannelSingleton = channel
        cachedVin = vin
        cachedSessionHash = sessionHash
        return channel
    }

    @Volatile
    private var cloudChannelSingleton: CloudControlChannel? = null

    /** 缓存键：通道对应的 vin（S4）。 */
    @Volatile
    private var cachedVin: String? = null

    /** 缓存键：通道对应 session 的 hashCode（S4，原文不落内存日志）。 */
    @Volatile
    private var cachedSessionHash: Int = 0

    /**
     * 拉取一次真实车况。
     *
     * 并发策略：Mutex 串行，动作后的立即刷新、5s 前台轮询、下拉刷新
     * 同时到达时排队执行，保证「操作后必有一次新车况」。
     *
     * 静默口径（首页前台除下拉刷新外全部走静默）：
     *  - silent=true：不写 statusError，不驱动 fetching 动画，失败只在日志层可见；
     *    授权缺失也只静默返回（首页用下拉刷新/操作后的显式刷新兜底）。
     *  - silent=false（下拉刷新）：维持旧的显式反馈，包括错误横幅与刷新动画。
     *
     * @param force 唤醒口径（qinl BydLocal 886-891）：true=前台用户主动拉取
     *  （下拉刷新/动作后补拉/进前台首拉），30s 唤醒节流；false=静默轮询/后台，
     *  300s 唤醒节流。默认 false（静默轮询），下拉刷新/refreshNow 显式传 true。
     * @return true=本轮成功落盘；false=失败或未授权。
     */
    suspend fun refresh(context: Context, silent: Boolean = false, force: Boolean = false): Boolean =
        refreshMutex.withLock {
            if (!silent) _ui.update { it.copy(fetching = true) }
            try {
                val appCtx = context.applicationContext
                val prefs: SharedPreferences = appCtx.getSharedPreferences(GUARD_PREFS, Context.MODE_PRIVATE)
                val vin = prefs.getString(VIN_KEY, "").orEmpty()
                // ROADMAP S1：session 读取走 SecretPrefs（旧明文自动迁移，密文解密）。
                val session = com.dphonor.bydguard.watch.SecretPrefs.getStringDecrypted(prefs, appCtx, SESSION_KEY)

                // 未授权：显式刷新走「去授权」引导；静默刷新不打扰前台。
                if (session.isBlank() || vin.isBlank()) {
                    if (!silent) _ui.update { it.copy(statusError = ERR_NOT_AUTHORIZED) }
                    return false
                }

                val channel = cloudChannel(context) ?: CloudControlChannel(prefs, vin, appContext = appCtx)
                // E5 code=29 语义收敛（2026-12-06）：拉取+分类收敛到 refreshWith（与单测共用），
                // 这里只注入真实 fetch 闭包。
                // feat(wake)：唤醒节流档位由 fetch(ctx, force) 的 force 参数决定（30s/300s）；
                // 本进程内 force=true 时记录一次唤醒节流放宽（读-判-写同键，见文档 §九），
                // 确保 fetch 拿到的节流窗口与调用方期望一致。
                if (force) {
                    com.dphonor.bydguard.watch.WatchVehicleFetcher.noteForceRefresh(appCtx)
                }
                return refreshWith({ channel.fetchSnapshot() }, silent)
            } catch (e: Exception) {
                // 本地异常（会话解密等）保持旧语义：记错误横幅返回失败。
                if (!silent) _ui.update { it.copy(statusError = statusErrorText(e)) }
                return false
            } finally {
                if (!silent) _ui.update { it.copy(fetching = false) }
            }
        }

    /**
     * 拉取一次并按 E5 语义分类（内部实现，单测注入 fetch 闭包免 Context 直测；
     * 生产路径由 [refresh] 持 refreshMutex 调用，本函数自身不加锁）。
     *
     * code=29 空结果（TSP 无车况缓存，车辆休眠正常态）→ 按「成功但无更新」处理：
     *  - statusError 清空（清掉旧横幅，绝不因休眠报「车况刷新失败」）；
     *  - lastVehicleRefreshAt 不刷新（空结果不代表拿到了新车况，锁车复核新鲜度不虚标）；
     *  - 返回 true（本轮不是失败）；
     *  - 缓存不写（空 patch 本身即 no-op，观察时间不推进）。
     * 非 29 失败（9001/网络错误等）仍走原错误路径。
     */
    internal suspend fun refreshWith(
        fetch: suspend () -> Result<VehiclePatch>,
        silent: Boolean,
    ): Boolean {
        val result = try {
            fetch()
        } catch (e: Exception) {
            Result.failure(e)
        }
        if (result.isFailure) {
            // 失败只记 statusError，不清缓存；code=9001 会话被顶单独映射文案。
            if (!silent) {
                _ui.update { it.copy(statusError = statusErrorText(result.exceptionOrNull())) }
            }
            return false
        }
        val patch: VehiclePatch = result.getOrThrow()
        if (patch.fields.isEmpty()) {
            // 空壳（车醒但 TSP 缓存未就绪 / 轮询未就绪过渡态）→ 置空壳退避标记，
            // 首页稳定档轮询据此放宽到 60s（HomePollPolicy.EMPTY_BACKOFF_MS）。
            _ui.update { it.copy(statusError = null, emptyBackoff = true) }
            return true
        }
        return try {
            // 成功后写状态缓存并驱动行程状态机。
            VehicleStateCache.applyPatch(patch)
            val recorder = tripRecorder
            if (recorder != null) {
                recorder.onStatus(VehicleStateCache.state.value)
                onTripUpdated?.invoke()
            }
            val now = System.currentTimeMillis()
            _ui.update {
                if (silent) it.copy(lastVehicleRefreshAt = now, emptyBackoff = false)
                else it.copy(statusError = null, lastVehicleRefreshAt = now, emptyBackoff = false)
            }
            true
        } catch (e: Exception) {
            if (!silent) _ui.update { it.copy(statusError = statusErrorText(e)) }
            false
        }
    }

    /** 把拉取异常映射为用户可读文案；code=9001 会话被顶单独提示重新扫码。 */
    internal fun statusErrorText(e: Throwable?): String? {
        if (e == null) return ERR_GENERIC
        val msg = e.message ?: ""
        return if (msg.contains(CODE_SESSION_KICKED)) {
            ERR_SESSION_KICKED
        } else {
            ERR_GENERIC
        }
    }

    /** 标记当前缓存车况已失效（如锁车复核判定过期时），不清缓存值只置错误提示。 */
    fun markStatusError(text: String) {
        _ui.update { it.copy(statusError = text) }
    }

    /** 仅限单测：预置 lastVehicleRefreshAt（测试时间确定性，生产勿用）。 */
    internal fun setLastVehicleRefreshAtForTest(atMs: Long) {
        _ui.update { it.copy(lastVehicleRefreshAt = atMs) }
    }

    /**
     * E5 推送新鲜跳过判定：BLE 订阅推送帧（0x36/0x32）在 [freshWindowMs] 内到过 → 跳过本轮
     * 云端拉取（车端推送比云端新，且省接口调用/降风控风险）。
     * 时间戳由 BleLiveController.handleStatePush 写入 VehicleStateCache.lastPushAt。
     */
    fun shouldSkipPoll(context: Context? = null, now: Long = System.currentTimeMillis()): Boolean {
        val lastPush = VehicleStateCache.lastPushAt
        return lastPush > 0L && now - lastPush < PUSH_FRESH_WINDOW_MS
    }
    // ---- 常量 ----

    /** 与 WatchQrService.saveKey() 落盘键一致。 */
    const val GUARD_PREFS = "guard"
    const val SESSION_KEY = "ble_watch_session"
    const val VIN_KEY = "ble_watch_vin"

    const val ERR_NOT_AUTHORIZED = "尚未授权车辆，去账户页扫码授权"
    const val ERR_SESSION_KICKED = "登录状态已失效，会话被顶下线，请重新扫码授权"
    const val ERR_GENERIC = "车况刷新失败，请稍后重试"

    /** 云端会话被顶下线的 code（WatchApiClient 抛出 code=9001）。 */
    const val CODE_SESSION_KICKED = "9001"

    /** E5 推送新鲜窗口：10s 内有 BLE 推送帧（0x36/0x32）到达 → 本轮云端轮询跳过。 */
    const val PUSH_FRESH_WINDOW_MS = 10_000L
}