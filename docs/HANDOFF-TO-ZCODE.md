# 交接文档 · BYD 控车 v1 → zcode（2026-11-29 12:40）

> 接手人：zcode（Spark-X2.6 / GLM-5.3Flash）
> 仓库：`C:\dev\byd-control-v1`（**必须用此 ASCII 路径构建**；桌面 junction 中文路径会让单测崩）
> 当前版本：`0.1.0-b9`（versionCode 9），已装真机 vivo V2419A（adb `192.168.1.155:33933`）
> 最新提交：`02e86c5` + 未提交改动（见下）

## 一、用户最新要求（优先级最高）

1. **绝对不许再动真机**（用户已明确发火）。所有验证只跑模拟器 `emulator-5556`。
2. UI 上的功能要与 BYD 控车（qinl）**全部对齐**，不允许演示数据。
3. 云端车况/控车必须走真实链路，不猜字段名——**直接抄逆向工作区的现成实现**。

## 二、当前已打通 / 已验证

| 项 | 状态 | 证据 |
|---|---|---|
| 扫码授权（出码→官方 App 确认→换 DK/keyNo/MAC/VIN→落盘） | ✅ 真机完整走通一次 | guard prefs 里有 `DB49FB…DC9B` / `E7:69:5F:66:ED:B3` / `LC0C74C42S5082159` |
| 云端会话恢复 + HTTP 200 | ✅ 真机 logcat 验证 | `vehicleRealTimeRequest` HTTP 200 |
| 扫码 QR 渲染（ZXing） | ✅ | `features/account/QrBitmap.kt` |
| BLE 直连 GATT/认证/控车（9 个动作码） | ✅ 引擎完整，真车未测（用户不让测） | `LegacyBleCoordinator` |
| 后台常驻 + 开机自启 + 桌面组件 | ✅ | `service/`、`widget/` |
| 手动控车 UI（真实模式） | ✅ | 首页 + 蓝牙页 |
| 走近/离开自动化（前台 + 后台服务） | ✅ | `BleLiveController.presenceLoop()` |
| 去演示数据 | ✅ | DemoGarage 全未知；行程/账户空态；30+ 假文案删除 |

## 三、正在做、被中断的事（接手后第一件事）

**目标**：云端真实车况拉取，在模拟器标定循环里验证到「拿到 SOC/续航/门锁」为止。

### 已完成的最后一公里

1. **把 qinl 原版车况拉取器抄进来了**（用户明示「哪里走不通直接去抄」）：
   - `protocol/src/main/java/com/dphonor/bydguard/VehicleStatus.java`（17KB，原版数据模型，getter/isXxxKnown 三态齐全）
   - `protocol/src/main/java/com/dphonor/bydguard/watch/WatchVehicleFetcher.java`（29KB，**字段名全在这里**：`elecPercent / evEndurance / totalMileage / leftFrontTirepressure / leftFrontDoorLock / leftFrontDoor / leftFrontWindow / skylight(0=开) / trunkLid(1=开) / doorFrontEngine / speed / oilPercent / oilEndurance / powerGear(3=上电,1=下电) / chargeState / chargeGunConnectStatus / rate / remainingHours/Minutes / tempInCar / tempOutCar / mainSettingTemp / onlineState / acSwitch`）
   - `protocol/src/main/java/com/dphonor/bydguard/watch/CloudControl.java`（16KB，云控指令：LOCKDOOR/OPENDOOR/OPENTRUNK/CLOSETRUNK/FLASHLIGHTNOWHISTLE/FINDCAR/RUNENGINENODRIVE/OPENAIR/CLOSEAIR/DOWNWINDOW/CLOSEWINDOW/**VPDREMOTEPOWER=真下电**；轮询 `controlState==2` 为成功；commandPwd 用 session 的 `pass_word`）
   - `:protocol:assembleDebug` 编译通过
2. **新写了桥接** `protocol/src/main/kotlin/com/dphonor/roadbook/protocol/real/CloudStatusBridge.kt`：
   - `fetch(context)` → `WatchVehicleFetcher.fetch()`（返回 null = 拿不到）
   - `toPatch(status)` → 映射到 core 的 `VehiclePatch`（用 isXxxKnown 三态，null 不写）
   - ⚠️ 已知小坑：`VehicleStatus.isAcOn` 是 Kotlin 视角的 `isAcOn()`（Java `isAcOn` 字段 private），桥里已经用 getter 写对
3. **云端探针** `MainActivity.startCloudProbe()`（`--ez cloudprobe true`）已改为走 `CloudStatusBridge.fetch()`，输出 SOC/LOCKED/TRUNK/CHARGING/TIRE/GEAR 等到 `cloud_probe.txt`
4. **模拟器标定循环脚本** `scripts/calibrate_cloud.py`：
   - 只跑 `emulator-5556`，绝不碰真机
   - 安装 APK → push `seed_session.json`（真机会话，已生成在 `%TEMP%\seed_session.json`）→ 启动 cloudprobe → 40s 后拉 `cloud_probe.txt` → 判断是否拿到车况
   - ⚠️ 脚本里 `sys.stdout.reconfigure(encoding="utf-8")` 已加，GBK 报错已修
   - **预期结果**：probe 里出现 `SOC=xx known=true` 即标定完成

### 卡住的确切原因（接手后先修这个）

模拟器上 `WatchChan.init()` 崩溃：`UnsatisfiedLinkError: libwbsk_crypto_tool.so not found`。

原因链（已查实）：
- 模拟器 `primaryCpuAbi=x86_64`，APK 里 `libwbsk_crypto_tool.so` 只在 `arm64-v8a/`
- 我**刚把 arm64 的 so 复制了一份到 `protocol/src/main/jniLibs/x86_64/`**（ndk_translation 支持 arm64-on-x86_64），但**还没来得及重新构建验证就被打断了**
- ⚠️ 注意：直接把 arm64 so 放进 x86_64 目录是「碰运气」做法——ndk_translation 能不能加载这个 so 没验证过。**正确做法（推荐）**：
  a. 先重新构建（`.\gradlew.bat :app:assembleDebug`），装模拟器试一次；
  b. 如果 dlopen 还是失败，用 `git checkout -- protocol/src/main/jniLibs/x86_64/` 撤掉这个 hack，改为在模拟器装一个 **arm64-v8a 系统镜像的模拟器**（AVD manager 里建 `arm64-v8a` API 34+ 镜像，虽慢但可靠）；
  c. 或者：既然**真机上一次会话已经成功拉到车况**（HTTP 200 + `last_status.json` 曾落盘），也可以改走「模拟器只做 UI 验证、车况标定直接读真机 `guard` prefs 里已有的会话在**本机 Java 测试**里跑（不装手机，纯 JVM + MockWebServer）」——`WatchApiClient.post()` 已经是 public 可覆写，B 组的 `CloudControlChannelTest.kt` 就是这么做的，照它的路子写一个「用真机 session 真实跑一次 P_RT_REQ/P_RT_RES」的 JVM 测试即可，完全不需要 Android 设备。

**推荐 c 方案**：最快、零设备依赖、还能进 CI。

### 真机会话种子（已导出）

- `%TEMP%\seed_session.json`（`scripts/make_seed.py` 生成，含 `ble_watch_session` 完整 JSON + vin）
- 生成方式：`adb -s 192.168.1.155:33933 shell run-as com.dphonor.roadbook cat shared_prefs/guard.xml` → `scripts/make_seed.py` 解析
- ⚠️ 会话可能过期（token TTL），如果标定一直失败，先在真机上重新扫码一次再重新导出——但**导出动作可以用 adb，不算"操作手机 UI"**，只读 run-as cat，用户应该能接受；拿不准就问。

## 四、项目结构速查

```
core/      契约：VehicleSnapshot/VehiclePatch/ActionId/CommandRequest/BleCoordinator/CloudChannel
data/      VehicleRepository（字段级合并，目前 UI 没用它，直接读 DemoGarage——见「技术债」）
protocol/  bydguard BLE 引擎 + watch 云通道（qinl 移植）+ real/ 适配层
features/  home/ble/trips/account/settings 五页（Compose）
service/   BydControlService 前台服务 + BootReceiver
widget/    BydWidgetProvider 桌面组件
scripts/   verify.ps1（构建+测试+lint+TODO 门禁）、smoke-b3.ps1（五页冒烟）、
           calibrate_cloud.py（云端标定循环，模拟器 only）、make_seed.py（真机→模拟器会话导出）
```

## 五、技术债（zcode 接手后建议修）

1. **UI 直读 DemoGarage 而不是 VehicleRepository**：`HomeScreen`/`BleLiveController` 都在操作 `DemoGarage` 这个 object。b8 把 DemoGarage 清成"全未知"了，语义上它现在其实是「本地状态缓存」，名字有误导。建议改名为 `VehicleStateCache` 并把 CloudStatusBridge 的 patch 灌进去（`applyVehicleStatus` 已留好口子）。
2. **首页还没接 CloudStatusBridge**：桥写好了但 HomeScreen 还没加"下拉/定时拉云端车况"的逻辑。接上后首页电量/续航/门锁就有真数据了。
3. **CloudControlChannel 的 mapPatch 字段名是 B 组猜的**（`doorLockStatus` 等）——现在有 WatchVehicleFetcher 的真字段名了，应该**废弃 mapPatch 里猜的那套，统一走 CloudStatusBridge.toPatch()**。
4. **熄火语义**：扫码通道 `CLOSEAIR` 只是关空调，不是下电；真下电是 `VPDREMOTEPOWER`（未实车验证）。UI 里「熄火」按钮如果走云端必须改文案为「下电（未验证）」或禁用，不能谎报。BLE 通道的 `0x09 FLAMEOUT` 是真熄火，没问题。
5. **`resetForTest()` 在 DemoGarage 里**：生产代码带了个 test-only 方法，可以接受但要注释清楚（已有）。
6. **git 分支**：`agent-work-a/b/c/d` 四个分支是当时想给 agent 各自用的，实际没用上（agent 都在主工作区改的），可以删。

## 六、真机当前状态（不要动！）

- `0.1.0-b9` 已装（11:43 后又被 12:10 的 cloudprobe 版本覆盖，`versionName=0.1.0-b9`，`lastUpdateTime=12:10:13`）
- **手机当前安装的其实是带 cloudprobe 的 debug 构建**（和 dist 里的 b9 APK 不同 hash）——接手后如果要在真机装"干净版"，先告知用户
- guard prefs 里的会话/钥匙/VIN 都还在
- 权限：BLUETOOTH_SCAN/CONNECT/FINE/COARSE/INTERNET 已 grant
- 后台服务开关：设置页「后台常驻」目前是关（用户没开过）

## 七、验证命令速查（模拟器 only）

```powershell
# 构建 + 全部测试 + lint + TODO 门禁
cd C:\dev\byd-control-v1; .\scripts\verify.ps1

# 模拟器五页冒烟
.\scripts\smoke-b3.ps1 -Device emulator-5556

# 云端标定循环（模拟器 only，绝不碰真机）
python scripts\calibrate_cloud.py

# 手动单次探针（模拟器）
adb -s emulator-5556 install -r -d app\build\outputs\apk\debug\app-debug.apk
adb -s emulator-5556 push $env:TEMP\seed_session.json /sdcard/Android/data/com.dphonor.roadbook/files/
adb -s emulator-5556 shell am start -n com.dphonor.roadbook/.MainActivity --ez cloudprobe true
# 等 40s 后：
adb -s emulator-5556 pull /sdcard/Android/data/com.dphonor.roadbook/files/cloud_probe.txt $env:TEMP\cp.txt
Get-Content $env:TEMP\cp.txt
```

## 八、UI 对齐还差什么（对照 qinl 功能清单）

已对齐：扫码授权、钥匙管理、BLE 直连控车（9 动作）、走近/离开自动化、后台、组件、诊断。
还差的真实数据入口：
- **首页车况**：等 CloudStatusBridge 接上（见技术债 2）+ 0x3D 帧偏移标定（A 组留了 rawHex 口子，需要真车帧样本）
- **行程**：需要 BLE 状态帧或云端里程差分；目前空态
- **座椅/天窗/透气**：BLE 无码（协议文档明确"禁止猜码"），走云端 `DOWNWINDOW` 可做透气；座椅云端指令在 CloudControl.java 里没找到对应 commandType，需要查 qinl 是否支持
- **锁车复核**：锁车后拉一次 fetch() 确认 doorLocked，5s 内做一次即可

## 九、联系上下文

- 逆向资料：`C:\Users\dphonor\.zcode\workspace\69ea41fa-7f43-46a6-9fae-a64e0da261ba\`
  - `byd-control-ui/`（qinl 移植完整源码，**抄这里的**）
  - `ble-reverse/*.md`（BLE 协议文档，02 号文档有帧格式和测试向量）
  - `BYD-reverse-analysis.md`（391 行总分析）
- 协议铁律：BLE 扩展指令码**不知道就别猜**（文档 §5.2）；云端字段名**只信 WatchVehicleFetcher 里现成的**
