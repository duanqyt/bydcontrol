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
import java.util.concurrent.atomic.AtomicBoolean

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

    /** fetching 防并发原子锁：同一时刻只允许一次拉取。 */
    private val fetching = AtomicBoolean(false)

    /** 刷新器 UI 模型。 */
    data class Ui(
        val fetching: Boolean = false,
        val statusError: String? = null,
        /** 最近一次成功拉取的时间戳；0=从未成功。锁车复核据此校验车况新鲜度。 */
        val lastVehicleRefreshAt: Long = 0L,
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
     */
    fun cloudChannel(context: Context): CloudControlChannel? {
        val appCtx = context.applicationContext
        val prefs: SharedPreferences = appCtx.getSharedPreferences(GUARD_PREFS, Context.MODE_PRIVATE)
        val vin = prefs.getString(VIN_KEY, "").orEmpty()
        val session = prefs.getString(SESSION_KEY, "").orEmpty()
        if (session.isBlank() || vin.isBlank()) return null
        return cloudChannelSingleton ?: CloudControlChannel(prefs, vin, appContext = appCtx)
            .also { cloudChannelSingleton = it }
    }

    @Volatile
    private var cloudChannelSingleton: CloudControlChannel? = null

    /**
     * 拉取一次真实车况。防并发：正在拉取时直接返回 false，不重复发起。
     *
     * @return true=本轮成功落盘；false=失败或并发被拒或未授权。
     */
    suspend fun refresh(context: Context): Boolean {
        // fetching 防并发：同一时刻只允许一次拉取
        if (!fetching.compareAndSet(false, true)) return false
        _ui.update { it.copy(fetching = true) }
        try {
            val appCtx = context.applicationContext
            val prefs: SharedPreferences = appCtx.getSharedPreferences(GUARD_PREFS, Context.MODE_PRIVATE)
            val vin = prefs.getString(VIN_KEY, "").orEmpty()
            val session = prefs.getString(SESSION_KEY, "").orEmpty()

            // 未授权：不构造云通道，直接给「去授权」引导（审计 V17 空态卡）。
            if (session.isBlank() || vin.isBlank()) {
                _ui.update { it.copy(statusError = ERR_NOT_AUTHORIZED) }
                return false
            }

            val channel = cloudChannel(context) ?: CloudControlChannel(prefs, vin, appContext = appCtx)
            val result = channel.fetchSnapshot()
            if (result.isFailure) {
                // 失败只记 statusError，不清缓存；code=9001 会话被顶单独映射文案。
                _ui.update { it.copy(statusError = statusErrorText(result.exceptionOrNull())) }
                return false
            }
            val patch: VehiclePatch = result.getOrThrow()
            // 成功后写状态缓存并驱动行程状态机。
            VehicleStateCache.applyPatch(patch)
            val recorder = tripRecorder
            if (recorder != null) {
                recorder.onStatus(VehicleStateCache.state.value)
                onTripUpdated?.invoke()
            }
            val now = System.currentTimeMillis()
            _ui.update {
                it.copy(statusError = null, lastVehicleRefreshAt = now)
            }
            return true
        } catch (e: Exception) {
            _ui.update { it.copy(statusError = statusErrorText(e)) }
            return false
        } finally {
            fetching.set(false)
            _ui.update { it.copy(fetching = false) }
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
}