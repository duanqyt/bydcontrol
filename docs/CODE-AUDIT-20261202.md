# BYD 控车项目全量代码审计报告（2026-12-02 夜间整改基线）

> 审计范围：`bydcontrol` 全部 11 个模块（app/core/data/protocol/service/designsystem/features:home|ble|trips|account|settings/widget/testing），含 AndroidManifest、Gradle 配置与 git 状态。只读审计，未改任何业务代码。
> 严重级别定义：**高危**=影响自动控车安全/正确性/丢动作；**中危**=影响稳定性、资源或诊断可信度；**低危**=重构、一致性、依赖卫生。
> 「今晚修」标准：影响自动控车安全、UI 正确性或资源泄漏 → 修；纯重构/美化 → 延后。
>
> 重要背景事实：git 工作区当前完全干净，当前分支 `feat/account-log-filter`，HEAD `41b5111`。本报告同时回答了任务 1（分支干净）。

---

## 0. 总体结论

代码整体分层清晰、测试覆盖在 core/protocol/service 三个核心模块上是完整的（45 个测试类），但存在三类系统性风险：

1. **动作确认结果没有回馈给判定引擎（最高优先）**：`GuardActionExecutor` 已正确把锁车/熄火确认写进 `ActionFeedback`，但**从未调用 `GuardEngine.reportLockOk()`**，导致判定引擎内部的 `lastLockAt/lockRecheckCount` 状态只能靠 tick 内部自加自减，执行链真实成功与否对引擎不可见。这直接对应真实故障「一个周期内多次发出锁车指令」。
2. **并发风险集中在三处**：`BleLiveController.lockExpectation`、`GuardEngine.slotNow/lastJudged`、`BydControlService.lastRssi/noSampleSince`。主线程单 tick 内多数安全，但传感器回调/ServiceSender deferred await/observe 循环均可能从其他线程进入。
3. **AppShell 权限等待协程永不退出**：`while(!hasBleConnectPermission) delay(1s)` 是死循环，用户永远不授权时协程永久挂起、后续 `changes.collect` 永远不会注册——自动化开关改变后服务不会被拉起。这条直接导致「开了开关但自动化根本没跑」。

---

## 1. app 模块

| 文件:行 | 问题 | 级别 | 建议修法 | 今晚修 |
|---|---|---|---|---|
| app/src/main/kotlin/com/dphonor/roadbook/shell/AppShell.kt:157-170 | `LaunchedEffect(Unit)` 内 `while(!hasBleConnectPermission(appContext)) { delay(1_000) }` 是无超时死循环；权限永不授予时，后续 `AutomationSettings.changes.collect` 永远注册不上，自动化开关变化后服务不会被拉起；且该协程无法被取消条件打破 | 高危 | 改成带总超时（如 60s）的等待循环，或把 `changes.collect` 提前注册、权限就绪后再 `BydControlService.start()`；循环体内判断协程是否仍 active | **是** |
| app/src/main/kotlin/com/dphonor/roadbook/shell/AppShell.kt:157 | `LaunchedEffect(Unit)` 只在 Composable 首次组合时启动，若 shell 因配置变化重组后仍依赖同一协程；但 shell 从不重进该方法 → 若权限等待期间用户杀掉 App，服务拉起逻辑丢失 | 中危 | 服务启动逻辑同时放在 `MainActivity.onCreate`（非 Compose 层）兜底一次 | 是 |
| app/src/main/kotlin/com/dphonor/roadbook/runtime/AppRuntime.kt:45-69 | `AppRuntime` 是进程内单例，但 `TripsProvider._snapshot` 只在 `syncSnapshot()` 被显式调用时同步，`VehicleStateCache.state` 一变就过时；行程页看到的车况可能落后 | 低危 | `syncSnapshot()` 改成订阅 `VehicleStateCache.state`（`stateIn(Eagerly)`） | 否（纯重构） |
| app/src/main/kotlin/com/dphonor/roadbook/runtime/AppRuntime.kt:90-96 | `get(context)` 双检锁正确，但 `instance` 未在进程结束时清理；测试环境跨用例污染 | 低危 | 提供 `resetForTest()` | 否 |

---

## 2. service 模块

| 文件:行 | 问题 | 级别 | 建议修法 | 今晚修 |
|---|---|---|---|---|
| service/src/main/kotlin/com/dphonor/roadbook/service/GuardActionExecutor.kt:139-171 | `execute()` 走 `scope.launch` 异步执行，但**没有任何机制把 Confirmed 结果回馈给 GuardEngine**（无 `reportLockOk` 回调，也未见 Service 侧从 `ActionFeedback` 回读）→ GuardEngine 的 `lastLockAt/lockRecheckCount/lastAutoLockAt` 只在 tick 内自增，执行链真实成功与否对引擎不可见。锁车复核 `LOCK_RECHECK` 会误判「未确认」继续补发 | 高危 | 给 `execute()` 增加 `onConfirmed: (chain, verified) -> Unit` 回调（或 executor 持有 GuardEngine 弱引用），在 `sendAndVerify` CONFIRMED 且 action==LOCK/ENGINE_STOP 时回调 service，service 调 `guardEngine.reportLockOk(now)` | **是** |
| service/src/main/kotlin/com/dphonor/roadbook/service/GuardActionExecutor.kt:139-153 | `scope.launch` 里发帧 + awaitFreshSnapshot（最长 12s 轮询），期间 tick 循环还在跑，可能再次 dispatch 同一链；虽有 20s `chainLastAt` 冷却，但 `dispatchDecision` 在 launch 前、launch 内的执行时长无对齐——两个链（UNLOCK 后立刻 LOCK_RECHECK）可并发 | 中危 | `GuardActionExecutor.execute` 改用单工作协程串行队列（`Channel` + 1 消费者），或 Service 端记录 in-flight chain 集合去重 | **是** |
| service/src/main/kotlin/com/dphonor/roadbook/service/BydControlService.kt:86 | `lockBlockedNoticeAt: HashMap<String, Long>` 在主线程 tick 中读写，但 `maybeNotifyLockBlocked` 内 try-catch 里 `lockBlockedNoticeAt[reason] = now` 与读取均无同步；传感器回调（同主线程）不会冲突，但 `onDestroy` 后仍可能被 lambda 捕获访问 → 不致命，仅清理时风险 | 低危 | 改 `ConcurrentHashMap` 或仅主线程访问+onDestroy 清空 | 否 |
| service/src/main/kotlin/com/dphonor/roadbook/service/BydControlService.kt:91-95 | `lastRssi/lastRssiAt/noSampleSince/lastLinkResetAt` 无 `@Volatile`，但被主线程 tick 独占访问——**前提是 `startGuardLoop` 只在主线程跑**（scope=Main.immediate），成立；但字段无注释说明线程归属 | 低危 | 加 `@Volatile` 或注释「仅主线程」 | 否 |
| service/src/main/kotlin/com/dphonor/roadbook/service/BydControlService.kt:259-262 | `guardEngine.tick` 抛异常时 `catch (t: Throwable) { continue }` **完全吞掉异常**，不打日志、不计数，判定循环可能因某帧异常持续空转且不可观测 | 中危 | catch 里加 `Log.w(TAG, "tick 判定异常", t)`，连续异常 N 次后 `RssiBus.setJudgment("引擎异常")` | **是** |
| service/src/main/kotlin/com/dphonor/roadbook/service/BydActionExecutor.kt（实际为 GuardActionExecutor）:350-356 | `refreshCloudVehicle` 在 tick 主线程 `withContext(Dispatchers.IO)` 挂起等待网络，**500ms tick 里 sync 等待网络**：网络慢时 tick 节拍会被拉长，自动判定延迟 | 中危 | 拉云端车况改成 `scope.launch { refreshCloudVehicle(...) }`（fire-and-forget，自身节流已防风暴），tick 不等待结果 | **是** |
| service/src/main/kotlin/com/dphonor/roadbook/service/BydControlService.kt:352 | `CloudStatusBridge.fetch` 直接抛异常时 `refreshCloudVehicle` **没有 try-catch**，会被 tick 的 `launch` 捕获（scope=SupervisorJob）→ 一次网络抖动不会崩服务，但异常完全静默 | 中危 | `refreshCloudVehicle` 内 `runCatching`，失败写 `RssiBus.lastConnState` 或日志 | 是 |
| service/src/main/kotlin/com/dphonor/roadbook/service/BydControlService.kt:142-149 | `actionExecutor` 构造时 `refreshSnapshot = { refreshCloudVehicle(...) }` 直接引用主线程 tick 同一 `refreshCloudVehicle`；见上一条 IO 等待问题 | 中危 | 同上 | 是 |
| service/src/main/kotlin/com/dphonor/roadbook/service/BydControlService.kt:480 | `onDestroy` 里 `scope.launch { controller.disconnect() }` —— scope 是 `SupervisorJob + Main.immediate`，但 `onDestroy` 时主线程 loop 仍在，launch 会执行；风险在于 scope 从未 `cancel()`，observeJob/tickJob 已 cancel 但其他 launched 协程（如 ServiceSender 的 deferred await）可能存活 | 中危 | onDestroy 里把 `scope.cancel()` 放到 controller.disconnect 之后；或 `scope.cancel()` 前先 `runBlocking { controller.disconnect() }`（主线程 onDestroy 可短暂阻塞） | **是** |
| service/src/main/kotlin/com/dphonor/system/…/BydControlService.kt:429-466 | 传感器监听器 `listener` 用匿名 object 捕获外部 `motionPending/proximityCovered/lightLux`，`stopSensors()` 注销时只调 `unregisterListener`，无 `handler=null` 清空 —— 正确；但 `sensorListener` 字段无 `@Volatile`，`startSensors` 在主线程、注销在主线程，安全 | 低危 | 无需修 | 否 |
| service/src/main/kotlin/com/dphonor/roadbook/service/GuardWatchdogJobService.kt:97 | `ActivityManager.getRunningServices(Int.MAX_VALUE)` 自 API 26 起只返回本 App 服务，虽可用但已 deprecated；且逻辑上 watchdog 拉服务前不检查「是否有钥匙」以外的条件——只要 autostart=true 且 dk 非空就拉起，**没有检查自动化开关是否开启** | 中危 | 改用 `BydControlService.hasKeyNow`/`AutomationSettings.shouldRunService()` 判断，或 watchdog 读 guard prefs 的 `bg_service_enabled`（AutomationSettings 已有此键） | **是** |
| service/src/main/kotlin/com/dphon condition/…/GuardWatchdogJobService.kt:24-37 | 类头注释/字符串存在大量 mojibake（`鍚庡彴鐪嬮棬鐙?` 等 GBK→UTF-8 乱码），编译不受影响但代码可读性差、难维护 | 低危 | 统一修复乱码（KeepAlive/BootReceiver/ServiceSender/PrefsKeyValueStore 同样问题） | 否 |
| service/src/main/kotlin/com/dphonor/roadbook/service/ServiceSender.kt:17-22 | `sendBle` 用 `CompletableDeferred` 挂起等待 `controller.run` 回调 —— 若 `controller.run` 因 busy 提前 `onResult(busy)` 同步回调则正常；但 `controller.run` 是 `scope.launch`，回调在 Main；deferred await 也在 Main —— 无死锁风险；但 `deferred` 无超时保护：若 controller 协程被取消（如服务重建）deferred 永不 complete，`sendAndVerify` 会永久挂起 | 高危 | `deferred.await()` 外包 `withTimeoutOrNull(20_000L)`，或 `controller.run` 失败路径也 complete | **是** |
| service/src/main hang/…/ServiceSender.kt:24-30 | `sendCloud` 构造 `CloudControlChannel.from(context, "")` —— vin 传空串；`CloudControlChannel` 测试路径用 vin，但真实路径 `appCtx != null` 时走 `CloudControl.send(appCtx, ct, p)` 不用 vin —— 当前安全；但字段 `vin=""` 是隐式契约，易碎 | 低危 | vin 从 guard prefs 读取（`ble_watch_vin`） | 否（下轮） |
| service/src/main/kotlin/com/dphonor/roadbook/service/BydControlService.kt:185-198 | `handleCommand` 收到未识别 action 直接 return，不打日志；widget 下发 UNLOCK/LOCK/FLASH/FIND 都能命中，但外部恶意 intent（服务 exported=false，风险低） | 低危 | else 分支 `Log.w` | 否 |
| service/src/main/kotlin/com/dphonor/roadbook/service/BydControlService.kt:150-158 | `startForeground` 失败 → `stopSelf()` 后 return；但此时 `observeJob/tickJob` 尚未启动，`controller/guardEngine` 已构造——无泄漏；`GuardWatchdogJobService.schedule` 未调用，下次仍靠 15min watchdog 或 App 前台拉起，可接受 | 低危 | 无需修 | 否 |
| service/src/main/kotlin/com/dphonor/roadbook/service/BydControlService.kt:291 | `if (!paused) dispatchDecision(...)` —— 但 `samplingDecision` 只在每 5s 的 `updateSampling` 里刷新；**5s 内 charging 状态变化时，dispatch 决策用的 `env.charging` 是实时的，但停采判定滞后最长 5s**，可能停采切换瞬间发一次动作 | 低危 | dispatch 前若 snapshot.charging 刚翻转，可主动调一次 `updateSampling` | 否（风险低） |
| service/src/main/kotlin/com/dphonor/roadbook/service/BydControlService.kt:269-287 | `RssiBus.setJudgment/setPresence/lastConnState` 每 500ms 调用，无脏检查，UI 收集端每次都重绘 | 低危 | 字符串未变化时跳过写入 | 否 |

### service 执行链正确性核对（专项）

串行链 `LOCK → 确认 → 关窗/熄火` 结构正确，三个要点确认：

1. **伴随动作不与锁车互换**：`executeLockThenFlameout`（:216-286）在锁车未确认时立即终止，锁车确认后再判 IgnitionGate——正确。
2. **IgnitionGate 重新判定用新鲜车况**：:243-248 用 `lockSnapshot`（发送后新鲜车况）重判——正确。
3. **复核超时不把旧车况当失败**：`awaitFreshSnapshot` 只认 `observedAt/sampleAt > sentAt`，超时返回 null → PENDING——正确。

**缺口**：串行链结束后没有把最终结果回馈 GuardEngine（见高危 #2-1）。

---

## 3. core 模块

### 3.1 GuardEngine.kt

| 文件:行 | 问题 | 级别 | 建议修法 | 今晚修 |
|---|---|---|---|---|
| core/src/main/kotlin/com/dphonor/roadbook/core/runtime/GuardEngine.kt:723-725 | `slotNow` 用 `@Volatile` + setter，但 `lockRecoveryState(now = slotNow)` 默认参数读它，同时 tick 里也写它——单 tick 线程内安全，但**对外 API `lockRecoveryState()` 隐式依赖 tick 已跑过**；服务 tick 线程外的调用（如设置页导出诊断）读到的是 stale 值 | 低危 | `lockRecoveryState()` 显式传 now 或文档注明 | 否 |
| GuardEngine.kt:188 | `lastJudged` 无 `@Volatile`；tick 与 `diagnostics()`（@Synchronized）之间无共享锁——`diagnostics` 读 `RssiBus.lastJudgment`（有锁）而非引擎的 `lastJudged`，**实际无并发读**；但 `tick` 自身非同步，服务重建后旧实例若被 UI 持有调用 tick 会数据竞争 | 低危 | tick 加 `@Synchronized`（500ms 一次，开销可忽略） | **是** |
| GuardEngine.kt:311-601 | `tick()` 总行数 290 行，if-else 嵌套 5 层；功能正确但可读性差 | 低危 | 拆分「暂停层/滞回层/决策层」三个私有函数 | 否（纯重构） |
| GuardEngine.kt:437-446 | 滞回保持窗口 `nearSince/leaveSince` 在 `judged == Int.MIN_VALUE`（无样本）时不清零（:443-444 `nearNow=false → nearSince=0`）——**无样本 tick 会把滞回计时器清零**，广播稀疏时（样本间隔>3s 且 DECISION_HOLD_MS 内 judged 保持）出现「保持值被判为无样本→计时器清零」抖动。**这是真实故障「靠近罚站」的直接嫌疑之一**：保持期间 nearSince 反复清零，NEAR_HOLD_MS 永远攒不满 | 高危 | 滞回计时器遇到 `judged==Int.MIN_VALUE` 时**保持原值不清零**（官方 advFallback 语义：保持期视为信号仍在），仅当 `SAMPLE_GAP_RESET_MS` 超时才清 | **是** |
| GuardEngine.kt:437-446 | `leaveSince` 同样在无样本时清零 → `leaveHoldOk` 需要连续 5s 有样本才成立；广播稀疏期（如塞兜后）永远攒不满 5s → **离车不锁的直接嫌疑之二** | 高危 | 同上，无样本 tick 保留原值 | **是** |
| GuardEngine.kt:479-494 | 失联 5min 云兜底只对「最近 30min 有信号」生效（LOSS_LOCK_MAX_AGE_MS），逻辑正确；但 `lastCloudLockAt` 在 CLOUD_LOCK 输出时立即置 now，而云兜底链后续可能失败 → **失败后 10min 内不再重试**（CLOUD_LOCK_INTERVAL_MS）；若云锁失败，本周期锁车彻底失败 | 中危 | 云兜底链失败时（executeSingle PENDING/FAILED）调 `guardEngine.clearCloudLockCooldown()` 允许 60s 后重试；或间隔降为 2min | **是** |
| GuardEngine.kt:654-655 | 自动解锁冷却 `lastAutoUnlockAt > 0 && slotNow - lastAutoUnlockAt < AUTO_UNLOCK_MIN_GAP_MS` —— `slotNow` 是 tick 内部字段，但 `nearUnlockDecision` 由 tick 调用，安全；**但手动解锁成功未清 `lastAutoUnlockAt`**（BleLiveController 只调 PresenceState.reportManualLockOk），自动解锁冷却不受手动解锁影响——正确（防抖用），但反向「手动解锁后走近仍要等 30s 冷却」可能与用户感知不符 | 低危 | 文档注明或把手动解锁也计入冷却重置 | 否 |
| GuardEngine.kt:499-507 | 锁车复核 `snapshot?.locked?.value != true`：**若 snapshot 为 null（无车况），也判为未锁→补发复核**；但此时 SceneGuard 会在执行链拦下（stateUnknown fail-closed），复核动作空转但占 `lockRecheckCount`；3 次耗尽后锁车链彻底结束。空车况时每 5s 补发一次发帧请求（被拦截），浪费 | 中危 | 复核条件加 `snapshot != null && snapshot.locked.value != true`；无车况时用执行链的 PENDING 结果回馈代替 | **是** |
| GuardEngine.kt:318-320 | `lockSuppressed = sw.tempPark || env.tempAwayActive` —— tempAwayActive 期间解锁照常、锁车压制；**但 `env.tempAwayActive` 来源 `AutomationSettings.pausedUntil(this)` 每 tick 读 SharedPreferences**（:368），一次磁盘读/500ms；`readEnv` 还读一次（updateSampling 里 :396-399 又读 3 次）→ 每 tick 共 4-5 次 prefs 磁盘 IO | 中危 | tick 内改为缓存值 + prefs `OnSharedPreferenceChangeListener` 主动失效；或至少把 readEnv/updateSampling 的一次读结果传递复用 | **是** |
| GuardEngine.kt:107-115 | `SwitchKeys.read` 每 tick `switches()` 调 2 次（:315 与 :304 dispatchDecision 再读一次）→ 每 tick 8 个键 ×2 次 getString，共 16 次磁盘读 | 中危 | tick 开头读一次存局部变量传下去 | **是** |
| GuardEngine.kt:800-806 | `startWashMode` 只写内存 `washUntil`，**无持久化**；进程重启后洗车模式失效 | 低危 | 写入 guard prefs | 否 |

### 3.2 PresenceState.kt

| 文件:行 | 问题 | 级别 | 建议修法 | 今晚修 |
|---|---|---|---|---|
| PresenceState.kt:202-293 | `evaluate()` 算法正确：IN_CAR→OUTSIDE→LEAVING→UNKNOWN 顺序、尖峰门、双独立证据、强稳定近场都符合规格；**但 `driving` 证据把 `gear != Gear.P` 当行驶**（:399），车辆挂在 D 档但车速 0（等红灯/充电挂 D？EV 无怠速一般 P）——`driving` 直接判 IN_CAR 0.99，若车辆长时间 D 档停车（部分车型保持 D 档驻车），**永远判车内 → 离车永远不锁** | 高危 | `driving` 判据改为 `speedKmh > 0 || (gearKnown && gear != P && speedKnown && speedKph > 0)`，即「车速>0」优先；或 D 档驻车（gear=D && speed==0）不判 driving | **是** |
| PresenceState.kt:399 | 同上 `driving` 计算处：`ev?.gearKnown == true && ev.gear != Gear.P` 没有 speed 条件 | 高危 | 同上 | **是** |
| PresenceState.kt:214-223 | `strongStableNear` 需要 `raw >= STRONG_NEAR_RAW_DB - offset && judged >= enterDb - offset`； PocketSense.offsetDb=10（GuardEngine:222），塞兜时进入阈值放宽到 -60/-62——正确 | — | 无问题 | — |
| PresenceState.kt:244-255 | OUTSIDE 双独立证据逻辑正确；`doorClosedEvent` 只来自车况翻转（GuardEngine:383-384）——**依赖 BLE/云端车况推送可达**；车机不推 0x32 时独立证据只剩 departure（计步/加速度）→ 计步器关闭/无运动事件时 OUTSIDE 判不出 → UNKNOWN 不锁。这与「离车不锁」现象吻合 | 中危 | 增加「RSSI 独立证据」第三条：`judged <= exitDb - 10`（显著低于阈值）连续 10s 也算独立证据（qinl 部分车型语义） | 是 |
| PresenceState.kt:146-148 | `setThresholds` 校验 `-120..-40`，GuardEngine.loadThresholds 校验 `-100..-40`——不一致：GuardEngine 层回退默认，PresenceState 层更宽；实际由 GuardEngine 层把关，无 bug 但口径不统一 | 低危 | 统一常量来源 | 否 |

### 3.3 ProximityRssiFilter.kt

| 文件:行 | 问题 | 级别 | 建议修法 | 今晚修 |
|---|---|---|---|---|
| ProximityRssiFilter.kt:113-197 | 算法正确（回归外推→野值→跳变→EMA→滞回确认窗）；`farConfirmMs=5000` 与 GuardEngine `LEAVE_HOLD_MS=5000` 双重确认——语义重复但无害（同一动作等 10s 才锁，略偏保守） | 低危 | 可把 GuardEngine 的 leaveHoldMs 调 3000（qinl 注释原为 3000，:262 写 5000）——但需实测验证 | 是（改回 3000） |
| ProximityRssiFilter.kt:124-137 | `blockedFrames < config.maxReject` 时直接返回 `judged = ema ?: raw`——**跳变拦截期 judged 用上一 EMA 值**，正确；但此时 `lastSampleAt` 在 GuardEngine 里仍被更新（:362 `lastSampleAt = now`）→ 拦截帧也算「有样本」，正确（信号链路活着） | — | 无问题 | — |
| ProximityRssiFilter.kt:260-292 | `regressionPredict` 每帧 O(n) 求和，n=12，500ms 一次，开销可忽略 | — | 无问题 | — |

### 3.4 SceneGuard.kt

| 文件:行 | 问题 | 级别 | 建议修法 | 今晚修 |
|---|---|---|---|---|
| SceneGuard.kt:387-389 | `keyInCar = doorUnlockedByVehicle && lastRssi >= IN_CAR_RSSI_DB(-60)` —— 解锁状态下靠近车就拦自动锁车；但**解锁是走近解锁链刚做完的正常结果**，用户走近→自动解锁→瞬间信号极强→keyInCar→30s 内自动锁车被 keyInCar 拦住→30s 后人离开信号降才锁——行为可能正确（官方语义），但文档未说明此设计意图 | 低危 | 注释说明 | 否 |
| SceneGuard.kt:172 | `stateUnknown = vehicle == null || !vehicleFresh || (!relaxed && !parkedProof)`；relaxed=true 时仅 fail-closed 在「无车况/过期」——**车辆信息完全拉不到（未授权云+BLE 无 0x3D）时自动锁车永远拦**，用户感知「离车不锁」；建议：云/BLE 都无车况时至少允许「BLE 直连已 Ready 且 RSSI 离场」的锁车（qinl 信号优先模式的原始语义） | 中危 | relaxed 分支加「BLE Ready && 连续离场 RSSI」兜底放行（需用户显式开关，默认关） | 是（加开关，默认关） |
| SceneGuard.kt:321-324 | `stateUnknown && !action`（锁车）拦截；解锁方向 `doorLockUnknown && !relaxed` 拦——relaxed=true 时解锁放行——正确（不让用户锁在车外） | — | 无问题 | — |
| SceneGuard.kt:293-294 | `currentState` @Volatile 但 `syncScene`/`recordResult` 多处写、UI 读——单主线程访问（tick 内），无实际竞争 | 低危 | 无需修 | 否 |

### 3.5 其他 core 文件

| 文件:行 | 问题 | 级别 | 建议修法 | 今晚修 |
|---|---|---|---|---|
| core/src/main/kotlin/com/dphonor/roadbook/core/runtime/ActionFeedback.kt（全文） | `begin/finish` 写 guard prefs——每次动作 2 次 apply；无并发保护但 SharedPreferences 自身线程安全 | — | 无问题 | — |
| core/.../ControlVerifier.kt:1-157 | `verify` 只按 snapshot 判定，无时间衰减——由调用方保证「动作后新鲜车况」——正确 | — | 无问题 | — |
| core/.../MiniJson.kt | 手写 JSON 解析器（243 行），仅用于帧解析；protocol 侧另有 org.json——重复实现 | 低危 | 统一到 org.json（下轮重构） | 否 |
| core/.../LockByteCalibration.kt | 两点标定逻辑自洽，有测试 | — | 无问题 | — |
| core/.../IgnitionGate.kt | `outsidePresence` 由调用方传（GuardActionExecutor:247 `tick.zone == OUTSIDE || LEAVING`）——链式正确 | — | 无问题 | — |
| core/.../CloudControlSafety.kt | 云兜底安全门，有测试覆盖 | — | 无问题 | — |
| core/.../SamplingPolicy.kt | 每 5s 决策，纯函数有测试 | — | 无问题 | — |

### core 单例与依赖注入审计

- `PresenceState` 是 object 单例，`bind(store)` 由 GuardEngine.init 调用；**两个 GuardEngine 实例（测试里常见）会互相覆盖 store** —— 测试隔离靠 `resetForTest` 类似手段，生产单实例没问题。
- `RssiBus` object 单例：生产正确（单写者），测试需注意清空。
- 依赖注入总体 fake 齐全：`GuardActionExecutor.Sender`、`KeyValueStore`、`RefreshSource`、`Sender` 均可注入；`BleLiveController`、`LegacyBleCoordinator` 不可注入（构造即创建真实现）——**feature/ble 层无法单测**，但 BLE 协调逻辑靠 protocol 层 fake + 集成验证。

---

## 4. protocol 模块

| 文件:行 | 问题 | 级别 | 建议修法 | 今晚修 |
|---|---|---|---|---|
| protocol/src/main/kotlin/com/dphonor/roadbook/protocol/real/LegacyBleCoordinator.kt:284-304 | `connect()` 设 `_state = Connecting` 后调 `channel.connectNow(15s)`；**15s 超时期间 tick 循环每次读 `controller.ui.value`，连接中无 RSSI→judged=MIN→GuardEngine 滞回计时器被清零**（见 #3-1 高危）；连接成功后重新累计 | 中危 | 连接中状态也走 advFallback 保持（DECISION_HOLD_MS）或 UI 连接中不写 Int.MIN_VALUE | 是（随 #3-1 一并解决） |
| LegacyBleCoordinator.kt:306-365 | `execute()` 无重试机制：`CommandResult.Failed(retryable=true)` 交给上层，但 service 侧 GuardActionExecutor 并未实现 retryable → 真实故障「发一次失败就结束本周期」；与用户抱怨「离车不锁」吻合 | 中危 | GuardActionExecutor.executeSingle 加一次 retryable 失败重试（间隔 2s，最多 1 次） | **是** |
| LegacyBleCoordinator.kt:329-345 | `suspendCancellableCoroutine` 注册 `Callback` 到 `channel.send(action, callback)` —— 若 20s 超时后回调才到，`cont.isActive` 检查避免了 resume 但 callback 对象本身未从 channel 注销；若 channel 保留最后 callback 引用，泄漏一次分配（可忽略）；但**超时后 channel 内部的动作状态可能仍在推进**，下次 execute 的 busy 锁已释放（finally）→ 新动作可能与旧动作在 channel 内交错 | 中危 | channel.send 返回 handle 支持取消，或 execute 串行队列化（配合 #2-2） | 是（随 #2-2） |
| LegacyBleCoordinator.kt:425-449 | `syncScanner()` 每 800ms 调用，`scanner.isScanning` 若已扫且蓝牙开着且样本新鲜就 return——`SCAN_RESTART_MS=45s` 断流重启逻辑正确 | — | 无问题 | — |
| LegacyBleCoordinator.kt:456-510 | 观察循环 `linkReadyAt`/`scanFreshNow` 逻辑正确：GATT RSSI 兜底只在 linkReady 后且 gattRssiAt≥linkReadyAt；**但 `gattRssiAt >= linkReadyAt` 用毫秒墙钟比较，若系统时间跳变（NTP）可能误判**——影响小 | 低危 | 改 SystemClock.elapsedRealtime() 记录 | 否 |
| LegacyBleCoordinator.kt:197 | `channel.setRssiListener { _, ts -> gattRssiAt = ts }` 只记时刻，channel.lastRssi 在观察循环里读——**两个回调之间 channel.lastRssi 可能已被下个样本覆盖**——可接受（近似值） | — | 无问题 | — |
| protocol/.../real/CloudControlChannel.kt:140-183 | `executeInternal` 走 `cloudSend` → `CloudCmdQueue.submit` —— 队列已满/风控冷却返回失败，无重试；返回 Failed 交上层——与 #4-2 同根 | 中危 | 随 #4-2 重试机制 | 是 |
| CloudControlChannel.kt:186-233 | 纯测试路径无 Context 时用注入 client —— 生产不会走，正确 | — | 无问题 | — |
| CloudControlChannel.kt:225 | `Log.i("CloudControlChannel", "云控被拒 ... inner=${WatchApiClient.lastInner.take(200)}")` —— lastInner 可能包含 vin/serial；200 字符截断有限脱敏；风险低但建议只留 code | 低危 | 日志只保留 code 与 commandType，不含 serial/inner | 否（下轮） |
| protocol/.../real/CloudCmdQueue.kt（129 行） | 串行队列 + 风控冷却实现完整；`submit` 排队回调 `onQueued/onRunning/onDone` —— 未验证 queue 满时 execute 是否阻塞；由 CloudControlChannel.cloudSend suspendCancellableCoroutine 承接，正确 | — | 无问题 | — |
| protocol/.../bydguard/ble/VehicleStatusFrameParser.kt | 0x3D 车况帧解析（169 行），有测试；短帧/未知 type 返回 null 保护 | — | 无问题 | — |
| protocol/.../real/BleVehicleScanner.kt | 扫描生命周期、权限检查、BLE 12+ `BLUETOOTH_SCAN` 检查齐全 | — | 无问题 | — |
| protocol/.../real/DiCloudChannel.kt | 备用云控通道（165 行），未接入主链路 | — | 暂无风险 | 否 |
| protocol/.../real/LegacyKeyProvisioner.kt | 扫码授权流程；dk 明文落盘（见 §7 安全） | 中危 | 见 §7 | 是（加密存储） |
| protocol/.../real/StatusSubscriber.kt | 订阅 0x28/0x32/0x36 帧推送；`onPush` 回调进 BleLiveController.handleStatePush —— 主线程，安全 | — | 无问题 | — |

---

## 5. features 模块

### 5.1 features/ble

| 文件:行 | 问题 | 级别 | 建议修法 | 今晚修 |
|---|---|---|---|---|
| features/ble/src/main/kotlin/com/dphonor/roadbook/feature/ble/BleLiveController.kt:138 | `private var lockExpectation: LockExpectation?` 无同步；`handleLockFrame`/`expectLock` 都在主线程（StatusSubscriber onPush → Main）——安全；但 `lockExpectation = null` 超时清理在 handleLockFrame 里惰性做——正确 | 低危 | 无需修 | 否 |
| BleLiveController.kt:214-253 | init 里 `scope.launch { presenceLoop() }` + 3 个 collect；scope=Main.immediate + SupervisorJob；**scope 无 cancel 时机**（进程级单例，与 App 生命周期一致，可接受）；`presenceLoop` 的 `combine(state, rssi).collect` 在 controller 存续期永久挂起——正确 | — | 无问题 | — |
| BleLiveController.kt:261-268 | `handleStatePush` 打日志 `"订阅推送 0x.. 原始帧已记录（0x23/0x28 偏移待标定）"` 对每帧都打——**0x28 帧高频推送时会刷爆 UI 日志**（LOG_LIMIT=40 有界，OK）；仅噪音 | 低危 | 0x23/0x28 帧不打 UI 日志或降频 | 否 |
| BleLiveController.kt:392-425 | `presenceLoop` 用 `_automation.value` 里的阈值 + 计数切换「进入/离开近场」日志——**与 GuardEngine 的判定阈值/滞回独立**，可能展示与判定不一致（如引擎已判 LEAVING 而这里还显示「进入近场」） | 低危 | 展示改读 RssiBus.lastZone（引擎判定结果） | 否 |
| BleLiveController.kt:508-596 | `run()` 忙时已返回失败结果并记录日志——正确；**但 `run` 被 GuardActionExecutor 的 Sender 调用时 label 用 action.name**（ServiceSender.kt:23），用户日志里自动化动作只显示英文枚举名「LOCK/UNLOCK」而非中文 | 低危 | ServiceSender 传中文 label | 否 |
| BleLiveController.kt:604-643 | `lockChain()` 与 GuardActionExecutor 是**两套并行的锁车链**（手动走 BleLiveController.lockChain，自动走 GuardActionExecutor）——都操作同一 busy 标志 `_busyAction`，互斥成立；但 `lockChain` 里 `VehicleStateCache.setLocked(true)` 在 BLE Confirmed 后立即写缓存（:623），**未走云端复核确认**（复核走 AppShell.onLockConfirmed 异步）——与 #2-1 同根：手动链也未回馈 GuardEngine | 中危 | lockChain 成功也调 `guardEngine.reportLockOk`（或经统一 ActionFeedback 回读） | 是 |

### 5.2 features/home

| 文件:行 | 问题 | 级别 | 建议修法 | 今晚修 |
|---|---|---|---|---|
| features/home/src/main/kotlin/com/dphonor/roadbook/feature/home/refresher/VehicleStatusRefresher.kt:41-58 | `cloudChannel()` 单例缓存 `cloudChannelSingleton`，**vin 会话刷新后单例不重建**——扫码换车后 cloudChannel 还指向旧 vin/旧 prefs 实例 | 中危 | 缓存键加 vin/session hash，变化时重建 | 是 |
| VehicleStatusRefresher.kt:87-150 | `refresh()` Mutex 串行正确；`silent=true` 时不写 statusError——正确 | — | 无问题 | — |
| features/home/src/main/kotlin/com/dphonor/roadbook/feature/home/refresher/CloudLockReviewer.kt:70-118 | 复核流程正确（15s 后拉车况，未确认再等 15s 重试一次）；**但首轮 delay(FIRST_WINDOW_MS) 在 Mutex 外**——见 pullAndReview :102 `delay(FIRST_WINDOW_MS)` 在 refresh() 前执行，**同一时刻多个复核并发时多份 delay+refresh 排队**（Mutex 串行 OK） | 低危 | 无需修 | 否 |
| features/home/src/main/kotlin/com/dphonor/roadbook/feature/home/HomeScreen.kt（1708 行） | 单文件过大，Compose 函数混杂；无资源泄漏类问题（LaunchedEffect 管理生命周期） | 低危 | 拆文件（下轮重构） | 否 |
| features/home/src/main/kotlin/com/dphonor/roadbook/feature/home/HomeCockpit.kt（1599 行） | 同上 | 低危 | 同上 | 否 |

### 5.3 features/account

| 文件:行 | 问题 | 级别 | 建议修法 | 今晚修 |
|---|---|---|---|---|
| features/account/.../KeyProvisioningController.kt | 授权流程走 WatchQrService；dk/session 明文落盘见 §7 | 中危 | 见 §7 | 是 |
| features/account/.../AccountScreen.kt（1103 行） | 单文件过大 | 低危 | 拆分 | 否 |

### 5.4 features/trips / settings / onboarding

- trips：`TripAggregator` 有单测，`TripsRuntime.provider` 是 object 静态注入（AppRuntime 装配）——可接受。
- settings：`SettingsScreen` 629 行，开关写 AutomationSettings（同源），无独立风险。
- onboarding：settings.gradle.kts 有 include 但模块下无 src（空壳模块）——Gradle 会报错或构建空 jar；**构建验证项**，今晚跑 `assembleDebug` 核实。

---

## 6. designsystem / widget / testing / data

| 文件:行 | 问题 | 级别 | 建议修法 | 今晚修 |
|---|---|---|---|---|
| widget/.../BydWidgetProvider.kt:19-30 | widget 动作 `BydControlService.command(context, action)` 经 ACTION_COMMAND intent —— 服务 exported=false，widget 是同 App 广播，安全 | — | 无问题 | — |
| widget/.../BydWidgetProvider.kt:34-52 | `pending(context, action, code)` 四个 PendingIntent requestCode 1..4 唯一——正确 | — | 无问题 | — |
| widget/.../BydWidgetProvider.kt:21 | `onReceive` 里 `BydControlService.command` 后立即 `updateAppWidget` —— widget 无车况/动作反馈刷新机制，纯静态按钮 | 低危 | 后续接 ActionFeedback 展示结果 | 否 |
| data/.../repository/DefaultVehicleRepository.kt | 字段级合并正确（BLE>CLOUD>LOCAL 同刻优先级），有 2 个测试类 | — | 无问题 | — |
| data/.../runtime/TripRecorder.kt | prefs 存 JSON 行程列表，有测试 | — | 无问题 | — |
| testing/.../TestData.kt | 测试数据工厂，正确 | — | 无问题 | — |
| designsystem/*（57 文件） | 纯 UI 组件库，无状态、无副作用；`RoundControl/SegmentedControl/RingGauge` 等带状态参数由调用方持有——正确 | — | 无问题 | — |

---

## 7. 安全审计（专项）

| 文件:行 | 问题 | 级别 | 建议修法 | 今晚修 |
|---|---|---|---|---|
| protocol/src/main/java/com/dphonor/bydguard/watch/WatchQrService.java:351-405 | `saveKey` 把 `dk`（车钥匙密钥）、`sign_token/encry_token`、`watch_imei`、`vin` 全部**明文写 SharedPreferences("guard")**；源码自注释「TODO(security): qinl 用 EncryptedSharedPreferences，BydGuard 无 AndroidX」 | 高危 | 引入 `androidx.security:security-crypto` EncryptedSharedPreferences（minSdk 23+），或至少 AES/GCM 密钥存 AndroidKeyStore、密文落盘；今晚改造成本较高，可先做「DK/会话字段写入前 base64+keystore 加密」最小改造 | **是**（最小改造） |
| WatchQrService.java:29 | 自注释已承认此 TODO —— 审计确认 | — | 同上 | — |
| LegacyBleCoordinator.kt:264 | `importKey` 把 dk hex 明文写 `roadbook_ble` prefs | 高危 | 同上（与 #7-1 同一改造方案） | **是** |
| LegacyBleCoordinator.kt:187-192 | `dkMasked` 输出 `前4…后4`——UI 展示脱敏正确 | — | 无问题 | — |
| CloudControlChannel.kt:225 | 云控失败日志含 `WatchApiClient.lastInner`（可能含 vin/serial）→ 只截 200 字符，未脱敏 | 低危 | 只打 code + commandType | 否（下轮） |
| BleLiveController.kt:679-686 | `trace()` 把动作结果写外部存储 `ble_actions.log`（app-specific external，其他 App 不可读需权限）——含 RSSI、state、auth detail；authDetail 若含 dk 派生串会泄密 | 中危 | 确认 authDetail 内容不含密钥派生串；或 trace 里对 authDetail 脱敏 | 是（脱敏） |
| app/src/main/AndroidManifest.xml:18-19 | `allowBackup="false"` + `dataExtractionRules` —— 备份关闭正确 | — | 无问题 | — |
| WatchQrService.java:351-405 | 落盘不含密码字段（`pass_word` 未落盘）——好 | — | 无问题 | — |

---

## 8. 测试覆盖盘点

### core（最完整）
- GuardEngineTest（662 行，核心判定/复核/冷却/布防全链）
- PresenceStateTest、PresenceFusionTest、ProximityRssiFilterTest、PocketSenseTest、MotionTrackerTest、MotionGateTest、SceneGuardTest、RssiBusTest、BydMacIdentityTest
- GuardActionGateTest、ControlVerifierTest、IgnitionGateTest、CloudControlSafetyTest、LockReviewTest、LockByteCalibrationTest、StatusFrameParserTest、SamplingPolicyTest、MiniJsonTest、ActionFeedbackTest、ActionRunnerTest、GuardDiagnosticsTest、GuardEngineSwitchWiringTest、DefaultCommandRouterTest、CommandLogStoreTest、CatalogRegistryTest、VehicleStateCacheVehicleStatusTest
- **缺口**：无「tick 内滞回计时器 + 无样本保持」联合场景测试（对应 #3-1/#3-2 高危）；无「手动解锁 vs 自动解锁冷却」场景测试。

### protocol
- RpaFrameCodecTest、RpaStatusParserTest、VehicleStatusFrameParserTest、VehGearDecoderTest、TcdErrorKindTest
- CloudControlChannelTest、DiCloudChannelTest、CloudRouteTest、RealResponseReplayTest
- FakeKeyProvisionerTest、FakeCommandModesTest
- **缺口**：无 LegacyBleCoordinator 级集成测试（依赖真 GATT），无 CloudCmdQueue 风控冷却单测。

### service
- 仅 `GuardActionExecutorTest`（339 行）：覆盖拦截链 + 串行链 + verifiedLock/verifiedPowerOff 记录
- **缺口**：
  - 无 `ServiceSender` 测试（deferred await 超时场景 #2-13 未覆盖）
  - 无 `BydControlService` tick 编排层测试（决定 #2-1 修复后必须补）
  - 无 `GuardWatchdogJobService` 测试

### data / features
- data：DefaultVehicleRepositoryTest（2 类）、TripRecorderTest
- features：SafetyOverviewTest、TripAggregatorTest
- **缺口**：BleLiveController 完全无测试（feature 依赖真 Context/LegacyBleCoordinator，不可注入）；HomeScreen/HomeCockpit 无 UI 测试（可接受）。

### 测试基建
- `testing` 模块提供 `FakeClock`、`MainDispatcherRule`、`TestData`——可用，未在 service 测试中充分利用。

---

## 9. 今晚必改清单（按优先级排序）

> 选择标准：影响自动控车安全/正确性/丢动作/资源泄漏/UI 正确性。每条都给出具体文件与修法。

| # | 优先级 | 位置 | 问题 | 修法 |
|---|---|---|---|---|
| 1 | P0 | service/GuardActionExecutor.kt:139-171 + BydControlService.kt:142-149 | 执行链 Confirmed 结果不回馈 GuardEngine → 复核/冷却状态失真 → 同周期重复发锁车 | `execute()` 增加 `onChainConfirmed(chain, action)` 回调；Service 侧注入 `guardEngine::reportLockOk`（LOCK/ENGINE_STOP CONFIRMED 时调） |
| 2 | P0 | core/GuardEngine.kt:437-446 | `judged==Int.MIN_VALUE` 时 `nearSince/leaveSince` 被清零 → 广播稀疏/连接期间「靠近罚站」「离车不锁」 | 无样本 tick 保留滞回计时器（视为信号保持），仅在超 `SAMPLE_GAP_RESET_MS` 才清零；补 GuardEngineTest 用例 |
| 3 | P0 | core/PresenceState.kt:399 | `driving` 判据含 `gear != P`（无车速条件）→ D 档驻车永远判 IN_CAR → 离车不锁 | driving 改为 `speed>0` 优先；gear 非 P 且 speedKnown && speed>0 才算行驶；gear=D && speed==0 不判行驶；补 PresenceStateTest |
| 4 | P0 | service/ServiceSender.kt:17-22 | `deferred.await()` 无超时 → controller 协程取消时永久挂起 → 执行链协程泄漏 | `withTimeoutOrNull(20_000) { deferred.await() }`；失败路径也 complete deferred |
| 5 | P0 | app/shell/AppShell.kt:157-170 | 权限等待死循环阻塞 `changes.collect` 注册 → 开了开关服务不启动 | 等待循环加 60s 超时；`changes.collect` 注册提前；权限就绪后再 start 服务 |
| 6 | P0 | core/PresenceState.kt:244-255 | OUTSIDE 需非 RSSI 独立证据，BLE/云车况都缺时永远 UNKNOWN 不锁 | 增加「强离场 RSSI 独立证据」：judged ≤ exitDb-10 连续 ≥10s 视为独立证据（可配开关，默认开） |
| 7 | P1 | service/GuardActionExecutor.kt:156-171 | BLE/云控 retryable 失败无重试 → 单次抖动导致本周期动作丢失 | executeSingle 失败且 retryable 时延迟 2s 重试 1 次 |
| 8 | P1 | service/BydControlService.kt:350-356 | `refreshCloudVehicle` 在 tick 主线程同步等待 IO → 500ms tick 被网络拉长 | 改 `scope.launch` fire-and-forget；内部 `runCatching`；动作复核路径保留 await 语义 |
| 9 | P1 | service/BydControlService.kt:259-262 | tick 异常被静默吞掉 → 引擎空转不可观测 | catch 里 Log.w + 连续异常计数 + RssiBus 提示 |
| 10 | P1 | core/GuardEngine.kt:107-115, 315, 304 | 每 tick 读 switches 2 次（16 prefs 键）+ pausedUntil 4 次 → tick 主线程磁盘 IO 开销 | tick 开头一次性读 switches/thresholds/pausedUntil 存局部变量传递；用 SharedPreferences.OnSharedPreferenceChangeListener 失效缓存 |
| 11 | P1 | service/GuardWatchdogJobService.kt:83-104 | watchdog 只查 dk 非空，不查自动化开关 → 用户关了开关仍被拉起 | 读 `AutomationSettings.shouldRunService()`（`bg_service_enabled` 键）判定 |
| 12 | P1 | core/GuardEngine.kt:499-507 | snapshot==null 时 LOCK_RECHECK 仍每 5s 补发（被执行链拦截空转） | 复核条件加 `snapshot != null`；无车况时依赖执行链 PENDING 回馈 |
| 13 | P1 | core/GuardEngine.kt:479-494 | 云兜底失败后 10min 冷却 → 本周期锁车彻底失败 | 云兜底链 FAILED 时允许 60s 后重试（`clearCloudLockCooldown()` 或记录失败时刻） |
| 14 | P1 | features/home/refresher/VehicleStatusRefresher.kt:41-58 | cloudChannel 单例缓存不随 vin/session 变化重建 → 换车后云通道失效 | 缓存键含 vin+session hash |
| 15 | P1 | features/ble/BleLiveController.kt:604-643 | 手动 lockChain 成功不回馈 GuardEngine（同 #1） | lockChain Confirmed 后也调 reportLockOk |
| 16 | P2 | service/GuardActionExecutor.kt:139 + LegacyBleCoordinator.kt:329-345 | 多链并发（UNLOCK 后 LOCK_RECHECK）+ 20s 超时后 channel 内动作交错 | execute 改单消费者串行队列（Channel） |
| 17 | P2 | service/BydControlService.kt:476-484 | onDestroy scope 未 cancel，loose ends 协程存活 | `scope.cancel()` 放最后；controller.disconnect 用 runBlocking 包 |
| 18 | P2 | protocol/LegacyKeyProvisioner.kt + WatchQrService.java:351-405 | dk/tokens 明文落盘 | 引入 AndroidKeyStore AES/GCM 加密（最小改造：加密后再落盘，读时解密；兼容旧明文一次性迁移） |
| 19 | P2 | features/ble/BleLiveController.kt:679-686 | trace 日志含 authDetail 未脱敏 | 对 authDetail 截断+脱敏 |
| 20 | P2 | core/ProximityRssiFilter.kt + GuardEngine.kt:262 | 双重 5s 离开确认（filter farConfirm 5s + engine leaveHold 5s）叠加成 10s | engine LEAVE_HOLD_MS 调回 3000（qinl 原语义），filter 保留 5s；实测后微调 |

**延后（下轮重构，不在今晚）**：GuardEngine.tick 拆分、AppShell/store/Screen 大文件拆分、MiniJson 统一到 org.json、widget 反馈刷新、presenceLoop 展示与引擎同源、GuardWatchdog mojibake 修复、GuardEngine washUntil 持久化、lockRecoveryState API 显式化。

---

## 10. 分支与提交状态（任务 1 的回答）

- 当前分支：`feat/account-log-filter`（唯一分支 HEAD）
- 工作区：完全干净（git status 空）
- 最近提交：`41b5111 checkpoint(wip): 账户日志过滤 + 首页驾驶舱 + core log 模块（今晚整改基线）`
- 结论：分支干净，可基于此基线进行今晚整改。
