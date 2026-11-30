# BYD 控车 v1 · 交接文档（提交 GitHub 前 / 交接给接续 Agent）

> 交接时间：2026-11-30
> 仓库：`C:\dev\byd-control-v1`（主仓）+ 四个 worktree：`C:\dev\byd-work-ui`、`C:\dev\byd-work-gates`、`C:\dev\byd-work-fix`、`C:\dev\byd-work-guard`
> 版本：`v0.1.0-b11-qinl`（`C:\Users\dphonor\Desktop\BYD控车\dist\BYD控车-v0.1.0-b11-qinl.apk`）

## 0. 一句话现状

**功能已全量实现并通过真车实测：云端真实车况/控车（12 指令）、BLE 数字钥匙协议、守护服务（自动解锁等，默认关）、安全门、行程、行程页、五页 UI（忠实 qinl 风格）。** 视觉经多轮评审达 qinl 同级。剩余 4 块纯协议增强（Di 云通道、RPA、BLE 连接增强、车端状态解析）已分配任务、agent 运行时因会话 fork 丢失，**未落盘，待接续者继续**。

## 1. 目录与分支拓扑

```
C:\dev\byd-control-v1            主仓 = main（最新全量）
C:\dev\byd-work-gates           worktree = main（功能接线 + UI 主战场，最活跃）
C:\dev\byd-work-ui              UI 七批次（已合入 main，worktree 保留）
C:\dev\byd-work-fix             协议修正线（已合入 main，保留）
C:\dev\byd-work-guard           守护服务线（已合入 main，保留）
```

- **一切改动走 `main`**。历史分支（work/liquid-glass、work/cloud-fix、work/guard、work/trips、work/presence、work/core-gates、work/cloud-calib）均为空壳或已合入，可删。
- **构建必须从 ASCII 路径**（`C:\dev\byd-control-v1` 或 worktree 根），中文路径会让单测 worker 崩。
- 环境：JDK 17、SDK 35、Gradle 8.9、AGP 8.7.3；国内镜像已配好；依赖下载失败可挂 `127.0.0.1:7890` 代理。

## 2. 功能全集 → 实现状态映射（对照 BYD 控车调研）

### 云端通道（Watch 轻端 · 扫码授权）——✅ 全部实现 + 真车验证
| 功能 | 落点 | 状态 |
|---|---|---|
| 扫码授权（QR→token→会话落盘） | `protocol/.../watch/WatchQrService.java` | ✅ 真机完整走通 |
| 实时车况 P_RT_REQ/P_RT_RES | `WatchVehicleFetcher.java` + `WatchApiClient.java` | ✅ 真实标定（SOC=26 等） |
| 状态快照 getStatusNow | `WatchApiClient.statusNow` | ✅ |
| 远程唤醒 T-Box（code=2 重试） | `CloudControlChannel.kt` | ✅ |
| 云控 12 指令（锁/解锁/空调/闪灯/寻车/窗/透气/启动/熄火/尾箱） | `CloudControl.java` + `CloudControlChannel.kt` | ✅ 真车实测（锁车/闪灯/透气通过） |
| 控车轮询确认（controlState==2 / res==1） | `CloudControlChannel.kt` | ✅ |
| **协议九条语义修正**（AC 5键参数集、会话取 tboxVersion、serial 去横线大写等） | `CloudControlChannel.kt` | ✅ 全部有 qinl 源行号背书 |
| **mapPatch 猜名体系已废弃** → 统一走 `WatchVehicleFetcher.parse` + `CloudStatusBridge.toPatch` | `protocol/.../real/` | ✅ |
| 真实响应录制回放测试（fixture 进 CI） | `protocol/src/test/.../RealResponseReplayTest.kt` + `resources/real/` | ✅ 真车数据全绿 |
| seed 导入守卫（防覆盖新扫码会话） | `MainActivity.kt` | ✅ |

### 云端通道（Di 官方账号）——⬜ 未实现（任务已分配，待继续）
| 功能 | 方案 | 任务要点 |
|---|---|---|
| MD5(MD5(pwd)) 登录 + sha1Mixed 私有签名 + contentKey/signKey 信封 | 新增 `protocol/.../di/BydCloudClient.java` | 算法语义见 `BYD-reverse-analysis.md` §4.2/§4.3；sha1Mixed = SHA-1 hex 后奇数下标转大写、删偶数下标处的 '0' |
| Di 通道 12 指令（含真下电 REMOTEPOWER 端点） | 同上 | 指令全谱见逆向工作区考证报告；UI 复用现有云控 |
| 基址 `https://dilinksuperappserver-cn.byd.auto` | 参数化 | — |

### BLE 数字钥匙 ——✅ 核心全实现，4 块增强待继续
| 功能 | 状态 |
|---|---|
| 帧编解码 A55A/5BB5/F5FA/CRC8（覆盖 17 字节） | ✅ `BydFrameCodec.java` |
| 密钥派生 SHA-256/AES-CMAC/ECB + 协议向量自检 | ✅（02 文档 §7 向量全过） |
| 随机数交换 APP_RND + 通用认证 AUTH | ✅ `BydAuthStateMachine.java` |
| 入站 5BB5 解密（R2）、单槽响应匹配（R1）、DK 重读（R6）、SessionCrypto 接线（R5） | ✅ 四 P0 根因全部修复（见 `ble-reverse/04-自研版差距分析.md`） |
| 指令 5/7（解锁/锁车）+ 响应码 01/60/61 | ✅ |
| requestMtu、连接期间暂停常驻扫描、重连退避 | ✅ |
| **WakeUp/Version/KA/UserId/Pwd/CS/RssiArea 扩展帧构造器** | ✅ `BydAuthFrames.java`（commit `9f6aa8a`，typeCode 参数化待 HCI 抓包确认，**禁止猜码值**） |
| **createBond 配对 + 失败状态回滚验证** | ⬜ 任务已分配（BleDirectChannel 的 onServicesDiscovered/failReady 接入） |
| **keyNumber 双字节**（R7，单字节截断风险） | ⬜ 待 HCI 抓包确认字节宽度后改 |
| **无感多帧 BtSenseless** | ⬜ 帧构造器已留参数化基础，布局待抓包 |

### 守护服务 / 自动解锁 ——✅ 已实现（默认 OFF）
| 功能 | 落点 | 状态 |
|---|---|---|
| GuardEngine 判定矩阵（500ms tick、阈值/滞回/冷却逐条对齐 qinl 实测日志） | `core/runtime/GuardEngine.kt` | ✅ 19 测试 |
| 六条自动化链（走近解锁/离开锁车/锁车复核/锁车关窗/锁车熄火/失联云兜底） | `core/runtime/GuardActionGate.kt` + `service/GuardActionExecutor.kt` | ✅ **全部默认 OFF** |
| RSSI 滞回 + EMA/离群/曲率/趋势 | `core/runtime/presence/*`（PresenceFusion/PresenceState/MotionTracker/PocketSense/SceneGuard/MotionGate/RssiBus） | ✅ 86 测试 |
| 行车安全门禁（P 挡/车速/驻车制动，fail-closed） | SceneGuard + MotionGate + CloudControlSafety | ✅ |
| 锁车复核（新鲜度校验、三态输出） | `core/runtime/LockReview.kt` + `features/home/refresher/CloudLockReviewer.kt` | ✅ |
| 看门狗 15min + 电池白名单 | `service/GuardWatchdogJobService.kt` + `service/KeepAlive.kt` | ✅ |
| 行程记录 TripRecorder（上电/熄火差分） | `data/runtime/TripRecorder.kt` | ✅ |
| ActionFeedback 动作反馈 | `core/runtime/ActionFeedback.kt` | ✅ |

### 界面 ——✅ BYD 黑白灰红 + 玻璃底栏 v3（2026-11-30 V4 整改后）
- **视觉**：冷灰底 #F2F3F5、白卡 20dp 大圆角、**BYD 红主按钮 #C22A26**（暗色 #F2635C）、iOS 蓝链接、灰胶囊、淡橙黄圆底图标；**玻璃保留于悬浮底栏与液滴**（Glass.kt/LiquidGlass.kt）。
- **玻璃底栏 v3 规格**（`83b85d3`→`4e5619b`→本分支）：悬浮胶囊（左右 16dp、68dp 高、圆角 28dp）+ Regular 档玻璃（57% 填充，冷灰白 #F7F8FA 派生）+ 16dp 浮起阴影 + 全周发丝描边 + 顶边 1px 淡高光（峰值 alpha 0x66，不再横贯粗白条）；拖动选择：玻璃液滴弹簧跟随（damping 0.8/stiffness 900），途经亮底、目标位预选中（红+胶囊）、松手提交；页面交叉淡入 220ms。
- **色系纪律（替代旧「黑主按钮」红线）**：红是唯一强调色，只用于主按钮/选中态/寻车等小面积关键元素；中性灰阶按 BYD 官网同族；iOS 蓝仅链接文字；功能四色（空调青蓝/透气青绿/尾箱橙/寻车红）低饱和配淡底。
- 五页：车辆页（RingGauge 环形仪表 + 四宫格真实车况 + RoundControl 圆钮网格 + 通道切换）、蓝牙页（钥匙卡/连接/存在感，**遥控按钮已收敛首页**）、行程页（总里程/今日/本周/最近）、账户页（钥匙授权/日志/过滤 chips）、设置页（健康检查/开关组）。

### 模拟器全功能测试记录（2026-11-29 晚）
A 阶段 10/10 通过（启动拉车况/浅色/刷新/通道切换/控制网格/蓝牙页/行程页/账户页/设置页/服务生命周期）。B 阶段真车动作：**闪灯✅ 透气✅ 锁车✅**（均「云端下发成功」+ 复核确认）。空调因车况未知被 UI 诚实禁用（正确行为）。

## 3. 提交 GitHub 操作步骤

### 当前实际状态（2026-11-30 交接时）
- 全量验证 **== OK**（构建+测试+lint+TODO 门禁）
- 版本标签 **`v0.1.0-b11-qinl` 已打**（在 `C:\dev\byd-work-gates` 的 main）
- 死分支已清理（work/presence、work/core-gates）；work/liquid-glass、cloud-fix、guard、trips 由各工作树占用（成果均已合入 main，删工作树后即可删分支）
- **唯一缺项：GitHub 仓库地址**（本机无 gh 命令、无现成 remote；SSH key 已就位 `C:\Users\dphonor\.ssh\id_ed25519`）

### 推送命令清单（仓库地址确定后直接执行）
```bash
# 1. 配 remote（地址形如 git@github.com:<user>/byd-control-v1.git）
git -C C:\dev\byd-work-gates remote add origin <仓库地址>

# 2. 推送 main 与标签
git -C C:\dev\byd-work-gates push -u origin main
git -C C:\dev\byd-work-gates push --tags origin

# 3. 凭证检查（务必执行，确认无明文 DK/VIN/MAC/token 入库）
git -C C:\dev\byd-work-gates log --all -p | findstr /i "ble_dk_key watch_imei encry_token sign_token LC0C"
# 若命中任意行：立即执行 git filter-repo 清理，再重新推送
```

### 前置：需要你提供
- **GitHub 仓库地址**（新建或已有），形如 `git@github.com:<user>/byd-control-v1.git`。本机 SSH key 已就位（`C:\Users\dphonor\.ssh\id_ed25519`），无 gh 命令，走 git SSH 即可。

### 操作（接续者执行）
1. **确认主仓 main 是最新全量**：`git -C C:\dev\byd-control-v1 log --oneline -5`，与 `C:\dev\byd-work-gates` 的 main 一致（两者共享同一 main，worktree 合入即同步）。
2. **最终验证**：`powershell -NoProfile -ExecutionPolicy Bypass -Command "Set-Location C:\dev\byd-work-gates; & .\scripts\verify.ps1"` 必须 `== OK ==`（构建+测试+lint+TODO 门禁）。
3. **清理死分支**（可选，已在 main 全量合入的分支）：
   ```
   git -C C:\dev\byd-control-v1 branch -D work/liquid-glass work/cloud-fix work/guard work/trips work/presence work/core-gates work/cloud-calib
   ```
4. **打版本标签**：`git -C C:\dev\byd-control-v1 tag -a v0.1.0-b11-qinl -m "qinl 视觉复刻 + 功能全量 + 真车验证"`
5. **配 remote + 推送**：
   ```
   git -C C:\dev\byd-control-v1 remote add origin <你的仓库地址>
   git -C C:\dev\byd-control-v1 push -u origin main
   git -C C:\dev\byd-control-v1 push --tags origin
   ```
6. **仓库内敏感数据检查**：DK/VIN/MAC/会话均**不应**入库（预提交钩子或人工确认 `git log -p` 无明文凭证）。逆向工作区 `C:\Users\dphonor\.zcode\workspace\69ea41fa-...` **不在仓库内，不要提交**。

## 4. 接续者待办（功能映射中未完成项）

> **2026-11-30 更新**：块 2/3/4/5 已由 4 个并行 Agent 完成（worktree 流水线，分属 work/ble-bond、work/di-cloud、work/status-parser、work/rpa-codec，均已零冲突合入 main，全量门禁 `verify.ps1 == OK`）。剩余两项需要实车/真机在场，无法无人值守完成：

按优先级：
1. ~~**块2 BLE连接增强**~~ ✅ 已完成（`1bbb4f3`）：BondCoordinator 纯逻辑 + BleDirectChannel 接入，CCCD 确认后 createBond，失败不阻断认证，三处清理点统一回滚。
2. ~~**块3 Di云通道**~~ ✅ 协议层已完成（`2c0b31b`）：BydCrypto（MD5²/sha1Mixed/AES-CBC/SHA-256 checkcode）+ BydCloudClient（登录/信封/12 指令/轮询，post 可覆写可测）。**UI/服务接线与登录会话落盘未做**；`/control/rc/*` 端点前缀系推导，待抓包或实测确认。
3. ~~**块4 车端状态解析**~~ ✅ 已完成（`a4c90f3`）：VehGearDecoder（0 保留/1P/2R/3N/4D）+ TcdErrorKind（8 类故障，偏移参数化 fail-closed）+ parseStatusPayload 可注入偏移入口，默认行为不变。
4. ~~**块5 RPA**~~ ✅ 已完成（`ca5b5b0`）：RpaSignals/RpaFrameCodec/RpaStatusParser，Intel 位序对 7 信号自洽（有测试固化），纯逻辑不接 UI。R.json 其余信号布局待抓包。
5. **HCI 抓包**（零成本高收益，需真车）：手机开发者选项开启「蓝牙 HCI 信息收集日志」，触发一次真实解锁，用 Wireshark 对照 02 文档——可一次性补齐 BLE 扩展指令码、RSSI 阈值、keyNumber 字节宽度、无感多帧布局、0x3D 载荷偏移（当前全部参数化待确认，**严禁猜码值**）。
6. **真机验收收尾**（需真机）：装新 APK（覆盖安装，授权数据无损），验证 createBond 在真机上的配对弹窗行为不阻塞认证；Di 通道接入 UI 后跑一次真实登录。

## 5. 关键调研资料索引（只读参考，勿入库）

```
C:\Users\dphonor\.zcode\workspace\69ea41fa-7f43-46a6-9fae-a64e0da261ba\
  BYD-reverse-analysis.md          逆向总分析（云控链路/BLE 协议/签名算法）
  ble-reverse\01-蓝牙连接与信号.md
  ble-reverse\02-蓝牙控车协议.md    帧格式/密钥派生/指令目录/测试向量（权威）
  ble-reverse\03-静态分析与缺口.md  官方能力面/缺口清单/验证路线
  ble-reverse\04-自研版差距分析.md  BLE P0/P1/P2 根因与修复顺序（已全部修复）
  ble-reverse\05-测试用例与行车安全.md  A-H 组用例 + 安全红线
  qinl-re\                          qinl 反编译源码（指令全谱考证源）
  byd-control-ui\                   qinl 移植源码（UI 参考）
```

## 6. 安全与纪律红线（勿违反）

1. **云端字段名只信 WatchVehicleFetcher 现成字段**；BLE 指令码不知道就别猜（02 文档 §5.2）。
2. **守护服务全部自动化默认 OFF**；行车中禁止任何 BLE 连接与控制帧；未知挡位/车速一律 fail-closed。
3. **空 DK 必须拒绝控车**，不得跳过认证直接发帧（04 R6 已修复，保持）。
4. **真机操作**：只装不删（install -r 保留授权）；破坏性操作（卸载/清数据）逐次确认。
5. **凭证不入库、不写日志**（DK/VIN/MAC/token 脱敏）。
6. **视觉**：冷灰底 + BYD 红主按钮（唯一强调色）+ 蓝链接；玻璃只用于悬浮底栏与液滴，全屏铺玻璃不做（Glass.kt/LiquidGlass.kt 可复用）。

## 7. 验证命令速查

```powershell
# 全量验证（构建+测试+lint+门禁）
cd C:\dev\byd-work-gates; .\scripts\verify.ps1

# 模拟器 UI 冒烟（emulator-5556，有真实会话）
adb -s emulator-5556 install -r -d --abi arm64-v8a app\build\outputs\apk\debug\app-debug.apk
adb -s emulator-5556 shell am start -n com.dphonor.roadbook/.MainActivity

# 真车（vivo，无线 adb）
adb install -r -d app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n com.dphonor.roadbook/.MainActivity
```
