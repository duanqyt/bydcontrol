package com.dphonor.roadbook.protocol.real

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger

/**
 * 云端指令队列 + 风控冷却（复刻 qinl [com.qinl.car.pub.CloudCmdQueue]）。
 *
 * 价值：串行化云端下发、队列上限、同动作最小间隔、224/2 风控冷却，
 * 避免裸打云端被 BYD 侧风控码拦下（规格书 §3.3 诚实声明明确警告）。
 *
 * 与 qinl 对齐的默认值（规格书 §9.1）：
 *   timeoutMs=25000 maxWaiting=3 guardMs=10000 riskCooldownMs=60000。
 *
 * 用法：[submit] 内部持有 [gate] Mutex 串行执行实际下发，[markRisk] 在收到
 * code=224/2 时对该动作置冷却窗，冷却期内 [guard] 直接拒绝并给出可读原因。
 */
class CloudCmdQueue(
    private val timeoutMs: Long = TIMEOUT_MS,
    private val maxWaiting: Int = MAX_WAITING,
    private val guardMs: Long = GUARD_MS,
    private val riskCooldownMs: Long = RISK_COOLDOWN_MS,
) {

    /** 实际下发动作：在串行 [gate] 内被调用，返回是否成功。 */
    interface SendAction {
        suspend fun send(action: String, args: Map<String, String>): SendResult
    }

    data class SendResult(val ok: Boolean, val code: String, val note: String = "")

    interface Callback {
        fun onDone(id: Int, ok: Boolean, note: String, detail: String, cancelled: Boolean, costMs: Long)
        fun onQueued(id: Int, ahead: Int)
        fun onRunning(id: Int)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Mutex(false)
    private val seq = AtomicInteger(0)
    private val waiting = AtomicInteger(0)

    private val lastSubmitAt = HashMap<String, Long>()
    private val riskUntil = HashMap<String, Long>()

    val busy: Boolean
        get() = gate.isLocked || waiting.get() > 0

    fun waitingCount(): Int = waiting.get()

    /** 队列已满时的可读文案。 */
    val busyText: String
        get() = "云端队列已满（已排 ${waiting.get()} 条），此条没有排期——请稍等几秒再试"

    /**
     * 提交一条云端指令。
     * @param guarded true 时对 unlock/lock 做风控守卫（同动作间隔 + 冷却窗）。
     */
    fun submit(
        action: String,
        args: Map<String, String>,
        send: SendAction,
        cb: Callback,
        guarded: Boolean = true,
    ) {
        val id = seq.incrementAndGet()

        // 风控守卫：解锁/锁车才拦。
        if (guarded && (action == ACTION_UNLOCK || action == ACTION_LOCK)) {
            val guard = guard(action)
            if (guard != null) {
                cb.onDone(id, false, "", guard, false, 0L)
                return
            }
        }

        val ahead = waiting.getAndIncrement()
        if (ahead >= maxWaiting) {
            waiting.decrementAndGet()
            cb.onDone(id, false, "", busyText, true, 0L)
            return
        }
        cb.onQueued(id, ahead)

        scope.launch {
            try {
                cb.onRunning(id)
                gate.withLock {
                    val t0 = System.currentTimeMillis()
                    val r = send.send(action, args)
                    if (guarded && (action == ACTION_UNLOCK || action == ACTION_LOCK)
                        && (r.code == RISK_CODE_224 || r.code == RISK_CODE_2)
                    ) {
                        markRisk(action)
                    }
                    cb.onDone(
                        id,
                        r.ok,
                        r.note,
                        if (r.ok) "" else r.note,
                        false,
                        System.currentTimeMillis() - t0,
                    )
                }
            } catch (t: Throwable) {
                cb.onDone(id, false, "", "下发异常：${t.message}", false, 0L)
            } finally {
                waiting.decrementAndGet()
            }
        }
    }

    private fun guard(action: String): String? {
        val now = System.currentTimeMillis()
        synchronized(lastSubmitAt) {
            val until = riskUntil[action] ?: 0L
            if (now < until) {
                return "云端风控拦截（${riskCodeLabel})，还有 ${((until - now + 999) / 1000)} 秒内请勿重复发送——${cn(action)}"
            }
            val last = lastSubmitAt[action] ?: 0L
            val elapsed = now - last
            if (elapsed < guardMs) {
                return "${cn(action)} ${elapsed / 1000} 秒前刚下发过，云端对这个动作有冷却，${guardMs / 1000} 秒内不重复发"
            }
            lastSubmitAt[action] = now
        }
        return null
    }

    private fun markRisk(action: String) {
        synchronized(lastSubmitAt) {
            riskUntil[action] = System.currentTimeMillis() + riskCooldownMs
        }
    }

    private fun cn(action: String): String =
        if (action == ACTION_UNLOCK) "走近自动解锁" else "离开自动锁车"

    companion object {
        const val ACTION_UNLOCK = "unlock"
        const val ACTION_LOCK = "lock"
        const val RISK_CODE_224 = "224"
        const val RISK_CODE_2 = "2"
        const val riskCodeLabel = "224"

        const val TIMEOUT_MS = 25_000L
        const val MAX_WAITING = 3
        const val GUARD_MS = 10_000L
        const val RISK_COOLDOWN_MS = 60_000L
    }
}
