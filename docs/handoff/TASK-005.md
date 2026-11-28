# TASK-005 Handoff

## Status

`done`

## Summary

在 `:protocol` 增加不依赖 Android 的 fake BLE / Cloud / Key 实现，统一 `FakeMode` 覆盖 Confirmed、Sent、Failed、NoAck、SessionRevoked 五种结果，并补齐确定性 fixture 与 6 个本地单测（5 种模式 + key revoke）。

## Changed files

- `protocol/build.gradle.kts` — 增加 coroutines-core 与 JUnit4 / kotlin-test / coroutines-test 测试依赖。
- `protocol/src/main/kotlin/com/dphonor/roadbook/protocol/fake/FakeMode.kt` — 统一模式枚举与结果映射说明。
- `protocol/src/main/kotlin/com/dphonor/roadbook/protocol/fake/FakeCommandOutcome.kt` — `FakeMode` → `CommandResult` 的唯一映射，及延迟/latency 辅助。
- `protocol/src/main/kotlin/com/dphonor/roadbook/protocol/fake/FakeBleCoordinator.kt` — 实现 `BleCoordinator`，暴露 `state`、`sent` 列表与 `sentFlow`。
- `protocol/src/main/kotlin/com/dphonor/roadbook/protocol/fake/FakeCloudChannel.kt` — 实现 `CloudChannel`，可注入 `VehiclePatch`，同样暴露 `sent` / `sentFlow`。
- `protocol/src/main/kotlin/com/dphonor/roadbook/protocol/fake/FakeKeyProvisioner.kt` — 实现 `KeyProvisioner`，短 TTL、Ready(DK)、revoke 清 key。
- `protocol/src/main/kotlin/com/dphonor/roadbook/protocol/fake/FakeFixtures.kt` — 确定性 `CommandRequest` 与稀疏 `VehiclePatch`。
- `protocol/src/test/kotlin/com/dphonor/roadbook/protocol/fake/FakeCommandModesTest.kt` — 五个模式各一个测试。
- `protocol/src/test/kotlin/com/dphonor/roadbook/protocol/fake/FakeKeyProvisionerTest.kt` — createQr → Ready → revoke 清 key。
- `docs/handoff/TASK-005.md` — 本文件。

## How to verify

```powershell
.\gradlew.bat :protocol:testDebugUnitTest
```

本任务按要求未运行 Gradle（避免并发锁）。已用缓存的 Kotlin 2.0.21 编译器直接编译 `core` + `protocol` 主源码，并用 JUnit 4.13.2 直接运行测试类；未改 `core`、`data`、`designsystem`、`app`、版本目录或根 build。

## Test output

`OK (6 tests)` — `FakeCommandModesTest` 5 个（SUCCESS / SENT_ONLY / FAIL / TIMEOUT / REVOKED），`FakeKeyProvisionerTest` 1 个（含 revoke）；耗时约 0.2s。

## Known issues

- `FakeMode` 只影响 `execute`；`connect` / `login` / `subscribeState` 始终成功，便于 CommandRouter 直接覆盖执行分支。
- `fetchSnapshot` 始终成功并返回构造时传入的补丁（默认空补丁），未模拟云端快照失败。
- `FakeKeyProvisioner.poll` 在 TTL 内幂等；真实扫码的一次性消费与 OEM 侧吊销不在 fake 范围。
- `sent` 会记录每次 `execute`，包括模拟失败，方便 T006 统计重试/幂等行为。
- 测试均为 JVM 本地单测，无 Android 依赖，也无 instrumentation 覆盖。

## Next

T006 可直接注入 `FakeBleCoordinator` / `FakeCloudChannel` 做 CommandRouter 策略矩阵；T007 可用 `FakeFixtures.snapshotPatch()` 验证字段级合并。
