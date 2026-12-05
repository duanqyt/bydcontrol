package com.dphonor.roadbook.core.runtime

import com.dphonor.roadbook.core.domain.ActionId
import com.dphonor.roadbook.core.domain.Channel
import com.dphonor.roadbook.core.domain.CommandRequest
import com.dphonor.roadbook.core.domain.CommandResult
import com.dphonor.roadbook.core.domain.Confirmation
import com.dphonor.roadbook.core.domain.TriggerSource
import com.dphonor.roadbook.core.error.AppError
import com.dphonor.roadbook.core.model.VehicleCapabilities
import com.dphonor.roadbook.core.model.VehiclePatch
import com.dphonor.roadbook.core.model.VehicleSnapshot
import com.dphonor.roadbook.core.protocol.BleCoordinator
import com.dphonor.roadbook.core.protocol.BleState
import com.dphonor.roadbook.core.protocol.ConnectReason
import com.dphonor.roadbook.core.protocol.VehicleRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionRunnerTest {

    private class FakeBle(
        initialState: BleState,
        private val result: CommandResult,
    ) : BleCoordinator {
        private val _state = MutableStateFlow(initialState)
        override val state: StateFlow<BleState> = _state.asStateFlow()

        // ROADMAP A2：idempotentRunner 路径用 runTest 虚拟时间调度，execute 从测试协程
        // 之外（Default worker）调用，必须用并发安全容器。
        val sent = java.util.Collections.synchronizedList(mutableListOf<CommandRequest>())

        override suspend fun connect(reason: ConnectReason): Result<Unit> {
            _state.value = BleState.Ready
            return Result.success(Unit)
        }

        override suspend fun execute(request: CommandRequest): CommandResult {
            sent.add(request)
            return result
        }

        override suspend fun subscribeState() {
            _state.value = BleState.Ready
        }

        override fun close() {
            _state.value = BleState.Idle
        }
    }

    private class FakeCloudRoute(
        private val result: CommandResult,
    ) : CloudRoute {
        val sent = mutableListOf<CommandRequest>()

        override suspend fun login(): Result<Unit> = Result.success(Unit)

        override suspend fun execute(request: CommandRequest): CommandResult {
            sent.add(request)
            return result
        }

        override suspend fun fetchSnapshot(): Result<VehiclePatch> = Result.success(VehiclePatch(emptyMap()))
    }

    private class FakeVehicleRepository : VehicleRepository {
        var refreshCount = 0
        var lastForce = false

        override val snapshot: StateFlow<VehicleSnapshot> =
            MutableStateFlow(VehicleSnapshot()).asStateFlow()

        override val capabilities: StateFlow<VehicleCapabilities> =
            MutableStateFlow(VehicleCapabilities()).asStateFlow()

        override suspend fun refresh(force: Boolean) {
            refreshCount++
            lastForce = force
        }

        override fun apply(patch: VehiclePatch) {}
    }

    private fun runner(
        ble: BleCoordinator,
        cloud: CloudRoute,
        vehicle: VehicleRepository = FakeVehicleRepository(),
    ) = ActionRunner(ble, cloud, vehicle)

    private fun request() = CommandRequest(
        action = ActionId.UNLOCK,
        trigger = TriggerSource.TEST,
        createdAt = 0L,
    )

    private fun confirmed(id: String, channel: Channel) =
        CommandResult.Confirmed(id, channel, Confirmation.CLOUD_RESULT, latencyMs = 0L)

    @Test
    fun `ble ready with default flags goes through ble`() = runTest {
        val ble = FakeBle(BleState.Ready, confirmed("ble", Channel.BLE))
        val cloud = FakeCloudRoute(confirmed("cloud", Channel.CLOUD))
        val vehicle = FakeVehicleRepository()
        val runner = runner(ble, cloud, vehicle)

        val result = runner.execute(Unit, ActionId.UNLOCK, TriggerSource.UI, false, false, false)

        assertTrue(result is CommandResult.Confirmed)
        assertEquals(Channel.BLE, (result as CommandResult.Confirmed).channel)
        assertEquals(1, ble.sent.size)
        assertTrue(cloud.sent.isEmpty())
        assertEquals(1, vehicle.refreshCount)
        assertTrue(vehicle.lastForce)
    }

    @Test
    fun `bleOnly true goes through cloud`() = runTest {
        val ble = FakeBle(BleState.Ready, confirmed("ble", Channel.BLE))
        val cloud = FakeCloudRoute(confirmed("cloud", Channel.CLOUD))
        val runner = runner(ble, cloud)

        val result = runner.execute(Unit, ActionId.UNLOCK, TriggerSource.UI, true, false, false)

        assertTrue(result is CommandResult.Confirmed)
        assertEquals(Channel.CLOUD, (result as CommandResult.Confirmed).channel)
        assertTrue(ble.sent.isEmpty())
        assertEquals(1, cloud.sent.size)
    }

    @Test
    fun `forceCloud true goes through cloud`() = runTest {
        val ble = FakeBle(BleState.Ready, confirmed("ble", Channel.BLE))
        val cloud = FakeCloudRoute(confirmed("cloud", Channel.CLOUD))
        val runner = runner(ble, cloud)

        val result = runner.execute(Unit, ActionId.UNLOCK, TriggerSource.UI, false, true, false)

        assertTrue(result is CommandResult.Confirmed)
        assertEquals(Channel.CLOUD, (result as CommandResult.Confirmed).channel)
        assertTrue(ble.sent.isEmpty())
        assertEquals(1, cloud.sent.size)
    }

    @Test
    fun `ble not ready goes through cloud`() = runTest {
        val ble = FakeBle(BleState.Idle, confirmed("ble", Channel.BLE))
        val cloud = FakeCloudRoute(confirmed("cloud", Channel.CLOUD))
        val runner = runner(ble, cloud)

        val result = runner.execute(Unit, ActionId.UNLOCK, TriggerSource.UI, false, false, false)

        assertTrue(result is CommandResult.Confirmed)
        assertEquals(Channel.CLOUD, (result as CommandResult.Confirmed).channel)
        assertTrue(ble.sent.isEmpty())
        assertEquals(1, cloud.sent.size)
    }

    @Test
    fun `ble retryable failure falls back to cloud when fallback enabled`() = runTest {
        val ble = FakeBle(
            BleState.Ready,
            CommandResult.Failed("ble", Channel.BLE, AppError.WriteFailed, retryable = true),
        )
        val cloud = FakeCloudRoute(confirmed("cloud", Channel.CLOUD))
        val runner = runner(ble, cloud)

        val result = runner.execute(Unit, ActionId.UNLOCK, TriggerSource.UI, false, false, false)

        assertTrue(result is CommandResult.Confirmed)
        assertEquals(Channel.CLOUD, (result as CommandResult.Confirmed).channel)
        assertEquals(1, ble.sent.size)
        assertEquals(1, cloud.sent.size)
    }

    @Test
    fun `ble retryable failure does not fall back when noCloudFallback is set`() = runTest {
        val ble = FakeBle(
            BleState.Ready,
            CommandResult.Failed("ble", Channel.BLE, AppError.WriteFailed, retryable = true),
        )
        val cloud = FakeCloudRoute(confirmed("cloud", Channel.CLOUD))
        val runner = runner(ble, cloud)

        val result = runner.execute(Unit, ActionId.UNLOCK, TriggerSource.UI, false, false, true)

        assertTrue(result is CommandResult.Failed)
        assertEquals(Channel.BLE, (result as CommandResult.Failed).channel)
        assertEquals(AppError.WriteFailed, (result as CommandResult.Failed).error)
        assertEquals(1, ble.sent.size)
        assertTrue(cloud.sent.isEmpty())
    }

    /**
     * 并发发帧慢通道：记录进入/退出时刻，验证「同一时刻仅一个动作在途」。
     * 计数与顺序列表用并发安全容器，避免测试线程与 worker 线程可见性竞态。
     */
    private open class SlowFakeChannel : CloudRoute {
        val sent = java.util.Collections.synchronizedList(mutableListOf<CommandRequest>())
        /** 当前在途数量（进入 +1 / 退出 -1；串行时任何时刻应 ≤1）。 */
        private val inFlight = java.util.concurrent.atomic.AtomicInteger()
        /** 出现过的最大并发在途数（串行语义下必须恒为 1）。 */
        val maxInFlight = java.util.concurrent.atomic.AtomicInteger()
        /** 实际执行顺序（第几个进入执行，从 1 起）。 */
        val order = java.util.Collections.synchronizedList(mutableListOf<Int>())
        /** 每次执行的挂起时长（默认 1ms，模拟慢通道）。 */
        open suspend fun work(i: Int) = kotlinx.coroutines.delay(1)

        override suspend fun login(): Result<Unit> = Result.success(Unit)

        override suspend fun execute(request: CommandRequest): CommandResult {
            val now = inFlight.incrementAndGet()
            maxInFlight.updateAndGet { prev -> if (now > prev) now else prev }
            order.add(order.size + 1)
            work(order.size)
            sent.add(request)
            inFlight.decrementAndGet()
            return CommandResult.Confirmed(
                request.id, Channel.CLOUD, Confirmation.CLOUD_RESULT, latencyMs = 0L,
            )
        }

        override suspend fun fetchSnapshot(): Result<VehiclePatch> = Result.success(VehiclePatch(emptyMap()))
    }

    /**
     * ROADMAP A6（审计 #16）：3 个动作并发提交时必须串行——
     * 同一时刻仅一个在途，且按提交顺序依次执行，不交错。
     * 用 runBlocking（真实时间 + Dispatchers.Default）：并发语义在虚拟时间调度器下
     * 可能被顺序化，用真实线程池才能验证互斥。
     */
    @Test
    fun `concurrent actions execute serially in submission order`() = kotlinx.coroutines.runBlocking {
        val ble = FakeBle(BleState.Idle, confirmed("ble", Channel.BLE))
        val cloud = SlowFakeChannel()
        val runner = runner(ble, cloud)

        val jobs = (1..3).map {
            launch(Dispatchers.Default) {
                runner.execute(Unit, ActionId.LOCK, TriggerSource.UI, true, false, false)
            }
        }
        jobs.joinAll()

        assertEquals("3 个动作都应下发", 3, cloud.sent.size)
        assertEquals("同一时刻不得有两个动作在途（串行）", 1, cloud.maxInFlight.get())
        assertEquals("按提交顺序执行，不交错（第 1/2/3 个进入）", listOf(1, 2, 3), cloud.order)
    }

    /**
     * 20s 超时重发场景：第一个动作挂起很久时，后续动作必须排队等待而不是并行发帧。
     * 同样用 runBlocking（真实时间）验证互斥与放行时序。
     */
    @Test
    fun `late submission waits while first action still in flight`() = kotlinx.coroutines.runBlocking {
        val ble = FakeBle(BleState.Idle, confirmed("ble", Channel.BLE))
        val releaseFirst = java.util.concurrent.atomic.AtomicBoolean(false)
        val cloud = object : SlowFakeChannel() {
            override suspend fun work(i: Int) {
                // 第一个动作模拟 20s 超时慢通道：直到测试主流程放行才返回。
                if (i == 1) {
                    while (!releaseFirst.get()) kotlinx.coroutines.delay(1)
                } else {
                    kotlinx.coroutines.delay(1)
                }
            }
        }
        val runner = runner(ble, cloud)

        val first = launch(Dispatchers.Default) {
            runner.execute(Unit, ActionId.LOCK, TriggerSource.UI, true, false, false)
        }
        // 等第一个动作真正进入在途。
        while (cloud.order.isEmpty()) kotlinx.coroutines.delay(1)

        val second = launch(Dispatchers.Default) {
            runner.execute(Unit, ActionId.UNLOCK, TriggerSource.UI, true, false, false)
        }
        // 第一个动作在途期间（未放行）：只有第 1 个动作进入执行，第二个必须排队等待，
        // 不得并发在途（sent 在动作完成后才追加，此时应为 0）。
        kotlinx.coroutines.delay(20)
        assertEquals("第一个动作在途时只有 1 个动作进入执行", 1, cloud.order.size)
        assertEquals("第二个动作不得提前执行", 1, cloud.maxInFlight.get())

        releaseFirst.set(true)
        first.join()
        second.join()
        assertEquals("放行后两个动作都应完成", 2, cloud.sent.size)
        assertEquals("执行顺序为提交顺序，不交错", listOf(1, 2), cloud.order)
        assertEquals("全程同一时刻仅一个动作在途", 1, cloud.maxInFlight.get())
    }

    /** 可控时钟（ROADMAP A2 幂等 TTL 断言用）。 */
    private class MutableClock(var now: Long = 1_000L) {
        fun tick(ms: Long) { now += ms }
    }

    private fun idempotentRunner(
        ble: BleCoordinator,
        cloud: CloudRoute,
        clock: MutableClock,
        ttlMs: Long = ActionRunner.IDEMPOTENCY_TTL_MS,
    ) = ActionRunner(ble, cloud, FakeVehicleRepository(), idempotencyTtlMs = ttlMs, idempotencyClock = { clock.now })

    /**
     * ROADMAP A2：同键 5s 内重复请求 → 直接返回上一次结果，不发第二帧。
     */
    @Test
    fun `same idempotency key within ttl dedupes`() = runTest {
        val clock = MutableClock()
        val ble = FakeBle(BleState.Ready, confirmed("ble", Channel.BLE))
        val cloud = FakeCloudRoute(confirmed("cloud", Channel.CLOUD))
        val runner = idempotentRunner(ble, cloud, clock)
        val key = "LEAVE_LOCK@${clock.now}"

        val r1 = runner.execute(Unit, ActionId.LOCK, TriggerSource.AUTOMATION, false, false, false, idempotencyKey = key)
        clock.tick(1_000)
        val r2 = runner.execute(Unit, ActionId.LOCK, TriggerSource.AUTOMATION, false, false, false, idempotencyKey = key)

        assertTrue(r1 is CommandResult.Confirmed)
        assertTrue("同键重复应返回缓存结果", r2 === r1)
        assertEquals("同键去重不得发第二帧", 1, ble.sent.size)
    }

    /**
     * ROADMAP A2：不同键 → 各自放行，正常发帧。
     */
    @Test
    fun `different idempotency keys both go through`() = runTest {
        val clock = MutableClock()
        val ble = FakeBle(BleState.Ready, confirmed("ble", Channel.BLE))
        val cloud = FakeCloudRoute(confirmed("cloud", Channel.CLOUD))
        val runner = idempotentRunner(ble, cloud, clock)

        val k1 = "LEAVE_LOCK@${clock.now}"
        val r1 = runner.execute(Unit, ActionId.LOCK, TriggerSource.AUTOMATION, false, false, false, idempotencyKey = k1)
        clock.tick(6_000)
        val k2 = "LOCK_RECHECK@${clock.now}"
        val r2 = runner.execute(Unit, ActionId.LOCK, TriggerSource.AUTOMATION, false, false, false, idempotencyKey = k2)

        assertTrue(r1 is CommandResult.Confirmed)
        assertTrue(r2 is CommandResult.Confirmed)
        assertEquals("异键应各自发帧", 2, ble.sent.size)
    }

    /**
     * ROADMAP A2：同键超过 TTL（默认 5s）→ 缓存失效，重新放行发帧。
     */
    @Test
    fun `idempotency key expires after ttl`() = runTest {
        val clock = MutableClock()
        val ble = FakeBle(BleState.Ready, confirmed("ble", Channel.BLE))
        val cloud = FakeCloudRoute(confirmed("cloud", Channel.CLOUD))
        val runner = idempotentRunner(ble, cloud, clock)
        val key = "CLOUD_LOCK@${clock.now}"

        runner.execute(Unit, ActionId.LOCK, TriggerSource.AUTOMATION, false, false, false, idempotencyKey = key)
        clock.tick(ActionRunner.IDEMPOTENCY_TTL_MS + 1)
        val r2 = runner.execute(Unit, ActionId.LOCK, TriggerSource.AUTOMATION, false, false, false, idempotencyKey = key)

        assertEquals("TTL 过期后应重新放行发帧", 2, ble.sent.size)
        assertTrue(r2 is CommandResult.Confirmed)
    }
}
