# 车况刷新策略重构（REFRESH-STRATEGY-20261205）

> 目标：官方 App 可以实时查看车辆状态，我们的刷新策略也要能「实时查看」，
> 但要省电、省流量、省云端接口调用（降风控风险）。
>
> 分支 feat/account-log-filter，5 个独立 commit（前缀 feat(refresh)），
> 基于 57a7377；实施日期 2026-12-05。

## 一、策略全景表（场景 × 数据源 × 频率 × 电量成本）

| 场景 | 主数据源 | 兜底数据源 | 云端频率 | BLE 负担 | 电量成本 |
|---|---|---|---|---|---|
| 首页前台 0-30s | 云端轮询（阶梯快速档 2s） | BLE 订阅推送（推送 <10s 内到过则跳过本轮云端） | 15 次/分钟 | 0x36/0x32 推送 5s/帧 | 中（页面刚打开的实时感，30s 后自动降） |
| 首页前台 30s 后 | BLE 订阅推送 0x36/0x32（5s/帧） | 云端阶梯慢档 15s（推送新鲜即跳过） | ≤4 次/分钟 | 同上 | 低（推送零额外电量，云端请求大降） |
| 首页退后台 | BLE 订阅推送 | 无云端轮询 | 0 | 30s/帧（BACKGROUND） | 极低 |
| 服务后台·BLE 已连接+推送新鲜 | BLE 订阅推送 | 云端 30 分钟校准一次 | 2 次/小时 | 30s/帧 | 极低 |
| 服务后台·BLE 未连接（车不在身边） | 云端 | — | 10 分钟一次 | 无（扫描按 SamplingPolicy） | 低 |
| 服务后台·充电中 | 云端 60s（官方充电页也是高频） | BLE 推送 | 60 次/小时 | 60s/帧（PAUSED 慢推） | 中（仅充电场景，静态数据慢变化可接受） |
| 停采场景（临时下车/手动停采/充电停采） | BLE 订阅推送 60s 慢推（不退订） | 云端按上两行场景 | 同上 | 60s/帧 | 极低 |

关键点：**「实时」的真正来源是 BLE 订阅推送**（qinl 自创能力：认证后发订阅指令帧，
车机按 interval 持续推 0x28/0x32/0x36 状态帧，零额外电量成本），
云端轮询只负责校准与无 BLE 连接时的兜底。

## 二、旧 vs 新：云端请求次数对比

| 场景 | 旧策略 | 新策略 | 降幅 |
|---|---|---|---|
| 首页前台每小时（屏幕亮挂首页 60 分钟） | 1800 次（2s 轮询） | 约 270 次（前 30s 快档 15 次 + 之后每 15s 一次 ×236，推送新鲜时进一步跳过） | **约 -85%** |
| 服务后台每小时（BLE 连接、推送正常） | 12 次（5min 固定） | 2 次（30min 兜底） | **约 -83%** |
| 服务后台每小时（BLE 未连接） | 12 次 | 6 次（10min） | -50% |
| 服务后台每小时（充电中） | 12 次 | 60 次（60s，对齐官方充电页节奏） | +400%（有意：充电是唯一需要高频看进度的静态场景） |

极端口径说明：前台 270 次是「BLE 推送完全没到过」的上界；车在身边时
推送 <10s 内必到（5s/帧），实际云端请求数会远低于上界（大量轮询轮被跳过）。

## 三、0x36 位域覆盖状态（qinl 反编译确认）

证据源：thirdparty-20261128/jadx-out（qinl 3.26.105 未加固包反编译）
`BleDirectSession.decode36` 位域表 + `onAutoStateFrame type=54` +
`NTAutoTcpStates`（so `parseNTAutoTCPStateUploadResult` 的填充对象）。

### 已解析（写入 VehicleStateCache / 日志）

| 位域 | 载荷位置 | 语义 | 缓存落点 |
|---|---|---|---|
| powerRaw | p[1]&7 | 电源原始值（CarStateGate.recordPowerSrc36 同款） | 日志 |
| 启动态 | (p[1]>>3)&3 | 0=初始化 / 1=OFF / 2=ON / 3=DISABLE | power（OFF/ON 两档写缓存，与旧 parse36 语义一致） |
| 挡位态 | p[2]&15 | 1=P / 2=R / 3=N / 4=D，其余不猜 | gear |
| 钥匙位 | (p[2]>>4)&15 | 钥匙位置原始值 | 日志 |
| 提示码 | p[3]&63 | 车机提示码 | 日志 |
| 泊车 tcpMode | (p[4]>>2)&3 | 泊车模式 | 日志 |
| 泊车暂停原因 | (p[4]>>4)&15 | 泊车暂停原因 | 日志 |
| 泊车 tcpState | p[5]&7 | 0 待机/1 搜索/2 激活/3 暂停/4 终止/5 完成/6 不可用/7 失联 | 日志 |
| 泊车终止原因 | p[6]&63 | 终止原因 | 日志 |
| 泊车剩余距离 | p[8] \| (p[9]&3)<<8（11 位，cm） | 遥控泊车剩余 | 日志 |
| 泊出方向 | (p[9]>>2)&15 | 泊出方向 | 日志 |
| 泊车进出态 | (p[10]>>6)&3 \| (p[11]&3)<<2 | 进出组合位 | 日志 |
| 泊车不可用码 | (p[11]>>2)&31 | 不可用原因 | 日志 |
| 车门码 | (p[12]>>2)&3 | 0=全关 / 1=尾门开 / 2=其他门开 / 3=未知 | trunkOpen（1=true，0/2=false）、anyDoorOpen（日志） |

实现：protocol/real/Frame36RichParser.kt（单测 9 用例：位域边界/语义映射/
短帧/未知值不猜/全 0xFF 不崩/超长帧忽略扩展位）。

### 待真机标定清单（绝不猜测，TODO 已留）

| 期望字段 | 现状 | 依据缺口 |
|---|---|---|
| 电量（batteryPct） | **0x36 帧内不存在** | qinl 的电量/续航/温度/充电态属于 **0x3D 车况帧**（`BtJniUtils.parseCarConditionStatus`，so 实现，Java 层只有 CarConditionStatus 字段名：powerGear/readyLight/carStatus/airConditionerStatus/door*/doorLock*/window*/sunroof*，无偏移）。**TODO（Frame36RichParser.kt 内）：偏移未确认，真机抓包后补** |
| 续航（rangeKm） | 同上 | 同上 |
| 车内/车外温度 | 同上 | 同上 |
| 充电态/充电功率/剩余时间 | 同上 | 同上 |
| CarConditionStatus 剩余字段（readyLight/carStatus/空调态/六门/六锁/四窗位/天窗） | 0x3D so 位域，未标定 | 真机抓 0x3D 帧与云端车况逐字节比对后补 |

结论：**0x36 无法承载电量/续航/温度——这不是「还没解析」，而是帧里没有**。
富车况电量字段的正确路径是真机抓 0x3D 帧（BLE 明文/5BB5 解密后 data12[0]=0x3D）
与同刻云端车况做逐字节对齐，标定一个字段启用一个（VehicleStatusFrameParser
的 FieldOffsets 注入机制已就绪，VehicleStatus data class 的 batteryPercent/
evRangeKm/insideTempC 等槽位已存在）。

## 四、与官方行为对齐说明

| 行为 | 官方 App（9.18.1） | 本项目新策略 | 对齐度 |
|---|---|---|---|
| 实时车况 | 0x3D 被动推送 + 云端 | 0x36/0x32 订阅推送（5s）+ 云端校准 | 对齐（本项目订阅机制是 qinl 自创，推送节奏可控且比官方被动 12.5min 一帧更快） |
| 充电页高频刷新 | 充电页高频拉云端 | 充电中 60s 云端 | 对齐 |
| 无 BLE 远程查看 | 云端实时拉 | 未连接 10min / 前台阶梯 15s | 折中（官方无风控顾虑裸打，本项目刻意降频防风控） |
| 后台常驻 | 系统 App 天然保活 | 前台服务 + 分场景节流 | 更省电（官方后台行为不可见，本项目按场景显式降频） |
| 风控 | 未知（超级 App 加固） | 云端带冷却/队列 + 全场景降频 | 本项目更保守 |

## 五、实现落点（文件索引）

| 模块 | 文件 | 内容 |
|---|---|---|
| protocol | real/Frame36RichParser.kt | 0x36 富位域解析（13B 位域表）+ 0x3D TODO 注释 |
| protocol | real/StatusSubscriber.kt | SubscribeIntervalMode（5s/30s/60s）+ setDynamicInterval（模式变化才发订阅帧） |
| features/ble | BleLiveController.kt | handleStatePush 富解析接线、setIntervalMode 暴露、lastPushAt 写入 |
| features/home | refresher/HomePollPolicy.kt | 轮询阶梯纯函数（2s→15s）+ 推送新鲜跳过 |
| features/home | refresher/VehicleStatusRefresher.kt | shouldSkipPoll（读 VehicleStateCache.lastPushAt） |
| features/home | HomeScreen.kt | repeatOnLifecycle 阶梯轮询循环 |
| service | RefreshPolicy.kt | 充电 60s / 连接且推送新鲜 30min / 其余 10min |
| service | BydControlService.kt | tick 动态间隔 + 订阅节拍随 SamplingPolicy/屏幕状态切换 |
| core | state/VehicleStateCache.kt | @Volatile lastPushAt + notePushAt |

## 六、验证

- `:protocol:compileDebugUnitTestKotlin`：Frame36RichParserTest 9 + StatusSubscriberIntervalTest 6 全绿
- `:core:test`：全量（含 VehicleStateCachePushAtTest 3）0 失败
- `:service:test`：全量（含 RefreshPolicyTest 5）0 失败
- `:features:home:test`：全量（含 HomePollPolicyTest 5）0 失败
- `:features:ble:compileDebugKotlin` 绿；`:app:assembleDebug` 见 ROADMAP E5 条目注记

安全边界：订阅 interval 变化只发订阅指令帧（合法 BLE 控制，只改车端推送节拍），
不触发任何控车指令；所有解析对未知偏移/未知码值返回 null（不猜），绝不编造车况。

## 七、控制反馈提速（2026-12-05，6 个独立 commit，前缀 feat(feedback)）

### 时延构成表（旧 vs 新）

| 阶段 | 旧路径（最坏 7~8s） | 新路径（BLE 预期 ≤5s / 云端 ≤3s） |
|---|---|---|
| 动作下发 → UI「已发出」 | 立即 | 立即（不变） |
| 车端执行完成 → 车端结果到达手机 | BLE 推送帧 5s 节拍内（0.5~5s） | 同左（0.5~5s） |
| 结果落缓存 → UI 渲染 | **等下一次轮询回调（2s/15s，最坏 +15s）** | **updates 版本流直刷（≈0s，帧落盘即重组）** |
| 云端兜底补拉 | 固定 2s 补一次（可能两次都拉到旧状态） | 云端模式 500ms/1.5s/3s 三连（总有一次落在执行完成后）；BLE 保持立即+2s |
| 尾门/关窗结果确认 | 固定 delay(3s) 后单次拉取 | 删固定等待：缓存流直刷 + 冲刺窗口 500ms 轮询兜底 |
| 锁/解锁确认翻转 | 等 CloudLockReviewer（15s 窗口起） | 0x32 帧锁态与期望一致 → 立即翻「已确认」Success（不等云端）；10s 内未命中回落兜底 |
| 轮询节奏（动作后 10s） | 阶梯 2s/15s | CONFIRM_SPRINT 500ms（推送新鲜仍跳过云端只读缓存） |

### 预期端到端时延

| 模式 | 旧（最坏） | 新（预期） | 关键改动 |
|---|---|---|---|
| BLE（车在身边，推送正常） | 最坏 7~8s（5s 推送节拍 + 轮询渲染错拍 + 复核链） | **≤5s**（推送帧到达即渲染；锁/解锁另有 0x32 期望命中即时翻转） | updates 流直刷（时延砍半的关键）+ 期望锁态流提前翻转 |
| 云端（未连 BLE） | 车端执行 1-2s + 轮询错拍（最坏 7~8s） | **≤3s**（500ms/1.5s/3s 三连补拉总有一次命中 + Confirmed 回执即时文案） | 补拉三连覆盖执行窗口 |

### 实现落点（feat(feedback) 文件索引）

| 模块 | 文件 | 内容 |
|---|---|---|
| core | state/VehicleStateCache.kt | updates: StateFlow<Long> 版本号流（实际写入才 bump，StateFlow=replay 最新一版+合并防背压） |
| features/home | HomeScreen.kt | 顶层 collect updates 驱动重组；lockExpectationFlow 消费（已发出→已确认）；refreshNow 云端三连补拉；windows/trunk 删 delay(3s) |
| features/home | refresher/HomePollPolicy.kt | CONFIRM_SPRINT_WINDOW_MS=10s / CONFIRM_SPRINT_INTERVAL_MS=500ms，冲刺优先于阶梯 |
| features/ble | BleLiveController.kt | lockExpectationFlow: StateFlow<LockExpectationState>（expectLock 写入 / 0x32 一致即消费清空） |

### 验证（编译+单测，无真实控车）

- `:core:test` 全绿（VehicleStateCacheUpdatesTest 9 用例：版本起点/单调/replay/空帧不 bump/突发合并/并发不重号/云端 patch/notePushAt 不触发 UI）
- `:features:home:test` 全绿（HomePollPolicyTest 新增 5 用例：冲刺进入/退出边界/优先级/精确边界/推送新鲜跳过在冲刺期仍生效）
- `:service:test`、`:app:assembleDebug` 全绿（见 ROADMAP E5 注记）

真机待验证：BLE 推送帧 5s 节拍下的端到端体感、0x32 期望命中率（锁字节两点标定完成率）、云端三连补拉的风控观察。

## 八、code=29 语义与退避（2026-12-06，fix(refresh)）

### 根因（真机日志摘录，vivo V2419A 2026-12-06 13:00:44-13:00:56）

```
WatchApiClient: [<- vehicleRealTimeResult] HTTP 200        ← 网络正常
响应体 "onlineStatus":-1,"elecPercent":0                    ← 车辆离线，字段全 0
WatchApiError: code=29 message=暂无车况数据                 ← TSP 无车况缓存（车辆休眠正常态）
```

旧链路：code=29 被 WatchVehicleFetcher.fetch 吞掉返回 null → CloudControlChannel 包装失败 →
VehicleStatusRefresher 判失败 → 弹「车况刷新失败」。按新刷新策略节拍（充电 60s / 未连接 10min /
前台 15s）反复拉，每次命中 code=29 都报错——**车越静止报错越频繁**。

### 错误语义矩阵

| code | 含义 | 语义 | 用户可见 | lastVehicleRefreshAt | 缓存 |
|---|---|---|---|---|---|
| 29 | 暂无车况数据（TSP 无缓存，车辆休眠） | **空结果（非失败）** | 无横幅；日志 I 级一行「车况无数据(29)，车辆可能休眠」 | 不推进（空结果不是新车况） | 不清（保留上次真实车况），空 patch 本身 no-op |
| 9001 | 会话被顶下线 | 失败（引导重扫码） | 「登录状态已失效…请重新扫码授权」 | 不推进 | 不清 |
| 其他（网络错误/2 等） | 网络/服务异常 | 失败（原错误路径） | 「车况刷新失败，请稍后重试」 | 不推进 | 不清 |
| 0（成功） | 正常车况 | 成功 | 无 | 推进 | 写入 |

### 退避规则

- 触发：最近一次 code=29 之后，云端车况拉取间隔退避到 **30 分钟**（`CloudBackoff.BACKOFF_MS`，
  内存态随服务进程生命周期）；
- 恢复：`onlineStatus` 变 true（云端观测车在线）或 BLE 重连/推送帧到达（车端直连即车醒）→
  立即解除，下一轮 tick 按正常节拍拉取；
- 退避期间：首页显式刷新（下拉/操作后补拉）不受影响，只有服务后台轮询降频。

### 实现落点

| 模块 | 文件 | 内容 |
|---|---|---|
| protocol | watch/WatchVehicleFetcher.java | code=29 拦截 → 全未知占位 VehicleStatus（isNoDataResult 标记），其他 code 原样上抛；parse 三值映射 onlineStatus（-1→离线已知，0/1→在线已知，其他/缺字段 unknown） |
| protocol | watch/VehicleStatus.java | onlineKnown 三态已知标志 |
| features/home | refresher/VehicleStatusRefresher.kt | refreshWith(fetch,silent) 可测内核：空 patch = 成功但无更新（清横幅/不推时间/true） |
| service | RefreshPolicy.kt | CloudBackoff 退避状态机（29 触发 30min，online/BLE 解除） |
| service | BydControlService.kt | refreshCloudVehicle 识别占位触发退避；tick 接线退避档 + 解除监听 |

单测：protocol 10（NoData 4 + OnlineMapping 6）、features/home 4（29 静默/9001/网络/非空原语义）、
service 4（退避进入与边界/在线解除/BLE 解除/未触发 no-op）。

说明：onlineStatus=0 映射「在线」采用任务口径（与 qinl online==1 语义等价一致）；1 也映射在线
（2026-11-29 真机标定 fixture cloud_status_raw.json 回放测试断言背书）。

## 九、唤醒机制（对齐官方，feat(wake) 2026-12-06）

### qinl 逆向证据（thirdparty-20261128 jadx-out）

| 证据 | file:line | 内容 |
|---|---|---|
| 唤醒节流常量 | com/qinl/car/pub/byd/BydLocal.java:60-61 | `AWAKE_FORCE_GAP_MS = 30000`（前台 force）、`AWAKE_MIN_GAP_MS = 300000`（背景） |
| 节流判定 | BydLocal.java:883-893 | 车况未就绪（休眠）→ `currentTimeMillis - lastAwakeAt >= (force ? 30000 : 300000)` 才唤醒，先写 lastAwakeAt 再发 |
| 唤醒 + 二次轮询 | BydLocal.java:908-965 | `bydCar2.awake(...)` 失败置 null 不中断 → 日志「车况：首轮无数据 → 唤醒车机（已发/失败）后再取一次」→ 二次 `fetchRealtime(pollTimes=4)` |
| watch 通道参数 | com/qinl/car/pub/cloud/WatchCloud.java:52-64 | `AWAKE_SETTLE_MS = 2500`、`RT_GAP_MS = 1200`、`RT_POLL = 6`（watch 车况轮询口径） |
| watch 唤醒入口 | WatchCloud.java:604 | brief() 轮询前调 `WatchApiClient.remoteAwake(vin)` |

### 参数表（实现落点）

| 参数 | qinl | 本项目 | 落点 |
|---|---|---|---|
| 唤醒节流（前台 force） | 30s（BydLocal.java:60） | `AWAKE_FORCE_GAP_MS = 30_000L` | protocol watch/WatchVehicleFetcher.java |
| 唤醒节流（背景） | 300s（BydLocal.java:61） | `AWAKE_MIN_GAP_MS = 300_000L` | 同上 |
| 节流持久化 | 进程内存 lastAwakeAt | prefs 键 `cloud_awake_last_at`（跨进程/重启保留） | 同上 |
| settle 等待 | 2.5s（WatchCloud.java:54） | `AWAKE_SETTLE_MS = 2500L` | 同上 |
| 唤醒后轮询 | 4 次（BydLocal.java:965 pollTimes=4） | `AWAKE_POLL_MAX = 4`，间隔复用 1200ms | 同上 |
| 首轮轮询 | 6 次（WatchCloud.java:62 RT_POLL） | `POLL_MAX = 6`（原实现保留） | 同上 |
| force 口径跨层 | 调用方 force 形参 | `noteForceRefresh()` 写 `cloud_awake_force_at`（30s 内放宽静默档） | 同上 + features/home refresher |

### 流程（code=29 命中后的唤醒链路）

```
fetch(ctx, force)
  └─ 首轮轮询 vehicleRealTimeResult ×6（1200ms 间隔）
       ├─ 就绪 → 解析返回真实车况
       └─ code=29（TSP 无缓存 = TBOX 休眠）
            ├─ 节流未过（force: <30s / 背景: <300s；或背景档被 noteForceRefresh 放宽失败）
            │    └─ 返回空占位（静默语义，不发唤醒）
            ├─ 节流通过
            │    ├─ 写 cloud_awake_last_at + 清零 force 声明
            │    ├─ Log.i「车况无数据→唤醒车机(force=xx)」
            │    ├─ remoteAwake(vin)  ← 失败吞掉异常 → 空占位（静默）
            │    ├─ sleep 2.5s（AWAKE_SETTLE_MS）
            │    └─ 再轮询 ×4（1200ms 间隔）
            │         ├─ 就绪 → Log.i「唤醒后车况就绪」→ 解析返回真实车况
            │         └─ 仍 29/未就绪 → Log.i「唤醒后仍无车况数据」→ 空占位
```

### force 口径（qinl BydLocal.java:886-891 对齐）

| 调用场景 | force | 节流档 |
|---|---|---|
| 下拉刷新（HomeScreen.onRefresh） | true | 30s |
| 控制动作后 refreshNow 首拉 | true | 30s |
| 首页进前台首拉（RESUMED 首轮） | true | 30s |
| 动作后补拉三连（500ms/1.5s/3s） | false | 300s |
| 前台 5s/15s 轮询、确认冲刺 500ms | false | 300s |
| BydControlService 后台兜底 | false（CloudStatusBridge.fetch 默认） | 300s |

跨层传递：`VehicleStatusRefresher.refresh(ctx, silent, force=true)` →
`WatchVehicleFetcher.noteForceRefresh(ctx)` 写 force 声明键 → 30s 内下一次
`fetch(ctx, force=false)`（CloudControlChannel 固定默认档）按 30s 档判定节流；
唤醒实际发生后（markAwakeAt）声明清零，防止旧声明长期放宽静默档。

### 与 code=29 退避（§八）的协同

两者并存，**取更短者生效**：

- 唤醒节流是「积极档」：车休眠 → 30s/5min 内允许发一次官方唤醒接口，唤醒成功
  车况即恢复（这是官方 App 拿到休眠车车况的标准路径）；
- 30min 退避是「防呆档」：唤醒也失败（remoteAwake 报错或唤醒后仍 29）= 车真没电/
  深睡，继续高频打接口无意义且徒增风控暴露，30min 后再试；
- 落点：`RefreshPolicy.intervalMsWithBackoff`（退避期场景档与退避档取更短者）+
  `BydControlService` tick 接线；场景档（充电 60s / BLE 新鲜 30min / 其余 10min）
  在退避期内仍可短于 30min 生效。

### 与官方行为对齐说明

- qinl 在车况未就绪（等价 code=29）时先判节流再发 remoteAwake，本项目同序；
  差异仅在节流持久化（qinl 进程内存 → 本项目 prefs，重启不丢节流窗口，更保守）；
- settle 2.5s 与 1200ms 轮询间隔、唤醒后 4 次轮询次数与 qinl/官方 watch 通道一致；
- remoteAwake 失败不影响静默语义（qinl Result 失败置 null 后继续二次拉取，本项目
  吞掉异常返回空占位，同层等价）。

### 风控评估

- `remoteAwakeRequest` 是官方 App「实时车况」页的标准配套接口（watch 云通道），
  **非控车指令**：只唤醒 TBOX，不驱动任何车端执行器；
- 节流上限：前台每 30s 至多 1 次、后台每 5min 至多 1 次，且有跨进程持久化，
  重启不会重置窗口（比 qinl 进程内存版更保守）；
- 唤醒失败立即停（本轮空结果 + 30min 退避兜底），不会连环重试。

### 实现落点与单测

| 模块 | 文件 | 内容 |
|---|---|---|
| protocol | watch/WatchVehicleFetcher.java | fetch(ctx, force) 唤醒链路；noteForceRefresh/节流判定/轮询内核参数化；fetchWithClient 测试注入口（JVM 无 native 通道时跳过 WatchChan 守卫，生产路径不变） |
| features/home | refresher/VehicleStatusRefresher.kt | refresh(ctx, silent, force=false) 三参签名；HomeScreen 下拉/refreshNow/首拉传 force=true |
| service | BydControlService.kt / RefreshPolicy.kt | 后台兜底 force=false；退避期取更短者接线 |

单测：protocol Awake 8（29→唤醒→就绪/节流期内不重发/过期重发/唤醒失败静默/
force 与背景窗口差异/9001 不发唤醒/force 声明放宽/声明过期不放宽，全 fake）、
features/home 3（force 不改 29 分类/非空原语义/签名护栏）、service 5（协同取更短者
与退避边界）。全部走 fake，无真实网络请求；真机验证由用户执行。

## 十、轮询未就绪归一 + qinl 空壳退避（fix(refresh) 2026-12-06 晚）

### 真机第二轮根因（vivo V2419A 22:22-22:58 日志）

唤醒机制工作正常（29→唤醒→3~4s 就绪），但暴露第二形态：

- TBOX 在线（onlineStatus 从 -1→1 反复翻转），云端缓存**短暂为空**——
  首轮 6 轮全是 ready=false（非 29）→ fetch 返回 null → CloudControlChannel
  判失败 → 用户下拉刷新时弹「车况刷新失败」横幅。车越「半睡半醒」报错越频繁。

### qinl 官方口径（WebBridge.java 反编译）

| 项 | qinl | file:line |
|---|---|---|
| 空壳判定 | mileage≤0 且 battery≤0 且 !online | WebBridge.java:3541-3543 |
| 空壳退避 | 60s 起步 ×2 至 5min 封顶 | :345（EMPTY_BACKOFF_STEP_MS/BACKOFF_MAX_MS）、:2543-2550 |
| 空壳时 UI | 保留蓝牙车况/缓存，**不报错** | :2638「改用蓝牙车况顶上（不刷空壳）」 |
| 手动刷新 | force 清退避，立即打云 | :2291-2298 |
| 拿到真数据 | 退避清零 | :2521-2525 |

### 本轮落地

1. **WatchVehicleFetcher**：「6 轮轮询未就绪」从返回 null 改为 noDataResult() 占位
   （与 code=29 同语义归一）——上层不再判失败。
2. **CloudControlChannel.fetchSnapshot**：isNoDataResult 占位 → 空 patch 成功返回
   （CloudState.Ready），不再 Degraded。
3. **EmptyShellBackoff**（service/RefreshPolicy.kt）：60s 起步 ×2 至 5min 封顶；
   onRealData/clear 清除；与 CloudBackoff（29→30min）并存，tick 取更短者生效。
4. **VehicleStatusRefresher.Ui.emptyBackoff**：空 patch 置位、真实数据清除；
   **HomePollPolicy.nextIntervalMs** 四参重载：稳定档 15s → 空壳期 60s；
   冲刺窗口/快速档不受限（手动/主动口径）。
5. **BydControlService**：空壳命中双退避（emptyShell + cloudBackoff）；
   online=true / BLE 直连双解除。

### 错误语义矩阵（终版）

| 形态 | fetch 返回 | 刷新器 | UI | 退避 |
|---|---|---|---|---|
| code=29（深睡） | 空占位→空 patch | 成功无更新 | 无横幅 | 29 退避 30min + 空壳退避 |
| 轮询未就绪（过渡态） | 空占位→空 patch | 成功无更新 | 无横幅 | 空壳退避 60s~5min |
| 9001 会话被顶 | 抛错 | 失败 | 重扫码引导 | 无 |
| 网络/其他 | 抛错 | 失败 | 「刷新失败」横幅 | 无 |

### 效果

真机 22:58-23:05 观察：3 次唤醒后仍无数据（过渡态），全部静默无横幅；
60s 后下一轮拉取即拿到真实车况（22:53:56 OK）。「频繁报错」根除。

### 单测

EmptyShellBackoffTest 6（首空 60s/×2/5min 封顶/过期/真数据清/force 清）+
HomePollPolicyTest 4（稳定档放宽/快档不受限/冲刺不受限/原阶梯护栏）。
全绿：service+home+protocol 422 用例 0 失败。
