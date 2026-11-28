# TASK-008 Handoff

## Status

`done`

## Summary

在 `:core` 的 `catalog` 包建立三个可枚举注册表种子：15 个 `ActionSpec`、20 个 `SettingSpec`（8 个用户旋钮 + 12 个 advanced）、8 个 `SectionSpec`（Home 6 + BLE 2）。所有危险动作强制确认，锁/窗/尾门要求状态回读，能力和可见性由 `CapabilityKey` 三态驱动；四个单测覆盖 id/order 唯一、危险确认和 settings key 唯一。

## Changed files

- `core/src/main/kotlin/com/dphonor/roadbook/core/catalog/ActionCatalog.kt` — 15 个动作种子、`byId`、`featured()`、`inSlot()`、`get()`；构造时校验 id/order 唯一且覆盖全部 `ActionId`。
- `core/src/main/kotlin/com/dphonor/roadbook/core/catalog/SettingsRegistry.kt` — 8 个用户旋钮 + 12 个 advanced 设置；稳定 key 常量、`byKey`、`userKnobs()`、`advancedSettings()`。
- `core/src/main/kotlin/com/dphonor/roadbook/core/catalog/SectionRegistry.kt` — Home `HERO/PRIMARY/QUICK/CLIMATE/SAFETY/DETAILS` 与 BLE `BLE_HEADER/BLE_SCENES` 种子；`home()`、`ble()`、`forSlot()`。
- `core/src/test/kotlin/com/dphonor/roadbook/core/catalog/CatalogRegistryTest.kt` — 4 个 JVM 单测。
- `docs/handoff/TASK-008.md` — 本文件。

未改动 `core` 其他文件、`app`、`data`、`protocol`、`designsystem`、版本目录或根 build。

## How to verify

```powershell
.\gradlew.bat :core:test --tests "com.dphonor.roadbook.core.catalog.CatalogRegistryTest"
```

按任务约束未运行 Gradle。已用本地缓存 Kotlin 2.0.21 编译器直接编译 `core` 主源码与本测试，并用 JUnit 4.13.2 运行。

## Test output

```text
JUnit version 4.13.2
....
Time: 0.063

OK (4 tests)
```

覆盖项：

1. `action ids are unique and complete`
2. `action and section orders are unique`
3. `dangerous actions require confirmation`
4. `settings keys are unique`

## Registry counts

| 注册表 | 条目数 | 说明 |
|---|---:|---|
| `ActionCatalog` | 15 | 覆盖全部 `ActionId`；`featured()` 返回 10 个主/快捷候选 |
| `SettingsRegistry` | 20 | 8 个用户旋钮（`advanced=false`）+ 12 个高级项 |
| `SectionRegistry` | 8 | Home 6 + BLE 2 |

## Safety/contract notes

- `TRUNK_OPEN/TRUNK_CLOSE/SUNROOF_OPEN/SUNROOF_CLOSE/ENGINE_START/ENGINE_STOP`：`danger=true`，`confirm=ALWAYS`。
- `LOCK/UNLOCK/TRUNK_OPEN/TRUNK_CLOSE/WINDOWS_CLOSE/WINDOWS_VENT`：`readback=STATE_REQUIRED`；天窗/发动机/空调/座椅同样要求状态回读。
- 能力门槛：尾门用 `POWER_TRUNK`，天窗用 `SUNROOF`，远程启停用 `REMOTE_START`，座椅用 `SEAT_HEAT/SEAT_VENT/WHEEL_HEAT`；`UNKNOWN` 隐藏、`NO` 可见但禁用。
- `labelRes/titleRes` 全部为 `0`；`iconKey` 为稳定语义字符串；源码不引用 Android `R`。

## Known issues

- 所有 `ActionSpec.bleCode` / `cloudType` 暂为 `null`：当前仓库没有经过验证的帧/云端类型证据，按契约留待 P1 适配器绑定，避免编造协议码。
- `SectionRegistry` 按 T008 自有文件范围落在 `:core`；BLUEPRINT §3.5 原定 `:designsystem`，后续 UI 绑定可直接复用该对象或做薄重导出，section id/order 不需要重复。
- FEATURE-PARITY 提到「纯云端总开关放在蓝牙高级」，但 T008 明确把「纯云」列入 8 个用户旋钮，因此当前 `ble.cloud_only` 为 `advanced=false`、组 `AUTOMATION`；T015 可把它渲染在高级区域，不需要改 key。
- `ENGINE_START/ENGINE_STOP` 采用 `CLOUD_ONLY`，其余动作为 `BLE_FIRST`；若 P1 真车验证 BLE 也支持远程启停，只需调整 `policy`，不改变 catalog 结构。
- 并行任务已修改 `core/build.gradle.kts` 并新增 `core/router`；这些不是 T008 的文件范围，本任务未触碰。

## Next

T009（AppShell 注册表绑定）、T013（BLE 页使用 `SectionRegistry.ble()`）、T015/T042（Settings 页消费 `SettingsRegistry`）。
