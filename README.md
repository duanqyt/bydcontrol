# BYD 控车 · 第三方 Android 客户端

面向比亚迪车辆的第三方 Android 控车客户端：**BLE 数字钥匙直连 + 云端控车 + 存在感自动化守护**。
最小 SDK 26 / 目标 SDK 35；`applicationId` 为 `com.dphonor.roadbook`。

## 当前状态（2026-12-03，HEAD `055573f`）

架构定型、真实链路已接入、全量验证绿：**547 单测 0 失败 + lint 绿 + APK 构建 11.6MB**。
`41b5111..055573f` 区间已完成 25 个整改 commit：P0/P1 差距整改、守护算法修复、UI token 收口与文案资源化、测试基建修复（详见 [docs/GAP-ANALYSIS-20261202.md](docs/GAP-ANALYSIS-20261202.md) 尾部落地记录）。

### 已接入功能

- **BLE GATT 直连**：蓝牙直连车辆、0x28 辅助状态 / 0x3D 车况帧、0x32 锁状态帧（关窗确认后学习全关值，fail-closed 不猜开窗侧）、0x36 车况帧（StatusSubscriber 主动订阅，不等 12.5 分钟被动推送）；BLE 通道失败可云端兜底（解锁 OPENDOOR 幂等 + 60s 冷却）。
- **云端控车 Watch 通道**：解锁/锁车/后备箱/空调/寻车等云指令下发与状态回读；`VPDREMOTEPOWER`（锁车后熄火）有运行时开关，默认禁用待真机验证。
- **自动化守护 GuardEngine**：走近解锁 / 离车锁车 / 失联补锁 / 锁车复核（LOCK_RECHECK ≤3 次）/ 锁车自动关窗，全部默认 **OFF**。
- **扫码授权**：蓝牙页扫码写入车机授权（已清理假二维码 Demo 分支）；账户页 Di 官方账号通道为只读状态入口（不发网络请求）。
- **行程记录**：里程/能耗/轨迹快照页（Trips），车况缓存驱动。
- **桌面 Widget**：6 键（解锁/锁车/后备箱/空调/闪灯/寻车）+ 动态状态行（锁态/已发出反馈）。

### 模块结构

```
bydcontrol/
  app/                 # 单 Activity、DI、导航、服务装配（AppShell/AppRuntime）
  core/                # 纯 JVM：model / domain / GuardEngine 守护引擎契约
  data/                # Repository、DataStore、guard prefs（AutomationSettings）
  features/            # home / ble / trips / account / settings / onboarding
  protocol/            # ble / cloud / key 三包：真实通道 + fake（含 DiCloudChannel 双通道路由）
  service/             # 前台服务、开机自启、BydControlService 自动化执行链
  designsystem/        # tokens、theme、组件、图标（ds_ 资源化文案）
  widget/              # 桌面 Widget（BydWidgetProvider）
  testing/             # fake、fixture、测试工具
```

## 构建

环境：**JDK 17**、Android SDK 35、Gradle 8.9（wrapper）、AGP 8.7.3、Kotlin 2.0.21。

> **Windows 构建必须用 `C:\bydc`**——它是指向本仓库的 NTFS junction（纯 ASCII 路径）。
> 中文路径（`Desktop\BYD控车\`）会让 Windows GBK 系统编码与 Gradle daemon 的 UTF-8 argfile 冲突，
> 单测 worker 报 `ClassNotFoundException`。所有构建/测试命令都在 `C:\bydc` 下跑。

```powershell
Set-Location C:\bydc          # junction，不要 cd 到中文 Desktop 路径
.\gradlew.bat :app:assembleDebug
```

国内网络依赖走阿里云 Maven / 腾讯 Gradle 镜像（已配好），无需额外代理。

## 测试

```powershell
Set-Location C:\bydc
.\gradlew.bat test            # 547 用例，0 失败
.\gradlew.bat lintDebug       # 0 error
```

### 模拟器 smoke（5 页）

`scripts/smoke-b3.ps1` 自动装 APK + intent 直跳各页 + uiautomator 断言：

```powershell
Set-Location C:\bydc
.\gradlew.bat :app:assembleDebug
.\scripts\smoke-b3.ps1        # 需要 adb 可用 + 模拟器/真机在线
```

覆盖 5 页：home（车控）、ble（走近场景）、trips（里程）、account（钥匙）、settings（健康检查）。
夜间真机回归另见 `scripts/night_resource_monitor.ps1`。

## 自动化开关

**走近解锁 / 离车锁车默认 OFF**——装上即用行为与手动操作完全一致，用户手动开启才生效（安全铁律 1）。

开启路径：**蓝牙页 → 存在感场景**，打开「走近解锁」/「离开锁车」开关；阈值（进入/离开 dB）同页可调。
设置页只显示只读状态行，不重复提供开关（唯一入口在蓝牙页）。

其他自动化子开关（锁车熄火/自动关窗/云端兜底等）同样默认 OFF，且 `VPDREMOTEPOWER` 熄火云指令另有运行时开关（`cloud.engine_stop.enabled`），默认禁用，真机验证通过前不会被发出。

## 安全声明（真机/夜间测试必读）

- **不要在真实车辆上调试「发控车指令」的代码路径**，除非你明确知道当前 commit 只走了 fake/演示分支。开发期默认：
  - 单测/编译/模拟器验证不发任何真实控车帧；
  - 真机验证只做「读车况/连蓝牙/扫授权」等只读操作，控车指令需显式切换 REAL 模式并确认车辆环境安全；
  - 夜间测试注意：走近解锁/离车锁车开启后，手机靠近车辆会真实触发动作——在小区/车库等公共环境测试前先关闭全部自动化开关。
- BLE 通道的透气（WINDOWS_VENT）无回执，App 会提示切云端；云端透气需已熄火。
- 守护引擎的重试封顶一次 + LOCK_RECHECK ≤3 次，是为防「补发风暴」，不是允许无人值守。

## 文档索引

### 2026-12-02 整改基线报告（4 份）

| 文档 | 内容 |
|---|---|
| [docs/GAP-ANALYSIS-20261202.md](docs/GAP-ANALYSIS-20261202.md) | 功能差距分析 + P0/P1 整改落地记录（8 项已落地 + 移交/遗留清单） |
| [docs/BLE-ALGO-PROPOSAL-20261202.md](docs/BLE-ALGO-PROPOSAL-20261202.md) | BLE 守护算法提案 + 落地记录（6 commits / 20 用例 / 偏差修正说明） |
| [docs/CODE-AUDIT-20261202.md](docs/CODE-AUDIT-20261202.md) | 全量代码审计：11 模块、高危/中危/低危分级与修法建议 |
| [docs/UI-ISSUES-20261202.md](docs/UI-ISSUES-20261202.md) | UI 瑕疵清单：P0×3 / P1×48 / P2×11，含资源化/token/无障碍专项 |
| [docs/ROADMAP-20261203.md](docs/ROADMAP-20261203.md) | **待办清单**：真机验证 / 算法后续 / 功能接入 / 安全硬化 / UI 剩余 / 发布计划 |

### 架构与规范

- [docs/BLUEPRINT.md](docs/BLUEPRINT.md) — 产品架构、UI 架构、核心契约、Agent 协作协议
- [docs/FEATURE-PARITY.md](docs/FEATURE-PARITY.md) — 目标 App 功能逐项对照（P1/P2/P3）
- [docs/UX-PARITY.md](docs/UX-PARITY.md) — 10 个关键任务的步骤级 UX 对照
- [docs/ADR.md](docs/ADR.md) — 架构决策记录；改契约先加 ADR
- [docs/PARITY-AUDIT.md](docs/PARITY-AUDIT.md) — 功能对齐审计
- [docs/DEFINITION-OF-DONE.md](docs/DEFINITION-OF-DONE.md) — 什么叫「做完」
- [design/tokens.json](design/tokens.json) — 设计 token（颜色/字号/间距/圆角/动效）
- [tasks/BOARD.md](tasks/BOARD.md) — 任务板（B0–B5 批次、依赖、状态）

## 三条硬规则（仍然有效）

- **一个任务一个分支/工作树。** 不允许多个 Agent 同时改同一个工作目录。用 `git worktree` 或独立 clone，合并由集成角色统一做。
- **共享文件有唯一 owner。** `settings.gradle.kts`、根 `build.gradle.kts`、`AndroidManifest.xml`、`strings.xml`、导航图、`tokens.json` 只能由集成角色改；其他人提交变更请求。
- **接口先行。** 先定 `core` 的契约和 fake，再让 feature 并行开发；任何跨模块改动先改契约文档，再改代码。

## 目录速查

| 路径 | 说明 |
|---|---|
| `docs/` | 架构、协议、整改报告、ADR、交接模板 |
| `scripts/` | verify.ps1（一键门禁）、smoke-b3.ps1（模拟器 smoke）、夜间资源监控 |
| `design/` | token、截图、走查记录 |
| `tasks/` | 任务板与交接 |
| `dist/` | 历史交付 APK（当前已移除，构建产物在 `app/build/outputs/apk/debug/`） |
