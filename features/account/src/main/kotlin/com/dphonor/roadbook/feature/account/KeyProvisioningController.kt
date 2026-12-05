package com.dphonor.roadbook.feature.account

import android.content.Context
import com.dphonor.roadbook.core.protocol.KeyState
import com.dphonor.roadbook.data.key.KeyLifecyclePrefs
import com.dphonor.roadbook.protocol.real.LegacyKeyProvisioner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class QrStage { IDLE, PREPARING, WAITING, SUCCESS, ERROR }

/** 扫码授权阶段文案资源 id（F5 状态机只存资源 id，UI 层 stringResource 解析）。 */
enum class QrMessageRes(val resId: Int) {
    KEY_WRITTEN(R.string.account_real_scan_success_key_written),
    PREPARING(R.string.account_real_scan_preparing),
    WAIT_CONFIRM(R.string.account_real_scan_waiting_confirm),
    QR_EXPIRED(R.string.account_real_scan_retry_hint),
    REVOKED(R.string.account_key_revoked),
}

data class KeyProvisioningUi(
    val stage: QrStage = QrStage.IDLE,
    val payload: String? = null,
    val message: String = "",
    val hasKey: Boolean = false,
    val keyMasked: String = "",
    val keyNo: String = "0",
    val boundMac: String = "",
) {
    val busy: Boolean get() = stage == QrStage.PREPARING || stage == QrStage.WAITING
}

/**
 * 账户页扫码授权的 UI 状态机：
 * 准备通道 → 出码等待官方 App 确认 → 换取 DK/keyNo/MAC → 落盘成功。
 */
class KeyProvisioningController(context: Context) {

    private val provisioner = LegacyKeyProvisioner(context)
    // F5：授权成功/刷新成功时记录本机生命周期档案（data/key/KeyLifecyclePrefs）
    private val lifecycle = KeyLifecyclePrefs(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _ui = MutableStateFlow(
        KeyProvisioningUi(
            hasKey = provisioner.hasKey,
            keyMasked = provisioner.keyMasked,
            keyNo = provisioner.keyNumber,
            boundMac = provisioner.boundMac,
        )
    )
    val ui: StateFlow<KeyProvisioningUi> = _ui.asStateFlow()

    private var job: Job? = null

    init {
        scope.launch {
            provisioner.phase.collect { phase ->
                if (_ui.value.stage == QrStage.PREPARING || _ui.value.stage == QrStage.WAITING) {
                    if (phase.isNotBlank()) _ui.update { it.copy(message = phase) }
                }
            }
        }
        scope.launch {
            provisioner.state.collect { state ->
                when (state) {
                    is KeyState.Ready -> _ui.update {
                        // F5：授权成功即记录本机生命周期档案（30 天估算窗口，真机校准后覆盖）
                        lifecycle.recordProvisioned(
                            dk = provisioner.keyMasked,
                            keyNo = provisioner.keyNumber,
                            mac = provisioner.boundMac,
                            vin = readVin(),
                            now = System.currentTimeMillis(),
                        )
                        it.copy(
                            stage = QrStage.SUCCESS,
                            message = QrMessageRes.KEY_WRITTEN.name,
                            hasKey = true,
                            keyMasked = provisioner.keyMasked,
                            keyNo = provisioner.keyNumber,
                            boundMac = provisioner.boundMac,
                        )
                    }
                    is KeyState.None -> _ui.update {
                        it.copy(hasKey = false, keyMasked = "", boundMac = "")
                    }
                    else -> Unit
                }
            }
        }
    }

    fun start() {
        if (_ui.value.busy) return
        job?.cancel()
        _ui.update {
            it.copy(stage = QrStage.PREPARING, payload = null, message = QrMessageRes.PREPARING.name)
        }
        job = scope.launch {
            runCatching { provisioner.createQr() }
                .onSuccess { session ->
                    _ui.update {
                        it.copy(
                            stage = QrStage.WAITING,
                            payload = session.payload,
                            message = QrMessageRes.WAIT_CONFIRM.name,
                        )
                    }
                }
                .onFailure { error ->
                    _ui.update {
                        it.copy(
                            stage = QrStage.ERROR,
                            message = error.message ?: QrMessageRes.REVOKED.name,
                        )
                    }
                }
        }
    }

    fun retry() = start()

    /**
     * WAITING 态超过时限后由 UI 侧调用：取消等待任务并切到 ERROR，
     * 提示用户重新出码。
     */
    fun expireQr() {
        if (_ui.value.stage != QrStage.WAITING) return
        job?.cancel()
        _ui.update {
            it.copy(stage = QrStage.ERROR, message = QrMessageRes.QR_EXPIRED.name)
        }
    }

    fun reset() {
        job?.cancel()
        _ui.update { KeyProvisioningUi(hasKey = it.hasKey, keyMasked = it.keyMasked, keyNo = it.keyNo, boundMac = it.boundMac) }
    }

    fun revoke() {
        job?.cancel()
        scope.launch {
            provisioner.revoke()
            lifecycle.clear()  // F5：撤销钥匙同时清生命周期档案，旧 key 回读为空
            _ui.update {
                KeyProvisioningUi(
                    stage = QrStage.IDLE,
                    hasKey = false,
                    message = QrMessageRes.REVOKED.name,
                )
            }
        }
    }

    /** 读本机 VIN（guard prefs ble_watch_vin，与 WatchQrService.saveKey 写入口径一致）。 */
    private fun readVin(): String {
        val prefs = provisioner.guardPrefsForLifecycle()
        return prefs?.getString("ble_watch_vin", "").orEmpty()
    }

    fun refresh() {
        provisioner.refreshState()
        _ui.update {
            it.copy(
                hasKey = provisioner.hasKey,
                keyMasked = provisioner.keyMasked,
                keyNo = provisioner.keyNumber,
                boundMac = provisioner.boundMac,
            )
        }
    }
}
