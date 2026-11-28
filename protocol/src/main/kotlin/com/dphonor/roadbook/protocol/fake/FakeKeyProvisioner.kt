package com.dphonor.roadbook.protocol.fake

import com.dphonor.roadbook.core.protocol.KeyFamily
import com.dphonor.roadbook.core.protocol.KeyProvisioner
import com.dphonor.roadbook.core.protocol.KeyState
import com.dphonor.roadbook.core.protocol.QrSession
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 内存版 [KeyProvisioner]。
 *
 * [createQr] 签发短 TTL 会话；[poll] 在有效期内对同一会话幂等返回
 * `Ready(DK, keyNo, mac)`；[revoke] 清除本地 key 并把状态置为 [KeyState.Revoked]。
 * 这里没有真实车机，[revoke] 直接模拟 OEM 吊销成功；真实扫码的一次性消费不在 fake 范围。
 */
class FakeKeyProvisioner(
    private val keyNo: Int = 1,
    private val mac: String = "02:00:00:00:00:01",
    private val qrTtlMs: Long = DEFAULT_QR_TTL_MS,
    private val delayMs: Long = 0L,
    private val now: () -> Long = { System.currentTimeMillis() },
) : KeyProvisioner {

    init {
        require(keyNo > 0) { "keyNo must be positive" }
        require(qrTtlMs > 0L) { "qrTtlMs must be positive" }
        require(delayMs >= 0L) { "delayMs must not be negative" }
    }

    private val _state = MutableStateFlow<KeyState>(KeyState.None)
    override val state: StateFlow<KeyState> = _state.asStateFlow()

    private var activeSession: QrSession? = null
    private var readyKey: KeyState.Ready? = null

    /** 当前已签发的 key；[revoke] 后为 null。 */
    val provisionedKey: KeyState.Ready?
        get() = readyKey

    override suspend fun createQr(): QrSession {
        fakeLatency(delayMs)
        val token = UUID.randomUUID().toString()
        val session = QrSession(
            id = "fake-qr-$token",
            payload = "fake-payload-$token",
            expiresAt = now() + qrTtlMs,
        )
        activeSession = session
        readyKey = null
        _state.value = KeyState.Provisioning
        return session
    }

    override suspend fun poll(session: QrSession): KeyState {
        fakeLatency(delayMs)
        val current = _state.value
        if (current is KeyState.Revoked) return current

        val pending = activeSession
        if (pending == null || pending.id != session.id) {
            return KeyState.Expired
        }
        if (now() >= pending.expiresAt) {
            activeSession = null
            if (current !is KeyState.Ready) {
                _state.value = KeyState.Expired
            }
            return KeyState.Expired
        }

        val ready = KeyState.Ready(family = KeyFamily.DK, keyNo = keyNo, mac = mac)
        readyKey = ready
        _state.value = ready
        return ready
    }

    override suspend fun revoke(): Result<Unit> {
        fakeLatency(delayMs)
        activeSession = null
        readyKey = null
        _state.value = KeyState.Revoked
        return Result.success(Unit)
    }

    companion object {
        /** Fake QR 的短 TTL：2 分钟。 */
        const val DEFAULT_QR_TTL_MS: Long = 120_000L
    }
}
