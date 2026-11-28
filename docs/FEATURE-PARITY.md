# 功能 Parity 清单

> 目标：目标 App 的每一项用户可见功能，在我们的 v1 里都有对应实现（实现方式可以更安全/更好）。
> 阶段：P1 第二晚 / P2 第三晚 / P3 第四晚 / P4 硬化。
> **v1.1 修订：** 按产品评审补天窗/座椅/方向盘控制、远程启停、充电管理、定位、钥匙生命周期；自动上电降为 P4 评估、v1 不启用；组件/信标不进第一版。

## 车辆首页

| 目标功能 | 我们的实现 | 入口 | 阶段 |
|---|---|---|---|
| 车型/车牌/电量/续航/油量/总里程/能耗 | `HeroSection` + `VehicleSnapshot` | 首页顶部 | P1 |
| 云在线/锁车/启动/车窗四胶囊 | `StatusPill` ×4，字段缺失显示 `--` | Hero 右上 | P1 |
| 空调/充电实时行 | `ClimateSection` 顶部实时行 | Hero 底部 | P1 |
| 10 个快捷控车 | `ActionCatalog.featured()` + `QuickActionGrid`（主/次分组） | 首页 | P1 |
| 防误触确认 | `ConfirmMode.OPTIONAL/ALWAYS` + 设置项 | 动作执行前 | P1 |
| 通道标签（BLE/云） | 统一「动作结果条」显示通道/耗时/确认 | 动作后 | P1 |
| 空调温度/时长/循环/开关 | `ClimateSection` + `AcState` | 首页 | P1 |
| 座椅加热/通风/方向盘 | 能力驱动，**可控制 + 可读**；UNKNOWN 隐藏并解释 | 空调详情 | P2 |
| 天窗开/关 | 能力驱动；手动控制；行车中禁止自动 | 详情/更多 | P2 |
| 远程启动/熄火 | 能力驱动；手动；高风险二次确认 | 更多 | P2 |
| 充电管理（启停/预约） | 云端 smartCharge；按能力显示，只读+控制 | 详情 | P2 |
| 定位/最后位置 | 若云端提供则显示；没有就不做假地图 | 详情 | P3 |
| 胎压四轮 | `ValueTile` ×4 | 首页 | P1 |
| 车门/门锁/车窗/后备箱/天窗/电源/车速/挡位/充电/温度/里程/HEV/能耗/告警 | `DetailsSection` 分组行 | 首页下半 | P1 |
| 报警条 | `AlarmBanner`，只在异常时出现 | 顶部 | P2 |
| 主题/音效/设置 | TopBar 三按钮 | 全局 | P1 |
| 长按换车图/双击还原 | 自定义背景（自研素材） | Hero | P3 |
| 下拉刷新 | `PullToRefresh` | 首页 | P1 |

## 蓝牙

| 目标功能 | 我们的实现 | 入口 | 阶段 |
|---|---|---|---|
| RSSI 示波器 | `Waveform` 组件（高级内） | 蓝牙页 | P2 |
| 开始/停止采集 + 停止原因 | 状态机 + `StopReason` | 蓝牙页 | P2 |
| 进入/离开阈值输入 + 拖线 | `ThresholdEditor`（高级） | 高级 | P2 |
| 信号平滑度 | 单参数 `emaAlpha` | 高级 | P2 |
| 口袋遮挡补偿 | `PocketCompensation`（传感器可用时） | 高级 | P2 |
| 车内外判定 | `PresenceEngine` + 状态帧/信标 | 蓝牙页状态 | P2 |
| 走近自动解锁 | `SceneRegistry.ApproachUnlock` | 蓝牙页 | P2 |
| 纯云端解锁 | `ChannelPolicy.CLOUD_ONLY` | 走近卡 | P2 |
| 解锁云端兜底 | `CommandRouter` 写失败才补发 | 走近卡 | P2 |
| 拉门/解锁/刹车上电 | 场景已设计；**v1 不启用自动上电**；P4 安全评估后再开 | 走近卡 | P4 |
| 上电指令 2 选 1 / 判据来源 | 配置已设计；v1 只保留手动上电 | 走近卡 | P4 |
| 离开自动锁车 | `SceneRegistry.LeaveLock` | 蓝牙页 | P2 |
| 锁车链（锁/熄火/关窗） | `LockChain` + 顺序/间隔 | 离开卡 | P2 |
| 锁车复核 | `CloudChannel.fetchSnapshot()` | 离开卡 | P2 |
| WiFi 补锁 | `SceneRegistry.WifiRelock` | 离开卡 | P2 |
| 锁车失败报警 | `AlarmCenter` + 通知/铃声/震动 | 离开卡 | P2 |
| WiFi 停采（名单/任意+门槛） | `SceneRegistry.WifiSuppress` | 抑制卡 | P2 |
| 定时停采 | `SceneRegistry.TimeSuppress` | 抑制卡 | P2 |
| 充电停采 | `SceneRegistry.ChargePause` | 抑制卡 | P2 |
| 车内/发动机守卫 | `PresenceState.IN_CAR` + `EngineGuard` | 抑制卡 | P2 |
| 临时下车 | `SceneRegistry.TempPark` | 抑制卡 | P2 |
| 多信标（车内/车外/RSSI/抑制增强） | `BeaconEngine` + `BeaconRegistry` | 高级 | P3 |

## 行程 / 账户 / 设置

| 目标功能 | 我们的实现 | 入口 | 阶段 |
|---|---|---|---|
| 今日里程/HEV/EV/能耗 | `TripRepository.today()` | 行程页 | P3 |
| 行程列表（上电→熄火） | `TripSegmenter` + Room | 行程页 | P3 |
| 清空行程 | `TripRepository.clear()` | 行程页 | P3 |
| 能耗近 50km/平均/趋势 | `CloudChannel.energy()` | 行程页 | P3 |
| 钥匙状态/家族/绑车 | `KeyRepository.state`；三态能力 | 账户页 | P1 |
| 扫码授权 | `KeyProvisioner.qr()` 3 步；短 TTL/一次性/VIN 绑定 | 账户页 | P1 |
| 移除授权 | 吊销 → 本地擦除 → 回读为空（三步） | 账户页 | P1 |
| 钥匙生命周期 | 过期刷新/换机/丢机/重授权/撤销旧钥匙 | 账户页 | P1 |
| 纯云端总开关 | `SettingsRegistry` + `ChannelPolicy`；放在蓝牙高级，账户页不重复 | 蓝牙高级 | P1 |
| 账号/密码/PIN 表单 | `LoginSection`；密码不落盘；PIN 5 次锁定 | 账户页 | P1 |
| 四步登录进度 | `StepIndicator` | 账户页 | P1 |
| 云端状态/队列 | `CloudState` | 账户页 | P1 |
| 操作日志（全部/BLE/云） | `CommandLogRepository` + 筛选；脱敏 | 设置 > 排障 | P1 |
| 首次使用/异常态 | Onboarding 5 步；loading/empty/error/offline/no-key/unsupported | 全局 | P1 |
| 耗电分析 | `HealthRepository` 7 项 | 设置页 | P2 |
| 配置备份/恢复 | `BackupService`（脱敏） | 设置页 | P3 |
| 保活（电池/权限/通知/自启动/无障碍） | `HealthCheck` + 引导；无障碍可选 | 设置页 | P2 |
| 常驻扫描/快速连接/隐藏最近任务 | 3 个设置项 | 设置页 | P2 |
| 动态图标 | 3 套图标 + alias | 设置页 | P3 |
| 诊断包 | `DiagnosticExporter`（脱敏） | 设置页 | P1 |
| 车况标定 | `SubTestScreen`（高级） | 设置页 | P3 |
| 检查更新/渠道/忽略 | `UpdateChecker`（HTTPS+签名） | 设置页 | P3 |
| 关于/FAQ/更新日志 | `AboutSection` | 设置页 | P1 |
| 备车手动/计划/季节 | `PrepRepository` + `PrepScreen` | 首页/设置 | P2 |

## 组件 / 通知 / 后台

| 目标功能 | 我们的实现 | 入口 | 阶段 |
|---|---|---|---|
| 4×2 组件 | `WidgetProvider` + `WidgetCatalog` | 桌面 | P3 |
| 4×3（8 键） | 同上，8 slots | 桌面 | P3 |
| 4×1 / 1×1 | 同上 | 桌面 | P3 |
| 槽位自定义/智能动作 | `WidgetSlot` + `ActionCatalog` | 组件设置 | P3 |
| 背景/透明度/风格/主题 | 自有背景 + tokens | 组件设置 | P3 |
| 亮屏刷新/二次确认 | `WidgetConfig` | 组件设置 | P3 |
| 锁车失败/车门/充电/登录失效/更新通知 | `NotificationCenter`；不绕过确认 | 系统通知 | P2/P3 |
| 每日检查/备车/看门狗/开机 | `WorkScheduler` + `BootReceiver` | 后台 | P2 |
| 行车中零自动动作 | `DriveGuard`：speed>5 或 D/R → block 所有自动动作 | 全局 | P2 |
| 自动上电 | **v1 不做**；P4 评估，默认关，需 P 挡/speed=0/非充电/fresh<2s | 走近卡 | P4 |

## 替换/不做

| 目标做法 | 我们的做法 | 原因 |
|---|---|---|
| HTTP 更新 | HTTPS + 签名校验 | 防劫持 |
| 无障碍保活默认引导 | 前台服务优先；无障碍可选 | 政策风险 |
| 43 个参数全暴露 | 8 个用户旋钮 + 高级搜索 | 降低误调 |
| WebView + 137 桥 | Compose + 少量桥 | 性能/类型安全 |
| 复制目标 UI 资产 | 自研 Roadbook 视觉 | 版权/品牌 |

## 待确认（不阻塞 v1）

| 功能 | 状态 | 处理 |
|---|---|---|
| 多车绑定/切换 | 目标 App 代码有车辆列表，UI 未确认 | 先保留 `VehicleRepository` 多 VIN 能力；v1 单车主路径；待真车/截图确认 |
| 共享钥匙/授权时长 | 下载页提到，代码未见完整入口 | 待确认；若要做，归 P3，并加「被授权人/有效期/撤销」 |
| 蓝牙遥控驾驶 | 部分车型支持，UI 未确认 | 非 v1；能力三态 + 高风险确认后再评估 |
| 地图/车辆定位 | 云端可能提供 | 若字段存在则显示最后位置；没有就不做假地图 |

## 第一版产品底线（10 项）

1. 钥匙授权/认证/加密/移除（含生命周期）
2. BLE 连接/重连/单所有者
3. 锁车/解锁 + ACK/确认
4. 后备箱/闪灯/寻车
5. 车窗/天窗
6. 空调/座椅/方向盘
7. 实时车况（锁/门/窗/电量/续航/充电/胎压/温度）
8. 充电管理（按能力）
9. 定位/最后位置（若云端提供）
10. 安全门控 + 证据（日志/录屏/真车记录）

## 动作验收阈值（v1.1）

| 指标 | 目标 |
|---|---|
| BLE 认证成功率 | ≥95%（20 次至少 19 次） |
| 解锁/锁车确认 p95 | ≤3s（有 ACK/车况佐证） |
| 手动动作成功率 | ≥98%（含云端兜底） |
| 走近误开 | 100 次测试 0 次 |
| 离开误锁 | 50 次测试 0 次 |
| 行车中自动动作 | 0 次（speed>5 或 D/R） |
| 冷启动 | <1.5s |
| 日耗电 | <3% |
| crash-free | >99.5% |
