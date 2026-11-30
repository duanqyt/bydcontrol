# BYD 蓝牙全链路逆向：整理稿

> **仓库归档说明（2026-11-30）**：本目录已作为**脱敏版**存入本仓库，作为协议实现与测试的权威依据。
> - 真实敏感项（VIN / MAC / 内网 IP / 用户名）已替换为占位；协议测试向量、字段名、公开端点保留原样（已复扫验证零残留）。
> - **使用约定**：协议事实以 `02-蓝牙控车协议.md` + `byd_ble_reference.py` 自检为准（可执行向量是判定标准）。BLE 扩展指令码、官方 RSSI 阈值、keyNumber 字节宽度、无感多帧布局均未取到——实现中一律参数化 + 标注「待 HCI 抓包确认」，**严禁猜码值**（02 文档 §5.2）。
> - **安全红线**：复刻协议仅用于自己的车辆与账号；必须保留操作审计、二次确认、行车中禁止连接与控制、未知挡位/车速 fail-closed。

> 整理日期：2026-11-21
> 样本：`com.byd.aeri.caranywhere` 9.18.1（581）
> 范围：蓝牙连接、信号采集与判定、蓝牙控车协议
> 用途：给后续实现（后端 / UI / 新 agent）作为事实基线

本目录是对本轮新增发现的**整理归档**，与工作区已有的 `BYD-reverse-analysis.md`（总览报告）互补：那份偏整体架构与云控，这份专做蓝牙，并把每一条结论的证据等级标出来。

---

## 一、本轮新增的关键发现

### 1. `libJniBtLib.so` 的 ELF 段表被壳篡改（决定性证据）

这不是"反汇编没输出"，而是文件结构被破坏：

| 项 | 实测值 |
|---|---|
| 文件大小 | 704,736 字节 |
| 格式 | ELF64 little-endian AArch64 |
| `e_shoff` / `e_shentsize` | 704480 / 64 |
| `e_shnum` | **4**（正常共享库通常 25+） |
| 段 [1] | 类型 `SHT_NOBITS`(8)，`addr=0`，`off=0`，`size=704736`（等于整个文件） |
| 段 [2] | `SHT_STRTAB`，`off=0xb8a8`，`size=63740` |
| 段 [3] | 类型 `0x6`，`off=0xabe50`，`size=528` |

`llvm-objdump -h` 直接报错 `invalid sh_type for string table section [index 1]: expected SHT_STRTAB, but got SHT_NOBITS`；符号表为空；没有 `.text` / `.rodata` / `.dynsym`。

结论：**代码段与只读数据被整体加密/压缩进一个数据块，只有字符串表是明文**。这解释了此前的矛盾现象——能抽出 336 个 `BtJniUtils_*` 函数名，却拿不到任何函数体、指令码常量、RSSI 阈值。

### 2. 只有 BLE 库被单独加固（重要洞察）

用同一套解析逐个验证其余关键原生库：

| 库 | 段表 | 说明 |
|---|---|---|
| `libJniBtLib.so` | **损坏** | BLE 数字钥匙协议 |
| `librtsaControl.so` | 正常 | 华为 RTSA 云控引擎 |
| `libBifrost.so` | 正常 | 存储 / KV / 网络底座 |
| `libapp.so` | 正常 | Flutter 业务层 |
| `libsecuritydevice.so` | 正常 | 设备指纹 |
| `librtsa.so` | 正常 | RTSA 基础库 |
| `libwbsk_crypto_tool.so` | 正常 | 白盒加密 |
| `libzxprotect.so` | 正常 | 壳辅助 |

也就是说，厂商把保护预算集中压在**蓝牙钥匙**这一处，而不是整体加固。这反过来印证了 BLE 协议是整车安全的最高优先级资产。

### 3. `librtsaControl.so` 归属确认，可排除一个错误假设

它的字符串路径直接暴露了来源：

```
/devcloud/ws/sxaSM/workspace/j_PUNJIHZJ/RTSA/src/control/manager/HwCmdEngine.cpp
.../HwCmdMsgHandler.cpp
.../HwRtcEngineDelegate.cpp
.../EngineEventHandlerDelegate.cpp
```

配套日志：`cmd handler start work... ip : %s , port : %d`、`the cmd msg is too large , must less than 32k`、`cmd connect success , start send bind package`、`cmd bind success`、`cmd try to reconnect, count : %d`。

结合 proto 的 `java_package = com.huawei.ads.sdk.mobile.net.proto`，可以确定：这是**华为 ADS/RTSA 的云端与 RTC 遥控通道**（WebSocket 长连接 + 音视频），负责远程控车与遥控泊车，**不承载 BLE 指令码**。之前想从这里找命令码的方向是错的，已排除。

### 4. JNI 接口面已完整建档（336 个导出）

`libJniBtLib.so` 暴露 `Java_com_byd_aeri_projectCore_bluetooth_btkey_codec_BtJniUtils_*` 共 **336** 个方法名，按功能分为 12 类：

| 类别 | 数量 | 代表 |
|---|---|---|
| 控制指令 | 90 | `getCtrlCodeLock`、`getCtrlCodeUnlockFourDoors`、`getCtrlCodeTurnOnAC`、`createCtrlCmdFrameApp` |
| 认证与校验 | 44 | `createAuthenticationFrame`、`createKaFrame`、`createPwdFrame`、`checkIkeyValid` |
| 遥控泊车 RPA | 44 | `createHwRpaCtrlCmdFrame`、`getCtrlTcpDeviceReady`、`getCtrlCodeRPAUnlockCar` |
| 车辆状态解析 | 36 | `parseDoorStates`、`isDoorOpenLeftFront`、`getGearStateD`、`isTcdErrorHappenSpeedTooFast` |
| 密钥与算法 | 14 | `initKeysArrayWithSha256`、`getWbKeyEnA`、`getAlgorithm1..3` |
| 加密帧 | 9 | `createEncryptFrame`、`createMultiFrameByteArray` |
| 无感与 RSSI | 9 | `createBtSenselessValidDataArray`、`initRssiLocation`、`setRssiLocationThreshold` |
| 会话与唤醒 | 8 | `createWakeUpFrame`、`createAppRndFrame`、`parseVehicleRndFrame` |
| 多帧分包 | 8 | `createFirstFrameBtSenseless`、`getTotalFrameCntBtSenseless` |
| GATT 配置 | 7 | `getServiceUUID`、`getSendCharacteristicUUID` |
| OBD 通道 | 4 | `createObdKaFrame`、`createObdRegisterReqFrame` |
| 其他 | 63 | 杂项工具与状态位 |

完整清单见 `data/bt_jni_exports.txt`。

### 5. 动态脱壳本轮仍未打通（如实记录）

- 重启模拟器（4GB 内存）后，`sys.boot_completed` 持续为空，系统服务未就绪，超过 6 分钟仍未完成启动，已中止，避免继续占用时间。
- 此前的最好成绩：`SIGSTOP` 在 0.25–0.7 秒冻住主进程，`/proc/<pid>/maps` 中能看到与 dex 等大小的 `base.vdex` 可写映射；但整块读取结果全 0（该区域尚未填充，或读取时序不对），随后壳的看门狗在约 0.9 秒触发 `SIGSEGV (SI_TKILL)` 自杀。
- 结论：模拟器 + ARM 转译这条路对 SecNeo 不可靠，需要 root 的 ARM 真机。

### 6. 两处需要修正的外部事实

- **真机无线调试端口已变化**：现在是 `192.168.x.x:45275`（原 40617）。端口随"无线调试"开关重新分配，配对关系保留。
- **`bykey-analysis/dl/BYKEY-v1.7.79-unsigned.hap` 是不完整文件**：恰好 32,768 字节，ZIP 局部头（`50 4B 03 04`）有效但中央目录缺失，`zipfile` 解析失败。属于截断下载，需要重新获取后才能分析。

### 7. 自研版存在确定性缺陷（认证失败可解释）

拉取手机当前安装的 `com.dphonor.bydguard`（762,559 字节，2026-11-21 14:27 更新）反编译后，定位到三条 P0：

- **R1**：用 APP_RND 帧里的随机数字节当"序号"匹配车端回复，匹配概率约 1/65536 → 必然超时；
- **R2**：`5B B5` 加密回复被当成"带长度和 CRC 的变长帧"解析 → 必然 CRC 失败被丢弃；
- **R6**：后台通道只构造时读一次 DK，绑定钥匙后不刷新；空 DK 时还跳过认证直接发控车帧。

详见 `04-自研版差距分析.md`。同时**勘误**：`02-蓝牙控车协议.md` 早期把 `5B B5` 写成带 type/len/CRC，已改正为"固定 20 字节 + 无 CRC"。

---

## 二、文档索引

| 文件 | 内容 |
|---|---|
| `01-蓝牙连接与信号.md` | 扫描、目标识别、GATT 连接状态机、RSSI 采样/滤波/滞回/事件 |
| `02-蓝牙控车协议.md` | 帧格式、密钥派生、认证与控制帧、指令目录、测试向量、RPA 帧 |
| `03-静态分析与缺口.md` | ELF 证据、JNI 分类详解、官方能力面、缺口清单与验证路线 |
| `04-自研版差距分析.md` | 自研版认证失败根因（R1–R9）、官方对照、修复顺序、真机验证清单 |
| `05-测试用例与行车安全.md` | 81 条测试用例、10 条安全红线、L0–L4 分级、发布门禁、记录模板 |
| `06-BYD控车App逆向-产品设计文档.md` | **第三方「BYD 控车」App（com.qinl.car.pub v3.26.105，未加固）完整逆向**：双云通道 + 双 BLE 协议族、扫码授权、5B B5 帧算法独立证实、状态订阅帧（0x28/0x32/0x36）、RSSI 六层判定链、安全闸体系、137 个 JS 桥接口、4 种桌面小组件、P0–P3 共 18 条对自研版的纠偏建议 |
| `data/bt_jni_exports.txt` | 336 个 JNI 导出，按 12 类分组 |
| `data/byd_ble_commands.json` | 机器可读：GATT UUID、命令码、响应码、RPA 位域 |
| `byd_ble_reference.py` | 纯标准库参考实现，自带自检（含 FIPS-197 / RFC4493 / CRC8 向量） |

快速自检：

```bash
python byd_ble_reference.py
# 期望最后一行：SELFTEST PASSED
```

## 三、证据等级约定

| 等级 | 含义 |
|---|---|
| **A** | 官方包内可直接验证（资源文件、清单、明文字符串） |
| **B** | 官方原生库接口命名 + 本机原型实现双向印证 |
| **C** | 仅本机原型实现（`com.dphonor.bydguard`），未经官方侧验证 |
| **D** | 推断，未验证，使用前必须实测 |

正文中每条结论都标注了等级；标 D 的内容不要直接用于生产。
