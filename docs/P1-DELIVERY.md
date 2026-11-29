# P1 交付说明 · 真实 BLE 直连（v0.1.0-b5）

> 交付时间：2026-11-29
> 产物：`dist/BYD控车-v0.1.0-b5-demo.apk`（versionCode 5，debug 签名）
> 适用：Android 8.0+（minSdk 26），目标 SDK 35

## 1. 这一版做了什么

B3 是纯演示：所有按钮只改本地状态，不碰蓝牙。B5 在不动原有五页结构的前提下，
把**真实 BLE 直连**接进了应用，形成第一条可用的实车控制链路。

| 能力 | 状态 | 说明 |
|---|---|---|
| BLE 扫描 / 绑定车机 MAC | 可用 | 蓝牙页「扫描车辆」，按 BYD 广播 ServiceData 优先排序 |
| 车钥匙导入 | 可用 | 粘贴 DK（hex）+ keyNo，落本机 `roadbook_ble` 私有存储 |
| GATT 连接 / 服务发现 / MTU / CCCD | 可用 | 复用 `BleDirectChannel` 全链路（单 GATT 所有者、分片写、超时重连） |
| 钥匙认证（DK + CMAC） | 可用 | 复用 `BydAuthStateMachine` / `WatchBleCrypto`，纯 Java 实现 |
| 手动控车 | 可用 | 解锁 / 锁车 / 开后备箱 / 闪灯 / 寻车 / 开空调（BLE 页真实模式） |
| 连接状态 / RSSI / 操作日志 | 可用 | 400–800ms 采样，按 `RCODE_*` 归类失败原因 |
| 云端 / 扫码授权 | 未接入 | 依赖第三方 App 的 native 加密库与密钥表，按 IP 边界不复制 |
| Home 页真实车控 | 未接入 | Home 仍是演示数据；真实控制入口集中在蓝牙页 |
| 自动走近解锁 / 离开锁车 | 未接入 | 场景开关保留为规划项，不写车辆 |

## 2. 代码落位

```
core/                     契约（BleCoordinator / CommandRequest / CommandResult）
protocol/
  src/main/java/com/dphonor/bydguard/ble/     GATT + 认证 + 帧编解码（用户自研代码）
  src/main/kotlin/com/dphonor/roadbook/protocol/real/
    LegacyBleCoordinator.kt                   适配器：状态机映射、动作映射、扫描绑定、超时
features/ble/
  BleLiveController.kt                        运行时状态容器（连接/RSSI/日志/钥匙）
  BleLiveCard.kt                              真实模式卡片 + DK 导入 + 车辆扫描
  BleScreen.kt                                演示 / 真实 双模式切换
app/
  AndroidManifest.xml                         BLE 扫描/连接/定位权限
  AppShell.kt                                 持有唯一 BleLiveController
```

关键设计：

- **唯一 GATT 所有者**：`LegacyBleCoordinator` 在 AppShell 生命周期内只创建一次，
  切 tab 不会重建连接；底层 `BleDirectChannel` 自己串行化写帧。
- **契约不变**：UI 只依赖 `BleCoordinator.execute(CommandRequest)`，
  将来换云端/新协议不需要改页面。
- **失败可解释**：`RCODE_CMAC_FAIL / ID_FAIL / REJECTED / NO_RESPONSE / TRANSPORT`
  分别映射为 `AuthFailed / SessionRevoked / NoAck / WriteFailed`。

## 3. 使用步骤（实车）

1. 打开车机蓝牙，车辆处于唤醒/通电状态（休眠时车机不广播）。
2. App → 蓝牙 → 切到「真实」→「导入车钥匙」，填入 DK 与 keyNo。
3. 点「扫描车辆」，在列表中选择车机（BYD 前缀排最前），写入 MAC。
4. 点「连接车辆」，首次会申请「附近设备」权限。
5. 状态变为「已直连」后，使用解锁/锁车/后备箱/闪灯/寻车/空调。
6. 每次结果会写入「操作日志」，失败原因按返回码显示。

> DK 来源：车辆钥匙授权流程下发。当前版本不内置云端扫码，
> 需要从已有授权记录中取得 DK 后手工导入；扫码授权在 P2 单独评估。

## 4. 验证记录

| 项 | 结果 |
|---|---|
| `:app:assembleDebug` | 通过 |
| 单测（core/data/protocol/testing） | 28 个通过 |
| `lintDebug` | 0 error（4 warning：依赖版本/未使用资源） |
| TODO/FIXME 扫描 | 0 |
| 模拟器 UI | 双模式切换、真实卡片、DK 导入、MAC 扫描、空结果态均通过 |
| 模拟器权限流 | 首次连接弹出附近设备授权，授权后进入扫描/连接 |
| 无 MAC 场景 | 正确显示「未绑定车辆 MAC」并给出扫描入口 |
| 真机安装 | `versionName=0.1.0-b5` 安装成功 |
| 真车开关锁 | **未执行**：需要用户在场、钥匙与实车；不在无人值守时发真实控车帧 |

## 5. 已知风险

- **车机 MAC 轮换**：部分车型使用随机地址，绑定 MAC 后仍可能连不上；
  底层已支持 30s 内扫描到的实时地址优先，但需要一次真实扫描配合。
- **DK 有效期**：钥匙可能过期/被撤销，表现为 `AUTH_FAILED`；
  当前只能重新导入，吊销与刷新在 P2。
- **前台争抢**：测试机上有其它 App 会抢前台，自动化截图前需 `am force-stop`。
- **Home 与 BLE 数据不一致**：Home 仍是 87%/611km 的示例值，
  真实车况映射（T026）落地后统一。

## 6. 下一步（按优先级）

1. **T026 真实车况**：把 BLE 状态帧（0x3D/子帧）映射进 `VehicleRepository`，
   Home 的锁/门/窗/电量/续航改为真实值。
2. **T027 手动控车 E2E**：Home 主操作卡接 `CommandRouter`，与 BLE 页共用同一通道。
3. **T028 安全联锁**：行车/充电/unknown 状态下禁用危险动作，单测覆盖 8 种场景。
4. **T022 钥匙扫码**：需要自建或合法获得 watch 通道的加密材料；
   在此之前保持「手工导入 DK」并明确提示。
5. **T029 诊断包**：把现有帧日志做成可导出、脱敏的诊断包。
