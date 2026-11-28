# TASK-002 Handoff

## Status

`done`

## Summary

Added the frozen v1.1 contract pack in the pure-JVM `:core` module: field-level snapshot metadata, capabilities tri-state, action/command models, ACK vs CONFIRMED results, error/recovery model, protocol channel interfaces, registry schemas, and service status.

## Changed files

- `core/build.gradle.kts` — coroutines dependency.
- `core/src/main/kotlin/com/dphonor/roadbook/core/model/VehicleSnapshot.kt`
- `core/src/main/kotlin/com/dphonor/roadbook/core/model/VehicleCapabilities.kt`
- `core/src/main/kotlin/com/dphonor/roadbook/core/domain/Commands.kt`
- `core/src/main/kotlin/com/dphonor/roadbook/core/error/AppError.kt`
- `core/src/main/kotlin/com/dphonor/roadbook/core/protocol/Channels.kt`
- `core/src/main/kotlin/com/dphonor/roadbook/core/registry/Registry.kt`
- `core/src/main/kotlin/com/dphonor/roadbook/core/service/ServiceStatus.kt`
- `gradle/libs.versions.toml` — coroutines version.

## How to verify

```powershell
.\gradlew.bat :core:build
```

## Test output

`BUILD SUCCESSFUL` — `:core:compileKotlin`, `:core:jar`, `:core:build`.

## Known issues

- Contracts only; no implementation and no tests yet (T004/T005).
- `ActionId` is a closed enum for v1; plugin-style actions are deferred.
- `labelRes: Int` is a resource id placeholder; `:core` stays Android-free.

## Next

T003 (Compose theme), T004 (testing/verify), T005 (fake protocol) in B1.
