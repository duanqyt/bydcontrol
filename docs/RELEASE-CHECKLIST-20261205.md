# Release 检查清单（ROADMAP E7 · 2026-12-05）

> 用途：产出 `0.2.0-rc1`（versionCode 20）及之后任何 release 包前逐条执行。
> 分发级别定义见 docs/DISTRIBUTION-20261205.md（内测级起才需要本清单全过）。
> **当前状态：构建脚本就绪，无真实 keystore——本清单 N1 未完成前不出 release 包。**

## 1. 签名（N1）

| # | 项 | 操作 | 状态 |
|---|---|---|---|
| S1 | keystore 生成 | `keytool -genkeypair -v -keystore bydc-release.keystore -alias bydc -keyalg RSA -keysize 2048 -validity 10000`；密码与仓库完全隔离 | ❌ 无 key |
| S2 | 凭据注入 | 环境变量或 gradle.properties 本机私有段设置四项：`BYDC_STORE_FILE` / `BYDC_STORE_PASSWORD` / `BYDC_KEY_ALIAS` / `BYDC_KEY_PASSWORD`（app/build.gradle.kts signingConfigs 已接线） | ✅ 占位就绪 |
| S3 | key 不进仓库 | keystore 路径在仓库外（或 .gitignore）；确认 `git status` 干净 | 构建时检查 |
| S4 | 泄漏预案 | key 保管人/备份位置/轮换步骤三行写进私有文档（不进仓库） | ❌ 随 key 生成 |

## 2. 版本号（N2）

| # | 项 | 值 | 状态 |
|---|---|---|---|
| V1 | versionName | `0.2.0-rc1` | ✅ 已配置 |
| V2 | versionCode | `20`（单调递增，不回退） | ✅ 已配置 |
| V3 | 命名规范 | 语义化版本；禁 `b13-log` 流水后缀 | ✅ |

## 3. 构建质量门（每版必跑）

| # | 项 | 命令 | 通过标准 |
|---|---|---|---|
| Q1 | core 单测 | `.\gradlew.bat :core:test --console=plain` | 全绿（当前 346 项） |
| Q2 | debug 包 | `.\gradlew.bat :app:assembleDebug --console=plain` | BUILD SUCCESSFUL |
| Q3 | lint | `.\gradlew.bat :app:lintDebug --console=plain` | 无 Error |
| Q4 | release 编译 | `.\gradlew.bat :app:assembleRelease --console=plain`（需 S1/S2 完成） | BUILD SUCCESSFUL + 无 R8 missing class 报错 |
| Q5 | 包验收 | `aapt dump badging app/build/outputs/apk/release/app-release.apk` | versionName/versionCode/signature 与 §2/S2 一致；`allowBackup=false` |

## 4. 真机验证（V1-V5 关联，ROADMAP §1）

| # | 项 | 对应 ROADMAP | 通过标准 |
|---|---|---|---|
| M1 | 走近解锁/离车锁车端到端 | V1 | 走远锁车 ≤8s、走近解锁 ≤6s、单周期 LOCK ≤1 次 |
| M2 | 云端兜底真车标定 | V2 | BLE 失败样本窗/60s 冷却按预期触发 |
| M3 | 20 次开关锁 smoke | V3 | 全量 20 次 + 3 次失败恢复通过 |
| M4 | 熄火云指令 | V4 | 真机确认后启用 `cloud.engine_stop.enabled` |
| M5 | widget 关尾门 | V5 | 云端 CLOSETRUNK 入口确认或明确不支持 |
| M6 | release 包安装 | 本清单新增 | release（R8 收缩后）包真机安装、登录、扫描、手动解锁/锁车各一次；对照 debug 包行为无回归（重点：org.json 云响应字段、BLE 帧解析在收缩后仍正常——proguard 已 keep org.json 但仍需冒烟） |

## 5. E5 性能指标（真机 measure，未完成不阻塞发版）

| # | 项 | 目标 | 工具 | 状态 |
|---|---|---|---|---|
| P1 | 冷启动耗时 | <1.5s | Macrobenchmark `startup` | ❌ 需真机 |
| P2 | 日耗电 | <3% | battery historian / 系统电量页 24h | ❌ 需真机 |
| P3 | baseline profile | 已知热点预编译 | baselineprofile 插件 + 真机 profile 生成 | ❌ 未引入（需新插件依赖 + 真机生成 profile；E5 记 partial） |

## 6. 出包步骤（全部勾完才执行）

1. 确认 §1 S1-S3、§2 V1-V3、§3 Q1-Q5 全部 ✅；
2. `git tag v0.2.0-rc1`（版本号与 §2 一致）；
3. `.\gradlew.bat :app:assembleRelease --console=plain`；
4. APK 归档（含 `aapt dump badging` 输出截图/文本留档）；
5. 按 docs/DISTRIBUTION-20261205.md 对应级别核对门禁后分发。
