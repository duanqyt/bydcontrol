# BYD 控车 v1 · 共享工作区

这是「重做版」的统一根目录。AStudio、zcode（Spark x2.6 / GLM 5.3 Flash）和人都以这里为唯一事实来源。

> **v1.1 已按 5 位评审 Agent 的意见修订。** 评审纪要见 [docs/REVIEW-2026-11-28.md](docs/REVIEW-2026-11-28.md)；v1.0 存档在 `docs/archive/`。

## 先读什么

1. **[docs/BLUEPRINT.md](docs/BLUEPRINT.md)** — 产品架构、UI 架构、核心契约、Agent 协作协议、通宵执行计划。**所有实现以它为准。**
2. **[tasks/BOARD.md](tasks/BOARD.md)** — 任务板：B0–B5 批次、ID、负责人、依赖、验收、状态。
3. **[design/tokens.json](design/tokens.json)** — 设计 token（颜色/字号/间距/圆角/动效）。
4. **[docs/FEATURE-PARITY.md](docs/FEATURE-PARITY.md)** — 目标 App 功能逐项对照（P1/P2/P3）。
5. **[docs/UX-PARITY.md](docs/UX-PARITY.md)** — 10 个关键任务的步骤级 UX 对照。
6. **[docs/ADR.md](docs/ADR.md)** — 架构决策记录；改契约先加 ADR。
6. **[docs/AGENT-PROMPT.md](docs/AGENT-PROMPT.md)** — 给 Spark / GLM 的提示词模板与第一批派发。
7. **[docs/HANDOFF-TEMPLATE.md](docs/HANDOFF-TEMPLATE.md)** — 每个任务的交接格式。
8. **[docs/DEFINITION-OF-DONE.md](docs/DEFINITION-OF-DONE.md)** — 什么叫「做完」。

## 三条硬规则

- **一个任务一个分支/工作树。** 不允许 20 个 Agent 同时改同一个工作目录。用 `git worktree` 或独立 clone，合并由 AStudio 统一做。
- **共享文件有唯一 owner。** `settings.gradle.kts`、根 `build.gradle.kts`、`AndroidManifest.xml`、`strings.xml`、导航图、`tokens.json` 只能由集成角色改；其他人提交变更请求。
- **接口先行。** 先定 `core` 的契约和 fake，再让 feature 并行开发；任何跨模块改动先改契约文档，再改代码。

## 目录约定

```
byd-control-v1/
  app/                 # 单 Activity、DI、导航、服务装配
  core/                # 纯 JVM：model / domain / 契约 / 注册表 schema
  data/                # Android：Repository、DataStore、Room、EncryptedPrefs
  protocol/            # ble / cloud / key 三个包（含 fake）
  designsystem/        # tokens、theme、组件、图标
  features/            # home / ble / trips / account / settings / onboarding
  widget/              # 四种 AppWidget
  service/             # 前台服务、开机、自动化引擎
  testing/             # fake、fixture、测试工具
  docs/                # 架构、UI、协议、验收
  tasks/               # 任务板与交接
  design/              # token、截图、走查记录
  scripts/             # verify.ps1 等
```

## 构建

环境：JDK 17、Android SDK 35、Gradle 8.9（wrapper）、AGP 8.7.3、Kotlin 2.0.21。

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat test lintDebug
```

- **Windows 构建必须从 `C:\dev\byd-control-v1` 跑**（它是指向本目录的 junction）。中文路径会让 Android 单测 worker 报 `ClassNotFoundException`；Desktop 路径只用于浏览/编辑。
- 国内网络走腾讯 Gradle 镜像；依赖走阿里云 Maven 镜像。下载失败时可给 Gradle 挂 `127.0.0.1:7890` 代理。
- 当前 `applicationId` 是 `com.dphonor.roadbook`，用于和旧版 `com.dphonor.bydcontrol` 并存；发布前再定最终包名。
- 中文路径已加 `android.overridePathCheck=true`，但测试仍必须走 ASCII junction。

## 当前状态

- 架构与 UI 规范：**v1.1 已定稿**（经 5 位 Agent 评审修订）。
- 代码：**B3/B4/B5 已完成（Demo APK）** — 5 个页面（Home/BLE/Trips/Account/Settings）全部接入，含演示车态、扫码/登录演示、健康检查、行程/能耗、设置搜索；真车 BLE/云仍未接入。
- 并发：20 个 Agent 分 B0–B5 使用，**峰值 5–6 个同时活跃**；B1/B2/B3 已按批次合并。
- 验证：`assembleDebug` 绿；core/data/protocol/testing 共 28 个唯一单测通过；lint 0 error；模拟器五页 smoke 5/5 PASS。
- APK：[`dist/BYD控车-v0.1.0-b3-demo.apk`](dist/BYD控车-v0.1.0-b3-demo.apk)（10 MB，versionCode 3）。
- 下一版 P1：真实 BLE/钥匙/云、车况映射、手动控车、安全联锁、真车 smoke。
