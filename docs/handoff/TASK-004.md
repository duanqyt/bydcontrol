# TASK-004 Handoff

## Status

`done` (Gradle gate execution intentionally deferred to the merge window)

## Summary

Built the shared unit-test toolkit in `:testing` and replaced `scripts/verify.ps1` with a root-anchored, fail-fast one-command gate. `:testing` now exposes the `core`/`protocol` contracts plus JUnit4, kotlin-test, coroutines-test and Turbine, and ships three reusable pieces: `MainDispatcherRule`, `TestData` and `FakeClock`. A six-test smoke suite proves the rule, fixtures and clock work together.

## Changed files

- `testing/build.gradle.kts` — `api(":core")`, `api(":protocol")`; version-catalog test deps (`junit`, `kotlin-test`, `kotlinx-coroutines-test`, `turbine`); explicit coroutines-core for main.
- `testing/src/main/kotlin/com/dphonor/roadbook/testing/MainDispatcherRule.kt` — JUnit4 `TestWatcher` that installs a `StandardTestDispatcher` on `Dispatchers.Main` and resets it afterwards.
- `testing/src/main/kotlin/com/dphonor/roadbook/testing/TestData.kt` — one deterministic `VehicleSnapshot` (parked, locked, doors/windows closed, fresh) and one `CommandRequest` fixture.
- `testing/src/main/kotlin/com/dphonor/roadbook/testing/FakeClock.kt` — manually advanced clock (`now`, `advanceBy/Seconds/Minutes`, `set`) with fixed default epoch.
- `testing/src/test/kotlin/com/dphonor/roadbook/testing/TestingToolsTest.kt` — 6-test smoke suite for the rule, scheduler wiring, snapshot, request and clock.
- `scripts/verify.ps1` — runs the repo-root `.\gradlew.bat` with `:app:assembleDebug`, `test`, `lintDebug` (each `--parallel`), then scans `.kt/.kts` for `TODO`/`FIXME` outside `build/` and `.gradle/`; every failure exits non-zero.

Not touched: `core`, `protocol`, `designsystem`, `app`, `gradle/libs.versions.toml`, root build files.

## How to verify

```powershell
# Module only
.\gradlew.bat :testing:test --parallel

# Full gate (build + all unit tests + lint + marker scan)
.\scripts\verify.ps1
```

Expected: `:testing` runs 6 tests green; `verify.ps1` prints `== OK (<n>s) ==` and exits 0.

## Test output

Gradle was not executed (task constraint: avoid concurrent build locks). Verified out-of-band instead:

- Direct `kotlinc` 2.0.21 compile of `testing/src/main` + `testing/src/test` against `core` classes and cached jars: exit 0, no warnings.
- `org.junit.runner.JUnitCore com.dphonor.roadbook.testing.TestingToolsTest`: `OK (6 tests)`.
- `verify.ps1` harness against a stub repo (no Gradle):
  - `TODO` in a source file → exit 1, reports only `src/Bad.kt`.
  - `TODO` inside `build/` and `.gradle/` → ignored.
  - clean tree → exit 0 with `== OK`.
  - stub wrapper returning 9 → script exits 9 with `FAILED: :app:assembleDebug exited with code 9`.

## Known issues

- The in-Gradle run of `:testing:test` is still unconfirmed; the first integration run must validate AGP test-classpath resolution. The source itself compiles and passes on JUnit4 4.13.2 + coroutines-test 1.9.0.
- `kotlinx-coroutines-test` was absent from the local Gradle cache (offline check used a temporary copy outside the repo); the first Gradle run will download it.
- `:protocol` has no production sources yet (T005), so its `api` edge is structural until the fakes land.
- The marker guard scans `.kt`/`.kts` only, matching the previous script; other file types are not gated.
- No Compose test rule yet; add one when the first UI task (T012) needs it.

## Next

T005 (protocol fakes can rely on `:testing` visibility), then T006/T007 unit tests can use `TestData`, `MainDispatcherRule` and `FakeClock` directly.
