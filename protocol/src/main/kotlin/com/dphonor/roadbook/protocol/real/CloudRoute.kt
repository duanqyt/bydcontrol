package com.dphonor.roadbook.protocol.real

import android.content.SharedPreferences
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.model.VehiclePatch
import com.dphonor.roadbook.core.protocol.CloudChannel
import com.dphonor.roadbook.core.runtime.CloudRoute as CloudRoutePort

/**
 * 双云路由统一出口（对齐 qinl `CloudRoute`：`hasAccount() ? BydLocal : WatchCloud`）。
 *
 * 上层只依赖 [CloudRoutePort] 抽象，不感知具体通道：
 *  - prefs 里有 `di_identifier` + `di_password` → 走 [DiCloudChannel]（官方账号通道）；
 *  - 否则 → 走 [CloudControlChannel]（扫码通道）。
 *
 * [login] / [execute] / [fetchSnapshot] 全部委托给当前选中的通道。生产路径用 [get] 取单例；
 * 单测可直接构造并注入两个 [CloudChannel] 工厂以验证路由选择。
 */
class CloudRoute(
    private val prefs: SharedPreferences,
    private val vin: String,
    private val diFactory: (SharedPreferences, String) -> CloudChannel = { p, v -> DiCloudChannel(p, v) },
    private val watchFactory: (SharedPreferences, String) -> CloudChannel = { p, v -> CloudControlChannel(p, v) },
) : CloudRoutePort {

    private val di = lazy { diFactory(prefs, vin) }
    private val watch = lazy { watchFactory(prefs, vin) }

    /** prefs 里是否有 Di 账号密码；有则选官方账号通道，否则选扫码通道。 */
    fun hasAccount(): Boolean {
        val identifier = prefs.getString(DiCloudChannel.KEY_IDENTIFIER, "").orEmpty()
        val password = prefs.getString(DiCloudChannel.KEY_PASSWORD, "").orEmpty()
        return identifier.isNotBlank() && password.isNotBlank()
    }

    private fun selected(): CloudChannel = if (hasAccount()) di.value else watch.value

    override suspend fun login(): Result<Unit> = selected().login()

    override suspend fun execute(request: CommandRequest): CommandResult = selected().execute(request)

    override suspend fun fetchSnapshot(): Result<VehiclePatch> = selected().fetchSnapshot()

    companion object {
        @Volatile
        private var instance: CloudRoute? = null

        /** 进程内单例；首次调用时绑定 prefs/vin。 */
        fun get(prefs: SharedPreferences, vin: String): CloudRoute =
            synchronized(this) {
                instance ?: CloudRoute(prefs, vin).also { instance = it }
            }
    }
}
