# 任务板 · BYD 控车 v1（v1.1）

> 依据 `docs/BLUEPRINT.md` v1.1。状态：`todo / doing / review / done / blocked`。
> 规则：一个任务一个分支/工作树；任务卡必须写 Owned / Do not touch / Tests first / Acceptance。
> **峰值 5–6 个 Agent 同时活跃**；20 个 Agent 分批使用，不是同时开 20 个。

## 批次总览

| 批次 | 时间 | 人 | 目标 | 合并到 |
|---|---|---|---|---|
| B0 | 20:00–20:45 | 1 Spark + AStudio | scaffold 14 模块、git init、CI、契约骨架 | main |
| B1 | 20:45–22:00 | 3–4 Spark | contract pack、tokens、testing/verify、fake | main |
| B2 | 22:00–23:15 | 6 Spark | Router/Repo、注册表、组件、Shell | integration |
| B3 | 23:15–00:30 | 5 Spark | 5 页浅骨架 | integration |
| B4 | 00:30–01:15 | 3 GLM + 1 Spark | 截图走查 + P0/P1 修复 | integration |
| B5 | 01:15–02:00 | 2 Spark + AStudio | 修门禁、APK、handoff | main |

## P0 · 第一晚（骨架 + fake）

| ID | 批次 | 任务 | Owner | 模块 / 文件 | 依赖 | 验收 | 状态 |
|---|---|---|---|---|---|---|---|
| T001 | B0 | 工程 scaffold：14 模块、Gradle、git init、CI、空 App | Spark-A1 | 根目录、`settings.gradle.kts`、`app/` | — | `assembleDebug` 绿；空 App 可启动 | done |
| T002 | B1 | **Contract pack**：model/domain、Field、Snapshot、ActionSpec、CommandRequest/Result、Error | Spark-A2 | `core/` | T001 | 编译通过；契约与 BLUEPRINT §3.4 一致；无实现 | done |
| T003 | B1 | tokens + Compose 主题（深浅/字体/等宽数字） | Spark-B1 | `designsystem/theme`、`design/tokens.json` | T001 | token 全覆盖；切换无闪烁 | done |
| T004 | B1 | 测试工具 + `scripts/verify.ps1`（构建/测试/lint/TODO） | Spark-F1 | `testing/`、`scripts/` | T001 | 一条命令全绿 | done |
| T005 | B1 | fake BLE/Cloud/Key + fixture（成功/失败/超时/拒绝/未知） | Spark-D1 | `protocol/fake` | T002 | fake 可注入 5 种结果 | done |
| T006 | B2 | CommandRouter：幂等/队列/ACK/CONFIRMED/重试 + 单测 | Spark-A3 | `core/` | T002,T005 | 策略矩阵单测全绿；ACK≠CONFIRMED | done |
| T007 | B2 | VehicleRepository：字段级合并/新鲜度/单写者 + 单测 | Spark-A4 | `data/` | T002,T005 | 旧值不覆盖新值；stale 正确 | done |
| T008 | B2 | Action/Settings/Section 三个注册表种子 + 单测 | Spark-A5 | `core/`、`designsystem/registry` | T002 | 注册表可枚举；visibleWhen 可测 | done |
| T009 | B2 | AppShell：4 tab + 设置 push + NavHost + 手动 DI + 注册表绑定 | Spark-C1 | `app/`、`features/shell` | T003,T008 | 5 个页面可导航；注册表渲染 | done |
| T010 | B2 | 组件 A：AppBar/Card/Pill/ValueTile/QuickActionGrid/PrimaryActionCard | Spark-B2 | `designsystem/components/actions` | T003 | 变体齐全；无写死颜色 | done |
| T011 | B2 | 组件 B：SwitchRow/SliderRow/Segmented/BottomSheet/Empty/Error/ResultRibbon/Skeleton | Spark-B3 | `designsystem/components/forms`、`feedback` | T003 | 状态/禁用/加载态齐全 | done |
| T012 | B3 | Home 浅骨架：Hero/Primary/Quick/Climate/Details 入口；四态 | Spark-C2 | `features/home` | T009,T010,T011 | 首屏 ≤2.5 屏；四态可见 | done |
| T013 | B3 | BLE 浅骨架：Header/Presence/3 tab（走近/离开/暂停）/高级 sheet | Spark-C3 | `features/ble` | T009,T010,T011 | 3 tab 正确；高级可开 | done |
| T014 | B3 | Account 浅骨架：钥匙状态 + 登录入口（日志移设置） | Spark-C4 | `features/account` | T009 | 无重复通道开关 | done |
| T015 | B3 | Settings 浅骨架：Health + 4 组 + 高级搜索 + 日志入口 | Spark-C5 | `features/settings` | T008,T009 | 设置项由 Registry 生成 | done |
| T016 | B3 | Trips 浅骨架：Summary + List；能耗二级入口 | Spark-C6 | `features/trips` | T009 | 空态/列表/错误 | done |
| T017 | B4 | integration 分支构建 + APK | AStudio | `integration/night-1` | T006–T016 | `assembleDebug` 绿；APK 可装 | done |
| T018 | B4 | GLM 视觉走查：Home+BLE / Account+Settings / Trips 三组 | GLM-1/2/3 | `design/review/` | T012–T016 | 输出 P0/P1/P2 + 截图 | done |
| T019 | B5 | 修 P0/P1、最终构建、handoff | Spark + AStudio | `integration` → `main` | T017,T018 | P0/P1 清零；APK 签字 | done |

## P1 · 第二晚（真车闭环）

| ID | 批次 | 任务 | Owner | 模块 / 文件 | 依赖 | 验收 | 状态 |
|---|---|---|---|---|---|---|---|
| T020 | P1-1 | 真实 BLE 适配器：扫描/GATT/连接/重连/单所有者 | Spark-D2 | `protocol/` | T005 | 真车可连；断线恢复；无并发写帧 | done |
| T021 | P1-1 | BLE 认证：随机挑战/DK/老钥匙兼容/回执 | Spark-D3 | `protocol/` | T020 | 20/20 认证；失败可解释 | done |
| T022 | P1-1 | 钥匙扫码授权：短 TTL/一次性/VIN 绑定/加密落盘 | Spark-D4 | `protocol/` | T014 | 官方 App 扫码拿到自己的 key | blocked（缺合法加密材料，先手工导入 DK） |
| T023 | P1-2 | 钥匙生命周期：过期刷新/撤销/换机/重授权/移除回读 | Spark-D5 | `protocol/`、`data/` | T022 | 移除后回读为空；旧 key 不可用 | todo |
| T024 | P1-2 | 云端登录/会话/端点/令牌刷新 | Spark-D6 | `protocol/` | T005 | 登录成功；失效可恢复 | done（Watch 扫码通道真车验证；Di 协议层完成，UI 接线见 T027 备注） |
| T025 | P1-2 | 云端指令队列：唤醒/PIN/下发/轮询/幂等 | Spark-D7 | `protocol/` | T024 | 一条云控端到端成功；无盲重试 | done（CloudControlChannel 九条 qinl 语义修正 + 轮询确认） |
| T026 | P1-3 | 真实车况映射：云 117 字段 + BLE 状态帧 + 能力三态 | Spark-A6 | `data/` | T007,T020 | 锁/门/窗/电量/续航/胎压正确 | done（WatchVehicleFetcher.parse 统一入口 + 真车回放 fixture；Di/RPA 解析层就绪待接） |
| T027 | P1-3 | 手动控车 E2E：解锁/锁车/后备箱/闪灯/寻车/车窗/空调 | Spark-C7 | `features/home` | T006,T020,T021 | 每动作 ACK/CONFIRMED/失败可辨 | done（84823d6 Home 通道分流 + CloudControl.send 轮询语义；真车闪灯/透气/锁车通过） |
| T028 | P1-3 | 安全联锁 + 故障矩阵：行车/充电/unknown/门/人 | Spark-A7 | `core/`、`service/` | T026 | 单测覆盖 8 种场景；unknown 必 block | done（SceneGuard/MotionGate/CloudControlSafety/IgnitionGate，200+ 用例） |
| T029 | P1-4 | 诊断包真实化：预览/脱敏/限期删除 | Spark-F2 | `data/`、`features/settings` | T004 | 不含 key/token/VIN/车牌明文 | todo |
| T030 | P1-4 | 真车 smoke test + 第二晚集成 | AStudio + 你 | `integration/night-2` | T020–T029 | 20 次开关锁；3 次失败恢复 | doing（A 阶段 10/10 + 闪灯/透气/锁车已过；待 20 次开关锁全量） |

## P2 · 第三晚（自动化，不含自动上电）

| ID | 批次 | 任务 | Owner | 模块 / 文件 | 依赖 | 验收 | 状态 |
|---|---|---|---|---|---|---|---|
| T031 | P2-1 | PresenceEngine：滤波/阈值/持续确认/静止不触发 | Spark-A8 | `core/` | T026 | 单测覆盖上穿/下穿/野值/遮挡/静止 | done（presence 栈 9 组件 86 测试；六层净化链待按 06 文档 §5.1 对齐） |
| T032 | P2-1 | 走近解锁 + 离开锁车（默认关、趋势触发、冷却、门控） | Spark-C8 | `service/` | T031,T027 | 100 次走近无误开；50 次离开无误锁 | done（GuardEngine 六链默认 OFF，500ms tick） |
| T033 | P2-1 | 锁车链：锁车/熄火/关窗/顺序/间隔/复核 | Spark-C9 | `service/` | T032 | 失败告警；关窗最后；无盲重试 | done（LockReview 三态 + CloudLockReviewer 新鲜度校验） |
| T034 | P2-2 | 停采：WiFi（SSID+BSSID+时限）/定时/充电 + 补锁 | Spark-C10 | `service/` | T008 | 只影响解锁，绝不禁锁车 | todo |
| T035 | P2-2 | 备车：手动/计划/季节/参数 | Spark-C11 | `features/ble` | T027 | 到点执行；参数正确 | todo |
| T036 | P2-2 | 通知/告警：锁车失败/车门/充电/登录失效 | Spark-C12 | `service/` | T032 | 通知可点；不绕过确认 | todo |
| T037 | P2-3 | 自动化回归：行车零自动、unknown、杀进程、重启 | Spark-F3 | `testing/` | T031–T036 | 故障矩阵全绿；无自动上电 | todo |
| T038 | P2-3 | UX parity 10 个关键任务（双端路径/步骤数） | Spark-C13 | `docs/`、`testing/` | T027,T032 | 每个任务 ≤2 击可达 | todo |

## P3 · 第四晚（完整产品）

| ID | 批次 | 任务 | Owner | 模块 / 文件 | 依赖 | 验收 | 状态 |
|---|---|---|---|---|---|---|---|
| T039 | P3-1 | 四种 AppWidget + 配置页（数据驱动槽位） | Spark-E1 | `widget/` | T027 | 4 尺寸可添加；点击可控车 | todo |
| T040 | P3-1 | 行程/能耗：分段/统计/趋势/清空 | Spark-E2 | `features/trips` | T026 | 里程/能耗与云端一致 | done（TripRecorder 上电/熄火差分 + 行程页真实数据版 + 聚合 11 测试） |
| T041 | P3-2 | 信标：多信标/车内车外/RSSI/抑制增强 | Spark-E3 | `service/` | T031 | 每信标独立门槛；可扫描 | todo |
| T042 | P3-2 | 高级设置：8 个用户旋钮 + 高级搜索 + 恢复默认 | Spark-C14 | `features/settings` | T008,T015 | 改一项立即生效 | todo |
| T043 | P3-3 | 视觉打磨 + GLM 第二轮走查 | GLM-4 + Spark-B4 | `designsystem`、`features` | T039–T042 | P0/P1 清零；深浅一致 | doing（真机评审 3676260/4e5619b/84823d6 三轮已过；V4 色系切换 BYD 黑白灰红 + 玻璃底栏 v3 待第二轮走查） |

## P4 · 第五晚（硬化/发布）

| ID | 批次 | 任务 | Owner | 模块 / 文件 | 依赖 | 验收 | 状态 |
|---|---|---|---|---|---|---|---|
| T044 | P4-1 | 性能：启动/滚动/包体/baseline profile/扫描占空比 | Spark-F4 | `app/`、`protocol/` | T043 | 启动 <1.5s；日耗电 <3% | todo |
| T045 | P4-1 | 安全硬化：更新签名/pin/PIN 锁定/exported/备份 | Spark-F5 | `protocol/`、`data/` | T043 | 安全 5 条全过 | todo |
| T046 | P4-2 | 分发门禁：自用/内测/公开三级；隐私/许可/免责 | AStudio + 你 | `docs/` | T045 | 公开版材料齐全 | todo |
| T047 | P4-2 | 发布构建 + 文档 + handoff | AStudio | `main` | T044–T046 | release APK；README/FAQ | todo |
| T048 | P4-3 | 自动上电安全评估（只设计，不默认启用） | Spark-F6 | `docs/` | T037,T045 | 联锁/故障矩阵/真车记录齐全 | todo |

## 任务卡模板

```markdown
# TASK-### · <标题>

## Goal
## Read first
## Contract pack（只读）
## Owned files（精确 glob）
## Do not touch
## Tests first
## Acceptance
## Open questions
## Handoff
```



