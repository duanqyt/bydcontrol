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
