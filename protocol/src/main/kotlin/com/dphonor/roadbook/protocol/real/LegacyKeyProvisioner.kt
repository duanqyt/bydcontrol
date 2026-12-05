package com.dphonor.roadbook.protocol.real

import android.content.Context
import android.content.SharedPreferences
import com.dphonor.bydguard.watch.WatchQrService
import com.dphonor.roadbook.core.protocol.KeyFamily
import com.dphonor.roadbook.core.protocol.KeyProvisioner
import com.dphonor.roadbook.core.protocol.KeyState
import com.dphonor.roadbook.core.protocol.QrSession
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeout

/**
 * 扫码授权：复用已跑通的 watch 表通道。
 *
 * 流程：生成 `watchQRCode://yangwang=SEC_PRE...` → 官方 App 扫码确认 →
 * 轮询 token → 换回 DK/keyNo/车机 MAC → 同时写入 `guard` 与 `roadbook_ble`。
 */
class LegacyKeyProvisioner(context: Context) : KeyProvisioner {

    private val appContext = context.applicationContext
    private val guardPrefs: SharedPreferences =
        appContext.getSharedPreferences(GUARD_PREFS, Context.MODE_PRIVATE)
    private val blePrefs: SharedPreferences =
        appContext.getSharedPreferences(LegacyBleCoordinator.PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(readState())
    override val state: StateFlow<KeyState> = _state.asStateFlow()

    private val _phase = MutableStateFlow("")
    /** 当前阶段的人类可读文案（准备通道 / 等待扫码 / 已确认 / 换取钥匙…）。 */
    val phase: StateFlow<String> = _phase.asStateFlow()

    private val _detail = MutableStateFlow("")
    val detail: StateFlow<String> = _detail.asStateFlow()

    private val lock = Any()
    private var pendingPayload: CompletableDeferred<String>? = null
    private var flowRunning = false

    val hasKey: Boolean get() = !blePrefs.getString(LegacyBleCoordinator.KEY_DK, "").isNullOrBlank()

    val keyMasked: String
        get() {
            val dk = blePrefs.getString(LegacyBleCoordinator.KEY_DK, "").orEmpty()
            return if (dk.length < 8) "" else dk.take(4) + "…" + dk.takeLast(4)
        }

    val keyNumber: String
        get() = blePrefs.getString(LegacyBleCoordinator.KEY_NO, "0") ?: "0"

    val boundMac: String
        get() = blePrefs.getString(LegacyBleCoordinator.K_BLE_MAC, "").orEmpty()

    /** 生命周期层读 VIN 用：暴露 guard prefs 只读入口（F5 KeyProvisioningController 调）。 */
    fun guardPrefsForLifecycle(): SharedPreferences = guardPrefs

    fun refreshState() {
        _state.value = readState()
    }

    override suspend fun createQr(): QrSession {
        val deferred = CompletableDeferred<String>()
        synchronized(lock) {
            if (flowRunning) {
                throw IllegalStateException("上一次扫码授权仍在进行，请稍候")
            }
            flowRunning = true
            pendingPayload = deferred
        }
        _phase.value = "正在准备加密通道…"
        _detail.value = ""
        _state.value = KeyState.Provisioning

        WatchQrService.start(appContext, object : WatchQrService.QrCallback {
            override fun onPhase(phase: String?, msg: String?) {
                if (!msg.isNullOrBlank()) _phase.value = msg
            }

            override fun onQrPayload(payload: String?) {
                if (payload.isNullOrBlank()) return
                if (!deferred.isCompleted) deferred.complete(payload)
            }

            override fun onDone(ok: Boolean, detail: String?) {
                synchronized(lock) { flowRunning = false }
                _detail.value = detail.orEmpty()
                if (ok) {
                    importFromGuard()
                    _phase.value = "钥匙已写入本机"
                } else {
                    _state.value = KeyState.None
                    _phase.value = detail.orEmpty().ifBlank { "扫码授权失败" }
                    if (!deferred.isCompleted) {
                        deferred.completeExceptionally(
                            IllegalStateException(detail.orEmpty().ifBlank { "扫码授权失败" })
                        )
                    }
                }
            }
        })

        val payload = try {
            withTimeout(QR_WAIT_MS) { deferred.await() }
        } catch (t: Throwable) {
            synchronized(lock) { flowRunning = false }
            _state.value = readState()
            throw t
        }
        return QrSession(
            id = payload.takeLast(32),
            payload = payload,
            expiresAt = System.currentTimeMillis() + QR_TTL_MS,
        )
    }

    override suspend fun poll(session: QrSession): KeyState {
        if (System.currentTimeMillis() > session.expiresAt && _state.value !is KeyState.Ready) {
            return KeyState.Expired
        }
        return _state.value
    }

    override suspend fun revoke(): Result<Unit> = runCatching {
        guardPrefs.edit()
            .remove("ble_dk_key")
            .remove("ble_ka_key")
            .remove("ble_kd_key")
            .remove("ble_key_no")
            .remove("bleMac")
            .apply()
        blePrefs.edit()
            .remove(LegacyBleCoordinator.KEY_DK)
            .remove(LegacyBleCoordinator.KEY_NO)
            .remove(LegacyBleCoordinator.K_BLE_MAC)
            .apply()
        _state.value = KeyState.None
        _phase.value = "已移除本机车钥匙"
    }

    private fun importFromGuard() {
        // ROADMAP S1：guard prefs 里的 ble_dk_key 可能是 SecretStore 密文，走统一解密口；
        // 旧明文自动迁移重加密，KeyStore 异常时降级按明文读，不丢钥匙。
        val dk = com.dphonor.bydguard.watch.SecretPrefs.getStringDecrypted(
            guardPrefs, appContext, "ble_dk_key",
        )
        val keyNo = guardPrefs.getString("ble_key_no", "0") ?: "0"
        val mac = guardPrefs.getString("bleMac", "").orEmpty()
        if (dk.isBlank()) {
            _state.value = KeyState.None
            return
        }
        blePrefs.edit()
            .putString(LegacyBleCoordinator.KEY_DK, dk)
            .putString(LegacyBleCoordinator.KEY_NO, keyNo)
            .apply {
                if (mac.isNotBlank()) {
                    putString(LegacyBleCoordinator.K_BLE_MAC, mac.uppercase())
                }
            }
            .apply()
        _state.value = KeyState.Ready(
            family = KeyFamily.DK,
            keyNo = keyNo.toIntOrNull() ?: 0,
            mac = mac.ifBlank { null },
        )
    }

    private fun readState(): KeyState {
        val dk = blePrefs.getString(LegacyBleCoordinator.KEY_DK, "").orEmpty()
        if (dk.isBlank()) return KeyState.None
        return KeyState.Ready(
            family = KeyFamily.DK,
            keyNo = (blePrefs.getString(LegacyBleCoordinator.KEY_NO, "0") ?: "0")
                .toIntOrNull() ?: 0,
            mac = blePrefs.getString(LegacyBleCoordinator.K_BLE_MAC, "")?.ifBlank { null },
        )
    }

    companion object {
        private const val GUARD_PREFS = "guard"
        private const val QR_WAIT_MS = 35_000L
        private const val QR_TTL_MS = 110_000L
    }
}
