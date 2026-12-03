# 差距分析报告 · 我们 vs BYD 控车（2026-12-02）

> 范围：`C:\Users\dphonor\Desktop\BYD控车\bydcontrol`（分支 `feat/account-log-filter`，HEAD `41b5111`）。
> 方法：通读 `docs/FEATURE-PARITY.md`、`docs/UX-PARITY.md`、`docs/BLUEPRINT.md` + 全量扫描 `features/`、`service/`、`protocol/`、`core/`、`data/`、`app/`、`widget/`（约 170 个 Kotlin 文件，排除 build/test）。
> 本报告只读代码产出，未改任何实现。状态口径：✅完整（真实接线，有车况/回执证据链）、⚠️部分（有真实实现但有缺口）、❌未接入（无实现或灰显占位）。

## 一、结论摘要

1. **核心控车链路是真实的，不是壳**：
   - BLE：`LegacyBleCoordinator`（protocol/real/LegacyBleCoordinator.kt）包装自研 `BleDirectChannel`，扫描（BleVehicleScanner，BYD UUID 0x0888/0x0889/0x0666/0x0667）、GATT 连接、认证、分片写、0x3D 车况回执、0x32/0x36 订阅推送齐全（BleLiveController.kt:261-332）。
   - 云：`CloudControlChannel`（protocol/real/CloudControlChannel.kt）走 Watch 表通道 `CloudControl.send`（qinl 移植：唤醒→下发→读 requestSerial→轮询 controlState==2/res==1），`fetchSnapshot()` 走 `WatchVehicleFetcher` 真实解析；另有 `DiCloudChannel`（官方账号通道）协议层完成。
   - 自动化：`BydControlService`（service/BydControlService.kt）500ms tick 跑 `GuardEngine.tick`，决策经 `GuardActionGate` 完整拦截链 → `GuardActionExecutor` 发帧 → `ControlVerifier` 车况复核 → `ActionFeedback` 落盘，链路完整（BydControlService.kt:288-328、GuardActionExecutor.kt:100-153）。
   - 钥匙：`LegacyKeyProvisioner` → `WatchQrService` 扫码授权真实可出码换 DK（protocol/real/LegacyKeyProvisioner.kt:62-115）。
2. **与官方 App 的差距集中在 P2/P3 的外围功能与"语义一致性"**，而不是核心通道造假。
3. **与用户实际痛点直接相关的差距**（详见第五节）：熄火云端兜底缺失、走近"纯云端解锁"未接线、锁车失败告警缺失、多次指令防重的兜底薄弱、默认 DEMO 模式语义混乱。

## 二、P1/P2 功能总表（含 P3/P4 摘要）

图例：parity 阶段取自 FEATURE-PARITY.md；「代码状态」为本次扫描结论。

### 2.1 车辆首页

| 功能 | 阶段 | 状态 | 关键文件 | 差距说明 |
|---|---|---|---|---|
| 车型/车牌/电量/续航/油量/里程/能耗 | P1 | ⚠️部分 | features/home/.../HomeCockpit.kt；core/state/VehicleStateCache.kt | 字段来自云端 fetchSnapshot + BLE 0x3D，真实；能耗/HEV-EV 字段云端未映射（TripsScreen.kt:51 注释「无 HEV/EV 里程字段」） |
| 云在线/锁/启动/车窗四胶囊 | P1 | ⚠️部分 | HomeCockpit.kt:941-959 | 云 online 字段依赖 WatchVehicleFetcher；BLE 直连态与云端在线态无统一口径 |
| 空调/充电实时行 | P1 | ⚠️部分 | HomeCockpit.kt:941-969 | 充电行真实；AC 目标温度回读字段未确认接入 |
| 10 个快捷控车 | P1 | ✅完整 | core/catalog/ActionCatalog.kt；HomeScreen.kt:264-300,482-549 | 全部经 controller.run（BLE）或 runCloud（云端），真实下发 |
| 防误触确认 | P1 | ✅完整 | HomeScreen.kt:361-372 requestConfirm | 高风险（启动/熄火）二次确认 |
| 通道标签/动作结果条 | P1 | ⚠️部分 | HomeScreen.kt localNotice | 有 localNotice，但未区分 ACKED/CONFIRMED 两级语义（BLUEPRINT §3.4.4 要求） |
| 空调温度/时长/循环/开关 | P1 | ⚠️部分 | HomeScreen.kt:457,512-518；CloudControlChannel.kt:399-421 | 云端 5 键参数真实（温度/时长/循环）；BLE 通道 AC_ON 无参数 |
| 座椅加热/通风/方向盘 | P2 | ❌未接入（协议层有字段） | core/model/VehicleSnapshot.kt:26-28；LegacyBleCoordinator.kt:548-552（SEAT_CLIMATE → null） | 契约字段在、云端 commandType 映射缺失、BLE 动作映射为 null |
| 天窗开/关 | P2 | ⚠️部分 | HomeCockpit.kt:1396-1529（可读）；LegacyBleCoordinator.kt:549-551（SUNROOF_OPEN/CLOSE → null） | 只读有（skylightOpen），控制无；云端无 SUNROOF commandType 映射 |
| 远程启动/熄火 | P2 | ⚠️部分 | HomeScreen.kt:264-277；CloudControlChannel.kt:378-392 | BLE: ENGINE_START/STOP 有映射；云端 ENGINE_STOP 映射 VPDREMOTEPOWER 且注释自认「未验证假设」（CloudControlChannel.kt:56,376-391）——熄火云端兜底不可靠 |
| 充电管理（启停/预约） | P2 | ❌未接入 | 无 commandType（CloudControlChannel.kt:378-392 无 CHARGE） | 无任何充电启停/预约代码路径 |
| 定位/最后位置 | P3 | ❌未接入 | CloudStatusBridge 无经纬度字段 | 若云端返回定位字段也未映射；无 UI |
| 胎压四轮 | P1 | ✅完整 | VehicleStateCache.kt:140-144（tireKpaList）；HomeCockpit ValueTile | BLE 0x3D + 云端均写入 |
| 车门/窗/尾门/电源/挡位等详情 | P1 | ⚠️部分 | HomeCockpit.kt:705,1396-1529；BleLiveController.kt:261-332 | 真实；0x32 车窗原始字节解析了但未映射进 windowsOpen 缓存（只写 locked） |
| 报警条 | P2 | ❌未接入 | core/model/VehicleSnapshot.kt:65（alarms 字段存在）；无 AlarmBanner 组件消费 | 数据契约在、云端告警解析在 DefaultVehicleRepository.kt:301（但该仓库类未接入运行时），UI 无报警条 |
| 主题/音效/设置 | P1 | ⚠️部分 | app/shell/AppShell.kt；designsystem/theme | 深浅色真实；「音效」无实现 |
| 下拉刷新 | P1 | ✅完整 | HomeScreen.kt（PullToRefresh + VehicleStatusRefresher.refresh） | 真实 |

### 2.2 蓝牙

| 功能 | 阶段 | 状态 | 关键文件 | 差距说明 |
|---|---|---|---|---|
| RSSI 示波器 | P2 | ✅完整 | BleLiveController.kt:169-243（rssiHistory/rssiTimeline）；RssiBus | 扫描+GATT 双源，60/120 点缓存 |
| 开始/停止采集 + 停止原因 | P2 | ✅完整 | BydControlService.kt:389-423 SamplingPolicy；LegacyBleCoordinator.kt:395-411 | 停采/稀疏/活跃三态 + 原因展示（BydControlService.kt:277-287） |
| 进入/离开阈值输入 | P2 | ✅完整 | BleLiveController.kt:358-367 setThresholds；AutomationSettings | 同源 guard prefs |
| 信号平滑度 emaAlpha | P2 | ⚠️部分 | core/runtime/presence/ProximityRssiFilter.kt | 算法在、86 个 presence 单测在；用户旋钮 UI 未暴露 |
| 口袋遮挡补偿 | P2 | ✅完整 | core/runtime/presence/PocketSense.kt；BydControlService.kt:429-466（传感器接线） | 距离/光照/运动传感器真实注册 |
| 车内外判定 | P2 | ⚠️部分 | GuardEngine.tick + PresenceState/PresenceFusion | 判定链真实；PresenceFusion 自学习模型「待按 06 文档 §5.1 对齐」（tasks/BOARD.md T031 备注） |
| 走近自动解锁 | P2 | ✅完整 | BydControlService.kt:297-328 dispatchDecision；GuardActionExecutor.kt:156-171 | BLE 直连链完整；但**纯云端解锁未接线**（见下） |
| 纯云端解锁 CLOUD_ONLY | P2 | ❌未接线 | features/ble/BleScreen.kt:288-296（ApproachScene 内 CLOUD_ONLY 灰显 `ble_not_wired_subtitle`） | UI 灰显占位；ServiceSender.sendCloud 只服务锁车兜底链，无解锁云端兜底 |
| 解锁云端兜底 | P2 | ❌未接线 | service/ServiceSender.kt:32-50 | sendBle 失败不自动转云端（GuardActionExecutor 无 fallback 参数），仅 CLOUD_FALLBACK_LOCK 链走云端锁车 |
| 拉门/刹车上电 | P4 | —（按蓝图 v1 不启用） | — | 设计决策，非差距 |
| 离开自动锁车 | P2 | ✅完整 | GuardEngine Decisions LOCK/LOCK_RECHECK；GuardActionExecutor | 默认 OFF，门控+冷却+复核齐全 |
| 锁车链（锁/熄火/关窗） | P2 | ✅完整 | GuardActionExecutor.kt:177-286 executeLockThenCloseWindows/Flameout；手动链 BleLiveController.kt:604-643 lockChain | 自动链含熄火（IgnitionGate 二次判定）；注意手动 lockChain 只锁+关窗、不含熄火（与文案一致） |
| 锁车复核 | P2 | ✅完整 | features/home/refresher/CloudLockReviewer.kt（15s×2 窗口）；GuardActionExecutor awaitFreshSnapshot（12s 新鲜样本） | 真实拉云端复核 |
| WiFi 补锁 | P2 | ❌未接入 | features/ble/BleScreen.kt:308（灰显注释「WiFi 补锁未接入 P1-10」） | 无 WiFi 状态监听代码 |
| 锁车失败报警 | P2 | ❌未接入 | 无 AlarmCenter/铃声/震动实现（全仓 rg 无 Vibrat/RingtoneManager） | 仅锁车被门态拦截发普通通知（BydControlService.kt:567-596）；复核失败无告警 |
| WiFi 停采 | P2 | ❌未接入 | BleScreen.kt:218「抑制页签：口袋静默/场景抑制未接入（灰显占位）」 | SamplingPolicy 无 WiFi 输入 |
| 定时停采 | P2 | ⚠️部分 | AutomationSettings.pausedUntil + SamplingPolicy | 有 TEMP_AWAY（最长 60min）算定时停采的子集；无每日定时窗 |
| 充电停采 | P2 | ✅完整 | BydControlService.kt:396-399（charging → PAUSED） | 真实 |
| 车内/发动机守卫 | P2 | ⚠️部分 | GuardEngine + IgnitionGate；seatOccupied=null（BydControlService.kt:377） | 熄火门控真实；座椅占用无传感器，恒 null |
| 临时下车 | P2 | ✅完整 | BleLiveController.kt:375-384 TEMP_AWAY；解锁自动取消（567-569） | 与官方语义对齐 |
| 多信标 | P3 | ❌未接入 | BleScreen.kt:237「信标页签：未接入（灰显占位）」 | — |

### 2.3 行程 / 账户 / 设置

| 功能 | 阶段 | 状态 | 关键文件 | 差距说明 |
|---|---|---|---|---|
| 今日里程/HEV/EV/能耗 | P3 | ⚠️部分 | data/runtime/TripRecorder.kt；features/trips/TripAggregator.kt | 里程真实（上电/熄火差分）；HEV/EV/能耗字段无数据源 |
| 行程列表 | P3 | ✅完整 | TripRecorder + TripsRuntime.provider（AppRuntime.kt:56-69 接线） | SharedPreferences 存储（蓝图写 Room，实际未用 Room——全仓无 @Entity/@Dao） |
| 清空行程 | P3 | ✅完整 | TripRecorder.kt:219-248（序列化含清空路径） | 真实 |
| 能耗近 50km/平均/趋势 | P3 | ❌未接入 | 无 energy() 实现（FEATURE-PARITY 写 `CloudChannel.energy()`） | 契约都没建 |
| 钥匙状态/家族/绑车 | P1 | ✅完整 | LegacyKeyProvisioner.readState；AccountScreen.kt:93-131 | DK 家族；MAC 绑定显示真实 |
| 扫码授权 | P1 | ⚠️部分 | KeyProvisioningController.kt + RealScanSheet（AccountScreen.kt:766-810） | 真实出码（WatchQrService）；**但 AccountScanSheet（DemoQrSquare 装饰二维码，AccountScreen.kt:878-900,970）仍是 DEMO 分支**，AppShell.kt:121-131 按 keyProvisioner 为 null 切换——当前 AppShell.kt:150 恒构造 controller，所以走 Real，Demo 分支为死代码但保留着视觉假象 |
| 移除授权 | P1 | ⚠️部分 | LegacyKeyProvisioner.revoke()（124-139） | 只清本地 guard/ble prefs + WatchQrService 侧会话；**无车机/OEM 远程吊销步骤**（蓝图 §8.2 要求三步） |
| 钥匙生命周期 | P1 | ❌未接入 | tasks/BOARD.md T023=todo | 过期刷新/换机/撤销旧钥匙均无实现 |
| 纯云端总开关 | P1 | ❌未接线 | BleScreen.kt:288-296 灰显 | UI 在、策略未进 CommandRouter（实际发帧走 controller.run 固定 BLE_ONLY） |
| 账号/密码/PIN 表单 | P1 | ❌未接入 | AccountScreen 无登录表单（rg「登录/密码/identifier」仅命中 DiCloudChannel 注释） | DiCloudChannel.login 读 `di_identifier/di_password` 但**无 UI 写入这两个键**——Di 通道实际不可达 |
| 四步登录进度 | P1 | ❌未接入 | 无 StepIndicator 登录流 | — |
| 云端状态/队列 | P1 | ⚠️部分 | CloudState 流 + CloudCmdQueue（CloudControlChannel.kt:94） | 状态机真实；UI 无队列视图 |
| 操作日志 | P1 | ✅完整 | core/log/CommandLog.kt + AccountScreen.kt:101,116（BLE/云筛选，分支名 feat/account-log-filter 即此事） | 脱敏走 logEvidence 口径 |
| Onboarding 5 步 | P1 | ❌未接入 | features/onboarding 仅有空 Manifest，无代码 | — |
| 耗电分析 | P2 | ⚠️部分 | SettingsScreen HealthCheckCard（449-490） | 有健康检查卡；无 7 项耗电统计 |
| 配置备份/恢复 | P3 | ❌未接入 | 无 BackupService | — |
| 保活 | P2 | ✅完整 | KeepAlive.kt + GuardWatchdogJobService.kt（15min 看门狗）+ BootReceiver | 真实 |
| 常驻扫描/快速连接/隐藏最近任务 | P2 | ⚠️部分 | SettingsScreen.kt:98,248「高级（未接入）灰显」 | 常驻扫描实际已在跑（LegacyBleCoordinator.syncScanner），但设置开关未接线 |
| 动态图标 | P3 | ❌未接入 | app/Manifest 无 activity-alias | — |
| 诊断包 | P1 | ⚠️部分 | SettingsScreen.kt:64-90 buildDiagnostics（脱敏+复制剪贴板） | 无文件导出/预览/限期删除（T029=todo） |
| 车况标定 | P3 | ⚠️部分 | LockByteCalibration（BleLiveController.kt:125-135 两点标定自动学习） | 锁字节标定真实；无手动 SubTest 标定页 |
| 检查更新 | P3 | ❌未接入 | 无 UpdateChecker | — |
| 关于/FAQ | P1 | ⚠️部分 | SettingsScreen 显示 versionName（0.1.0-b13-log） | 无 FAQ/更新日志 |
| 备车 | P2 | ❌未接入 | tasks/BOARD.md T035=todo，无 PrepRepository | — |

### 2.4 组件 / 通知 / 后台

| 功能 | 阶段 | 状态 | 关键文件 | 差距说明 |
|---|---|---|---|---|
| 4×2 组件 | P3 | ⚠️部分 | widget/BydWidgetProvider.kt | 只有 1 种布局（4×2 可拉伸），4 键（解锁/锁车/闪灯/寻车）；无 4×3/1×1 独立 provider、无 TRUNK/AC 键（Service.handleCommand 支持但 widget 不发） |
| 槽位自定义/智能动作 | P3 | ❌未接入 | 无 WidgetCatalog/WidgetConfig | — |
| 通知/告警 | P2 | ⚠️部分 | BydControlService（门态拦截通知）+ GuardWatchdog（恢复通知） | 有 2 类；缺锁车失败/车门未关常驻/充电/登录失效通知 |
| 每日检查/看门狗/开机 | P2 | ✅完整 | GuardWatchdogJobService + BootReceiver（service/AndroidManifest） | 真实 |
| 行车中零自动动作 | P2 | ✅完整 | GuardEngine.tick + GuardActionGate + 200+ 单测 | speed>5/D/R 拦截链真实 |
| 自动上电 | P4 | —（v1 不做） | — | 设计决策 |

## 三、「未接入但代码里已有契约」清单（补线即可，成本低）

> 判定：契约/模型/解析/算法/通道实现已存在，缺的是「接线」或「UI 入口」。

1. **纯云端解锁 / 解锁云端兜底** — `CloudControlChannel.commandTypeOf(UNLOCK→OPENDOOR)`（CloudControlChannel.kt:379）、`ServiceSender.sendCloud`（ServiceSender.kt:38-51）都在；缺 GuardActionExecutor APPROACH_UNLOCK 失败后的云端 fallback 与 BLE 页 CLOUD_ONLY 开关接线（BleScreen.kt:288-296 灰显）。
2. **座椅/方向盘/天窗控制** — `VehicleSnapshot.AcState.seatHeat/seatVent/wheelHeat`（VehicleSnapshot.kt:26-28）、ActionCatalog 里有 SUNROOF_OPEN/CLOSE（ActionCatalog.kt:181-199）；缺云端 commandType 与 BLE BleAction 映射（LegacyBleCoordinator.kt:548-552 返回 null）。
3. **Di 官方账号云通道** — `DiCloudChannel` 完整实现 login/execute/fetchSnapshot（DiCloudChannel.kt:40-130），`CloudRoute` 双通道路由（CloudRoute.kt:20-52）；缺 prefs `di_identifier/di_password` 的写入 UI（账户页无登录表单），通道实际不可达。
4. **报警条 AlarmBanner** — `VehicleSnapshot.alarms` 字段（VehicleSnapshot.kt:65）+ DefaultVehicleRepository 告警合并（DefaultVehicleRepository.kt:301）；但运行时单写者是 `VehicleStateCache`，其 `applyPatch` 是否消费 alarms 待核（VehicleStateCache.kt:345 初始为空列表）；UI 无报警条组件。
5. **0x32 车窗字节 → windowsOpen 缓存** — handleLockFrame 已解析 frame.windowRaw（BleLiveController.kt:302-306 日志里有）但只写 locked；LockByteCalibration 模式可复用于车窗字节标定。
6. **常驻扫描/快速连接设置开关** — 功能已在跑（LegacyBleCoordinator.syncScanner:425-449、COMMAND_TIMEOUT 20s），SettingsScreen.kt:98,248 却灰显「未接入」；接 AutomationSettings 即可。
7. **widget TRUNK/AC 键** — `BydControlService.handleCommand` 已支持 TRUNK/AC_ON/AC_OFF（BydControlService.kt:186-194），widget 只发 4 键（BydWidgetProvider.kt:24-30）；加按钮+PendingIntent 即可。
8. **座椅占用守卫** — GuardEngine.Env.seatOccupied 参数存在（BydControlService.kt:377 恒 null）；无传感器数据源，可在车况有「主驾有人」字段时接入。
9. **演示/真实模式收尾** — `BleMode.DEMO/REAL` 双模（BleLiveController.kt:52）与 AccountScanSheet DemoQrSquare 死分支（AccountScreen.kt:878-900）；AppShell 恒走 Real，DEMO 只剩「通知文案」与「透气按钮语义误判」（HomeScreen.kt:545 把 `mode==DEMO` 当 BLE 模式判断，语义已错位）。
10. **诊断包文件导出** — buildDiagnostics 文本已脱敏（SettingsScreen.kt:64-90），差 FileProvider 导出+限期删除。
11. **PresenceFusion 自学习模型** — 算法+86 单测在（core/runtime/presence/*），BOARD T031 备注「待按 06 文档 §5.1 对齐」，属参数对齐非新功能。

## 四、「契约都没有」清单（先设计再实现，成本高）

1. 充电管理：云端 commandType（充电启停/预约）完全缺失（CloudControlChannel.kt:378-392）。
2. 能耗接口：`CloudChannel.energy()` 在 FEATURE-PARITY.md 里写了，代码无此契约。
3. 定位/最后位置：CloudStatusBridge 无经纬度字段映射，无 UI。
4. WiFi 补锁 / WiFi 停采：无 WiFiManager/NetworkCallback 任何代码。
5. 多信标 BeaconEngine/BeaconRegistry：FEATURE-PARITY 提到的契约无对应代码。
6. 钥匙生命周期（刷新/换机/撤销旧钥匙）：KeyState 有 Expired/Revoked 枚举（core/protocol），无任何状态迁移实现。
7. 备车 PrepRepository/PrepScreen、Onboarding 5 步、配置备份 BackupService、动态图标 activity-alias、UpdateChecker（HTTPS+签名）。
8. Room 迁移：Trip/CommandLog 用 SharedPreferences（TripRecorder.kt:25、CommandLogProvider），蓝图 §3.7 写 Room，未做。
9. 操作日志环形 2000 条/诊断脱敏存储升级。
10. 多车绑定/共享钥匙（FEATURE-PARITY「待确认」项）。

## 五、「UI 有入口但背后是假的/会误导」清单（用户可见但点了没效果或语义错误）

1. **蓝牙页「纯云端解锁」开关**（BleScreen.kt:288-296）：灰显但可交互外观仍是 SwitchRow（enabled=false，点击无效果）——诚实灰显，属半假：UI 在、逻辑无。
2. **蓝牙页「WiFi 补锁」开关**（BleScreen.kt:308-315）：同上，enabled=false 但保留了 `onCheckedChange = onWifiRelockChange` 回调，状态可被误置。
3. **蓝牙页「上电 2 选 1」开关**（BleScreen.kt:297-305）：ble_power_mode_p1 文案灰显占位。
4. **抑制页签/信标页签**（BleScreen.kt:218-253）：整页灰显占位文案，无任何功能。
5. **账户页扫码 Sheet 的 Demo 分支**（AccountScreen.kt:878-900 `AccountScanSheet` + 970 `DemoQrSquare`）：`AppShell.kt:121-131` 恒传 keyProvisioner，实际走 RealScanSheet；Demo 分支是死代码，但只要某处传 null 就会展示**装饰性假二维码**（isDemoQrModule 是写死的图案函数，AccountScreen.kt:1055），必须删除或标注 preview-only。
6. **HomeScreen.kt:545「透气」按钮的 BLE/云端模式判断语义错位**：`controller.mode.value == BleMode.DEMO` 被当「BLE 模式」使用——DEMO 实际含义是「未启用车控」，该判断导致 REAL 模式下透气提示方向相反（qinl 注释说 BLE 通道透气无回执应提示切云端，代码却只在 DEMO 时提示）。
7. **设置页「常驻扫描/快速连接」灰显**（SettingsScreen.kt:98,248）：功能实际已在运行，灰显开关给用户「没开」的错误信号。
8. **通知栏「演示模式 · 后台未启用车控」**（BydControlService.kt:533）：DEMO 模式下服务仍常驻跑 500ms tick + 云车况轮询，文案与实际行为不完全一致。
9. **熄火（远程熄火）云端路径**（CloudControlChannel.kt:390 映射 VPDREMOTEPOWER + :56 注释自认未验证假设）：用户点熄火走云端时结果可能是「已受理未确认」假成功观感（代码虽不谎报 Confirmed，但 UI 长时间无终态）。
10. **automatedApproach/离开卡里的云端兜底开关**（automation.cloudFallback 字段，BleLiveController.kt:63-65）：状态展示在 BLE 页，但该开关实际由 ServiceSender 云锁链消费，UI 上无编辑入口（只读），新用户不知道它是什么。

## 六、与用户实际痛点直接对应的差距（走近解锁/离车锁车专项）

> 对应任务 6：信号不稳、靠近罚站、离车不锁、一个周期多次发锁/解锁指令。

| 痛点 | 现状证据 | 差距 |
|---|---|---|
| 信号不稳 | 双源 RSSI（扫描+GATT）+ EMA 滤波 + advFallback 45s 保持（BydControlService.kt:236-243）+ 断流 45s 重启扫描（LegacyBleCoordinator.kt:441-445） | 有基础；但 PresenceFusion 模型未对齐 06 文档（BOARD T031），emaAlpha 无 UI 旋钮，无「信号质量评分」供判定参考 |
| 靠近罚站（走近不触发） | 走近链需 GuardEngine 判定 → 拦截链全过 → BLE 直连 Ready 才发帧；BLE 未连/认证失败时无云端兜底（ServiceSender.sendBle 失败仅记 FAILED） | **解锁无云端兜底**是最大缺口；另外 OPENDOOR 云端映射存在但未进走近链 |
| 离车不锁 | 锁车链完整 + 3min 补锁布防（GuardEngine.lockRecoveryState）+ 失联 5min 云兜底锁（GuardEngine Decision.CLOUD_LOCK → CLOUD_FALLBACK_LOCK） | 云锁依赖 Watch 通道会话有效；VPDREMOTEPOWER 熄火链不可靠 → 熄火失败时链半途终止（GuardActionExecutor.kt:216-286 中熄火待确认即结束） |
| 一周期多次锁/解锁 | chainLastAt 20s 冷却（BydControlService.kt:307-309）+ GuardEngine lastAutoUnlockAt/lastAutoLockAt + LOCK_RECHECK 有额度（GuardEngineTest.kt:342「新一轮额度」） | 有防重；但手动 lockChain 与自动链共用 BLE busy 锁（BleLiveController._busyAction），自动链走 controller.run 与手动 UI 无互斥 idempotencyKey 全局队列——并发来源（widget/通知/自动）仍可各发一次 |
| 靠近误开 | MotionGate/静止不触发 + 冷却 + 默认 OFF | 单测覆盖好；缺真车 100 次回归（T030 doing） |

## 七、UX parity 10 任务核验（docs/UX-PARITY.md）

| # | 任务 | 代码证据 | 结论 |
|---|---|---|---|
| 1 解锁 1 击 | HomeScreen 主操作 → controller.run | ✅ |
| 2 锁车 1 击 | 同上 | ✅ |
| 3 后备箱 1 击 | HomeScreen.kt:284-299 | ✅ |
| 4 空调 1-2 击 | HomeScreen.kt:457-520 | ✅（云端有参数，BLE 无参数） |
| 5 胎压 2 击 | HomeCockpit 详情 | ✅ |
| 6 开走近 2 击 | BleScreen ApproachScene | ✅ |
| 7 开离开 2 击 | BleScreen LeaveScene | ✅ |
| 8 扫码授权 3 步 | AccountScreen RealScanSheet | ✅（Demo 死分支待删） |
| 9 查日志 2 击 | AccountScreen 操作日志卡（AppShell.kt:390） | ✅ |
| 10 组件 3 步 | widget 4×2 可添加 | ⚠️ 无尺寸/槽位配置页 |

## 八、优先级整改建议（供今晚执行参考，本报告不实施）

P0（直接影响今晚痛点）：
1. 解锁云端兜底：GuardActionExecutor APPROACH_UNLOCK 失败 → sendCloud(UNLOCK/OPENDOOR)；BleScreen CLOUD_ONLY 开关接线到 AutomationSettings。
2. 熄火链修正：LOCK_FLAMEOUT 的 ENGINE_STOP 云端路径改走 BLE 优先（VPDREMOTEPOWER 未验证），BLE 失败才允许云端 + 明确「待确认」终态展示。
3. 防重收敛：自动/手动/widget/通知全部动作统一进一个全局幂等队列（DefaultCommandRouter 已有幂等键测试，但运行时发帧绕过了 Router，直接调 coordinator.execute——BleLiveController.kt:531、GuardActionExecutor request() 都是直连）。
4. 锁车失败告警：GuardActionExecutor finish(ok=false, chain=LEAVE_LOCK/CLOUD_FALLBACK_LOCK) → 通知+震动。

P1（今晚顺手）：
5. 删 AccountScanSheet/DemoQrSquare 死分支；修 HomeScreen.kt:545 DEMO 语义判断。
6. 0x32 windowRaw → windowsOpen 标定映射（复用 LockByteCalibration）。
7. widget 加 TRUNK/AC 两键（handleCommand 已支持）。
8. 常驻扫描/快速连接设置开关接线。

P2（下一晚）：
9. Di 账号登录 UI（接通 CloudRoute）；座椅/天窗 commandType 逆向确认后补映射；充电管理/能耗/定位契约设计；Onboarding/备份/更新/动态图标。

## 九、验收口径核对

- FEATURE-PARITY「动作验收阈值」：走近误开 100 次/离开误锁 50 次/20 次认证——当前任务板 T030「A 阶段 10/10 + 闪灯/透气/锁车已过；待 20 次开关锁全量」，**未达验收**，需真车回归（夜间仅允许车辆信息接入类测试）。
- 蓝图 §8.1 五条硬门禁：秘密零泄漏（DK 落 prefs 明文 hex，LegacyBleCoordinator.kt:264——未走 EncryptedSharedPreferences，**门禁 1 未达标**）；其余四条代码层可见达标路径，待审计。

---
*报告生成：2026-12-02，差距分析员（只读审计）。证据行号以 HEAD 41b5111 为准。*

---

## 十、整改落地记录（2026-12-03，integration_fixer）

> 范围：本报告 §八 P0/P1 建议中归属 integration_fixer 的条目（protocol/、widget/、features/home/、features/ble/、features/account/、app/）。
> 验证口径：每项独立 commit，`./gradlew :app:compileDebugKotlin` 全量通过（BUILD SUCCESSFUL）；夜间未发真实控车指令，验证止于编译与单测代码。
> 基线：HEAD `41b5111`（feat/account-log-filter）。

### 已落地项（P0 全部完成）

1. **透气按钮 BleMode 语义修正**（§五.6 / UI P0-1）— commit `76be8fc`
   - `HomeScreen.kt`：`mode == BleMode.DEMO` 的错误判断改为 `mode == BleMode.REAL`；REAL 模式真实下发 WINDOWS_VENT，被 BLE 通道以 Unsupported 拒绝时按 qinl 口径提示「蓝牙不支持透气，切云端（需已熄火）」；DEMO（车控未启用）改为引导授权文案。
   - `strings.xml`：替换误导文案 `home_notice_vent_ble_hint` 为 `home_notice_vent_cloud_hint` + `home_notice_vent_not_enabled_hint`。

2. **解锁云端兜底接入**（§八 P0-1）— commit `2ac5a61`
   - 新增 `features/home/refresher/UnlockCloudFallback.kt`：观察共享 ActionFeedback（手动链与 service 自动链共用同一 BLE 通道）命中「UNLOCK 已终态失败且窗口内」→ 走云端 OPENDOOR；60s 冷却 + 单动作去重防多发；云端成功后写 VehicleStateCache 并落 ActionFeedback 记录。
   - 接入点：HomeScreen 手动解锁失败回调直接触发 + RESUMED 期间 2s 轮询补自动走近链。
   - 未动 service/（ ownership 边界），靠 wrapper 观察 ActionFeedback 实现闭环。
   - 防双发护栏：pending（BLE 执行中）样本不触发，只认终态失败。

3. **账户页假二维码死分支清理**（§五.5 / UI P0-3/P1-24）— commit `41d9524`
   - 删除 `AccountScanSheet`/`DemoQrSquare`/`isFinderOrAlignmentArea`/`isDemoQrModule`/`drawQrFinder`/`drawQrAlignment` 及孤儿资源（account_scan_sheet_title 等 8 条）；`AccountScreen(keyProvisioner)` 参数改非空，AppShell 调用点不变（原本就恒传非空）。
   - 顺带修复 UI P1-23：RealScanSheet 二维码 contentDescription 走 `account_qr_description` 资源。
   - Preview 改为直接预览 AccountContent 静态骨架（无 Context 依赖）。

4. **WiFi 补锁开关灰显统一**（§五.2 / UI P0-3）— commit `6ea5ad9`
   - `BleScreen.kt`：`checked=wifiRelock, onCheckedChange=onWifiRelockChange`（enabled=false 但可写）改为与其他灰显开关一致的 `checked=false, enabled=false, onCheckedChange={}`；删除 `wifiRelock`/`onWifiRelockChange` 参数链。

5. **widget TRUNK/AC 键 + 状态行动态化**（§三.7 / UI P0-2/P1-49）— commit `fc7de17`
   - `BydWidgetProvider.kt`：4 键扩为 6 键（解锁/锁车/后备箱/空调/闪灯/寻车）；TRUNK 固定发开尾门（service handleCommand 无 TRUNK_CLOSE 入口，关尾门走 App 内云端）；AC 键按 VehicleStateCache 空调态智能翻转开/关。
   - 状态行：有锁态显示「已上锁/已解锁」，无锁态回落「打开 App 连接车辆」；指令下发后先显示「已发出：…」3s 再回落真实车况。
   - `widget_byd.xml`：按钮两行布局 + 深色描边胶囊底（widget_btn_bg drawable）解决浅色壁纸对比度不足；状态行文字色加深到 #FF3A3F47；title/status 补 contentDescription（UI P1-50）。

6. **0x32 车窗字节接入缓存**（§三.5 / GAP P1-8）— commit `14fa43c`
   - `BleLiveController.kt`：关窗（WINDOWS_CLOSE）Confirmed 后开 10s 车窗学习窗，学习 0x32 车窗字节的「全关」值到 guard prefs（键 window.closedValue）；映射口径 fail-closed——只写「标定过的全关值→全关（五窗槽位 false）」，其他值不反推开窗侧（qinl changelog 明确车窗标定已移除、只看云端，开窗侧数据不可信），未标定/0xFF 不写缓存。
   - 透气不触发学习（开窗方向字节语义未验证）。

7. **VPDREMOTEPOWER 运行时开关**（§五.9 / GAP P1-9）— commit `b96478a`
   - `CloudControlChannel.kt`：`commandTypeOf(ENGINE_STOP)` 受 prefs `cloud.engine_stop.enabled` 门控，默认 false（未验证假设，真机确认前不启用）；关闭时返回 null → 调用方得 Unsupported，绝不把未验证指令当可用能力。
   - `CloudControlChannelTest.kt`：更新断言（默认禁用 → null）+ 新增开关联动测试（GBK 编码文件按原编码保真修改）。
   - 注：`:protocol:testDebugUnitTest` 受预存基础设施问题影响（Gradle/JUnit classpath ClassNotFoundException，与 BLE 调研 agent 记录一致，clean 后复现），本轮以 `compileDebugUnitTestKotlin` 通过作为测试代码验证口径。

8. **Di 官方账号通道只读入口**（§三.3 / GAP P1-10）— commit `291da92`
   - `AccountScreen.kt`：新增「实验通道 · Di 官方账号」卡片 + 只读状态 BottomSheet——展示本地 prefs（di_identifier/di_password）配置可用性与登录接入状态（未接入），不发任何网络请求；登录 UI 留待后续版本。

### 移交项

- **P1-8 常驻扫描/快速连接设置开关接线**（§三.6）：`features/settings/SettingsScreen.kt:248-263` 在 settings agent 的文件所有权内（本轮约定不碰），移交该 agent 处理；技术口径已明确——开关功能实际已在跑（LegacyBleCoordinator.syncScanner），接 AutomationSettings 即可。

### 遗留事项（下轮跟进）

1. 云兜底端到端真车验证：OPENDOOR 兜底链路编译层已就绪，实际触发条件（BLE 失败样本窗、冷却时长 60s 是否合适）需真车回归标定。
2. protocol 单测基础设施修复（JUnit classpath）后，跑全量 `:protocol:testDebugUnitTest` 验证 ENGINE_STOP 开关联动测试。
3. widget TRUNK 键目前只能「开」不能「关」（service 层限制），关尾门需在 App 内走云端 CLOSETRUNK；待 service agent 支持 TRUNK_CLOSE 入口后对齐。
4. Di 通道登录 UI（§八 P2-9）+ guard prefs 敏感字段加密存储（§九门禁 1）。

---
*整改记录生成：2026-12-03 integration_fixer。编译验证 `:app:compileDebugKotlin` BUILD SUCCESSFUL；未发真实控车指令。*
