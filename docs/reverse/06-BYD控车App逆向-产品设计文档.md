# BYD 控车（com.qinl.car.pub）逆向分析 · 产品设计文档

> 版本：v3.26.105（versionCode 1056）　分析日期：2026-11-30
> 样本来源：真机 adb（vivo）拉取 `base.apk`（14.5MB）
> 反编译：jadx 1.5.7（未加固，全部 Kotlin 源码可读）
> 用途：指导自研项目 `bydcontrol` 的方向纠偏与技术逻辑复刻
> 定位：这不是"参考一个竞品"，而是拿到了一个已跑通同一条 BYD 协议链路的完整实现。它把你们 docs/reverse 里标记"待 HCI 抓包确认"的几个盲区直接补上了。

---

## 0. 十条最重要的结论（先读这个）

1. **它同时实现了两套云通道 + 两套 BLE 协议族**。云 = 比亚迪超级 App 通道（账号登录，`dilinksuperappserver-cn.byd.auto`）+ 手表通道（扫码免账号，`dilinkwatchapp-cn.byd.auto`）。BLE = DK 新钥匙（双随机数 + AES-CMAC）+ 老钥匙（uid11 + 蓝牙密码）。四者可自由组合路由。
2. **扫码授权是产品核心**。用比亚迪官方 App 扫它生成的二维码，即拿到 DK（蓝牙钥匙）、encryToken/signToken（云凭据）、VIN —— 不需要用户输入任何账号密码。这是把"安装门槛"降到最低的关键设计。
3. **`5B B5` 帧算法被完整证实**：`K = SHA-256(DK ‖ carRnd8 ‖ appRnd8)`，`Ks=K[0:16]`、`Kc=K[16:32]`，`DATA12‖CMAC4` 与 `carRnd‖appRnd` 异或后 AES-ECB 加密，帧 = `5B B5 ‖ C16 ‖ F5 FA`。与你们 `byd_ble_reference.py` 的自检向量完全同构 —— 你们的参考实现是对的，可以放心用。
4. **GATT UUID 两套**：经典 `42594420-4155-544F-...`（含 `42590002` 发 / `42590003` 收），以及新式 `00003008-...` / 16-bit `0x3008`。广播甄别同时认 4 组 16-bit service UUID、`BYD_MANUFACTURER_ID = 13460 (0x3494)` 厂商数据、以及名称含 "BYD"/"BLE3" 三条路。
5. **0x28 / 0x32 / 0x36 状态订阅是它自己的发明**（官方 App 没有）：认证通过后用会话密钥自密封一帧"订阅指令"，车机就按 interval 连推状态帧 —— 档位、启动/熄火、车门、锁全在里面。这解决了"问 0x3D 车机不答、等推要 12.5 分钟"的痛点。**这是对你们 B4/B5 块最有价值的补充。**
6. **走近解锁/离开锁车的判定链**：500ms 采样 → 回归外推 + EMA 净化 + 野值剔除 + 单步跳变拦截 → 阈值判定（默认进 -70 / 出 -80）→ 口袋遮挡自动补偿（自学习 dB）→ 持续确认窗。判定值只用净化值，不用原始 RSSI。
7. **它把"安全"做成了多层闸**，不是一句口号：锁车前查车门/尾箱（0x23 实时帧 + 云端 brief 双源）、临时下车窗口、启动状态拦截、车内判定（信标/0x23 主驾门+刹车/挡位三路）、兜里防误锁、锁车失败复核报警 + 3 分钟布防补锁。
8. **桌面小组件是第一等公民**：4×2 / 4×3（8键）/ 4×1 / 1×1 四种规格、可自定义按键槽位与数据格、亮屏自动刷新、按键 busy 旋转动画、防误触二次点击确认。这是这个 App 的差异化主战场。
9. **保活与省电是一体两面**：前台服务 `connectedDevice` + 无障碍服务兜底 + 看门狗广播 + 开机广播 + WiFi 归家停采 + 充电停采 + 定时停采 + 息屏芯片级 offload 稀疏扫描。核心思想是"服务不死、采集可停"。
10. **它的 UI 是 WebView（assets/ui/ 本地页面）+ 137 个 `@JavascriptInterface` 桥接口**。整个 App 的界面全部在一个 612KB 的 app.js 里，原生只做协议/通道/系统层。这个架构对快速迭代极友好，值得抄。

---

## 1. 应用概况

| 项 | 值 |
|---|---|
| 包名 | `com.qinl.car.pub` |
| 显示名 | BYD 控车 |
| 版本 | 3.26.105 (1056)，minSdk 25 / targetSdk 34 |
| 大小 | 14.5MB，2 个 dex（13.7MB 源码），arm64-v8a + armeabi-v7a |
| 原生库 | `libJniBtLib.so`（680KB）、`libwbsk_crypto_tool.so`（452KB）—— 两者均从官方 App 提取，**ELF 段表同样被壳破坏**，与官方包内的副本同构 |
| 混淆 | 无（R8 关闭或未启用，类名/方法名/字符串全可读） |
| UI | WebView 渲染本地 HTML/JS（5 个页面 tab），原生通过 `WebBridge` 提供 137 个 JS 接口 |
| 图标 | 白色/霓虹/黑色三套 activity-alias 动态切换（`IconSwitcher`） |
| 权限 | BLUETOOTH_SCAN/CONNECT、ACCESS_BACKGROUND_LOCATION、FOREGROUND_SERVICE_CONNECTED_DEVICE、SCHEDULE_EXACT_ALARM、REQUEST_IGNORE_BATTERY_OPTIMIZATIONS、RECEIVE_BOOT_COMPLETED、MANAGE_EXTERNAL_STORAGE、ACTIVITY_RECOGNITION |

### 组件清单

| 组件 | 类型 | 作用 |
|---|---|---|
| `MainActivity` | Activity | WebView 容器 + 权限申请 + 电池白名单引导 |
| `KeepAliveFixActivity` | Activity（透明、noHistory） | 被杀后无障碍拉起修复入口 |
| `WidgetSettingsActivity` / `WidgetPreviewActivity` | Activity | 小组件槽位/背景/数据格配置 + 实时预览 |
| `SubTestActivity` | Activity | 车况标定/协议测试台（发原始帧、订阅状态帧、车况查询） |
| `BleScanService` | 前台服务（connectedDevice） | **核心引擎**：扫描、RSSI 判定、自动解锁/锁车、连接管理 |
| `KeepAliveA11yService` | AccessibilityService | 保活兜底（监听前台切换，必要时拉起服务） |
| `BootReceiver` / `ServiceWatchdogReceiver` / `BgRecheckReceiver` / `DailyCheckReceiver` / `CarPrepReceiver` / `ChargeReceiver` | Receiver | 开机/看门狗/后台复检/每日体检/备车闹钟/充电插拔 |
| `CarActionReceiver` | Receiver | 接收 `com.qinl.car.pub.CAR_ACTION` intent（小组件/外部触发） |
| `BleOffloadReceiver` | Receiver | 息屏芯片级稀疏扫描调度 |
| `CarWidgetProvider` / `4x3` / `4x1` / `1x1` | AppWidgetProvider | 四种规格桌面小组件 |
| `FileProvider` (diagfile) | Provider | 诊断包导出（zip） |

---

## 2. 整体架构

```
┌──────────────────────── WebView (assets/ui) ─────────────────────────┐
│  index.html + app.js (612KB) + 5 页签                                 │
│  home(车辆+控制+空调+能耗) | ble(示波器+调参) | trips(行程)           │
│  account(授权/登录) | settings(耗电/备份/保活/关于/更新)              │
└───────────────────────────────┬──────────────────────────────────────┘
                                │ WebBridge（137 个 @JavascriptInterface）
┌───────────────────────────────┴──────────────────────────────────────┐
│ 原生 Kotlin 层                                                       │
│  CarActionRunner ─ 蓝牙优先，云端兜底，双通道路由                     │
│  ├─ BLE: BleScanService(扫描+判定) → BleDirectSession(GATT+认证+发帧)│
│  │        ├─ BleAuthSession（DK新钥匙 / 老钥匙 两套握手）             │
│  │        ├─ WatchBleCrypto（5B B5 帧软件实现）                       │
│  │        └─ BtJniUtils（libJniBtLib.so 官方 JNI 优先，失败回落软件）│
│  ├─ 云: CloudRoute → BydLocal(账号通道) / WatchCloud(扫码通道)         │
│  │        └─ CloudCmdQueue（串行队列 + 风控冷却 + 重试）               │
│  ├─ 判定/安全: ProximityRssiFilter / PocketSense / CarStateGate /     │
│  │        InCarProbe / CabinPresence / LockStateMemo                  │
│  ├─ 自动化: BleRuntime(走近/离开/临时下车/纯云) / BleLinkage(锁车链)  │
│  ├─ 小组件: CarWidgetProvider + WidgetCfg（4规格×N槽位）              │
│  └─ 支撑: KeepAliveHelper / AdvancedConfig(50+参数) / AlarmCenter /   │
│           CmdLogStore / DiagExport / UpdateChecker                    │
└──────────────────────────────────────────────────────────────────────┘
```

关键设计决策（可直接借鉴）：

- **UI 与原生彻底分离**：界面改版只需改 assets，协议不动；反过来协议调试也不影响界面。对你们"正在开发、需要快速纠偏"的阶段，这个解耦极其值钱。
- **双云路由统一出口 `CloudRoute`**：`hasAccount() ? BydLocal : WatchCloud`，上层不感知。任何新功能只需实现一次，两条通道自动都有。
- **指令统一走 `CarActionRunner.execute(ctx, action, trigger, bleOnly, forceCloud, noCloudFallback)`**：一个入口管蓝牙优先级、云端兜底、执行后状态刷新、日志。你们的 CarActionRunner 应该对齐这个签名。

---

## 3. 账号与钥匙获取（两条路，都要做）

### 3.1 路线 A：扫码授权（WatchQrService，主推）

流程（用户视角零输入）：

1. App 调 `watch/watchApp/login/watchLogin/createQrCode` 生成二维码（内容前缀 `watchQRCode://yangwang=SEC_PRE`）。
2. 用户用**比亚迪官方 App** 扫码并在官方 App 里点确认。
3. App 每 2.5 秒轮询 `getQRCodeStatus`，扫到确认后调 `getToken` 拿到 `signToken` / `encryToken` / `identifier` / `appChannel`。
4. 调 `getVehicleInfo` + `getWatchBlueInfo`（多路径兜底尝试），在返回 JSON 里**深度递归搜索**字段名 `dk / bluetoothDk / watchBlueToothKey / empowerBluetoothKey` 与 `blueToothPassword / btPassword`，同时识别 `authBluetoothProtocol`（0=老钥匙，1=DK 新钥匙）。
5. 拿到 DK 后本地重建 `spVehiclieBtDKs`（`{userId, btDKeyInfoList:[{dk, keyNumber, vin}]}`，WatchChan 加密存 SharedPreferences）。
6. 钥匙类型（`keyFamily`: `dk` / `legacy`）持久化，覆盖安装不丢。

> 对你们的启示：你们当前只有"账号密码 → BydLocal"一条路。**扫码授权是必补项**——官方 App 用户不可能愿意把账号密码给一个第三方 App，但愿意扫一次码。

### 3.2 路线 B：账号密码登录（BydLocal，备援/已隐藏）

它把账号密码登录做成了**隐藏功能**（`acctLoginBox` `hidden`，代码保留）。登录报文构造：

- 内层：appVersion/appInnerVersion/deviceType/imeiMD5/osVersion/random/timeStamp…，AES-CBC-PKCS5 加密，密钥 = `md5(md5(password))`（即 `pwdLoginKey`）
- 外层：`appChannel=99`、`identifier`、`loginType=0`、`sign = sha1Mixed(按 key 排序拼接 k=v&…&password=md5(password))`、`checkcode = sha256(compactJson)`
- 端点 `/app/auth/login`，返回 `respondData` 用同一密钥解出 `token.signToken / token.encryToken / superId / superBindRelationDtoMap`
- 后续所有业务请求：内层业务 JSON → `contentKey = md5(encryToken)` 加密 → 外层带 `sign = sha1Mixed(…password = signKey = md5(signToken))`、`checkcode`

配置默认值（直接抄）：`appChannel=99, cnAppVersion=9.10.2, cnAppInnerVersion=502, targetBrand=1, vehicleBrand=1, softType=0, tboxVersion=3, isAuto=1, User-Agent=okhttp/4.12.0, sessionTtl=3600s`。

### 3.3 云端 API 端点全集

**超级 App 通道（BydCloud，base `https://dilinksuperappserver-cn.byd.auto`）**

| 端点 | 用途 |
|---|---|
| `/app/auth/login` | 账号登录 |
| `/app/auth/getAllListByUserId` | 车辆列表（解 VIN） |
| `/app/config/getLatestConfig` | 拉配置 |
| `/control/rc/getStatusNow` | 车况快照（110+ 字段） |
| `/control/rc/remoteAwakeRequest` | 远程唤醒（休眠车） |
| `/control/rc/remoteControl` | 下发控车指令（异步） |
| `/control/rc/remoteControlResult` | 轮询指令结果（300/800/1200ms 起步） |
| `/control/rc/getBookingList` / `getBookingResultList` | 预约（空调等）台账 |
| `/vehicleInfo/vehicle/vehicleRealTimeRequest` / `Result` | 实时车况（触发 + 轮询，1.5s） |
| `/vehicleInfo/vehicle/getEnergyConsumption` | 能耗统计 |
| `/control/vehicleCommon/remotePowerOff` | 整车下电 |
| `/vehicle/vehicleswitch/verifyControlPassword` | 控车 PIN 校验 |
| `/control/smartCharge/homePage` / `saveOrUpdate(3)` / `changeResult(3)` / `changeChargeStatue` | 智能充电 |
| `/discern/bluetooth/getBluetoothKeyRegisterInfo` 等 11 个 | 蓝牙钥匙注册/状态/同步/激活/MAC 绑定/标定/故障 |

**手表通道（WatchApiClient，base `https://dilinkwatchapp-cn.byd.auto/`）**

| 端点 | 用途 |
|---|---|
| `watch/watchApp/login/watchLogin/createQrCode` / `getQRCodeStatus` / `getToken` / `getVehicleInfo` / `getServerCurrentTime` | 扫码授权五件套 |
| `watch/discern/bluetooth/getWatchBlueInfo` | 拿 DK + 协议族 |
| `watch/control/rc/getStatusNow` / `remoteAwakeRequest` / `remoteControl` / `remoteControlResult` / `getBookingList` | 手表版控车（与 App 版同构） |
| `watch/vehicleInfo/vehicle/vehicleRealTimeRequest` / `Result` | 手表版实时车况 |
| `watch/control/smartCharge/*` | 手表版智能充电 |

手表通道加密（WatchCipher，与超级 App 通道不同）：

- 请求体：`encryData = AES-256-CBC(密钥=base64解码补齐32字节, IV=全零, PKCS5)`，输出 **hex 大写**
- 签名：`sign = HmacSHA256(按 key 排序 k=v&…&password=signKey, key=signKey)` hex 大写
- 登录前用 `watchImei`（自生成）做密钥；登录后用 `encryToken`（加密）/ `signToken`（签名）
- 校时：`getServerCurrentTime` → `timeBase` 偏移修正
- code 9002/9003 → 登录失效，自动标记 `loginLost`

**控车指令码表（CMDS，双通道同构）**

| 动作 | commandType | functionNo |
|---|---|---|
| lock | LOCKDOOR | 1005 |
| unlock | OPENDOOR | 1006 |
| ac_on | OPENAIR | — |
| ac_off | CLOSEAIR | 1001 |
| flash | FLASHLIGHTNOWHISTLE | 1008 |
| find | FINDCAR | 1007 |
| windows | CLOSEWINDOW | 1026 |
| air_vent（车窗透气） | DOWNWINDOW | — |
| start | RUNENGINENODRIVE | — |
| off（熄火） | VPDREMOTEPOWER | — |
| trunk_open / trunk_close | OPENTRUNK / CLOSETRUNK | — |
| booking_air | BOOKINGAIR | — |
| seat_climate | VENTILATIONHEATING | — |

额外控制字段：`source=app|watch, tboxVersion=3, asyncControl=1`；开空调带 `controlParamsMap`（acSwitch/airControl/mainSettingTemp/windLevel…JSON）；车窗透气带 `DOWNWINDOW_PARAMS`（四窗位置=5）。空调时长 timeSpan 档位：≤10min=1, ≤15=2, ≤20=3, ≤25=4, >25=5（上限 30 分钟）。

**CloudCmdQueue（云端指令队列，必须抄）**：全局 Mutex 串行；`cloud.maxWaiting`（队列上限，满了直接拒绝并提示"前面排队太多"）；`cloud.guardMs`（同动作间隔风控）；`cloud.riskCooldownMs`（收到 224 风控码后全局冷却）；可重试错误码 `{"", "2", "226", "230", "240", "242"}`。风控判定 `riskUntil: HashMap<action, timestamp>`。

---

## 4. 蓝牙控车协议（复刻细节）

### 4.1 GATT 与广播

```
服务 UUID   42594420-4155-544F-E0A9-E50E24DCCA9E   ("BYD AUTO" ASCII 嵌入)
写特征      42590002-4155-544F-...
通知特征    42590003-4155-544F-...
CCCD        00002902-...
新式服务    00003008-427D-EE7D-6974-7DC1FA381C07（16-bit: 00003008-0000-1000-8000-00805F9B34FB）
厂商 ID     13460 (0x3494)
写入        每片 20 字节
```

广播识别三路（`BydBleSignClient.looksLikeByd`）：

1. serviceUuids 含新旧 UUID 之一；
2. 厂商数据含 ID 13460；
3. 设备名含 "BYD" 或 "BLE3"。

目标车匹配：MAC 直等，**或** `mfrIdentityMac()`——当广播带 `BYD_CAR_SERVICE_UUID` 时，从厂商数据里取 4 字节 payload，拼上 company ID 低 2 字节，还原出"真身 MAC"（防随机 MAC 漂移）。这个技巧解决 BLE 地址轮换导致 MAC 匹配失效的问题，**值得进你们的 01 文档**。

### 4.2 帧格式与加密（DK 新钥匙，WatchBleCrypto）

握手时序（新钥匙）：

```
App → 车: WakeUp 帧 ×2（间隔 WAKE_TO_APPRND_MS）
App → 车: AppRnd 帧（5A A5 D6 ‖ 8B随机 ‖ keyNo ‖ FF×5 ‖ CRC8 ‖ F5 FA）
车 → App: 随机数帧（payload[3..10] = carRnd 8B）
App → 车: 认证帧（DATA12 = D8 FF×11，见下）
车 → App: 认证结果（parseAuthResultFrame == 1 通过）
App → 车: 控制帧（DATA12 = E5 cmd seqHi seqLo payload×8）
车 → App: 控制回执（回显 cmd + 结果 + 门位）
```

`5B B5` 帧构造（`build5bb5`）：

```
K    = SHA-256( DK_bytes ‖ carRnd[8] ‖ appRnd[8] )   // 32B
Ks   = K[0:16]    // AES-ECB 会话密钥
Kc   = K[16:32]   // CMAC 密钥
CMAC4= AES-CMAC(Kc, DATA12)[0:4]     // RFC4493 单块，截 4B
P16  = DATA12 ‖ CMAC4
C16  = AES-ECB-Encrypt(Ks, P16 XOR (carRnd ‖ appRnd))
帧   = 5B B5 ‖ C16(16B) ‖ F5 FA      // 共 20B
```

关键参数：keyNo 候选序列 = 存值优先 + {0,1,2,3}（最多试 5 个）；认证结果 43 (0x2B)、控车应答 36 (0x24)、车况推送 61 (0x3D)、随机数 42 (0x2A)、版本应答等码值均通过 `BtJniUtils.getBtResponseCode*()` 从 so 动态读取，**读取失败时回落硬编码**（36/61/42/43）——你们可以把这组回落值写进协议文档。

**与你们 byd_ble_reference.py 的一致性**：算法逐条相同（SHA-256 派生、Ks/Kc 切分、CMAC 截断 4 字节、随机数异或、AES-ECB、20 字节帧、F5 FA 尾）。你们的实现是对的。**差异点只有一个**：它额外支持 `payload8`（控制帧 DATA12 的 [4..11] 位可带 8 字节参数，目前全部填 FF）。

### 4.3 老钥匙路径（LegacyBleFrames）

握手：WakeUp ×2 → Version 帧 → KA 帧（parseG2/parseVerifyCode → setSocG2）→ UserId 帧（uid11 = 手机号前 11 位）→ Pwd 帧（14 字节蓝牙密码）→ `isUserInfoAuthPass == 1` 即通过。

控制帧走 `BtJniUtils.createCtrlCmdFrameWithUserInfo(cmd, uid, pwdHex)`（so 内密封）；so 失败时回落软件 `ctrlFrameCrc(cmd, seq, uid, pwd)`——帧头 `5B B5`、type 0xE5、[3]=cmd、[4..5]=seq、[6]=cmd==3?0:FF、[7..12]=FF、[13..16]=CRC32(uid+pwd) 大端、[17]=CRC8、[18..19]=F5 FA。代码里明确注释"车机实测不认此软件帧，仅保底"——**老钥匙控制帧必须过 so，软件兜底无效**。

### 4.4 状态订阅（0x28/0x23/0x32/0x36，官方没有的自创能力）

认证通过后，用**本会话密钥**密封一帧订阅指令（`WatchBleCrypto.buildDataFrame`，DATA12 = `0x2A?` 类型 + on/off + interval + type + …）发给车机，车机按 interval 持续推状态帧：

| 帧类型 | 内容 | 备注 |
|---|---|---|
| 0x23 主状态 | 档位 / 启动态 / 车门 / 刹车位 | 字段与 0x28/0x36 大量重复，默认**不订** |
| 0x28 辅助状态 A | 档位 / 启动熄火 / 车门 | 默认订 |
| 0x32 | 锁状态等 | 默认订 |
| 0x36 | 车况（CarConditionStatus） | 默认订 |

`CarConditionStatus` 字段全集（`parseCarConditionStatus` 解 0x3D/0x36）：powerGear、readyLight、carStatus、airConditionerStatus、door{LF,RF,LR,RR,Rear,FrontEngine}、doorLock{同}、doorWindowLocation{4}、doorWindowPercent{4}、sunroofLocation、sunroofPercent。

老钥匙订阅帧走 so（`createAutoStateUploadFrame / createAutoTCPStateUploadFrame`），0x32/0x36 无老钥匙版本。

**部署细节**（直接进你们的实现）：

- 车机若回一次拒绝帧 → 自动永久停订并写日志，链路不受影响
- `ble.ccrPollMs = 0`：不主动查车况，纯被动收（实测直连 6 分钟 30+ 次查询 0 次 0x3D 应答；等推送 12.5 分钟一次）
- `ble.liveWatchdog`：连上 5 秒未完成发现+认证 → 强制销毁重建，防"连上却发不出帧"整夜锁死

### 4.5 指令码（BLE 侧，so 优先 / 硬编码回落）

`BydNativeBtBridge.getCommandCodes()` 从 so 读，255 或异常 → -1（视为不支持）：

| 动作 | so 方法 | 回落值 |
|---|---|---|
| 开空调 | getCtrlTurnOnAC | — |
| 关空调 | getCtrlTurnOffAC | — |
| 锁车 | getCtrlCodeLock | 7 |
| 解锁四门 | getCtrlCodeUnlockFourDoors | 5 |
| 开电尾门 | getCtrlCodeOpenEleRearDoor | 26 |
| 关电尾门 | getCtrlCodeCloseEleRearDoor | 24 |
| 升窗 | getCtrlCodeRiseAutoWindow | — |
| 闪灯 | getCtrlCodeFlashLight | — |
| 寻车 | getCtrlCodeSearchAuto | 10 |
| 启动（不驾驶） | getCtrlCodeStartEngineNotToDrive | — |
| 熄火 | getCtrlVehicleStalling | — |

### 4.6 白盒加密 WBSK（Wbsk.kt，老钥匙密码加密用）

`libwbsk_crypto_tool.so` 的纯 Java 复刻已内置于 App（`Wbsk.java` + `WbskTables.java` + `WbskTablesData.java`，表数据 base64 硬编码 ≈ assets/byd/wbsk_tables.json 同款）：

- `parseWbcKey`：首 4 字节头之后按 `i^3` 异或去壳；mode byte 决定 128/192/256 位与轮数 `(bits>>5)+6`
- `encryptBlock/decryptBlock`：类 AES 结构（encTe0-3/decTd0-3 查表 + sbox/invSbox + initXor/roundXor/finalXor），protXor 半字节混淆
- 加解密信封：双层（inner + outer 密钥/IV 均硬编码在 WbskTablesData）

**给你们的直接收益**：`Wbsk.java` 全文 ≈ 你们的 `docs/reverse/byd_ble_reference.py` 之外的第三份独立实现，可直接 Java 化移植，或用来交叉验证你们 B3 块的 BydCrypto。

---

## 5. 走近解锁 / 离开锁车（产品灵魂）

### 5.1 信号处理链（ProximityRssiFilter）

```
raw RSSI (500ms 固定采样)
  → 线性回归预测当前时刻值（regWindow=12 点外推，补偿采集延迟）
  → 野值判定：|raw - 预测| > outlierDb(8dB) → 降 alpha 阻尼；连续 maxReject(3) 次 → 强制接受+清窗
  → 单步跳变拦截：相邻净化值差 > stepJumpDb(20dB) → 拦
  → EMA（alpha=0.2）→ 判定值（唯一用于判定的数）
  → 辅助窗口：slopeWin(32点/2s) 斜率、minWin(300s) 最小值
```

判定参数（AdvancedConfig 可调，全部有中文注释和合理范围）：

| 参数 | 默认 | 说明 |
|---|---|---|
| rssiEnter | -70 dBm | 进入阈值（波形上长按绿线拖动设定） |
| rssiExit | -80 dBm | 离开阈值（橙线） |
| prox.farConfirmMs | 5000 | 判定值持续低于离开阈值才锁车（防兜里遮挡缓降误锁）；0=单帧即锁 |
| scan.connLostLockMs | 60s | 广播失联判锁宽限 = max(本值, 新鲜期45s+半个广播周期) |
| scan.advFallbackMs | 45s | 广播样本新鲜期（覆盖车机 ~30s 一帧的广播间隔） |
| prox.emaAlpha / regWindow / outlierDb / stepJumpDb / maxReject | 0.2 / 12 / 8 / 20 / 3 | 滤波链 |

### 5.2 口袋遮挡补偿（PocketSense）

- 判据：息屏 + 距离传感器被遮（COVER_RATIO=0.6 光照 + 距离）
- 效果：进入/离开阈值**一起下移** `offsetDb`，掏出立刻还原；仅解锁方向补偿（锁车不补偿）
- `pocket.offsetDb=0` → 自动学习：翻转前后各 3 秒中位数差，差值 3~25dB 才接受，`新学习值 = 0.7×旧 + 0.3×本次`；上限 `pocket.maxOffsetDb=8`
- `pocket.guardMs=3000`：翻转瞬间双方向都不判 + 重建净化窗

### 5.3 自动动作的安全闸（BleScanService.autoActionInner）

按顺序逐道检查，任何一道命中即取消并写日志：

1. **服务重建静默期**（rebuildSilentUntil 剩余时间）
2. 自动解锁前：车已是解锁态（LockStateMemo 180s 记忆 + 最近锁/解锁成功时间比对）→ 跳过（避免多余动作 + 避免带出"拉门上电"布防）
3. **车内判定命中**（InCarProbe.suppressUnlockNow / suppressLockNow）→ 跳过
4. 自动锁车前：**引擎运行中**（engineGuardLock 开 + engineRunningNow）→ 拦（除非锁车链里勾了熄火，放行由联动链先熄火）
5. **CarStateGate.gate("lock")**：后备箱开启中 → Block；车门未关好（doorOpenFreshN>0）→ Block（若云端 brief 更新鲜且显示已关 → 放行）
6. 锁车被门态拦下 → `AlarmCenter.raise(lock_blocked)` 报警 + **布防 3 分钟**（关好门后自动补锁一次）
7. 自动锁车失败 → 复核 → `lock_failed` 报警
8. `AUTO_LOCK_MIN_GAP_MS=20s / AUTO_UNLOCK_MIN_GAP_MS=30s / AUTO_UNLOCK_AFTER_LOCK_MS=20s` 防抖

### 5.4 车内判定（InCarProbe + CabinPresence + 信标）

优先级：`信标 verdict → 蓝牙车况（0x23/0x32/0x36）→ 未知`，**不用云端**。

- 0x23 路径（recordCabin23）：主驾门开 + 刹车踩下 → 车内；已锁车 + 已熄火 + 门全关 → 车外；主驾门关好 N 秒且期间没踩刹车 → 车外（doorEdge + outWaitMs 延迟确认）
- 信标路径：用户给车里放一个 BLE 信标（如旧手机/ntag），配 MAC+角色（in=车内抑制 / out=车外命中 / boost=车外增强）；`BCN_OUT_BASE_RSSI=-75 / BCN_OUT_FRESH_MS=8s`，均值窗口 2s
- 信标拦截开关 `qCabinGuard`：开=信标判在车内就拦自动解锁/锁车；关=只显示不拦
- **临时下车（TEMP_AWAY）**：手动开启，最长 60 分钟（TEMP_AWAY_MAX_MS），期间拦自动锁车与采集；自动解锁命中/通知栏"结束"可提前取消；判熄火只采信 15 秒内车况（tempparkEngineFreshMs），过期不豁免

### 5.5 停采（AutoPause / BgScene）

| 条件 | 参数 |
|---|---|
| 连上指定 WiFi 且信号 ≥ -70（bgstop.wifiRssi，迟滞 -5dB 恢复） | 归家停采 |
| 插充电器 | 充电停采（可关 swChargePause） |
| 定时窗口（bgSched，多段 HH:mm-HH:mm） | 定时停采 |
| 手动停采（btnBleDisc） | 手动 |
| 熄屏 + 未连直连 + 15s 无广播 → LOW_POWER 芯片 offload 稀疏扫描 | ble.offloadSample |

停采后服务常驻、条件解除 1~3 秒恢复（不冷启动）。**"持续采集最费电，停采最省电"**是它的省电哲学。

---

## 6. 界面设计（5 页签 + 组件）

### 6.1 页面结构

| 页 | 内容 |
|---|---|
| home | 车辆 hero 卡（背景图可自定义、双主题双图、4 状态胶囊：云在线/已锁车/已启动/车窗）+ 指标格（电量/纯电续航/油量/燃油续航）+ 空调实时行 + **5×2 控制按钮** + 远程空调卡（温度 17-33、时长 10-30min、风量 1-7、循环、预约、备车入口）+ 车况详情卡 + 能耗卡 |
| ble | **蓝牙示波器**（canvas 波形：采样点+判定曲线+进/出阈值线可长按拖动、15s~10min 缩放、历史拖动）+ 实时三格（连接/信号/判定）+ 6 标签页：波形/走近/离开/抑制/临停/信标 |
| trips | 4 统计卡（总里程/混动里程/纯电里程/平均能耗）+ 行程列表（上电→熄火一条，km=里程差，断联不产生条目，`engine_on` 判不出就不记——不编数据） |
| account | 扫码授权（主）+ 隐藏的账号密码登录（备援）+ 钥匙类型显示 + 纯云端开关 + 操作日志 |
| settings | 耗电分析（第一张卡：采集状态/后台时长/今日被清理/电池白名单/省电模式/服务启动）+ 配置备份（Download 落盘，卸载重装自动恢复）+ 后台保活（各厂商分品牌引导文案）+ 关于/更新/诊断导出/图标切换 |

### 6.2 控制动作全集（data-act）

`unlock / lock / windows / trunk_open / trunk_close / flash / find / start / off / air_vent / ac_on / ac_off` + 智能按钮（smart_lock/smart_ac/smart_trunk/smart_start/smart_window）+ 开关类（near_unlock / far_lock / temp_away / door_start / bg_toggle / charge_pause / sup_lock）+ `prep_now`（一键备车）。

危险动作（熄火/开后备箱/升窗/启动）确认卡转红；防误触总开关默认**关**（点一下直接执行）；小组件/通知栏按钮不弹确认。

### 6.3 桌面小组件（差异化核心）

| 规格 | 内容 |
|---|---|
| 4×2 | 状态格（电量/续航等可配）+ 4 键 |
| 4×3 | 8 键（SLOTS_DEF8: smart_lock, smart_trunk, smart_ac, smart_window, find, smart_start, bg_toggle, near） |
| 4×1 | 纯按钮行 |
| 1×1 | 单键 |

- 按键目录 CATALOG 23 项（见 WidgetCfg），Kind 分 SMART_*/FIXED/TOGGLE
- 数据格目录：电量/纯电续航/油量/燃油续航/总里程/能耗/车内温度/冷却液/能耗（智能·充电态切换）
- 主题：auto/dark/light + classic/neon 双风格 + 自定义背景图 + 透明度
- 交互：点击 → busy 旋转动画（spin 帧动画）→ CarActionRunner → 3 秒后刷新状态（REFRESH_AFTER_CMD_MS，共 2 轮）；SCREEN_ON/OFF 动态注册刷新；防误触 = 同一键 3 秒内点两次才执行（pendingSlot）
- 按钮音效：内置 80 个（经典/搞怪/科技/自然四类）/ 自定义音频 / 默认"叮"；每动作独立音量；锁车报警铃声独立配置

### 6.4 WebBridge 接口面（137 个，按域分组）

| 域 | 代表接口 |
|---|---|
| 通道/状态 | status, statusFresh, statusResume, energy, bleState, cloudLoginState, incarStatus, runtimeState, pocketState, bgStopStat, alarmState, keepAliveReport |
| 控车 | cmd(action, argsJson), bleLock, bleUnlock, chargePause, seatVerify, prepNow 系列, chargeBookingSet/Get |
| 配置 | config, saveConfig, advParams, advSet, setRssiEnter/Exit, setAirPreset, setCabinGuard, setEngineGuard, setAutoNear/Far, setWifiRelock, setPureCloud, setDoorStartCmd/Source, setLockSteps/Order/Gap, setFastConnect, setLowScan, setLegacyPhone, setTempAwayNotify, …（30+ setter） |
| 钥匙/授权 | loginFlow, watchQrStart, watchQrCancel, watchKeyRefresh, removeBtAuth, watchHasSession, legacyPrepare, ownerPhonePending |
| 数据 | tripStore, tripStorePut, cmdLog, cmdLogClear, docs, refreshDocs, scopeHistory, scopeHistorySince |
| 车内/信标 | incarScan, incarPick, bcnReadName, incarCfg |
| 系统/权限 | permState, requestPerm, requestBlePerm, requestBattery, notifDiag, openNotifChannel, openA11y, openAutoStart, openKeepAliveFix, openSubTest, haptic |
| UI 支撑 | copyText, pickImage, saveAssetImage, iconList/iconPick/iconSet/iconPin, setBars, sysDark, playBtnSound, playBuiltinSound, playDefaultSound, setBtnSoundVol, sndLoad/sndStore/delBtnSound, pickSound |
| 诊断 | exportDiag(scopePng, scopeMeta, issueTitle, issueDesc), takeLocalRestore, putLsSnapshot, simSet/simReset/simLogTail/simCondition（模拟注入） |
| 更新 | checkUpdateNow, openUpdateUrl, ignoreUpdate |
| 配置备份 | confAllFiles, confBackupNow, confRestoreNow, confBakState, openConfAllFiles |

推送回调（原生 → JS `window.Q.*`）：`onCmdAccepted`（<100ms 受理回执）、`onCmd`（结果）、`onAlarm`（报警条）、`onDiag`、`onEnergy`、`onAdvParams`、`onLegacyPhoneNeed`、`pushBriefFromBle`、`pushAlarm`。

**交互细节**（每个都值得抄）：

- 按钮点击 → 原生 100ms 内回 `onCmdAccepted`（用户立刻知道"按到了"）→ 完成后 `onCmd` 清 busy；兜底 50 秒自愈（≥蓝牙链路最长超时 45s+余量，防止回调丢失按钮永久 busy）
- 返回键层级处理全在 JS（`backLayer`）：确认框 → 弹层 → 设置页 → 非首页回首页 → 交原生退后台
- 主题第一帧定色（head 内联脚本先于 CSS 渲染读 localStorage，防"先黑后白"闪烁）
- 剪贴板走原生 `copyText`（file:// 非 secure context，`navigator.clipboard` 会 reject）

---

## 7. 对 bydcontrol 的纠偏建议（按优先级）

### P0 —— 方向性纠偏

| # | 建议 | 依据 |
|---|---|---|
| 1 | **补扫码授权通道（WatchQrService 复刻）**。现在只有账号密码一条路，用户不可能把官方账号给第三方 App。扫码 = 零输入拿 DK + 云凭据。 | §3.1 |
| 2 | **把"云端指令队列 + 风控冷却"作为独立组件**（CloudCmdQueue），而不是散在各 action 里。串行 + maxWaiting + guardMs + 224 风控冷却 + 可重试码表。 | §3.3 |
| 3 | **状态订阅帧（0x28/0x32/0x36）进 B4/B5 范围**。纯被动收 0x3D 要 12.5 分钟一帧，档位/熄火/门态全靠订阅帧实时化。这是自动锁车安全闸的数据基础。 | §4.4 |
| 4 | **RSSI 判定链照抄 5.1 的六层结构**（回归外推→野值→跳变→EMA→阈值→确认窗），判定只认净化值。当前自研版（04 文档 R1-R9）没有这套，兜里遮挡/反射/邻车干扰都顶不住。 | §5.1 |

### P1 —— 架构补强

| # | 建议 |
|---|---|
| 5 | 指令入口统一签名 `execute(ctx, action, trigger, bleOnly, forceCloud, noCloudFallback)`，蓝牙优先 + 云端兜底 + 执行后状态刷新三件事在一个地方 |
| 6 | 双云路由统一 `CloudRoute` 出口；新功能写一次两条通道自动生效 |
| 7 | 老钥匙控制帧**必须过 libJniBtLib.so**（软件 CRC32 帧车机实测不认）；把 so 加载失败时的回落策略做成显式日志，不要静默 |
| 8 | 广播识别加 `mfrIdentityMac`（厂商数据还原真身 MAC），解决 MAC 轮换 |
| 9 | 安全闸独立成 `CarStateGate`（车门/尾箱/引擎/车内四类 Block + 原因文案），而不是 if 散落 |
| 10 | 小组件做成第一等公民：4 规格 + 槽位可配 + busy 动画 + 双击防误触 + 亮屏刷新 |

### P2 —— 产品体验

| # | 建议 |
|---|---|
| 11 | 口袋遮挡自动学习（0.7/0.3 融合，3~25dB 合理窗，仅解锁方向补偿） |
| 12 | 临时下车（60 分钟窗、15 秒熄火判据、通知栏可结束） |
| 13 | 锁车被拦 → 报警 + 3 分钟布防补锁 |
| 14 | 行程记录"不编数据"原则：engine_on 判不出就不记，断联不凑条目 |
| 15 | 蓝牙示波器（阈值线长按拖动设定、采样点+判定曲线分层） |
| 16 | 耗电分析卡（后台时长/被清理次数/电池白名单/服务启动原因，全用真实事实，不估占比） |
| 17 | 配置备份落 Download + 卸载重装自动恢复 |
| 18 | 50+ 高级参数全部带中文说明 + 合理范围 + 默认值（AdvancedConfig 的 Param 结构） |

### P3 —— 协议文档补遗（给 docs/reverse 的增量）

| 补充项 | 内容 |
|---|---|
| 02-蓝牙控车协议.md | keyNo 候选序列（存值 + 0/1/2/3，最多 5 个）；响应码回落值（36/61/42/43）；payload8 概念；mfrIdentityMac 还原法 |
| 01-蓝牙连接与信号.md | 新式服务 UUID `00003008-...`；厂商 ID 13460；BYD/BLE3 名称匹配；连接优先 CONNECTION_PRIORITY_HIGH 后降 BALANCED |
| 新增 | 状态订阅帧（0x28/0x23/0x32/0x36）帧格式与 DATA12 布局 |
| 新增 | 手表通道加密（AES-256-CBC hex + HMAC-SHA256 签名，密钥=token） |
| 新增 | WatchBleCrypto 完整算法（Java 版参考，与 byd_ble_reference.py 双向印证） |
| 新增 | Wbsk 纯 Java 复刻（表数据 + parseWbcKey + 加解密块） |

---

## 8. 与官方 App / 自研版的三方对照

| 能力 | 官方 App (9.18.1) | BYD 控车 (3.26.105) | bydcontrol 现状 |
|---|---|---|---|
| 云通道 | 超级 App（加固不可见） | 超级 App + 手表双通道 | 仅超级 App |
| 账号获取 | 账号密码 / 手机验证码 | 扫码（主）+ 账号（隐藏备援） | 账号密码 |
| BLE 协议族 | DK 新 + 老 + ICCE + NFC + OBD | DK 新 + 老 | DK 新（进行中） |
| 帧算法 | so 内（不可读） | 软件完整实现 + so 双轨 | 软件参考实现 ✓ 算法一致 |
| 车况实时 | 0x3D 被动推 + 云端 | 0x3D + **自创订阅帧** | 0x3D（待补订阅） |
| 走近解锁 | RSSI 区域（官方接口） | 六层净化链 + 口袋学习 + 安全闸 | 未实现 |
| 桌面小组件 | 无 | 4 规格 + 23 按键目录 | 无 |
| 后台保活 | 系统 App 天然保活 | 前台服务 + A11y + 看门狗 + 停采策略 | 无 |
| UI | Flutter | WebView + 137 JS 桥 | 原生 |
| 行程/能耗 | 云端完整 | 云端 + 本地行程推断 | 部分 |

---

## 9. 附录

### 9.1 关键默认参数速查

```
扫描     rssiPollMs=500(固定) advFallbackMs=45s connLostLockMs=60s
阈值     enter=-70 exit=-80 farConfirmMs=5000
滤波     emaAlpha=0.2 regWindow=12 outlierDb=8 stepJumpDb=20 maxReject=3
口袋     offsetDb=0(自动学) maxOffsetDb=8 guardMs=3000
云端     timeoutMs=25s maxWaiting=3 guardMs=10s riskCooldownMs=60s
锁链     stepGapMs=500(0~3000) chainBudget=3s
自动     autoLockMinGap=20s autoUnlockMinGap=30s recheckLockMs(可调)
连接     fastConnect=false(开则重连1.2→0.8s) liveWatchdog=开 ccrPollMs=0
```

### 9.2 证据文件位置（本机）

- 反编译源码：`C:\Users\phduan\Desktop\BYD控车\qinl\src\sources\com\qinl\car\pub\`
- UI 资产：`C:\Users\phduan\Desktop\BYD控车\qinl\ui\assets\ui\`（index.html 168KB / app.js 572KB / styles.css 186KB / 4 套 CSS）
- 白盒表：`qinl\ui\assets\byd\`（wb_keys.json / wbsk_tables.json / predata_tables.json）
- 原生库：`qinl\lib\lib\arm64-v8a\`（libJniBtLib.so / libwbsk_crypto_tool.so，ELF 段表已核验与官方包内副本同构）
- APK：`candidates\qinl.apk`（14.5MB）

### 9.3 诚实声明

- 本文档所有结论均来自 jadx 反编译的明文源码（未加固、未混淆），证据等级整体高于官方包侧逆向（后者 Java 层被 SecNeo 加密）。
- 少数行为（如订阅帧车机是否接受、老钥匙各车型差异）在其源码注释中已有实测记录（diag-20261021-204008 等编号），本文照录；你们落地时仍需实车复核。
- 本 App 的存在本身证明：BYD 侧对第三方复刻蓝牙钥匙至少未做主动封锁（手表端点、DK 下发均可用），但 224 风控码说明云端有频控，复刻时必须带冷却与队列，不能裸打。
