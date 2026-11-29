package com.dphonor.roadbook.runtime

import android.content.Context
import android.content.SharedPreferences
import com.dphonor.roadbook.core.runtime.ActionFeedback
import com.dphonor.roadbook.core.runtime.KeyValueStore
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.state.VehicleStateCache
import com.dphonor.roadbook.data.runtime.TripRecorder
import com.dphonor.roadbook.feature.home.refresher.VehicleStatusRefresher
import com.dphonor.roadbook.feature.trips.TripDataProvider
import com.dphonor.roadbook.feature.trips.TripRecord
import com.dphonor.roadbook.feature.trips.TripsRuntime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 把 SharedPreferences 适配成 core 的 [KeyValueStore]。
 * app 层供 ActionFeedback / TripRecorder / 守护开关统一复用，口径与 service 的
 * [com.dphonor.roadbook.service.PrefsKeyValueStore] 一致。
 */
class PrefsKeyValueStore(private val prefs: SharedPreferences) : KeyValueStore {

    override fun read(key: String): String? = prefs.getString(key, null)

    override fun write(key: String, value: String?) {
        prefs.edit().apply {
            if (value == null) remove(key) else putString(key, value)
        }.apply()
    }
}

/**
 * 应用运行时接线（阶段 2–3 一次性装配）。
 *
 * 职责：
 *  - 构造 [TripRecorder] / [ActionFeedback]，注入到 [VehicleStatusRefresher]；
 *  - 把车况缓存 + 行程记录暴露成 [TripDataProvider]，注入 [TripsRuntime]，
 *    让行程页自动跟随真实车况刷新；
 *  - 锁车复核结果经 [ActionFeedback] 记录（阶段 3）。
 *
 * 进程内单例：[get] 保证 UI 与前台服务共用同一份记录，避免双写分裂。
 */
class AppRuntime internal constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 行程记录器；驱动车况刷新时的行程状态机。 */
    val tripRecorder: TripRecorder by lazy { TripRecorder(PrefsKeyValueStore(prefs)) }

    /** 动作反馈记录器；锁车/解锁复核结果经此落盘。 */
    val actionFeedback: ActionFeedback by lazy { ActionFeedback(PrefsKeyValueStore(prefs)) }

    private val tripsProvider: TripsProvider by lazy {
        TripsProvider().also { provider ->
            VehicleStatusRefresher.setTripRecorder(
                recorder = tripRecorder,
                onUpdated = {
                    provider.syncSnapshot()
                    provider.notifyTripChanged()
                },
            )
            TripsRuntime.provider = provider
            // 启动时先把当前缓存车况同步进行程页快照流。
            provider.syncSnapshot()
        }
    }

    /** 同步当前车况缓存到行程页快照流（首页拉取成功后调用）。 */
    fun syncTripsSnapshot() {
        tripsProvider.syncSnapshot()
    }

    /** 行程记录变化通知（刷新后手动调用，兜底 onUpdated 回调未覆盖的场景）。 */
    fun notifyTripChanged() {
        tripsProvider.notifyTripChanged()
    }

    companion object {
        private const val PREFS_NAME = "roadbook"

        @Volatile
        private var instance: AppRuntime? = null

        /** 便捷访问已装配实例；未装配时为 null。 */
        fun peek(): AppRuntime? = instance

        fun get(context: Context): AppRuntime {
            val existing = instance
            if (existing != null) return existing
            return synchronized(this) {
                instance ?: AppRuntime(context.applicationContext).also { instance = it }
            }
        }
    }
}

/**
 * [TripDataProvider] 实现：snapshot 来自 [VehicleStateCache]，records 来自 [TripRecorder]。
 * 车况刷新后由 [AppRuntime] 主动同步，行程页自动重绘。
 */
private class TripsProvider : TripDataProvider {

    private val _snapshot = MutableStateFlow<VehicleSnapshot?>(null)
    private val _records = MutableStateFlow<List<TripRecord>>(emptyList())

    override val snapshot: StateFlow<VehicleSnapshot?> = _snapshot.asStateFlow()
    override val records: StateFlow<List<TripRecord>> = _records.asStateFlow()

    /** 把当前车况缓存同步进快照流。 */
    fun syncSnapshot() {
        _snapshot.value = VehicleStateCache.state.value
    }

    /** 行程记录变化时刷新 records 流。 */
    fun notifyTripChanged() {
        val app = AppRuntime.peek() ?: return
        _records.value = app.tripRecorder.trips
    }
}
