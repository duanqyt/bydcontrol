# 任务板 · BYD 控车 v1

> 状态：`todo` / `doing` / `review` / `done` / `blocked`
> 规则：一个任务一个分支/工作树；任务卡必须写清 Owned / Do not touch / Acceptance。
> 详细契约见 `docs/BLUEPRINT.md`。

## 阶段 P0 · 第一晚（骨架 + fake 闭环）

| ID | 任务 | Owner | 模块 / 文件 | 依赖 | 验收 | 状态 |
|---|---|---|---|---|---|---|
| T001 | 工程 scaffold：Gradle、版本目录、CI、包结构 | Spark-A1 | 根目录、`app/`、`settings.gradle.kts` | — | `assembleDebug` 成功；空 App 可启动 | todo |
| T002 | 设计 token + Compose 主题（深/浅） | Spark-B1 | `designsystem/theme`、`design/tokens.json` | T001 | token 全覆盖；切换主题无闪烁 | todo |
| T003 | core model：VehicleSnapshot / Command / Scene / Key / Trip / Widget | Spark-A2 | `core/model` | T001 | 编译通过；字段与契约一致 | todo |
| T004 | core 契约：Router / BleChannel / CloudChannel / Repository | Spark-A3 | `core/domain` | T003 | 只有接口，无实现；单测可 mock | todo |
| T005 | fake BLE + fake Cloud：可注入状态/延迟/失败 | Spark-D1 | `protocol/fake` | T004 | 可模拟成功/失败/超时/拒绝 | todo |
| T006 | CommandRouter + ChannelPolicy + 确认/重试 + 单测 | Spark-A4 | `core/domain/router` | T004,T005 | 策略矩阵单测全绿 | todo |
| T007 | VehicleRepository 合并策略（BLE>云>缓存）+ 单测 | Spark-A5 | `core/data` | T003,T005 | 合并/过期/来源单测全绿 | todo |
| T008 | SettingsRegistry + DataStore + 迁移框架 | Spark-A6 | `core/data/settings` | T003 | 新增设置项自动可见；迁移测试 | todo |
| T009 | ActionCatalog + SceneRegistry + CapabilityMap | Spark-A7 | `core/domain/catalog` | T003 | 动作/场景/能力可枚举；UI 只读 | todo |
| T010 | AppShell + NavigationBar + 4 tab + 设置入口 | Spark-C1 | `app/`、`features/shell` | T002,T004 | 5 个页面可导航；返回栈正确 | todo |
| T011 | HomeScreen 骨架（Hero/Primary/Quick/Climate/Safety/Details） | Spark-C2 | `features/home` | T002,T009,T010 | 5 slot 渲染；四态可见 | todo |
| T012 | BleScreen 骨架（Connection/Presence/Tabs/SceneList） | Spark-C3 | `features/ble` | T002,T009,T010 | 3 主标签 + 高级抽屉 | todo |
| T013 | TripsScreen 骨架（Summary/List/Energy） | Spark-C4 | `features/trips` | T002,T010 | fake 行程列表；空态 | todo |
| T014 | AccountScreen 骨架（Key/Provisioning/Login/Logs） | Spark-C5 | `features/account` | T002,T010 | 钥匙状态/扫码入口/日志壳 | todo |
| T015 | SettingsScreen（Health + Groups + Advanced + About） | Spark-C6 | `features/settings` | T002,T008,T010 | 设置项由 Registry 生成 | todo |
| T016 | 组件库 A：Button/Card/Pill/ValueTile/QuickActionGrid | Spark-B2 | `designsystem/components` | T002 | 4 种变体；无写死颜色 | todo |
| T017 | 组件库 B：SwitchRow/SliderRow/Segmented/BottomSheet/Empty/Error | Spark-B3 | `designsystem/components` | T002 | 交互/禁用/加载态 | todo |
| T018 | Onboarding 5 步壳（权限→钥匙→连接→测试→标定） | Spark-C7 | `features/onboarding` | T010 | 可前进/后退/跳过；状态保存 | todo |
| T019 | 诊断日志 + 导出壳（脱敏字段清单） | Spark-F1 | `core/diagnostics` | T003 | 生成 zip；不含 key/token | todo |
| T020 | WidgetCatalog + 组件配置壳（4 尺寸） | Spark-E1 | `widget/`、`design/widget` | T009 | 4 种尺寸可选；槽位数据驱动 | todo |
| T021 | 测试工具：fixture、fake、Compose 测试规则 | Spark-F2 | `testing/` | T003,T005 | 单测/UI 测试模板可跑 | todo |
| T022 | `scripts/verify.ps1`：构建+测试+lint+TODO 检查 | Spark-F3 | `scripts/` | T001 | 一条命令全绿 | todo |
| T023 | GLM 视觉走查第一轮（浅/深色截图） | GLM-1 | `design/review/` | T011–T017 | 输出 P0/P1/P2 问题清单 | todo |
| T024 | 首次集成 + APK + 交接 | AStudio | `main` | T001–T023 | `assembleDebug` 成功；APK 可装 | todo |

## 阶段 P1 · 第二晚（真车闭环）

| ID | 任务 | Owner | 模块 / 文件 | 依赖 | 验收 | 状态 |
|---|---|---|---|---|---|---|
| T025 | 真实 BLE 适配器：扫描/GATT/连接/重连 | Spark-D2 | `protocol/ble` | T005,T010 | 真车可连；断线可恢复 | todo |
| T026 | BLE 认证：随机挑战/DK/老钥匙兼容 | Spark-D3 | `protocol/ble/auth` | T025 | 20/20 认证成功；失败可解释 | todo |
| T027 | 钥匙扫码授权：QR 生成/轮询/加密落盘 | Spark-D4 | `protocol/key` | T014 | 官方 App 扫码可拿到自己的 key | todo |
| T028 | 云端登录/会话/端点客户端 | Spark-D5 | `protocol/cloud` | T005 | 登录成功；令牌刷新 | todo |
| T029 | 云端指令队列 + 唤醒/PIN/轮询 | Spark-D6 | `protocol/cloud/queue` | T028 | 一条云控端到端成功 | todo |
| T030 | 真实车况映射：云 117 字段 + BLE 状态帧 | Spark-A8 | `core/data/mapping` | T007,T025 | 锁/门/窗/电量/续航/胎压正确 | todo |
| T031 | 手动控车端到端：解锁/锁车/后备箱/闪灯/寻车/空调 | Spark-C8 | `features/home` | T006,T025,T026 | 每个动作有确认/失败提示 | todo |
| T032 | 诊断包真实化：截图/配置/日志/设备 | Spark-F4 | `core/diagnostics` | T019 | 导出可复现问题；默认脱敏 | todo |
| T033 | 真车 smoke test + 第二晚集成 | AStudio + 你 | `main` | T025–T032 | 20 次开关锁；3 次失败恢复 | todo |

## 阶段 P2 · 第三晚（自动化）

| ID | 任务 | Owner | 模块 / 文件 | 依赖 | 验收 | 状态 |
|---|---|---|---|---|---|---|
| T034 | PresenceEngine：RSSI 滤波/阈值/持续确认 | Spark-A9 | `core/domain/presence` | T007 | 单测覆盖上穿/下穿/野值/遮挡 | todo |
| T035 | 走近解锁 + 离开锁车 + 冷却/门控 | Spark-C9 | `service/automation` | T034,T031 | 100 次走近无误开；50 次离开无误锁 | todo |
| T036 | 锁车链：锁车/熄火/关窗/顺序/间隔/复核 | Spark-C10 | `service/automation` | T035 | 三种车型配置可跑；失败告警 | todo |
| T037 | 三种上电：拉门/解锁/刹车 + 判据来源 | Spark-C11 | `service/automation` | T035 | 每种触发可复现；互斥正确 | todo |
| T038 | 停采场景：WiFi/定时/充电 + WiFi 补锁 | Spark-C12 | `service/scenes` | T008 | 三场景独立生效；迟滞正确 | todo |
| T039 | 备车：手动/计划/季节/参数 | Spark-C13 | `features/automation` | T031 | 计划到点执行；参数正确 | todo |
| T040 | 通知/告警：锁车失败/车门/充电/登录失效 | Spark-C14 | `service/notify` | T035 | 通知可点；铃声/震动可配 | todo |
| T041 | 自动化集成 + 真车回归 | AStudio + 你 | `main` | T034–T040 | 一周日常使用无严重问题 | todo |

## 阶段 P3 · 第四晚（完整产品）

| ID | 任务 | Owner | 模块 / 文件 | 依赖 | 验收 | 状态 |
|---|---|---|---|---|---|---|
| T042 | 四种 AppWidget 真实数据 + 配置页 | Spark-E2 | `widget/` | T020,T031 | 4 尺寸可添加；点击可控车 | todo |
| T043 | 行程/能耗：分段/统计/趋势/清空 | Spark-E3 | `features/trips` | T030 | 里程/能耗与云端一致 | todo |
| T044 | 信标：多信标/车内车外/RSSI/抑制增强 | Spark-E4 | `service/beacon` | T034 | 每个信标独立门槛；可扫描 | todo |
| T045 | 高级设置：8 个用户旋钮 + 高级搜索 | Spark-C15 | `features/settings` | T008,T015 | 改一项立即生效；可恢复默认 | todo |
| T046 | 视觉打磨 + GLM 第二轮走查 | GLM-2 + Spark-B4 | `designsystem`、`features` | T042–T045 | P0/P1 清零；深浅色一致 | todo |

## 阶段 P4 · 第五晚（硬化/发布）

| ID | 任务 | Owner | 模块 / 文件 | 依赖 | 验收 | 状态 |
|---|---|---|---|---|---|---|
| T047 | 性能：启动/滚动/包体/baseline profile | Spark-F5 | `app/`、`designsystem` | T046 | 启动 <1.5s；无卡顿 | todo |
| T048 | 安全：更新签名/日志脱敏/密钥存储审计 | Spark-F6 | `protocol`、`core` | T046 | 无明文 key/token；HTTPS 更新 | todo |
| T049 | 发布构建 + 文档 + 交接 | AStudio | `main`、`docs/` | T047,T048 | release APK；README/FAQ | todo |

## 任务卡模板

```markdown
# TASK-### · <标题>

## Goal
## Read first
## Owned files
## Do not touch
## Contracts
## Acceptance
## Tests
## Handoff
```

