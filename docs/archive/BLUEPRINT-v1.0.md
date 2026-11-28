# BYD 控车 v1 · 产品与 UI 架构蓝图

> 版本：1.0 · 2026-11-28 · Owner：AStudio（架构/集成）
> 状态：**已定稿，作为唯一事实来源**。任何实现与本文冲突，以本文为准；要改架构，先改本文并记录 ADR。

---

## 0. 这份文档怎么用

- **人**：先读第 1–4 章，理解产品与 UI 的边界；第 6 章是今晚的执行计划。
- **Spark x2.6**：只读与自己任务相关的章节 + `tasks/BOARD.md` 的任务卡；不要改契约，不要改共享文件。
- **GLM 5.3 Flash**：读第 4 章与 `design/tokens.json`；只做视觉走查与截图评审，产出问题清单，不直接改布局。
- **AStudio**：维护本文、契约、任务板、合并门禁与最终验收。

**一句话目标：** 把「协议能力」和「产品界面」彻底解耦，做出一个**功能可 1:1、UI 同构但视觉自有**的车控 App；后续只做注册表增删，不再重排页面。

---

## 1. 目标与非目标

### 1.1 目标（v1 必须做到）

1. **一把稳定的数字钥匙**：扫码授权自己的钥匙、BLE 连接/认证、手动控车、车况展示、失败可解释。
2. **产品骨架稳定**：5 个主页面 + 设置/向导/详情等二级页；页面由「区块注册表」拼装，新增功能只加区块，不重写页面。
3. **UI 架构稳定**：一套 design token + 一套组件库 + 一套页面模板；深/浅色、字体缩放、错误/空/离线态都从模板来。
4. **自动化可扩展**：走近/离开/锁车链/上电/停采/备车/信标都作为「场景注册表」的一项，增删不改引擎。
5. **可测试**：BLE/Cloud 都有 fake；核心策略有单测；UI 有截图走查；真车有 smoke test 清单。
6. **安全底线**：行车中零自动动作；关键动作可确认；失败 fail-closed；钥匙/令牌加密存储。

### 1.2 非目标（v1 不做）

- 不复制目标 App 的代码、CSS、HTML、图片、图标、文案、native so、密钥表。
- 不做自有服务器；不做账号体系；不收集用户数据。
- 不做多车型/多地区/多账号的完整适配（先留能力接口）。
- 不做像素级复刻；做「信息架构/操作路径同构，视觉语言自有」。
- 不在第一晚接真车 BLE；第一晚先跑通 fake 闭环与 UI 骨架。

---

## 2. 设计原则（写进代码审查）

1. **UI 不碰协议。** Composable/ViewModel 只能调用 UseCase；BLE/Cloud 只在 `protocol` 层。
2. **一个动作一个 ID。** 所有控车动作在 `ActionCatalog` 注册；UI、组件、自动化、日志都引用 `ActionId`，不写死函数。
3. **一个状态一个来源。** `VehicleRepository` 是唯一车况源；云端/BLE/本地缓存都汇入它，UI 只订阅 `StateFlow`。
4. **能力驱动，不写车型 if。** 用 `VehicleCapabilities` 决定按钮/卡片是否显示；新增车型只加能力映射。
5. **失败可解释。** 每个失败都有 `AppError`（code + 用户文案 + 恢复动作），不允许只 toast「失败」。
6. **注册表优先。** 设置项、动作、场景、组件槽位、页面区块都尽量数据化；新增功能 = 新增注册项。
7. **默认安全。** 自动动作默认关；行车中禁止；不确定时 fail-closed；高风险动作二次确认。
8. **本地优先。** 车况/场景/日志本地存储；诊断包默认脱敏；更新必须 HTTPS + 签名。

---

## 3. 产品架构

### 3.1 分层

```
┌─────────────────────────────────────────────────────┐
│ UI 层（Compose）                                     │
│  AppShell / Home / BLE / Trips / Account / Settings  │
│  只依赖 ViewModel + UiState；不依赖 BLE/Cloud         │
├─────────────────────────────────────────────────────┤
│ 应用层（UseCase / ViewModel）                         │
│  RefreshVehicle / ExecuteAction / ProvisionKey /     │
│  SaveScene / ExportDiagnostics ...                   │
├─────────────────────────────────────────────────────┤
│ 领域层（纯 Kotlin）                                   │
│  CommandRouter / CommandPolicy / PresenceEngine /    │
│  SceneEngine / StateReducer / ActionCatalog          │
├─────────────────────────────────────────────────────┤
│ 数据层（Repository）                                  │
│  VehicleRepository / KeyRepository / SettingsRepo /  │
│  TripRepository / DiagnosticsRepository              │
├─────────────────────────────────────────────────────┤
│ 协议层（BLE / Cloud）                                 │
│  BleChannel / CloudChannel / KeyProvisioner /        │
│  FrameCodec / AuthSession / CloudQueue               │
├─────────────────────────────────────────────────────┤
│ 平台层（Android）                                     │
│  ForegroundService / BootReceiver / AppWidget /      │
│  EncryptedSharedPreferences / DataStore / Room       │
└─────────────────────────────────────────────────────┘
```

**依赖方向只能向下。** `domain` 不依赖 Android；`protocol` 不依赖 UI；`features` 不互相依赖（通过 `core` 契约通信）。

### 3.2 模块树（Gradle）

```
:app                     # 单 Activity、DI、NavHost、服务装配
:core                    # model + domain + data（先合一个模块，包边界清晰）
:protocol                # ble + cloud + key provisioning（含 fake）
:designsystem            # tokens、theme、组件、图标
:features                # home / ble / automation / account / settings / trips
:widget                  # 4 种 AppWidget + 配置页
:service                 # 前台服务、开机、自动化引擎、通知
:testing                 # fake、fixture、测试规则
```

> 第一晚允许 `:core` 与 `:features` 内部先用包边界，不急着拆细模块；**契约与包边界必须先定**。拆模块是性能/编译优化，不是架构目标。

### 3.3 数据流

```
UI ──action──► ViewModel ──► UseCase ──► CommandRouter
                                              │
                    ┌─────────────────────────┴─────────────────────────┐
                    ▼                                                   ▼
              BleChannel                                          CloudChannel
                    │                                                   │
                    └──────────────► VehicleRepository ◄───────────────┘
                                              │
                                     StateFlow<VehicleSnapshot>
                                              │
                                              ▼
                                             UI

AutomationEngine ──► PresenceEngine + SceneEngine + VehicleSnapshot
                          │
                          └──► CommandRouter（与手动同一套策略/日志/确认）
```

**关键规则：**

- 手动与自动走**同一个** `CommandRouter`；不允许自动化绕过策略直接发帧。
- `VehicleRepository` 合并顺序：**BLE 实时 > 云端新鲜 > 本地缓存**；每条字段带 `source` 与 `at`，UI 显示 `stale`。
- `CommandRouter` 负责：通道选择、超时、重试、确认、日志、错误映射；UI 不关心 BLE 还是云。

### 3.4 核心契约（先定接口，再写实现）

> 以下为**稳定契约**。Agent 只能实现，不能改签名；要改先在 `docs/ADR.md` 记录并由 AStudio 批准。

```kotlin
// core/model
enum class Channel { BLE, CLOUD, CACHE }
enum class Source { BLE, CLOUD, LOCAL }
enum class PowerState { OFF, ACC, ON, READY, UNKNOWN }
enum class Gear { P, R, N, D, UNKNOWN }

data class VehicleSnapshot(
    val vin: String? = null,
    val name: String? = null,
    val plate: String? = null,
    val online: Boolean? = null,
    val locked: Boolean? = null,
    val engineOn: Boolean? = null,
    val power: PowerState = PowerState.UNKNOWN,
    val gear: Gear = Gear.UNKNOWN,
    val speedKph: Int? = null,
    val batteryPercent: Int? = null,
    val evRangeKm: Int? = null,
    val fuelPercent: Int? = null,
    val fuelRangeKm: Int? = null,
    val charging: Boolean? = null,
    val chargePowerKw: Double? = null,
    val chargeRemainMin: Int? = null,
    val totalMileageKm: Int? = null,
    val doors: Map<Door, Boolean?> = emptyMap(),      // true=open
    val windows: Map<Window, Boolean?> = emptyMap(),  // true=open
    val trunkOpen: Boolean? = null,
    val skylightOpen: Boolean? = null,
    val tireKpa: List<Int?> = List(4) { null },        // LF, RF, LR, RR
    val insideTempC: Double? = null,
    val outsideTempC: Double? = null,
    val ac: AcState = AcState(),
    val alarms: List<Alarm> = emptyList(),
    val updatedAt: Long = 0L,
    val source: Source = Source.LOCAL,
    val stale: Boolean = true
)

data class AcState(
    val on: Boolean? = null,
    val targetC: Double? = null,
    val insideC: Double? = null,
    val outsideC: Double? = null,
    val fanLevel: Int? = null,
    val cycle: Cycle? = null,
    val seatHeat: Int? = null,
    val seatVent: Int? = null,
    val wheelHeat: Boolean? = null
)

data class VehicleCapabilities(
    val powerTrunk: Boolean = false,
    val seatHeat: Boolean = false,
    val seatVent: Boolean = false,
    val wheelHeat: Boolean = false,
    val sunroof: Boolean = false,
    val batteryHeating: Boolean = false,
    val bleStateFrames: Boolean = false,
    val cloudFallback: Boolean = false
)

// core/domain
enum class ActionId {
    UNLOCK, LOCK, TRUNK_OPEN, TRUNK_CLOSE, FLASH, FIND,
    WINDOWS_CLOSE, WINDOWS_VENT, ENGINE_START, ENGINE_STOP,
    AC_ON, AC_OFF, SEAT_CLIMATE
}

enum class ChannelPolicy { BLE_FIRST, BLE_ONLY, CLOUD_ONLY, AUTO }
enum class ConfirmMode { NONE, OPTIONAL, ALWAYS }

data class ActionSpec(
    val id: ActionId,
    val label: String,
    val icon: String,
    val category: ActionCategory,
    val policy: ChannelPolicy = ChannelPolicy.BLE_FIRST,
    val confirm: ConfirmMode = ConfirmMode.NONE,
    val required: Set<Capability> = emptySet(),
    val bleCode: Int? = null,
    val cloudType: String? = null
)

data class Command(val action: ActionId, val args: Map<String, Any?> = emptyMap())

sealed interface CommandResult {
    data class Success(
        val channel: Channel,
        val latencyMs: Long,
        val confirmation: Confirmation
    ) : CommandResult

    data class Failure(
        val channel: Channel?,
        val error: AppError,
        val retryable: Boolean
    ) : CommandResult
}

enum class Confirmation { ACK_0X24, STATE_0X3D, STATE_SUB, CLOUD_RESULT, NONE }

interface CommandRouter {
    suspend fun execute(command: Command, policy: ChannelPolicy = ChannelPolicy.BLE_FIRST): CommandResult
}

interface BleChannel {
    val state: StateFlow<BleState>
    val snapshot: StateFlow<VehicleSnapshot?>
    suspend fun connect(): Result<Unit>
    suspend fun send(command: Command): Result<Confirmation>
    suspend fun refresh()
}

interface CloudChannel {
    val state: StateFlow<CloudState>
    suspend fun login(): Result<Unit>
    suspend fun send(command: Command): Result<Confirmation>
    suspend fun fetchSnapshot(): Result<VehicleSnapshot>
}

interface VehicleRepository {
    val snapshot: StateFlow<VehicleSnapshot>
    val capabilities: StateFlow<VehicleCapabilities>
    suspend fun refresh(force: Boolean = false)
    fun applyBle(snapshot: VehicleSnapshot)
    fun applyCloud(snapshot: VehicleSnapshot)
}

interface KeyRepository {
    val state: StateFlow<KeyState>
    suspend fun provisionQr(): QrSession
    suspend fun pollQr(session: QrSession): KeyState
    suspend fun remove()
}
```

### 3.5 五个注册表：后续只做增删的关键

| 注册表 | 位置 | 作用 | 新增功能怎么做 |
|---|---|---|---|
| `ActionCatalog` | `core/domain` | 所有控车动作的元数据（标签/图标/通道/确认/能力/BLE 码/云指令） | 加一个 `ActionSpec`，UI/组件/自动化自动可用 |
| `CapabilityMap` | `core/data` | VIN/车型 → 能力集 | 加一条映射，不改 UI |
| `SceneRegistry` | `core/domain` | 走近/离开/停采/临停/备车/信标等场景定义 | 加一个 `SceneSpec`，引擎按注册表跑 |
| `SettingsRegistry` | `core/data` | 设置项的 key/组/类型/默认/可见条件 | 加一个 `SettingSpec`，设置页自动出现 |
| `WidgetCatalog` | `widget` | 组件尺寸/槽位/可放动作/数据项 | 加一个 `WidgetSpec`，组件配置页自动出现 |

**页面不直接写死按钮列表**：`HomeScreen` 读 `ActionCatalog.featured()`，`Widget` 读 `WidgetCatalog`，`SettingsScreen` 读 `SettingsRegistry`。这是「不推倒重来」的核心。

### 3.6 错误与状态模型

```kotlin
sealed class AppError(val code: String, val userMessage: String, val recovery: Recovery?) {
    data object NoKey : AppError("E_NO_KEY", "还没有可用的车钥匙", Recovery.ProvisionKey)
    data object BleOff : AppError("E_BLE_OFF", "蓝牙未打开", Recovery.OpenBluetooth)
    data object BleConnectFailed : AppError("E_BLE_CONNECT", "连接车辆失败", Recovery.Retry)
    data object AuthFailed : AppError("E_AUTH", "钥匙认证失败", Recovery.ReProvision)
    data object SessionRevoked : AppError("E_REVOKED", "车辆拒绝了本次会话", Recovery.ReProvision)
    data object WriteFailed : AppError("E_WRITE", "指令没有发出去", Recovery.RetryOrCloud)
    data object NoAck : AppError("E_NO_ACK", "车辆未确认执行", Recovery.RetryOrCloud)
    data object CloudOffline : AppError("E_CLOUD_OFF", "云端不可用", Recovery.Retry)
    data object CloudAuth : AppError("E_CLOUD_AUTH", "云端登录失效", Recovery.Login)
    data object CloudRejected : AppError("E_CLOUD_REJECT", "车辆拒绝执行", Recovery.None)
    data object PinRequired : AppError("E_PIN", "需要控车 PIN", Recovery.EnterPin)
    data object Unsupported : AppError("E_UNSUPPORTED", "该车型不支持此功能", Recovery.None)
    data object SafetyBlocked : AppError("E_SAFETY", "当前状态禁止自动动作", Recovery.None)
    data object Unknown : AppError("E_UNKNOWN", "未知错误", Recovery.Retry)
}

enum class Recovery { Retry, RetryOrCloud, OpenBluetooth, ProvisionKey, ReProvision, Login, EnterPin, None }
```

**UI 状态矩阵**（每个页面都必须实现）：

| 状态 | 表现 |
|---|---|
| Loading | 骨架屏，不闪白 |
| Empty | 说明 + 主行动按钮（如「去授权钥匙」） |
| Error | 错误码 + 用户文案 + 恢复按钮 |
| Stale | 顶部「数据来自 X 分钟前」+ 刷新 |
| Offline | 明确「云端不可用，蓝牙可用/不可用」 |
| NoPermission | 解释 + 跳系统设置 |
| NoKey | 引导扫码授权 |
| Unsupported | 说明车型不支持，不显示假按钮 |

### 3.7 存储

| 数据 | 方案 | 说明 |
|---|---|---|
| 钥匙/令牌/PIN | `EncryptedSharedPreferences` | AES256-SIV/GCM；`KeyStore` 保护主密钥 |
| 设置/场景/阈值 | `DataStore<Preferences>` + JSON | 类型化、可迁移、可导出 |
| 车况缓存 | 内存 + 最近一份 JSON | 启动先显示缓存，标记 stale |
| 行程 | Room | 分段、查询、清空 |
| 指令日志 | Room（环形上限） | 2000 条，导出脱敏 |
| 诊断包 | 文件 + FileProvider | 截图/配置/日志/设备信息，默认脱敏 |

**迁移规则：** 每个 schema 有 `version`；升级必须写 `Migration`；禁止删除旧 key 不迁移。

### 3.8 线程与生命周期

- BLE/Cloud 全部 `suspend` + `Dispatchers.IO`；UI 只收集 `StateFlow`。
- 前台服务持有 `AutomationEngine`，与 Activity 生命周期解耦；UI 退出不影响判定。
- `CommandRouter` 串行化同一动作，避免并发写帧；不同动作可并行但受全局冷却。
- 所有定时任务用 `CoroutineScope` + `SupervisorJob`；服务销毁时取消。

---

## 4. UI 架构

### 4.1 信息架构（与目标 App 同构，但更克制）

```
AppShell
├─ 车辆 Home        # 一屏一决策：状态 + 主操作 + 常用动作 + 可展开详情
├─ 蓝牙 BLE         # 连接/存在感 + 自动解锁 + 自动锁车 + 高级
├─ 行程 Trips       # 今日/历史 + 能耗
├─ 账户 Account     # 钥匙 + 扫码授权 + 云端 + 日志
└─ 设置 Settings    # 健康检查 + 日常/自动化/排障/关于
   ├─ 首次向导 Onboarding（5 步）
   ├─ 扫码授权 QR Flow（3 步）
   ├─ 高级参数 Advanced
   ├─ 组件设置 Widget Config
   └─ 关于/更新日志
```

**只保留 4 个底部标签 + 1 个右上角设置**，与目标 App 一致；但每个页面的信息层级重做，避免「卡片堆满」。

### 4.2 AppShell

- 单 Activity；`Scaffold` + `NavigationBar`（车辆/蓝牙/行程/账户）+ `TopAppBar`（标题、连接状态、设置）。
- 顶部状态条只在「异常/离线/数据过期」时出现，不常驻。
- 底部导航不随页面滚动隐藏；设置是 push 页面，不是第 5 个 tab。
- 所有页面支持 `WindowInsets`、深/浅色、字体缩放、横屏（基础适配）。

### 4.3 页面骨架（slots）

> 每个页面由固定 slot 组成；新增功能 = 往 slot 里加一个 section，不改页面骨架。

| 页面 | 固定 slot（从上到下） | 新增功能放哪 |
|---|---|---|
| 车辆 | `Hero` → `PrimaryAction` → `QuickActions` → `Climate` → `Safety` → `Details` | 新卡片插在 `Safety` 前/后；新动作进 `QuickActions` 注册表 |
| 蓝牙 | `ConnectionHeader` → `PresenceSummary` → `AutomationTabs`（走近/离开/抑制/高级）→ `Scope`（高级内）→ `SceneList` | 新场景进 `SceneRegistry`；新参数进 `SettingsRegistry` |
| 行程 | `Summary` → `TripList` → `Energy` | 新统计卡加在 `Summary`；新图表加在 `Energy` |
| 账户 | `KeyStatus` → `Provisioning` → `Login` → `Logs` | 新账号能力加 section；日志筛选是数据驱动 |
| 设置 | `Health` → `Groups` → `Advanced` → `About` | 新设置项进 `SettingsRegistry`，自动出现在对应组 |

**页面状态契约：**

```kotlin
data class HomeUiState(
    val loading: Boolean,
    val snapshot: VehicleSnapshot,
    val capabilities: VehicleCapabilities,
    val channel: Channel,
    val lastResult: CommandResult?,
    val banner: UiBanner?
)
sealed interface HomeAction { data class Run(val id: ActionId) : HomeAction; data object Refresh : HomeAction }
```

每个 Screen 只接收 `UiState` + `onAction`；不直接拿 Repository。

### 4.4 设计系统（自有视觉）

**代号 Roadbook**：暖纸底 + 石墨字 + 信号红；强调「路书/仪表」的秩序感，不用目标 App 的国风背景与卡片样式。

| Token | 浅色 | 深色 |
|---|---|---|
| `bg` | `#F6F4EE` | `#0E1116` |
| `surface` | `#FFFFFF` | `#161B22` |
| `surfaceAlt` | `#FBF9F3` | `#1D242E` |
| `text` | `#15181D` | `#F3F5F8` |
| `textMuted` | `#68707C` | `#9AA6B2` |
| `accent` | `#C8102E` | `#FF4D5E` |
| `accentSoft` | `#FBE9EC` | `#3A1820` |
| `success` | `#0F766E` | `#5EEAD4` |
| `warning` | `#B45309` | `#FBBF24` |
| `danger` | `#B91C1C` | `#F87171` |
| `line` | `#E3DED3` | `#2A3340` |

- 字体：`Display 32/600`、`Title 20/600`、`Body 14/400`、`Caption 12/500`、`Mono 12/400`。
- 间距：4/8/12/16/24/32；圆角：12/16/24；阴影只用于浮层，不用大投影。
- 动效：150ms（状态切换）、250ms（页面/弹层）；支持「减少动态效果」。
- 触控目标 ≥48dp；正文对比度 ≥4.5:1；所有图标有 contentDescription。

> 完整 token 见 `design/tokens.json`；Compose 主题由 token 生成，禁止在组件里写死颜色/字号。

### 4.5 组件清单（第一晚必须齐）

`AppBar`、`SectionHeader`、`StatusPill`、`PrimaryActionCard`、`QuickActionGrid`、`ValueTile`、`SwitchRow`、`SliderRow`、`SegmentedControl`、`BottomSheet`、`StepIndicator`、`EmptyState`、`ErrorBanner`、`LogRow`、`Waveform`、`WidgetCard`。

每个组件提供：`default / compact / disabled / loading` 变体；不允许 feature 里手写一套「差不多的卡片」。

### 4.6 状态矩阵（每页都要实现）

| 状态 | 车辆页 | 蓝牙页 | 账户页 | 设置页 |
|---|---|---|---|---|
| Loading | Hero 骨架 | 连接骨架 | 钥匙骨架 | 健康骨架 |
| Empty | 「去绑定车辆」 | 「去授权钥匙」 | 「扫码授权」 | 默认项 |
| Error | 错误条 + 重试 | 连接失败 + 原因 | 登录失败 + 重试 | 健康红灯 + 修复 |
| Stale | 「数据 X 分钟前」 | 「信号过期」 | 「令牌将过期」 | 「配置未保存」 |
| Offline | 「云端离线，蓝牙可用」 | 「蓝牙关闭」 | 「云端不可用」 | 网络提示 |
| NoPermission | 权限卡 | 蓝牙/定位权限 | 通知权限 | 逐项跳转 |
| NoKey | 引导授权 | 引导授权 | 主行动 | 钥匙状态 |
| Unsupported | 隐藏按钮 | 隐藏场景 | 隐藏入口 | 说明 |

### 4.7 相对目标 App 的改进（同构但不照抄）

| 目标 App | 我们的做法 | 收益 |
|---|---|---|
| 首页 10 个等权按钮 | 1 个主操作 + 6 个常用 + 「更多」 | 降低误触与认知负担 |
| 6 个蓝牙子标签 | 3 个主标签 + 高级抽屉 | 普通用户不被波形/参数吓退 |
| 43 个参数全暴露 | 8 个用户旋钮 + 高级搜索 | 减少「改了不生效」 |
| 阈值手拖 | 一键标定向导 + 手拖可选 | 新手也能用 |
| 通道标签散落 | 统一「动作结果条」 | 知道走了哪条、为什么失败 |
| 设置项平铺 | 健康检查 + 4 组 | 先解决问题，再调参数 |
| 国风背景/卡片 | 自有 Roadbook 视觉 | 不侵权、品牌独立 |
| WebView + 137 桥 | Compose + 少量桥（如需要） | 性能/类型安全/可维护 |

### 4.8 「同构不复刻」硬规则

- 可以对齐：页面顺序、区块层级、操作路径、状态命名、功能覆盖。
- 不可以复制：CSS/HTML、图片/背景、图标、文案原文、卡片圆角/阴影的具体组合、动画曲线。
- 所有视觉资产必须来自 `design/` 或开源图标库（附 license）；所有文案由我们重写。
- 如果某个交互「必须一样」才能迁移用户，写成 `UX-PARITY.md` 的条目，用我们自己的组件实现，不搬代码。

---

## 5. 多 Agent 协作协议

### 5.1 角色与分工

| 角色 | 能力 | 负责 | 不负责 |
|---|---|---|---|
| **AStudio（我）** | 架构、代码审查、集成、构建门禁、最终验收 | 契约、任务拆分、共享文件、合并、验收、文档 | 不逐行写业务 UI（除非救火） |
| **Spark x2.6 ×20** | 无视觉、代码量大、并发高 | 独立模块实现、测试、重构、数据层、文档、脚本 | 不改契约/共享文件；不做视觉判断 |
| **GLM 5.3 Flash ×5** | 有视觉、并发低 | 截图走查、tokens/布局一致性、图标/文案检查、产出问题清单 | 不直接改布局；不合并代码 |
| **你（产品 Owner）** | 真车、钥匙、安全判断 | 产品取舍、实车测试、扫码授权、发布签字 | 不参与日常合并 |

**并发建议：** 20 个 Spark 不要同时写同一个仓库。按模块分批：第一批 8 个（core/designsystem/protocol/features 壳），第二批 8 个（feature 细节），第三批 4 个（测试/文档/脚本）。GLM 只在集成后跑，避免对未稳定页面提意见。

### 5.2 共享目录与 Git 规则

- 唯一仓库：`byd-control-v1/`（本目录）。`main` 受保护，只接受 AStudio 的 squash merge。
- **一个任务一个分支 + 一个 worktree：**
  ```powershell
  git worktree add ..\wt\TASK-012 -b feat/TASK-012
  ```
  没有 worktree 条件的 Agent，用独立 clone；**绝对不要 20 个 Agent 共用一个工作树**。
- 任务分支命名：`feat/TASK-###`、`fix/TASK-###`、`test/TASK-###`。
- 提交信息：`TASK-###: <动词> <对象>`；一个提交只做一件事。
- 合并前必须 `git rebase main`；不允许 merge commit；不允许 force push main。
- 共享文件（根 build 文件、`settings.gradle.kts`、`AndroidManifest.xml`、`strings.xml`、导航图、`tokens.json`）由 AStudio 独占；Agent 用 `changes/TASK-###.md` 提变更请求。

### 5.3 任务包（每个 Agent 只拿一个）

```markdown
# TASK-012 · HomeScreen 骨架

## Goal
实现车辆首页的固定 slot 骨架，使用 fake 数据，不接真实 BLE。

## Read first
docs/BLUEPRINT.md §4.2–4.6；design/tokens.json；tasks/BOARD.md

## Owned files
features/home/src/main/java/.../HomeScreen.kt
features/home/src/main/java/.../HomeViewModel.kt
features/home/src/test/...

## Do not touch
core/**, protocol/**, designsystem/**, AndroidManifest.xml, strings.xml

## Contracts
HomeUiState / HomeAction（见 BLUEPRINT §4.3）
ActionCatalog（只读）

## Acceptance
- 5 个 slot 按顺序渲染
- loading/empty/error/stale 四态可见
- 截图 1 张（浅色+深色）
- `./gradlew :features:test` 通过
```

### 5.4 交接模板（每个任务结束必须写）

`docs/HANDOFF-TEMPLATE.md`：

```markdown
# TASK-### Handoff
Status: done | blocked
Summary: 1–3 句
Changed files: ...
How to verify: 命令/步骤
Test output: 粘贴关键行
Screenshots: 路径（UI 任务）
Known issues: ...
Next: 依赖此任务的下一个任务
```

### 5.5 合并门禁（AStudio 执行）

每个任务合并前必须全绿：

1. `./gradlew :app:assembleDebug`
2. `./gradlew test`
3. `./gradlew lintDebug`
4. `scripts/verify.ps1`（构建 + 测试 + lint + 禁止 TODO/FIXME 进入 main）
5. UI 任务：浅/深色截图 + GLM 走查清单（无 P0/P1 问题）
6. 契约变更：有 ADR + 文档更新
7. 交接文档完整

**红灯处理：** 直接回退该合并，任务回到 owner；不允许「先合并再修」。

### 5.6 节奏（每 30 分钟一个窗口）

```
:00–:25  Agent 并行开发（各自 worktree）
:25–:30  冻结：提交、rebase、写 handoff
:30–:40  AStudio 按依赖顺序合并 + 跑门禁
:40–:50  红灯修复 / 下一批任务派发
:50–:00  GLM 对已合并 UI 做截图走查（只提问题）
```

第一晚建议 6 个窗口；不要通宵无限合并。

### 5.7 冲突预防

- **文件 ownership 表**：每个任务卡写「Owned / Do not touch」；跨模块改动先提契约变更。
- **接口先行**：core 契约 + fake 先合并，feature 才能并行。
- **共享文件锁**：`AndroidManifest.xml`、`strings.xml`、导航图、tokens 只由 AStudio 改；Agent 提交 diff 建议。
- **禁止大范围格式化**：Agent 不得对未拥有文件做「顺便格式化」。
- **测试先行**：core/domain 的策略先写测试，再写实现。
- **每日一次「架构对齐」**：AStudio 检查是否有人绕过 Router/Repository。

---

## 6. 第一晚执行计划（现实版）

> 20 个 Agent 一晚能写出很多代码，但**瓶颈是集成、构建和真车验证**，不是生成速度。第一晚的目标是「可运行的骨架 + 契约 + UI + fake 闭环」，不是「完整功能 + 真车」。

### 6.1 第一晚范围（必须完成）

- Gradle 工程可构建，App 可启动。
- 设计系统：tokens + 10 个基础组件 + 深浅主题。
- AppShell + 4 个 tab + 设置页 + 首次向导壳。
- 5 个页面骨架（Home/BLE/Trips/Account/Settings），全部用 fake 数据。
- `ActionCatalog` / `SettingsRegistry` / `SceneRegistry` / `WidgetCatalog` 四个注册表。
- `CommandRouter` + `BleChannel`/`CloudChannel` 接口 + fake 实现 + 单测。
- `VehicleRepository` 合并策略 + 单测。
- 诊断日志/导出壳。
- 浅/深色截图各一套；GLM 走查通过 P0/P1。

### 6.2 明确不在第一晚

- 真车 BLE 连接/认证（第二晚）。
- 真钥匙扫码授权（第二晚）。
- 云端真实登录/指令（第二晚）。
- 走近/离开自动化、锁车链（第三晚）。
- 组件/行程/信标（第四晚）。
- 性能/安全/发布硬化（第五晚）。

### 6.3 时间表

| 时间 | 谁 | 产出 |
|---|---|---|
| 20:00–20:30 | AStudio + 你 | 冻结范围、确认契约、任务派发 |
| 20:30–21:30 | 6 Spark | 工程 scaffold、tokens、core model、fake |
| 21:30–23:00 | 10 Spark | 4 个页面骨架 + 组件库 + 注册表 |
| 23:00–00:00 | 6 Spark + AStudio | Router/Repository + 单测 + 首次集成 |
| 00:00–01:00 | AStudio | 构建修复、合并、门禁 |
| 01:00–02:00 | GLM ×5 | 截图走查、深浅色、间距/字号/对比度 |
| 02:00–02:30 | AStudio + 2 Spark | P0/P1 修复、最终构建 |
| 02:30–03:00 | 你 + AStudio | 安装 APK、走一遍页面、签字 |

### 6.4 第一晚验收

- `assembleDebug` 成功；安装后 4 个 tab 都能开。
- 无假数据崩溃；loading/empty/error/stale 四态至少各出现一次。
- 单测覆盖：CommandRouter 策略、Repository 合并、SettingsRegistry 可见性。
- 截图对比：深浅色一致；无文字截断/重叠。
- 交接文档完整；任务板全部 `done` 或有明确 `blocked` 原因。

---

## 7. 后续迭代

| 阶段 | 目标 | 关键交付 | 验收 |
|---|---|---|---|
| P1（第 2 晚） | 真车闭环 | 真实 BLE 适配器、认证、钥匙扫码、车况、手动控车 | 20/20 认证；解锁 ≤3s 有确认 |
| P2（第 3 晚） | 自动化 | 走近/离开、锁车链、三种上电、停采、备车 | 100 次走近无误开；50 次离开无误锁 |
| P3（第 4 晚） | 完整产品 | 4 种组件、行程、能耗、信标、通知 | 组件可用；行程准确；无崩溃 |
| P4（第 5 晚） | 硬化 | 性能、安全、诊断、发布 | 启动 <1.5s；日耗电 <3%；crash-free >99.5% |

---

## 8. 风险与边界

| 风险 | 影响 | 对策 |
|---|---|---|
| 20 个 Agent 同时改同一文件 | 冲突/构建红 | worktree + 文件 ownership + 共享文件锁 |
| 生成代码「看起来对」但没测试 | 真车翻车 | core 策略先测试；fake 通道；真车 smoke |
| UI 各自发挥 | 风格漂移 | 只允许用 designsystem 组件；GLM 走查 |
| 契约被随手改 | 全盘返工 | 契约变更必须 ADR + AStudio 批准 |
| 协议/服务端变化 | 功能失效 | 保留 BLE 本地通道；错误可解释；快速降级 |
| 提前做太多功能 | 第一晚失控 | 第一晚只做骨架 + fake；真车第二晚 |
| 复制目标 App 资产 | 法律/品牌风险 | 同构不复刻；资产自研；文案重写 |

**结论：** 一晚可以做出「能跑的完整骨架 + 漂亮 UI + 契约测试」，这已经是很大的成果；真车闭环放在第二晚，自动化第三晚。**架构稳了，后面才是真正的「增删」而不是重来。**
