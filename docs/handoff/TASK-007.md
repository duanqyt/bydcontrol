# TASK-007 Handoff

## Status

`done`

## Summary

Implemented the single-writer `DefaultVehicleRepository` in `:data` with field-level merge, source priority, a 20-second freshness window driven by an injected clock, injectable no-op refresh, and observable capabilities. Added exactly five JVM unit tests covering the required merge/freshness/capability scenarios.

## Changed files

- `data/build.gradle.kts` — added coroutines core plus JUnit / kotlin-test / coroutines-test test dependencies.
- `data/src/main/kotlin/com/dphonor/roadbook/data/repository/RefreshSource.kt` — injectable refresh contract and `NoOpRefreshSource`.
- `data/src/main/kotlin/com/dphonor/roadbook/data/repository/DefaultVehicleRepository.kt` — `VehicleRepository` implementation.
- `data/src/test/kotlin/com/dphonor/roadbook/data/repository/DefaultVehicleRepositoryTest.kt` — five unit tests.
- `docs/handoff/TASK-007.md` — this file.

## Merge and freshness rules

- One `MutableStateFlow<VehicleSnapshot>` and one `MutableStateFlow<VehicleCapabilities>` are the only sources of truth; all mutations pass through `apply`, `updateCapabilities` / `applyCapabilities`, or `refresh`.
- Writes are serialized with a private lock, and each patch publishes one complete snapshot rather than intermediate field states.
- Per field: newer `at` wins; equal `at` uses `BLE > CLOUD > LOCAL`; equal source and `at` lets the later arrival win. An older field is never accepted, even when its source has higher priority.
- Nested doors and windows are merged per map key. `DOOR_TRUNK` updates `doorsOpen[TRUNK]`, while `TRUNK` updates the separate `trunkOpen` field. Tire fields merge by index.
- All `VehicleField` entries are handled, including LOCKED, BATTERY, TRUNK, all DOORS, all WINDOWS, AC, and ALARMS.
- Staleness uses the oldest reported critical field: lock / power / gear / speed / battery / charging / trunk / skylight / AC / alarms / all doors / all windows / all tire pressures. Missing fields are treated as unknown rather than stale; if no critical field is reported, the snapshot is stale. An age of exactly 20,000 ms is fresh; anything greater is stale.
- Freshness is recalculated after every `apply` and `refresh`, using the injected `() -> Long` clock.
- Capabilities use the same newer-or-higher-priority-at-equal-time rule. `applyCapabilities` is an alias for `updateCapabilities`.
- `RefreshSource` defaults to `NoOpRefreshSource`, which returns no patch. The default repository performs no network access.
- `applyRawFields` accepts protocol names so adapters can expose fields newer than the closed `VehicleField` enum. Unknown names and invalid/null payloads are ignored and counted through `ignoredFieldCount` / `unknownFieldCount`.

## Test coverage

1. `newerBleOverridesOlderCloud_andAppliesAllRequiredStatusFields` — newer BLE lock/battery/trunk/doors/windows/AC/alarms replace older cloud values; nested maps and observed timestamp are asserted.
2. `olderCloudNeverOverwritesNewerBle_andUnknownFieldsAreCounted` — older cloud cannot roll back newer BLE; an unknown raw field leaves the snapshot intact and increments the counter.
3. `equalTimestampsUseBleThenCloudThenLocal_andSameSourceUsesArrivalOrder` — same-timestamp source priority and same-source arrival order.
4. `staleIsDrivenByOldestCriticalFieldAtTheTwentySecondBoundary` — initial stale, 20,000 ms boundary fresh, 20,001 ms stale, one fresh field does not mask older critical fields, full refresh restores freshness.
5. `capabilitiesAcceptNewerOrHigherPriorityAtEqualTime_andRejectRollback` — same-time LOCAL/CLOUD/BLE upgrades, newer cloud replacement, and rejection of an older BLE update.

## Verification

Gradle was not executed, per the task constraint. Verification used the cached Kotlin 2.0.21 compiler directly against the existing `core.jar` and cached dependencies, then ran JUnit 4.13.2 directly:

```text
JUnit version 4.13.2
.....
Time: 0.113

OK (5 tests)
```

Only `data/` and this handoff were edited. `core`, `protocol`, `app`, `designsystem`, the version catalog, and root build files were left untouched.

## Known issues

- `stale` is not a background ticker; it is recomputed when `apply` or `refresh` runs. A future UI/service timer can call `refresh(false)` when it needs the banner to age without a new patch.
- `VehiclePatch` is keyed by the closed `VehicleField` enum, so an unknown key cannot be represented through `apply`. The raw-name entry point exists at the adapter boundary and is where unknown names are counted.
- Capability updates replace the whole `VehicleCapabilities` object. A partial values map intentionally falls back to `UNKNOWN` through `VehicleCapabilities.of`.

## Next

T026 can map real BLE/cloud payloads into `VehiclePatch` or `applyRawFields`, then supply a real `RefreshSource`; no core contract change is required.
