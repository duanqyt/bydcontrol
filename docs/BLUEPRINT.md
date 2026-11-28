# BYD 控车 v1 · 产品与 UI 架构蓝图（v1.1）

> 版本：1.1 · 2026-11-28 · Owner：AStudio（架构/集成）
> v1.1 根据 5 位评审 Agent 的意见修订；评审纪要见 `docs/REVIEW-2026-11-28.md`，v1.0 存档在 `docs/archive/`。
> 状态：**已定稿，作为唯一事实来源**。实现与本文冲突时以本文为准；改架构先加 ADR。

---

## 0. 怎么用

- **人**：读第 1–4 章理解边界，第 6 章是执行批次。
- **Spark x2.6**：只读任务卡 + 相关章节；不改契约、不改共享文件。
- **GLM 5.3 Flash**：读第 4 章与 `design/tokens.json`；只出视觉问题清单，不改布局。
- **AStudio**：维护本文、契约、任务板、合并门禁与验收。

**目标：** 协议层与产品层解耦；功能可 1:1、UI 同构但视觉自有；后续只做注册表增删，不重排页面。

---

## 1. 目标与非目标

### 1.1 v1 必须做到

1. **契约先闭合**：字段级新鲜度、动作状态、幂等、单 BLE 所有者、错误模型先定，再并行开发。
2. **数字钥匙闭环**：扫码授权自己的钥匙、加密存储、认证、手动控车、车况、失败可解释。
3. **产品骨架稳定**：4 个底部 tab + 设置；页面由 `SectionRegistry` 拼装；新增功能只加 section。
4. **UI 稳定**：一套 token + 组件库 + 页面模板；深浅色、大字、错误/空/离线/无钥匙态都从模板来。
5. **自动化可扩展**：走近/离开/锁车链/停采/备车/信标作为场景目录项；新增场景不改引擎。
6. **安全底线**：v1 不做自动上电；自动动作默认关；行车中零自动动作；unknown 一律 block；失败必告警。

### 1.2 非目标（v1 不做）

- 不复制目标 App 的代码、CSS、HTML、图片、图标、文案、native so、密钥表。
- 不做自有服务器、账号体系、数据上传。
- 不做多车型/多地区/多账号的完整适配（先留三态能力矩阵）。
- 不做像素级复刻；只做任务/词汇级同构 + 自有视觉。
- **第一晚不做**：桌面组件、多信标、完整 onboarding、诊断导出、Room 迁移、43 参数全 UI、真车 BLE/钥匙/云。
- **v1 不做**：自动上电（P4 只做安全评估）、无障碍保活默认引导。

---

## 2. 设计原则（代码审查条目）

1. **UI 不碰协议。** 页面只依赖 UseCase/ViewModel；BLE/Cloud 只在 `protocol`。
2. **一个动作一个 ID。** `ActionCatalog` 是唯一动作源；UI/组件/自动化/日志都引用 `ActionId`。
3. **一个状态一个写者。** `VehicleRepository` 单写者；所有更新走 `VehiclePatch`，字段级带 source/at。
4. **确认分两级。** `ACKED`（车机收到）≠ `CONFIRMED`（车况回读）；UI 不得把 ACK 写成「已锁车」。
5. **能力三态。** `YES / NO / UNKNOWN`；UNKNOWN 隐藏并解释，不默认 false。
6. **单 BLE 所有者。** 只有 `BleCoordinator` 能碰 GATT；所有写帧串行；自动/手动共用。
7. **注册表优先，但不滥用。** v1 固定 Action/Settings/Section 三个注册表；Scene/Widget 用类型化目录，不做通用插件系统。
8. **默认安全。** 自动动作默认关；行车中禁止；unknown fail-closed；高风险动作二次确认。
9. **本地优先。** 车况/场景/日志本地存储；诊断默认脱敏；更新 HTTPS + 签名 + 证书 pin。

---

## 3. 产品架构

### 3.1 分层

```
UI（Compose）
  AppShell / Home / BLE / Trips / Account / Settings / Onboarding
        │ 只依赖 ViewModel + UiState
应用层（UseCase）
  RefreshVehicle / ExecuteAction / ProvisionKey / SaveScene / ExportDiagnostics
        │
领域层（纯 Kotlin）
  CommandRouter / ActionCatalog / SectionRegistry / PresenceEngine / SceneCatalog
        │
数据层（Repository，单写者）
  VehicleRepository / KeyRepository / SettingsRepository / TripRepository / Diagnostics
        │
协议层
  BleCoordinator / CloudChannel / KeyProvisioner / FrameCodec / AuthSession
        │
平台层
  GuardService / BootReceiver / AppWidget / EncryptedPrefs / DataStore / Room
```

**依赖只能向下。** `core`（model/domain）不依赖 Android；`protocol` 不依赖 UI；feature 模块不互相依赖。

### 3.2 模块树（Gradle）

```
:app
:core                 # 纯 JVM：model + domain + 契约 + 注册表 schema
:data                 # Android：Repository 实现、DataStore、Room、EncryptedPrefs
:protocol             # ble / cloud / key 三个包 + fake（fake 走 testFixtures）
:designsystem         # tokens、theme、组件、图标
:features:home
:features:ble
:features:trips
:features:account
:features:settings
:features:onboarding
:widget
:service
:testing
```

- `:core` 是纯 JVM，保证领域可单测、可并行。
- `:data` 是唯一 Android 数据实现层；`VehicleRepository` 在这里做单写者合并。
- `:protocol` 三个包共享帧/加密工具；`BleCoordinator` 单例，禁止外部直接拿 GATT。
- `:features:*` 每个页面一个模块；新增页面才加模块，新增 section 不加模块。
- `:testing` 放 fake、fixture、Compose 规则；生产代码不得依赖 fake。

### 3.3 数据流（字段级合并）

```
UI ──Action──► ViewModel ──► ExecuteAction ──► CommandRouter
                                                   │
                                      ┌────────────┴────────────┐
                                      ▼                         ▼
                                BleCoordinator             CloudChannel
                                      │                         │
                                      └──────► VehiclePatch ◄───┘
                                                   │
                                          VehicleRepository（单写者）
                                                   │
                                          StateFlow<VehicleSnapshot>
                                                   │
                                                  UI

AutomationEngine ──► PresenceEngine + SceneCatalog + VehicleSnapshot
                         │
                         └──► CommandRouter（与手动同一套策略/日志/确认）
```

**合并规则（逐字段）：**

1. BLE 字段 `at` 更新且 `at` 在新鲜窗内 → 覆盖云/缓存。
2. BLE 无值或过期 → 用云端 `at` 较新的字段。
3. 都过期 → 保留最后值并标 `stale=true`，UI 显示「X 分钟前」。
4. 旧数据永远不能覆盖新数据；同源同时间按到达顺序。
5. 能力/车况 unknown 不参与自动动作，UI 显示「未上报」。


### 3.4 核心契约（v1.1 冻结）

> 这些是**冻结契约**。Spark 只能实现，不能改签名；改一条先写 ADR 并由 AStudio 批准。

#### 3.4.1 字段与快照

```kotlin
enum class Source { BLE, CLOUD, LOCAL }
enum class Tri { YES, NO, UNKNOWN }
enum class PowerState { OFF, ACC, ON, READY, UNKNOWN }
enum class Gear { P, R, N, D, UNKNOWN }
enum class Door { FL, FR, RL, RR, HOOD, TRUNK }
enum class Window { FL, FR, RL, RR, SUNROOF }
enum class Cycle { FRESH, RECIRC, UNKNOWN }

data class Field<T>(
    val value: T? = null,
    val source: Source = Source.LOCAL,
    val at: Long = 0L
)

data class VehicleSnapshot(
    val vin: Field<String> = Field(),
    val name: Field<String> = Field(),
    val plate: Field<String> = Field(),
    val online: Field<Boolean> = Field(),
    val locked: Field<Boolean> = Field(),
    val engineOn: Field<Boolean> = Field(),
    val power: Field<PowerState> = Field(),
    val gear: Field<Gear> = Field(),
    val speedKph: Field<Int> = Field(),
    val batteryPercent: Field<Int> = Field(),
    val evRangeKm: Field<Int> = Field(),
    val fuelPercent: Field<Int> = Field(),
    val fuelRangeKm: Field<Int> = Field(),
    val charging: Field<Boolean> = Field(),
    val chargePowerKw: Field<Double> = Field(),
    val chargeRemainMin: Field<Int> = Field(),
    val totalMileageKm: Field<Int> = Field(),
    val doorsOpen: Map<Door, Field<Boolean>> = emptyMap(),
    val windowsOpen: Map<Window, Field<Boolean>> = emptyMap(),
    val trunkOpen: Field<Boolean> = Field(),
    val skylightOpen: Field<Boolean> = Field(),
    val tireKpa: List<Field<Int>> = List(4) { Field() },
    val insideTempC: Field<Double> = Field(),
    val outsideTempC: Field<Double> = Field(),
    val ac: Field<AcState> = Field(),
    val alarms: Field<List<Alarm>> = Field(),
    val observedAt: Long = 0L,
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
```

**规则：** 单字段单写者；`VehiclePatch` 只携带要更新的字段；仓库按 `at` 合并；`stale` 由最旧的关键字段推导，UI 按 section 显示新鲜度。

#### 3.4.2 能力三态

```kotlin
enum class CapabilityKey {
    POWER_TRUNK, SUNROOF, SEAT_HEAT, SEAT_VENT, WHEEL_HEAT,
    REMOTE_START, CHARGE_CONTROL, BLE_STATE_FRAMES, CLOUD_FALLBACK
}

data class VehicleCapabilities(
    val values: Map<CapabilityKey, Tri> = CapabilityKey.entries.associateWith { Tri.UNKNOWN },
    val model: String? = null,
    val year: Int? = null,
    val source: Source = Source.LOCAL,
    val at: Long = 0L
)
```

**规则：** `YES` 才显示控制；`NO` 显示「该车型不支持」；`UNKNOWN` 隐藏并解释「车辆未上报能力」。禁止默认 false。

#### 3.4.3 动作、参数、命令

```kotlin
enum class ActionId {
    UNLOCK, LOCK, TRUNK_OPEN, TRUNK_CLOSE, FLASH, FIND,
    WINDOWS_CLOSE, WINDOWS_VENT, SUNROOF_CLOSE, SUNROOF_OPEN,
    ENGINE_START, ENGINE_STOP, AC_ON, AC_OFF, SEAT_CLIMATE
}

enum class ActionSlot { PRIMARY, QUICK, MORE, WIDGET, AUTOMATION }
enum class ActionGroup { SECURITY, ACCESS, CLIMATE, DRIVE, INFO }
enum class ChannelPolicy { BLE_FIRST, BLE_ONLY, CLOUD_ONLY, AUTO }
enum class ConfirmMode { NONE, OPTIONAL, ALWAYS }
enum class Readback { ACK_ONLY, STATE_REQUIRED, NONE }

data class ParamSpec(
    val key: String,
    val type: ParamType,
    val min: Double? = null,
    val max: Double? = null,
    val step: Double? = null,
    val default: Any? = null,
    val unit: String? = null
)
enum class ParamType { INT, DOUBLE, BOOL, ENUM, TEXT }

sealed interface CommandArgs {
    data object None : CommandArgs
    data class Ac(val tempC: Double, val minutes: Int, val cycle: Cycle) : CommandArgs
    data class Seat(val heat: Int, val vent: Int, val wheel: Boolean) : CommandArgs
}

data class ActionSpec(
    val id: ActionId,
    val labelRes: Int,
    val iconKey: String,
    val group: ActionGroup,
    val order: Int,
    val slot: ActionSlot,
    val policy: ChannelPolicy = ChannelPolicy.BLE_FIRST,
    val confirm: ConfirmMode = ConfirmMode.NONE,
    val danger: Boolean = false,
    val required: Set<CapabilityKey> = emptySet(),
    val params: List<ParamSpec> = emptyList(),
    val bleCode: Int? = null,
    val cloudType: String? = null,
    val readback: Readback = Readback.STATE_REQUIRED,
    val visibleWhen: (VehicleSnapshot, VehicleCapabilities) -> Boolean = { _, _ -> true },
    val enabledWhen: (VehicleSnapshot, VehicleCapabilities) -> Boolean = { _, _ -> true }
)

data class CommandRequest(
    val id: String,
    val action: ActionId,
    val args: CommandArgs = CommandArgs.None,
    val policy: ChannelPolicy = ChannelPolicy.BLE_FIRST,
    val trigger: TriggerSource,
    val createdAt: Long,
    val idempotencyKey: String,
    val attempt: Int = 1
)

enum class TriggerSource { UI, WIDGET, AUTOMATION, NOTIFICATION, TEST }
```

**规则：**
- `ActionId` v1 用封闭枚举（类型安全）；如果将来要插件式动作，再迁到 `String` + registry。
- 参数不再用 `Map<String, Any?>`；每个带参动作有 `CommandArgs` 子类。
- 每个动作必须有 `readback`；锁/窗/尾门 `STATE_REQUIRED`。
- `visibleWhen/enabledWhen` 是纯函数，可单测；不要在 UI 里写车型 if。

#### 3.4.4 命令结果与动作状态

```kotlin
enum class Confirmation { ACK_0X24, STATE_0X3D, STATE_SUB, CLOUD_RESULT, NONE }

sealed interface CommandResult {
    data class Sent(                 // 车机收到了，但还没确认
        val requestId: String,
        val channel: Channel,
        val latencyMs: Long
    ) : CommandResult

    data class Confirmed(           // 车况回读/云端终态确认
        val requestId: String,
        val channel: Channel,
        val by: Confirmation,
        val latencyMs: Long
    ) : CommandResult

    data class Failed(
        val requestId: String,
        val channel: Channel?,
        val error: AppError,
        val retryable: Boolean
    ) : CommandResult
}

enum class ActionPhase { IDLE, QUEUED, SENDING, ACKED, CONFIRMED, FAILED, UNKNOWN }

data class ActionUiState(
    val action: ActionId,
    val phase: ActionPhase,
    val channel: Channel? = null,
    val startedAt: Long = 0L,
    val message: String? = null,
    val error: AppError? = null
)
```

**UI 语义：**
- `ACKED` → 「已发送，等待车辆确认」；不能显示「已锁车」。
- `CONFIRMED` → 「已确认」。
- `FAILED` → 错误码 + 恢复按钮。
- `UNKNOWN` → 「状态未知，请刷新」；自动动作不得在 UNKNOWN 下继续。

#### 3.4.5 通道与仓库

```kotlin
// 稀疏补丁：只携带本次更新的字段；实现用 Map<VehicleField, Field<*>>
enum class VehicleField {
    VIN, NAME, PLATE, ONLINE, LOCKED, ENGINE_ON, POWER, GEAR, SPEED,
    BATTERY, EV_RANGE, FUEL, FUEL_RANGE, CHARGING, CHARGE_POWER, CHARGE_REMAIN,
    MILEAGE, DOOR_FL, DOOR_FR, DOOR_RL, DOOR_RR, DOOR_HOOD, DOOR_TRUNK,
    WIN_FL, WIN_FR, WIN_RL, WIN_RR, WIN_SUNROOF, TRUNK, SKYLIGHT,
    TIRE_0, TIRE_1, TIRE_2, TIRE_3, INSIDE_TEMP, OUTSIDE_TEMP, AC, ALARMS
}
data class VehiclePatch(val fields: Map<VehicleField, Field<*>>)

data class QrSession(val id: String, val payload: String, val expiresAt: Long)
enum class KeyFamily { DK, LEGACY, UNKNOWN }

sealed interface KeyState {
    data object None : KeyState
    data object Provisioning : KeyState
    data class Ready(val family: KeyFamily, val keyNo: Int, val mac: String?) : KeyState
    data object Expired : KeyState
    data object Revoked : KeyState
}

sealed interface BleState {
    data object Disabled : BleState
    data object Idle : BleState
    data object Scanning : BleState
    data object Connecting : BleState
    data object Authenticating : BleState
    data object Ready : BleState
    data class Degraded(val error: AppError) : BleState
}

sealed interface CloudState {
    data object LoggedOut : CloudState
    data object LoggingIn : CloudState
    data object Ready : CloudState
    data class Degraded(val error: AppError) : CloudState
}

interface BleCoordinator {           // 唯一 GATT 所有者
    val state: StateFlow<BleState>
    suspend fun connect(reason: ConnectReason): Result<Unit>
    suspend fun execute(req: CommandRequest): CommandResult
    suspend fun subscribeState()
    fun close()
}

interface CloudChannel {
    val state: StateFlow<CloudState>
    suspend fun login(): Result<Unit>
    suspend fun execute(req: CommandRequest): CommandResult
    suspend fun fetchSnapshot(): Result<VehiclePatch>
}

interface KeyProvisioner {
    val state: StateFlow<KeyState>
    suspend fun createQr(): QrSession          // 短 TTL、一次性
    suspend fun poll(session: QrSession): KeyState
    suspend fun revoke(): Result<Unit>         // 先车机/OEM 吊销，再本地擦除
}

interface VehicleRepository {               // 单写者
    val snapshot: StateFlow<VehicleSnapshot>
    val capabilities: StateFlow<VehicleCapabilities>
    suspend fun refresh(force: Boolean = false)
    fun apply(patch: VehiclePatch)
}

interface CommandRouter {
    val operations: StateFlow<Map<String, ActionUiState>>
    suspend fun execute(req: CommandRequest): CommandResult
}
```

**规则：**
- `BleCoordinator` 单例，所有写帧串行；UI/自动化/组件都不直接调用。
- `CommandRouter` 负责：幂等键、队列、超时、确认、重试、日志、错误映射；禁止盲重试。
- `KeyProvisioner.revoke()` 必须先请求 OEM/车机吊销，再本地擦除，最后回读为空；只删本地不算移除。
- `VehicleRepository.apply()` 是唯一写入口；每字段按 `at` 合并。

#### 3.4.6 后台服务状态机

```kotlin
enum class ServiceState { STOPPED, STARTING, RUNNING, DEGRADED, STOPPING }
enum class StartReason { USER, BOOT, WIDGET, AUTOMATION, TEST }

data class ServiceStatus(
    val state: ServiceState,
    val reason: StartReason?,
    val startedAt: Long,
    val lastError: AppError?
)
```

**规则：**
- 启动来源合法：用户、开机、组件、自动化；记录 `reason`。
- `STARTING → RUNNING` 必须完成 BLE 初始化/通知渠道；失败进 `DEGRADED`，不静默。
- Android 14 前台服务类型、精确闹钟、通知权限在启动前检查；缺失则降级并提示。
- 服务被杀后由 `START_STICKY` + 看门狗 + 开机广播恢复；恢复后先读缓存再连 BLE。
- 组件/通知只投递 `CommandRequest`，不直接启动 GATT。

### 3.5 三个注册表 + 两个类型化目录

| 名称 | 位置 | v1 状态 | 新增功能怎么做 |
|---|---|---|---|
| `ActionCatalog` | `:core` | **稳定** | 加 `ActionSpec`；UI/组件/自动化自动可用 |
| `SettingsRegistry` | `:core` + `:data` | **稳定** | 加 `SettingSpec`；设置页自动出现 |
| `SectionRegistry` | `:designsystem` | **稳定** | 加 `SectionSpec`；页面 slot 自动渲染 |
| `SceneCatalog` | `:core` | 类型化目录 | 加一个 `SceneSpec` 子类；引擎按列表跑 |
| `WidgetCatalog` | `:widget` | 类型化目录（P3） | 加一个 `WidgetSpec`；配置页自动出现 |

```kotlin
data class SectionSpec(
    val id: String,
    val slot: UiSlot,
    val order: Int,
    val maxItems: Int? = null,
    val overflow: Overflow = Overflow.COLLAPSE,
    val visibleWhen: (UiContext) -> Boolean = { true }
)
enum class UiSlot { HERO, PRIMARY, QUICK, CLIMATE, SAFETY, DETAILS, BLE_HEADER, BLE_SCENES, TRIPS, ACCOUNT, SETTINGS }
enum class Overflow { COLLAPSE, SCROLL, MORE_SHEET }

data class SettingSpec(
    val key: String,
    val group: SettingsGroup,
    val titleRes: Int,
    val type: SettingType,
    val default: Any,
    val order: Int,
    val advanced: Boolean = false,
    val visibleWhen: (VehicleCapabilities) -> Boolean = { true }
)
```

**为什么 v1 不做通用 Scene/Widget 注册表：** 避免过早抽象；Scene/Widget 的字段差异大，先类型化，等稳定后再泛化。Action/Settings/Section 是页面稳定的关键，必须先做。

### 3.6 错误模型

```kotlin
sealed class AppError(val code: String, val userMessage: String, val recovery: Recovery?) {
    data object NoKey : AppError("E_NO_KEY", "还没有可用的车钥匙", Recovery.ProvisionKey)
    data object BleOff : AppError("E_BLE_OFF", "蓝牙未打开", Recovery.OpenBluetooth)
    data object BleConnect : AppError("E_BLE_CONNECT", "连接车辆失败", Recovery.Retry)
    data object AuthFailed : AppError("E_AUTH", "钥匙认证失败", Recovery.ReProvision)
    data object SessionRevoked : AppError("E_REVOKED", "车辆拒绝了本次会话", Recovery.ReProvision)
    data object WriteFailed : AppError("E_WRITE", "指令没有发出去", Recovery.RetryOrCloud)
    data object NoAck : AppError("E_NO_ACK", "车辆未确认执行", Recovery.RetryOrCloud)
    data object CloudOffline : AppError("E_CLOUD_OFF", "云端不可用", Recovery.Retry)
    data object CloudAuth : AppError("E_CLOUD_AUTH", "云端登录失效", Recovery.Login)
    data object CloudRejected : AppError("E_CLOUD_REJECT", "车辆拒绝执行", Recovery.None)
    data object PinRequired : AppError("E_PIN", "需要控车 PIN", Recovery.EnterPin)
    data object PinLocked : AppError("E_PIN_LOCK", "PIN 尝试过多，已锁定", Recovery.None)
    data object Unsupported : AppError("E_UNSUPPORTED", "该车型不支持此功能", Recovery.None)
    data object SafetyBlocked : AppError("E_SAFETY", "当前状态禁止该动作", Recovery.None)
    data object Unknown : AppError("E_UNKNOWN", "未知错误", Recovery.Retry)
}
enum class Recovery { Retry, RetryOrCloud, OpenBluetooth, ProvisionKey, ReProvision, Login, EnterPin, None }
```

### 3.7 存储与隐私

| 数据 | 方案 | 要求 |
|---|---|---|
| 钥匙/令牌/PIN | `EncryptedSharedPreferences` + `KeyStore` | `allowBackup=false`；不可导出；QR/PIN 页 `FLAG_SECURE` |
| 设置/场景 | `DataStore<Preferences>` + JSON | 可迁移；导出默认脱敏 |
| 车况缓存 | 内存 + 最近一份 JSON | 启动先显示缓存并标 stale |
| 行程 | Room + SQLCipher（或字段加密） | 保留期限；可清空 |
| 指令日志 | Room 环形 2000 条 | allowlist 字段；不存原始帧/VIN/车牌 |
| 诊断包 | FileProvider | 预览 + 限期删除；默认脱敏 |

**迁移：** 每个 schema 有 version；升级写 `Migration`；禁止静默删除旧 key。

### 3.8 线程与生命周期

- BLE/Cloud 全部 `suspend` + `Dispatchers.IO`；UI 只收集 `StateFlow`。
- `GuardService` 持有 `AutomationEngine`；与 Activity 解耦；UI 退出不影响判定。
- `BleCoordinator` 内部单线程队列；同一动作串行，不同动作受全局冷却。
- 所有定时任务 `CoroutineScope + SupervisorJob`；服务停止时取消。
- 首帧只读缓存；BLE 扫描/云刷新延迟到首帧后 300ms。
- `VehicleSnapshot` 全量更新会重组；UI 用 `derivedStateOf`/字段选择器，避免整页重组。

---

## 4. UI 架构（v1.1）

### 4.1 信息架构

```
AppShell
├─ 车辆 Home        # Hero + 一个主操作 + 6 个常用 + 空调；详情二级
├─ 蓝牙 BLE         # 连接/存在感 + 走近 / 离开 / 暂停 + 高级 sheet
├─ 行程 Trips       # 今日/历史；能耗二级
├─ 账户 Account     # 钥匙状态 + 登录入口；日志移到设置
└─ 设置 Settings（push） # 健康检查 + 日常/自动化/排障/关于 + 高级搜索
   ├─ 首次向导 Onboarding（5 步，P1）
   ├─ 扫码授权 QR Flow（3 步）
   ├─ 信号诊断 Signal Diagnosis（波形/阈值/停止原因）
   └─ 高级参数 Advanced（搜索 + 默认折叠）
```

**词汇统一：** 4 个 tab 叫「车辆 / 蓝牙 / 行程 / 账户」；设置是 push 页面；「高级」是 sheet，不是第 5 个 tab；不再混用「走近/进入」「抑制/暂停」。

### 4.2 AppShell

- 单 Activity；`Scaffold` + `NavigationBar`（4 tab）+ `TopAppBar`（车名、通道/新鲜度、设置）。
- 顶部状态条只在异常/过期/离线时出现；不常驻。
- 设置、详情、信号诊断、高级参数都是 push/sheet；有返回栈与状态恢复。
- 所有页面支持 `WindowInsets`、深浅色、200% 字体、横屏基础适配、TalkBack。

### 4.3 页面骨架（SectionRegistry）

| 页面 | 固定 slot | 新增功能放哪 | 首屏预算 |
|---|---|---|---|
| 车辆 | `HERO` → `PRIMARY` → `QUICK` → `CLIMATE`；`SAFETY` 只在异常时出现 | 新动作进 `ActionCatalog`；新卡片进 `SectionRegistry`，按 order 插入 | ≤ 2.5 屏；详情二级 |
| 蓝牙 | `BLE_HEADER` → `PRESENCE` → `BLE_SCENES`（走近/离开/暂停）；高级 sheet | 新场景进 `SceneCatalog`；新参数进 `SettingsRegistry` | ≤ 2 屏/标签 |
| 行程 | `TRIPS_SUMMARY` → `TRIPS_LIST`；能耗二级 | 新统计进 `SectionRegistry`；新图表进能耗页 | ≤ 2 屏 |
| 账户 | `ACCOUNT_KEY` → `ACCOUNT_LOGIN` | 新账号能力加 section | ≤ 1.5 屏 |
| 设置 | `SETTINGS_HEALTH` → `SETTINGS_GROUPS` → `SETTINGS_ABOUT` | 新设置进 `SettingsRegistry`；高级默认折叠 | ≤ 2 屏 |

```kotlin
data class HomeUiState(
    val loading: Boolean,
    val snapshot: VehicleSnapshot,
    val capabilities: VehicleCapabilities,
    val channel: Channel,
    val primary: ActionSpec?,
    val quick: List<ActionSpec>,
    val operations: Map<ActionId, ActionUiState>,
    val banner: UiBanner?
)
sealed interface HomeAction {
    data class Run(val id: ActionId, val args: CommandArgs = CommandArgs.None) : HomeAction
    data object Refresh : HomeAction
    data object OpenDetails : HomeAction
}
```

**规则：** 页面只接收 `UiState` + `onAction`；不直接拿 Repository；`PrimaryActionResolver` 按锁态/电源/挡位/充电/能力推导唯一主操作。

### 4.4 设计系统（Roadbook · 自有视觉）

**视觉方向：** 暖纸底 + 石墨字 + **路线蓝**强调；红色只留给危险/告警。这样既保留「仪表/路书」的秩序感，又不会和目标 App 的红黑国风撞脸。

| Token | 浅色 | 深色 |
|---|---|---|
| `bg` | `#F6F4EE` | `#0E1116` |
| `surface` | `#FFFFFF` | `#161B22` |
| `surfaceAlt` | `#FBF9F3` | `#1B222C` |
| `text` | `#15181D` | `#F3F5F8` |
| `textMuted` | `#68707C` | `#9AA6B2` |
| `accent` | `#1D4ED8` | `#60A5FA` |
| `accentSoft` | `#E8EFFD` | `#12233F` |
| `danger` | `#B91C1C` | `#F87171` |
| `success` | `#0F766E` | `#5EEAD4` |
| `warning` | `#B45309` | `#FBBF24` |
| `line` | `#E3DED3` | `#2A3340` |

- 字体：中文 `Noto Sans SC / PingFang SC / Microsoft YaHei`；数字用 `tabular-nums`；`Display 32/600` 在 200% 字体下降级为 `28/600`。
- 间距 4/8/12/16/24/32；圆角 12/16/24；触控目标 `minHeight=48dp`，不写死高度。
- 动效 150/250ms；支持「减少动态效果」。
- 对比度：正文 ≥4.5:1，caption ≥4.6:1；颜色不是唯一区分（配图标/文字）。
- 全量覆盖 Material3 颜色，禁 `dynamicColor`；避免 M3 默认紫/灰漏进来。

> 完整 token 见 `design/tokens.json`；组件不得写死颜色/字号。

### 4.5 组件清单（v1.1）

基础：`AppBar`、`SectionHeader`、`StatusPill`、`ValueTile`、`QuickActionGrid`、`SwitchRow`、`SliderRow`、`SegmentedControl`、`BottomSheet`、`StepIndicator`、`EmptyState`、`ErrorBanner`。

新增（评审要求）：`PrimaryActionCard`、`ResultRibbon`、`ConfirmDialog`、`Skeleton`、`SceneRow`、`AlarmBanner`、`Waveform`、`WidgetCard`（P3）。

每个组件必须有 `default / compact / disabled / loading / error / selected / stale` 变体（按适用）；feature 不得手写「差不多的卡片」。

### 4.6 状态矩阵（含动作级）

| 状态 | 车辆 | 蓝牙 | 行程 | 账户 | 设置 |
|---|---|---|---|---|---|
| Loading | Hero 骨架 | 连接骨架 | 列表骨架 | 钥匙骨架 | 健康骨架 |
| Empty | 去绑定 | 去授权 | 暂无行程 | 扫码授权 | 默认项 |
| Error | 错误条 + 重试 | 连接失败 + 原因 | 加载失败 | 登录失败 | 红灯 + 修复 |
| Stale | 按 section 显示 X 分钟前 | 信号过期 | 数据过期 | 令牌将过期 | 配置未保存 |
| Offline | 云端离线/蓝牙可用 | 蓝牙关闭 | 云端不可用 | 云端不可用 | 网络提示 |
| NoPermission | 权限卡 | 蓝牙/定位 | — | 通知 | 逐项跳转 |
| NoKey | 引导授权 | 引导授权 | — | 主行动 | 钥匙状态 |
| Unsupported | 隐藏按钮 | 隐藏场景 | 隐藏能耗 | 隐藏入口 | 说明 |
| Driving | 主操作只读/受限 | 自动场景只读 | — | — | — |

**动作级状态：** `IDLE / QUEUED / SENDING / ACKED / CONFIRMED / FAILED / UNKNOWN`。结果条必须区分「已发送未确认」与「已确认」；锁/窗/尾门只有 `CONFIRMED` 才能显示「已锁车/已关窗」。

### 4.7 三个签名交互（让产品像自己）

1. **仪表 Hero：** 不是一张大图 + 一堆数字，而是「车态仪表」：SOC/续航为视觉中心，锁/窗/充电为四个短胶囊；背景用自绘道路网格，不用目标 App 的国风图。
2. **结果带（ResultRibbon）：** 每次动作后在顶部出现 3 秒：「已确认 · 蓝牙 · 0.8s」或「已发送未确认 · 点击复核」；这是目标 App 没有统一做好的地方。
3. **信号诊断（Signal Diagnosis）：** 波形不是常驻主界面，而是一个可解释的诊断 sheet：当前阈值、最后判定、停止原因、一次「模拟走近」；普通用户不需要看到 43 个参数。

### 4.8 「同构不复刻」的验收口径

- **同构单位 = 任务 + 词汇 + 操作路径**：例如「从首页 1 次点击解锁」「从蓝牙页 2 次点击开启走近解锁」。
- **不同构 = 页面顺序/卡片清单/像素布局**：不要求一一对应；以任务完成效率为准。
- 不做像素级复制；不复制 CSS/HTML/图片/图标/文案；所有资产来自 `design/` 或开源图标库（附 license）。
- 用 `docs/UX-PARITY.md` 记录 10 个关键任务的双端路径与步骤数，作为验收依据。

---

## 5. 多 Agent 协作协议（v1.1）

### 5.1 角色与并发

| 角色 | 数量/能力 | 负责 | 不负责 |
|---|---|---|---|
| AStudio | 1 | 架构、契约、共享文件、集成、门禁、验收 | 不逐行写业务 UI |
| Spark x2.6 | 总量 20，**峰值 5–6 同时活跃** | 模块实现、测试、脚本、数据层 | 不改契约/共享文件；不做视觉判断 |
| GLM 5.3 Flash | 5，集成后启用 | 截图走查、tokens/布局/对比度 | 不改布局；不合并 |
| 你 | 1 | 产品取舍、真车、扫码授权、签字 | 不参与日常合并 |

**为什么峰值 5–6：** 瓶颈是 AStudio 的合并/构建/测试吞吐，不是生成速度。20 个同时交 PR 会在单个合并窗口里排队，且契约冲突概率指数上升。20 个 Agent 分 4 批使用，不是同时开 20 个。

### 5.2 Git 与共享目录

- 唯一仓库：`C:\dev\byd-control-v1`（Desktop 路径是指向它的 junction）；`main` 受保护，只接受 AStudio 的 squash merge。构建/测试必须走 ASCII 路径，避免 Windows 中文路径导致单测 worker `ClassNotFoundException`。
- 分支：`feat/TASK-###`、`fix/TASK-###`；一个任务一个 worktree：
  ```powershell
  git worktree add ..\wt\TASK-012 -b feat/TASK-012
  ```
- **集成分支：** `integration/night-1`。feature 先合到 integration，跑构建 + 截图 + GLM 走查；P0/P1 修完才合 main。
- `CODEOWNERS` + 文件 glob 精确 ownership；共享文件（根 build、settings、manifest、strings、导航、tokens、组件索引）AStudio 独占。
- Agent 不得改未拥有文件、不得大范围格式化、不得新增依赖（需 AStudio 批准）。

### 5.3 任务包（每个 Agent 只拿一个）

```markdown
# TASK-### · <标题>

## Goal
## Read first
## Contract pack（只读）
- core/model/...（冻结）
- core/domain/...（冻结）
- UiState / 导航 / DI / registry schema / fake 语义

## Owned files（精确 glob）
## Do not touch
## Tests first
- 先写失败测试：...
## Acceptance
- 构建/测试/截图/时延阈值
## Open questions
- 不确定就停，写这里；禁止编造字段/端点/文案
```

**防幻觉规则：**
- 不得编造 BLE 字段、云端端点、状态码、文案；不确定写 `Open questions` 并停。
- 每个任务先列失败测试，再写实现；domain 策略分支覆盖 ≥80%。
- 静态检查禁止：UI→protocol 直接依赖、硬编码颜色/字号、重复组件、未注册动作。

### 5.4 合并门禁

**任务级：**
1. 模块编译 + 模块单测 + lint。
2. 契约未变（或 ADR 已批准）。
3. handoff 完整；UI 任务有浅/深色截图。

**批次级（合 main 前）：**
1. `./gradlew :app:assembleDebug`。
2. `./gradlew test`。
3. `./gradlew lintDebug`。
4. `scripts/verify.ps1`（含 TODO/禁用依赖检查）。
5. UI：integration 分支截图 → GLM 走查 → P0/P1 清零。
6. 安全任务：故障矩阵 + 真车记录。

**红灯：** 回退该合并，任务回 owner；不允许「先合再修」。

### 5.5 节奏（60–75 分钟开发，15–20 分钟合并）

```
:00–:60/75  Agent 并行开发（各自 worktree）
:60–:75     冻结：提交、rebase、写 handoff
:75–:95     AStudio 按依赖顺序合并到 integration + 跑门禁
:95–:105    红灯修复 / 下一批派发
```

不再用 30 分钟窗口；30 分钟只适合小修。

### 5.6 冲突预防

- 文件 glob + CODEOWNERS；共享文件锁；契约冻结。
- 接口先行：`core` 契约 + fake 先合，feature 才能并行。
- 每批只开 5–6 个 Agent；同模块最多 1 个。
- 测试工具/verify 脚本在 B1 就位，不等到最后。
- 每日一次架构对齐：检查是否绕过 Router/Repository、是否新增未注册动作。

---

## 6. 第一晚执行计划（v1.1 现实版）

> 目标不是「全功能」，而是「可运行骨架 + 契约 + UI + fake 闭环」。真车第二晚。

### 6.1 只保 6 件事

1. **工程 + CI**：14 个模块、Gradle、git init、`assembleDebug` 绿。
2. **契约 + fake + 注册表种子**：model/domain/接口、fake BLE/Cloud、Action/Settings/Section 种子。
3. **Router + Repository + 单测**：策略矩阵、字段合并、幂等/确认。
4. **tokens + 8 个基础组件**：深浅色、四态。
5. **Shell + 5 页浅骨架**：Home 四态、BLE 3 tab、Account/Settings/Trips 壳。
6. **APK + 双主题截图 + GLM 走查 + handoff**。

**砍掉/后移：** 首次向导完整流程、Widget、诊断导出、Room 迁移、全组件库、真车 BLE/钥匙/云。

### 6.2 批次表

| 批次 | 时间 | 人 | 内容 | 合并点 |
|---|---|---|---|---|
| B0 | 20:00–20:45 | 1 Spark + AStudio | scaffold 14 模块、git init、CI、契约骨架 | 20:45 |
| B1 | 20:45–22:00 | 3–4 Spark | contract pack（model/domain）、tokens/theme、testing+verify、fake | 22:00 |
| B2 | 22:00–23:15 | 6 Spark | Router+Repo、Action/Settings/Section 种子、组件 A/B、Shell+DI | 23:15 |
| B3 | 23:15–00:30 | 5 Spark | Home、BLE、Account、Settings、Trips 浅骨架 | 00:30 → integration |
| B4 | 00:30–01:15 | 3 GLM + 1 Spark | 截图走查（Home+BLE / Account+Settings / Trips），修 P0/P1 | 01:15 |
| B5 | 01:15–02:00 | 2 Spark + AStudio | 修复、构建 APK、handoff | 02:00；02:15 签字 |

### 6.3 第一晚验收

- `assembleDebug` 成功；安装后 4 tab + 设置可开。
- Home 四态、BLE 3 tab、Account/Settings/Trips 壳可见。
- `CommandRouter` 策略矩阵单测、`VehicleRepository` 字段合并单测全绿。
- 深浅色截图各一套；GLM 无 P0/P1。
- handoff 完整；任务板状态准确。

---

## 7. 后续迭代

| 阶段 | 目标 | 关键交付 | 验收 |
|---|---|---|---|
| P1（第 2 晚） | 真车闭环 | BLE 适配器/认证、钥匙扫码、云登录、车况映射、手动控车、钥匙生命周期、安全联锁 | 20/20 认证；解锁 p95 ≤3s 有确认；移除后回读为空 |
| P2（第 3 晚） | 自动化（不含自动上电） | Presence、走近/离开、锁车链、停采、备车、通知 | 100 次走近无误开；50 次离开无误锁；行车中零自动 |
| P3（第 4 晚） | 完整产品 | 组件、行程/能耗、信标、高级设置、视觉打磨 | 组件可用；行程准确；无崩溃 |
| P4（第 5 晚） | 硬化/发布 | 性能、安全、分发门禁、release APK | 启动 <1.5s；日耗电 <3%；安全 5 条全过 |

**自动上电：** v1 不做；P4 安全验证后作为 v1.1 可选项，默认关，必须满足 fresh<2s、P 挡、speed=0、非充电、门窗明确；unknown 一律 block。

---

## 8. 安全门禁（v1.1 新增）

### 8.1 五条硬门禁

1. **秘密零泄漏：** 静态扫描 + 日志/备份/诊断/抓包无 key/token/PIN/QR/VIN 明文；移除后回读为空。
2. **自动动作默认全关，v1 无自动上电；** 联锁单测覆盖 stale/unknown/充电/D 挡/车内有人/RSSI 抖动/静止手机；unknown 必 block。
3. **故障矩阵：** BLE 断/认证失败/超时/无 ACK/云拒绝/未知态都有安全态 + 告警；锁失败必告警；无盲重试。
4. **攻击面：** v1 无 AccessibilityService；`exported` 仅必需；widget/通知不能绕过确认；release 禁 backup/debuggable。
5. **分发签字：** 自用/内测/公开三级；公开版需隐私政策、权限清单、免责声明、许可证/OEM/法律意见、更新签名；真车记录留档。

### 8.2 钥匙生命周期

- QR：短 TTL、一次性、绑定 VIN；不截图/不进相册；QR/PIN 页 `FLAG_SECURE`。
- 存储：KeyStore + `EncryptedSharedPreferences`；`allowBackup=false`；不可导出。
- 轮换：token 过期前刷新；失败进 `CloudAuth`，不静默。
- 移除：OEM/车机吊销 → 本地擦除 → 回读为空；三步都成功才算移除。
- 换机/丢机：提供「重新授权」与「撤销旧钥匙」；不允许复制 key 文件。

### 8.3 动作联锁（v1.1）

| 动作 | 允许条件 | 禁止条件 |
|---|---|---|
| 走近解锁 | 默认关；接近趋势（非静止）；fresh<2s；车门明确 | 行车（speed>5 或 D/R）、充电中、临停、抑制、unknown |
| 离开锁车 | 手机在外、车内无人、门全关、熄火/挡位明确 | 车内有人、门未关、unknown、充电枪插入 |
| 上电 | **v1 不做**；P4 后需 P 挡/speed=0/非充电/fresh<2s | D/R、speed>5、充电、unknown |
| 关窗 | 车内无人或用户手动确认；防夹 | 行车中自动、儿童/占用未知 |
| 解锁/后备箱 | 手动动作；高风险二次确认 | 行车中自动；锁屏通知直接执行 |

**抑制只作用于解锁，绝不禁锁车；** WiFi 停采需 SSID+BSSID+时间窗+上限。

---

## 9. 风险与边界

| 风险 | 影响 | 对策 |
|---|---|---|
| 契约未冻结 | 20 Agent 各自补类型，最终重写核心 | B1 冻结 contract pack；ADR 才能改 |
| 并发超过合并吞吐 | PR 排队、冲突、构建红 | 峰值 5–6；60–75 分钟窗口；integration 分支 |
| UI 走查循环 | 合并后才发现问题，返工 | integration 分支先截图走查，再合 main |
| 单车/单地区验证 | 误以为「全车型可用」 | 能力三态 + 车型/年款矩阵；unknown 隐藏 |
| 自动动作误触发 | 安全/法律风险 | v1 无自动上电；默认关；联锁；告警；物理钥匙 |
| 复制目标资产 | 版权/品牌风险 | 任务/词汇同构；资产自研；license 审计 |
| 服务端/固件变化 | 功能失效 | BLE 本地优先；错误可解释；快速降级 |

**结论：** v1.1 把「能并行开发」改成「先契约、后并行」，把「全功能一晚」改成「骨架一晚、真车第二晚」。架构稳了，后面才是增删。
