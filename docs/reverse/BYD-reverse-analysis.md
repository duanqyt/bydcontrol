# BYD 控车 App 逆向分析：控车链路与蓝牙自动解锁

> 样本：`com.byd.aeri.caranywhere` v9.18.1（versionCode 581，比亚迪汽车 App）
> 分析日期：2026-11-21　分析环境：Windows + Android SDK + jadx 1.5.1 + apktool 2.11.1 + 真机 adb
> 目的：学习车辆控制与蓝牙数字钥匙的实现机制

---

## 0. 结论速览

1. **App 有两条独立的控车通道**：云端 REST（`https://dilinksuperappserver-cn.byd.auto`）与 BLE 数字钥匙（自定义 GATT + 20 字节帧）。两者共用"锁/解锁"语义，但协议层完全不同。
2. **BLE 层不是标准数字钥匙**（不是 CCC/ICCE 那套），而是比亚迪私有协议：`A55A` 固定帧 + `B55B/C55C` 加密帧，CRC8(poly 0x07)，帧尾 `F5FA`。
3. **认证是"双随机数 + 预置数字钥匙"**：App 发 8 字节随机数，车端回 8 字节随机数，双方用 `SHA-256(DK‖车随机‖App随机)` 派生 16 字节会话密钥与 16 字节 CMAC 密钥，再用 AES-ECB + 截断 4 字节 AES-CMAC 保护控制帧。
4. **自动解锁走"广播识别 + RSSI 区域判定"**：只有广播 serviceData 命中特定 16-bit UUID 且首字节为 1 才认为是目标车；进入近场区域后连接、认证、下发解锁；离开后锁车。
5. **遥控泊车（RPA）另有一套 10 字节位域控制帧**（`assets/ads_ble_protocol/S.json`），与数字钥匙的 20 字节帧并存，状态由 `R.json` 的 CAN 信号表回传。
6. **官方包被梆梆 SecNeo 加固**：`classes.dex` 277MB 但只有 500 个类/935 个方法，真实 Java 代码运行时解密；静态只能拿到资源、清单与原生库，Java 业务逻辑需动态脱壳（本次在模拟器中被壳的反调试阻断）。

---

## 1. 样本与方法

| 项目 | 值 |
|---|---|
| 包名 | `com.byd.aeri.caranywhere` |
| 版本 | 9.18.1（581），minSdk 24 / targetSdk 35 |
| APK | 333,196,487 字节（约 318MB），15516 个条目 |
| ABI | 仅 `arm64-v8a`（104 个 .so） |
| 加固 | 梆梆 SecNeo：`com.secneo.apkwrapper.H`、`libDexHelper.so`、`libzxprotect.so` |
| 真实 dex | 未能静态取得（277MB 壳 dex 只有 500 类） |
| 取证设备 | vivo V2419A / Android 17 / 无 root，adb `192.168.x.x:40617` |

实际使用的方法：

- `apktool d -s` 解资源与清单（`tmp/byd-re/caranywhere_res`）
- 自写 string 抽取器，对 11 个关键 .so 抽 ASCII/UTF-16 字符串（`tmp/byd-re/strings`）
- `jadx` 反编译同机上的自有原型 `com.dphonor.bydguard`（未加固，可完整还原）
- ADB 设备侧只读取证（蓝牙状态、组件、外部存储）
- Root 模拟器（Pixel_8_API_36，x86_64 + ARM 转译）+ frida 17.27.4 尝试动态脱壳 —— **被 SecNeo 反调试阻断**（详见 §6）

> 说明：官方 Java 层因加固不可见，因此下文协议细节主要来自两条互相印证的材料：①官方原生库 `libJniBtLib.so` 导出的 JNI 接口命名；②本机原型 `bydguard` 的完整实现。凡只有单一来源的结论都标注了置信度。

---

## 2. 应用架构

### 2.1 分层

| 层 | 载体 | 证据 |
|---|---|---|
| 壳 | `libDexHelper.so` / `libzxprotect.so` / `com.secneo.apkwrapper.H` | logcat: `Calling main entry com.secneo.apkwrapper.H` |
| 业务 Java（加密） | 单个 277MB `classes.dex` | dex header 仅 3203 strings / 500 classes |
| Flutter UI | `libapp.so`（18.6MB）+ `assets/flutter_assets` | `dilink_flutter_byd`、`dilink_flutter_plugin_ble` |
| BLE 钥匙协议 | `libJniBtLib.so`（700KB） | 导出 `BtJniUtils` 全套 JNI 方法名 |
| 白盒加密 | `libwbsk_crypto_tool.so`、`libwboxalg_crypto_tool*.so` | 原型 `Wbsk.java` 复刻 |
| 遥控泊车 | `librtsaControl.so`（8.7MB）、`librtsa.so`、`libads-rtsa.so` | 组件 `com.byd.aeri.bluetooth.rpa.*` |
| 网络/存储 | `libBifrost.so`（含 unqlite KV）、`libsecuritydevice.so` | 字符串 `unqlite:29c173b1-...` |

> 注意：`libBifrost.so` 里出现的 `29c173b1-ac2c-4b49-93ba-e600619e304e` 是 unqlite 的标识，**不是**蓝牙 UUID，已排除。

### 2.2 与蓝牙直接相关的组件（AndroidManifest）

| 组件 | 作用（据命名） |
|---|---|
| `com.byd.aeri.nfc.blecs.proximity.ProximityService` | BLE CS 近场服务（自动解锁核心） |
| `com.byd.aeri.nfc.uwb.icce.BleICCEService` | ICCE 数字钥匙（UWB/BLE 融合） |
| `com.byd.ble.channel.BtConnectPrepareActivity` | 连接前准备页 |
| `com.byd.ble.key.active.BtKeyActiveActivity` | 钥匙激活 |
| `com.byd.ble.key.sync.BtSyncActivity` | 钥匙同步 |
| `com.byd.ble.key.obd.ObdBtKey*` | OBD 蓝牙钥匙绑定/连接 |
| `com.byd.base.ttservicelib.service.opt.TTConnectionService` | TT 通道管理 |
| `com.byd.base.ttservicelib.service.opt.FileTransceiverServiceBle` | BLE 文件传输 |
| `com.byd.base.ttservicelib.service.bluetooth.BlePcm*` | BLE 音频通道（哨兵/对讲） |
| `com.genvict.ble.sdk.ble.service.BleService` | 金溢 BLE SDK（停车/ETC 场景） |

权限侧包含 `BLUETOOTH_SCAN/CONNECT/ADVERTISE`、`ACCESS_BACKGROUND_LOCATION`、`FOREGROUND_SERVICE_CONNECTED_DEVICE`、`NFC` —— 与"后台持续扫描 + 近场唤醒"的设计一致。

### 2.3 官方 BLE 钥匙的 JNI 接口面（`libJniBtLib.so`）

`Java_com_byd_aeri_projectCore_bluetooth_btkey_codec_BtJniUtils_*` 共 200+ 个导出名，可直接勾勒协议：

- **会话**：`createWakeUpFrame`、`createVersionFrame`、`createAppRndFrame`、`parseVehicleRndFrame`
- **认证**：`createKaFrame`、`createAuthKaFrame`、`createUserIdFrame`、`createPwdFrame`、`createAuthenticationFrame`、`createCsAuthenticationFrame`、`parseAuthResultFrame`、`checkIkeyValid`、`checkIkeyValidAuth`
- **密钥**：`initKeysArrayWithSha256`、`getWbKeyEnA` / `getWbKeyDeA` / `getWbKeyEnS` / `getWbKeyDeS`、`getAlgorithm1/2/3`
- **加密帧**：`createEncryptFrame`、`createEncryptData`、`createCommonEncrypt`
- **控制**：`createCtrlCmdFrameApp`、`createCtrlCmdFrameAuth`、`createCtrlCmdFrameWithUserInfo`、`getCtrlCodeLock`、`getCtrlCodeUnlockFourDoors`、`getCtrlCodeTurnOnAC`、`getCtrlCodeFlashLight`、`createEleUnlockDoorFrame`
- **无感**：`createBtSenselessValidDataArray`、`createFirstFrameBtSenseless`、`createMiddleFrameBtSenseless`、`createLastFrameBtSenseless`、`parseBtSenselessResp`、`createReqBtSenselessSettingFrame`
- **RSSI 定位**：`initRssiLocation`、`setRssiLocationThreshold`、`getRssiLocationOutputArea`、`sendRssiLocationArea`（内部 `areaProcessByRssi`、`rssiInformationInit`、`setRssiThresholdValue`）
- **GATT**：`getServiceUUID`、`getSendCharacteristicUUID`、`getReceiveCharacteristicUUID`（另有 OBD 三件套）
- **RPA**：`createHwRpaCtrlCmdFrame`、`getHwRpaCmdFrame`、`getCtrlCodeRPAUnlockCar`、`getCtrlCodeStartTcpEnter`、`getCtrlTcpDeviceReady`、`getCtrlTcpDirectionChoose`

---

## 3. 蓝牙数字钥匙协议

### 3.1 发现与 GATT 通道

| 项目 | 值 |
|---|---|
| 服务 UUID | `42594420-4155-544f-e0a9-e50e24dcca9e` |
| App→车 写特征 | `42590002-4155-544f-e0a9-e50e24dcca9e` |
| 车→App 通知特征 | `42590003-4155-544f-e0a9-e50e24dcca9e` |
| CCCD | `00002902-0000-1000-8000-00805f9b34fb` |
| 广播过滤（16-bit） | `0x0888`、`0x0889`、`0x0666`、`0x0667` |
| 写入分片 | 每片 20 字节（`writeValue` 循环切片） |

UUID 的 128 位前缀里嵌了 ASCII：`42 59 44 20` = `"BYD "`，`41 55 54 4F` = `"AUTO"`，后 8 字节是 Nordic 风格的基址后缀 —— 典型的厂商自定义 UUID 生成方式。

**广播甄别规则**（决定"这是不是我的车"）：

1. 若本地保存了 MAC，则 MAC 必须完全匹配；
2. 解析 `ScanRecord.getServiceData()`，逐个检查上面 4 个 16-bit UUID；
3. 命中且 **serviceData 首字节 == 0x01** 才判定为目标车辆；
4. 记录该次 RSSI，供后续距离判定使用。

> 置信度：中高。UUID 与判定逻辑来自本机原型 `bydguard` 的实现；官方包的 `getServiceUUID()` 等在 native 中返回，未能在加密 dex 中直接检索到同一字符串（这不矛盾，因为值可以按字节拼装）。

### 3.2 帧格式

**固定帧（A55A，20 字节）**

| 偏移 | 长度 | 含义 |
|---|---|---|
| 0–1 | 2 | `A5 5A` 魔数 |
| 2 | 1 | 类型码（type code） |
| 3–16 | 14 | 负载 |
| 4–5 | 2 | 序号（大端，覆盖负载第 2–3 字节） |
| 17 | 1 | CRC8：poly `0x07`、init `0x00`，覆盖 0–15 |
| 18–19 | 2 | `F5 FA` 帧尾 |

**变长帧（B55B / C55C）**

| 偏移 | 长度 | 含义 |
|---|---|---|
| 0–1 | 2 | `5B B5` 或 `C5 5C` |
| 2 | 1 | 类型码 |
| 3 | 1 | 负载长度 L（≤251） |
| 4..4+L-1 | L | 负载 |
| 4+L | 1 | CRC8，覆盖 0..3+L |
| 5+L..6+L | 2 | `F5 FA` |

要点：CRC 只用 CRC8（poly 0x07），没有 CRC32；固定帧的序号写在负载区内；所有多字节字段均为大端。

### 3.3 认证握手时序

```
App                                  车端
 |--- 0xD6 AppRnd 帧 --------------->|   8B 随机数 + keyNumber + FF×5
 |<-- 车端随机数帧 -------------------|   车随机数 8B（帧内 [3..10]）
 |--- 0x5BB5 认证帧 ----------------->|   DATA = D8 FF×11，AES+CMAC
 |<-- 认证结果 -----------------------|   1=OK / 96=CMAC 失败 / 97=ID 失败
 |--- 0x5BB5 控制帧 ----------------->|   DATA = E5 cmd seq FF×8
 |<-- 控制结果 -----------------------|
```

- `createAppRndFrame` 生成的帧：`5A A5 D6 <8B rnd> <keyNo> FF FF FF FF FF <crc> F5 FA`
- 车端随机数解析：取帧 `[3..10]` 共 8 字节（`parseVehicleRndFrame`）
- 认证成功后进入 SESSION，之后所有控制帧都用会话密钥加密

### 3.4 密钥派生与帧加密

**派生**

```
K   = SHA-256( DK_bytes ‖ carRnd[8] ‖ appRnd[8] )      // 32 字节
Ks  = K[0:16]     // sessionKey，用于 AES-ECB 加密 DATA
Kc  = K[16:32]    // cmacKey，用于 AES-CMAC
```

`DK`（Digital Key）是绑定车辆时下发的预置密钥（16 字节十六进制字符串），`keyNumber` 是钥匙编号。

**帧体构造**（认证帧与控制帧同构）

```
DATA12 = 认证: D8 FF FF FF FF FF FF FF FF FF FF FF
         控制: E5 <cmd> <seqHi> <seqLo> FF FF FF FF FF FF FF FF
CMAC4  = AES-CMAC(Kc, DATA12)[0:4]          // RFC4493，单块，截断 4 字节
P16    = DATA12 ‖ CMAC4                      // 16 字节
C16    = AES-ECB-Encrypt(Ks, P16 XOR (carRnd ‖ appRnd))
帧     = 5B B5 ‖ C16 ‖ F5 FA                 // 20 字节
```

- AES-CMAC 为单块实现（消息 ≤16 字节），子密钥由 `AES(K,0^16)` 左移并按 `0x87` 约简得到；
- 明文与两个随机数拼接后异或，起到"每次会话不同"的作用；
- 控制帧的 `seq` 是 16 位递增计数器（1..65535 循环）。

### 3.5 控制指令

| 功能 | 指令码 | 说明 |
|---|---|---|
| 解锁四门 | `5`（0x05） | `getCtrlCodeUnlockFourDoors` |
| 锁车 | `7`（0x07） | `getCtrlCodeLock` |

官方 JNI 还暴露了（数值未取到，命名可读）：解锁尾门、开关电尾门、开/关空调、闪灯、寻车、启动发动机（不驾驶）、熄火、升窗、UWB 定位上报、进入配对模式、车端广播开关、钱包结果回传、RPA 专用码等。

> 置信度：指令码 5/7 来自原型 `BydControlCommands`；与官方 JNI 命名 `getCtrlCodeUnlockFourDoors` / `getCtrlCodeLock` 对应，语义一致。

### 3.6 无感（自动）解锁

官方侧有三组能力：

1. **近场服务**：`ProximityService`（BLE CS）+ `BleICCEService`（ICCE 数字钥匙）；
2. **RSSI 区域判定**：`initRssiLocation` → `setRssiLocationThreshold` → `areaProcessByRssi` → `getRssiLocationOutputArea`，并由 `sendRssiLocationArea` 上报；
3. **无感帧**：`createBtSenselessValidDataArray` + `createFirst/Middle/LastFrameBtSenseless`（多帧分包，`getTotalFrameCntBtSenseless`）+ `parseBtSenselessResp` / `parseBtSenselessPhonePwdAuthResp`，配合 `createReqBtSenselessSettingFrame` 下发"无感开关"。

**原型采用的判定参数**（可调，非官方默认值）：

| 参数 | 默认 | 含义 |
|---|---|---|
| `enterDb` | -70 dBm | 进入近场 → 触发 UNLOCK |
| `exitDb` | -80 dBm | 离开 → 触发 LOCK |
| `emaAlpha` | 0.2 | RSSI 指数平滑 |
| `trendEnable` / `curvEnable` | false | 趋势/曲率判定（防路过误触发） |
| `connLostLockMs` | 60s | BLE 掉线后延时锁车 |
| `lockInterruptRssi` | -90 dBm | 锁车中断阈值 |

整体判定是"滞回 + 防抖"：进入 -70 解锁、离开 -80 锁车，中间 10dB 死区避免边界抖动；可选的趋势/曲率用于区分"走近"和"路过"。

> 官方真实阈值在 native 常量中，未提取到，属于本文的已知缺口。

### 3.7 遥控泊车（RPA）BLE 帧

`assets/ads_ble_protocol/S.json` 定义了一个 **10 字节** 位域控制帧（与 3.2 的钥匙帧是两套协议）：

| 信号 | startBit / bitLength | 取值 |
|---|---|---|
| `blePhoneRPAOnlineOrNot` | 11 / 8 | 0=无，1–255=滚动心跳计数 |
| `bleParkAuthnCfm` | 23 / 2 | 1=手机已授权，2=未授权，3=未知 |
| `bleReqtPolicyInfo` | 34 / 4 | 1 开始、2 暂停、3 恢复、4 返回原位、5 结束 |
| `bleParkDirSel` | 41 / 4 | 1 左平行、2 右平行、3 垂直前、4/5 斜前、6/7 斜后、8 垂直后 |
| `bleRpaRemDrvgReq` | 45 / 4 | 1 前进、2 后退、3 左转、4 右转、5 前左、6 前右、7 后左、8 后右、9 回正 |
| `bleRemPwrOnOffReq` | 73 / 3 | 1 上电、2 下电、3 上 Ready、4 下 Ready |
| `bleLockRequest` | 76 / 2 | 1 锁车、2 解锁 |

`R.json` 是回传的车辆状态表（约 60 个信号，含 `vehLockStatus`、`vehGear`、`vehPowerMode`、泊车状态机 `adsParkStMac`、进度/剩余距离等），字段采用 Intel（小端）字节序 + 线性换算 `PH = INT × resolution + offset`。

> 说明：JSON 里的 `startBit` 编号与 10 字节长度并不严格对应字节边界，实际组帧时需按厂商的位序约定实现；本表仅还原语义。

---

## 4. 云控链路

### 4.1 基址与端点

基址：`https://dilinksuperappserver-cn.byd.auto`

| 端点 | 用途 |
|---|---|
| `/app/auth/login` | 账号密码登录 |
| `/app/auth/getAllListByUserId` | 名下车辆列表 |
| `/control/rc/getStatusNow` | 车况快照 |
| `/vehicleInfo/vehicle/vehicleRealTimeRequest` | 实时车况请求（异步任务） |
| `/vehicleInfo/vehicle/vehicleRealTimeResult` | 实时车况结果轮询 |
| `watch/control/rc/remoteAwakeRequest` | 远程唤醒（手表/轻端通道） |
| `watch/control/rc/remoteControl` | 远程控制下发 |
| `watch/control/rc/remoteControlResult` | 控制结果 |
| `watch/control/rc/getStatusNow` | 状态查询 |
| `watch/watchApp/login/watchLogin/*` | 轻端登录（二维码/Token/车辆信息/服务器时间） |
| `watch/discern/bluetooth/getWatchBlueInfo` | 蓝牙钥匙信息 |

### 4.2 登录与签名

```
pwdKey   = MD5( MD5(password) )                    // 32 字符 hex
encryData= AES-CBC-PKCS5( key=pwdKey, IV=0^16, JSON(payload) )
signStr  = 按 key 字典序拼接 "k=v&..." + "password=" + MD5(password)
sign     = sha1Mixed(signStr)
```

`sha1Mixed` 不是标准 hex：取 SHA-1 摘要的 hex 后，**奇数下标转大写，并删除偶数下标处的 `0`**。这是服务端约定的私有编码。

### 4.3 Token 信封（登录后）

```json
{
  "appChannel": "99",
  "encryData": "<AES(contentKey) 的 hex>",
  "identifier": "<账号/手机号>",
  "identifierType": 2,
  "imeiMD5": "<MD5(账号)>",
  "objective": "<VIN>",
  "outModelTypes": null,
  "reqTimestamp": "<ms>",
  "sign": "<sha1Mixed(sorted k=v + signKey)>",
  "softType": null,
  "targetBrand": "1",
  "vehicleBrand": "1",
  "version": null,
  "ostype": "and",
  "imei": "",
  "mac": "",
  "model": "<Build.MODEL>",
  "sdk": "<API level>",
  "mod": "<Build.MANUFACTURER>",
  "serviceTime": "<服务器时间>",
  "checkcode": "<SHA-256(紧凑 JSON)>"
}
```

- `contentKey` / `signKey` 由会话下发（`BydSession.contentKey()` / `signKey()`）；
- `identifierType`：带 VIN 时取 1，否则 2；
- 所有请求统一 `Content-Type: application/json; charset=utf-8`。

### 4.4 车辆状态与 RPA 的 protobuf

`assets` 中还有 54 个 protobuf 定义，`java_package` 标注为 `com.huawei.ads.sdk.mobile.net.proto`（华为 ADS SDK），说明泊车/智驾部分复用了华为的方案：

```proto
message RtsaRmtCtrlCmd {
  RpaCtrlCmd rpaCtrlCmd = 1;   // 遥控泊车
  RdaCtrlCmd rdaCtrlCmd = 2;   // 遥控驾驶
  uint32 channelSelection = 3; // 1未知 2是 3否
  uint32 heartBeat = 4;        // 0离线 1在线 2无效
  uint32 heartbeatCnt = 5;
  uint32 accessId = 6;
}
message RpaCtrlCmd { uint32 cmdCode = 1; uint32 parkoutDir = 2; }
```

其余 `Dci*` 消息（`DciHeader`、`DciVehicleState`、`DciDoorStatus`、`DciParkingSlot` 等）构成车端状态上报。

---

## 5. 已验证 / 待验证清单

| 结论 | 证据 | 置信度 |
|---|---|---|
| 官方包为梆梆 SecNeo 加固 | logcat `com.secneo.apkwrapper.H`；`libDexHelper.so` | 高 |
| 真实 dex 仅 500 类 | 自写 DEX header 解析 | 高 |
| BLE 钥匙 JNI 接口面 | `libJniBtLib.so` 字符串表 200+ 符号 | 高 |
| 帧格式 A55A / B55B / F5FA / CRC8 | 原型 `BydFrameCodec.java` | 中高（单源） |
| 密钥派生与 AES-CMAC 结构 | 原型 `WatchBleCrypto.java` + 官方 `initKeysArrayWithSha256`、`aesCMacCommon` | 中高（双源命名一致） |
| UUID 与广播过滤 | 原型 `BleDirectChannel.java` | 中（官方侧未直接命中） |
| 指令码 5/7 | 原型 + 官方 `getCtrlCode*` 命名 | 中高 |
| 无感/自动解锁能力存在 | 官方 JNI `createBtSenseless*`、`ProximityService` | 高 |
| 官方 RSSI 阈值 | 未提取 | 低（缺口） |
| 云控基址/端点/签名 | 原型 `BydCloud`/`BydCrypto`/`WatchApiClient` | 中（官方侧未复现） |
| RPA 10 字节帧字段 | `assets/ads_ble_protocol/S.json` | 高（原始资产） |

### 与自有原型 `bydguard` 的关系

同机安装的 `com.dphonor.bydguard`（1.13MB）已经实现了：

- `BydFrameCodec`（帧编解码）、`BydAuthStateMachine`（双随机数认证）、`WatchBleCrypto`（SHA-256 派生 + AES-CMAC + AES-ECB）
- `BleDirectChannel`（扫描/连接/分片写/通知）、`BydControlCommands`（锁/解锁）
- `ProximityEngine`（RSSI 滞回 + 趋势/曲率）、`GuardService`（后台常驻 + 无障碍兜底）
- `Wbsk` / `WbskTablesData`（白盒密钥解析与分组加密，6–16 轮，按 WBC key 模式选择）
- `BydCloud` / `BydCrypto` / `BydHttp`（登录、签名、状态查询）

也就是说：**BLE 链路已经闭环到"发解锁帧"**，云端"下发控制"只有端点常量、尚未接通（`ControlClient` 只是一个可配置 webhook）。

---

## 6. 本次未完成的部分（明确记录）

1. **官方真实 dex 未取到**。尝试路径：
   - 模拟器 Pixel_8_API_36（x86_64 + ARM 转译）安装成功、应用能启动；
   - frida 17.27.4 + frida-server 注入 → 被壳拒绝（`process refused to load frida-agent`）；
   - 改用 root 读 `/proc/<pid>/mem`：用 SIGSTOP 能在 0.25–0.5s 冻住进程，但壳的看门狗会在 ~0.9s 内自杀（logcat：`libsigchain: Setting SIGSEGV to SIG_DFL` 后 `SIGSEGV, code -6 (SI_TKILL)`）；
   - 抓到过 277MB 的 `base.vdex` 可写映射并 dump，但进程被回收后该区域内容失效（读出全 0），未能稳定保存。
2. **官方 RSSI 阈值与无感帧的具体字节布局**未提取（在 native 常量与加密 dex 中）。
3. 真机无 root、非 debuggable（`ro.debuggable=0`），无法 `run-as` 读取私有数据；设备侧只做了只读的蓝牙/组件观测。

若要继续，建议路径（按性价比排序）：

1. 用一台**已 root 的 ARM 真机**（或 Android Studio 的 arm64 镜像 + 真 BLE 适配器）做内存 dump；
2. 对 `libJniBtLib.so` 做 IDA/Ghidra 反汇编，定位 `JNI_OnLoad`/`RegisterNatives` 表，逐个还原 `getCtrlCode*` 返回值与 RSSI 阈值常量；
3. 在真机上抓 HCI snoop log（开发者选项"启用蓝牙 HCI 信息收集日志"），用 Wireshark 看一次真实的解锁流程，与本文帧格式对照。

---

## 7. 合规与风险提示

- 本文所有结论来自对**本机已安装应用**的静态分析与自有原型代码阅读，未对任何车辆发起控制请求。
- BLE 数字钥匙的 `DK`、`keyNumber` 与云端 `contentKey/signKey` 属于车辆所有权凭证，泄露等同于钥匙外借；分析环境中的账号、VIN、MAC、DK 均应视为敏感数据，不要写入日志或提交到仓库。
- 复刻协议仅建议用于自己的车辆与自己的账号；对他人车辆的任何解锁/控制尝试都可能构成违法。
- 建议在自己的实现中加入"操作审计 + 二次确认 + 失联自动锁"等保护，避免误触发。

---

## 8. 证据索引

| 内容 | 路径 |
|---|---|
| APK 样本 | `tmp/byd-re/apks/byd_caranywhere_9.18.1.apk` |
| 解包资源/清单/原生库 | `tmp/byd-re/caranywhere_res/` |
| 组件清单 | `tmp/byd-re/manifest_components.txt` |
| 原生库字符串 | `tmp/byd-re/strings/*.strings.txt` |
| 抽取的 proto | `tmp/byd-re/extracted/*.proto` |
| BLE 控制帧定义 | `tmp/byd-re/caranywhere_res/assets/ads_ble_protocol/S.json` |
| BLE 状态信号表 | `tmp/byd-re/caranywhere_res/assets/ads_ble_protocol/R.json` |
| 原型反编译 | `tmp/byd-re/jadx/bydguard/sources/com/dphonor/bydguard/` |
