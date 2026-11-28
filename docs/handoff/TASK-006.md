# TASK-006 Handoff

## Status

`done`

## Summary

Implemented `DefaultCommandRouter` in `core/router` with serialized execution, channel-policy routing, ACK/CONFIRMED/FAILED state mapping, idempotent replay by `idempotencyKey`, and an attempt log that records every channel actually tried.

No Gradle command was run, per task constraint. The implementation and tests were compiled with the cached Kotlin 2.0.21 compiler and executed with JUnit 4.13.2 directly.

## Changed files

- `core/build.gradle.kts` — added only `testImplementation` for JUnit, kotlin-test and coroutines-test.
- `core/src/main/kotlin/com/dphonor/roadbook/core/router/DefaultCommandRouter.kt` — router implementation, `CommandAttempt` record and public `attempts`/`attemptedChannels` diagnostics.
- `core/src/test/kotlin/com/dphonor/roadbook/core/router/RouterFakes.kt` — in-memory BLE/Cloud fakes mirroring the `:protocol` fake modes.
- `core/src/test/kotlin/com/dphonor/roadbook/core/router/DefaultCommandRouterTest.kt` — 7 JUnit tests.
- `docs/handoff/TASK-006.md` — this file.

Not touched: `app`, `data`, `designsystem`, `protocol`, `gradle/libs.versions.toml`, root build files.

## Behavior

- `operations` is keyed by `CommandRequest.id`, so the request id survives the `ActionUiState` mapping.
- Each execution publishes `SENDING` before calling a channel; fallback republishes `SENDING` with `CLOUD`.
- `Sent -> ACKED`, `Confirmed -> CONFIRMED`, `Failed -> FAILED`; `FAILED` carries `AppError`, and ACKED keeps the blueprint's waiting message.
- `CLOUD_ONLY` calls only `CloudChannel`; `BLE_ONLY` calls only `BleCoordinator`.
- `BLE_FIRST` and `AUTO` call BLE first and fall back to cloud only when the BLE result is a retryable `WriteFailed` or `NoAck`.
- `SessionRevoked` and every other error do not fall back, even if an adapter marks them retryable.
- One shared `Mutex` serializes executions. A duplicate `idempotencyKey` waits for the first execution and then returns the cached terminal result without a second channel write.
- Channel results are normalized to the router-owned request id. `attempts[requestId]` holds `CommandAttempt(requestId, idempotencyKey, channel, result)` in send order, so a fallback shows `[BLE, CLOUD]`.

## Test coverage

1. BLE success — `CONFIRMED`, BLE-only sends, request id and `startedAt` preserved.
2. BLE `WriteFailed` / `NoAck` — fallback to cloud for both `BLE_FIRST` and `AUTO`, attempts `[BLE, CLOUD]`.
3. `SessionRevoked` — `FAILED`, cloud never called, attempts `[BLE]`.
4. `CLOUD_ONLY` — cloud failure does not retry on BLE; BLE sent list stays empty.
5. `BLE_ONLY` — retryable BLE failure does not fall back to cloud.
6. `Sent` — `ACKED`, explicitly not `CONFIRMED`.
7. Duplicate idempotency key while the first command is in flight — one BLE send, same result returned twice, only one operation entry, and `SENDING` observed before completion.

## Verification

Direct compiler/JUnit run:

```text
JUnit version 4.13.2
.......
Time: 0.17

OK (7 tests)
```

When the Gradle window opens, the focused command is:

```powershell
.\gradlew.bat :core:test --tests "com.dphonor.roadbook.core.router.DefaultCommandRouterTest"
```

## Known issues

- `:protocol` depends on `:core`, so core tests cannot import `FakeBleCoordinator` / `FakeCloudChannel` directly. `RouterFakes.kt` mirrors their `FakeMode` mapping and must stay in sync if the protocol fakes change.
- The router maps channel verdicts; it does not own a confirmation subscription or its own timeout. A `Sent` result stays `ACKED` until a higher layer supplies a confirmation, which the frozen v1 contract does not expose yet.
- The idempotency cache and attempt log live for the router instance lifetime; there is no eviction API in this task.
- `CommandAttempt` is an additive router-level diagnostic type; the frozen `CommandRouter` interface was not changed.

## Next

T007 and T009 can construct `DefaultCommandRouter(bleCoordinator, cloudChannel)` and observe `operations` by request id. Use `attempts` / `attemptedChannels(requestId)` for diagnostics.
