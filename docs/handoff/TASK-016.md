# TASK-016 Handoff

## Status

`done` — Trips shallow screen implemented in `features/trips` only. Gradle was intentionally not run.

## Summary

Implemented the public `@Composable fun TripsScreen()` with no parameters and no `Scaffold`: demo notice, four today-summary `ValueTile`s, four static trip cards, local clear-to-`EmptyState`, and a near-50km energy card with a six-bar `Row` + `Box` trend. All visible copy is in `features/trips/src/main/res/values/strings.xml`; colors, typography and spacing come from `MaterialTheme` / `RoadbookTheme`, with light and dark previews.

## Changed files

- `features/trips/src/main/kotlin/com/dphonor/roadbook/feature/trips/TripsScreen.kt` — `TripsScreen()` and private demo fixtures, summary, trip cards, empty state, energy card, 6-bar trend and two `@Preview`s.
- `features/trips/src/main/res/values/strings.xml` — 37 feature-scoped strings for notice, labels, units, date/time formats, empty state and chart accessibility copy.
- `docs/handoff/TASK-016.md` — this handoff.

## Implementation notes

- **Public API:** `@Composable fun TripsScreen()` with no arguments. The page is a theme-background, vertically scrollable `Column` with `RoadbookTheme.Size.contentMaxWidth`; `AppShell` keeps ownership of the top bar, bottom bar and insets.
- **Demo data:** Four local trips are defined in `demoTrips` (11月29日, 08:12–08:46 / 10:05–10:38 / 14:20–14:58 / 18:10–18:52). Today totals are derived from those records: 87.0 km total, 12.8 km HEV, 74.2 km EV, 14.6 kWh/100km average. `DemoGarage` was read but only exposes vehicle state, not trip/energy data, so `core` was not changed.
- **Clear behavior:** `清空` flips a `rememberSaveable` Boolean, hides the four cards and renders `EmptyState` with a `恢复示例` action. This is local UI-only state; no repository or persistence write.
- **Energy card:** Shows near-50km electric consumption (14.1 kWh/100km, derived from the six samples), fuel consumption (1.8 L/100km) and average (14.6 kWh/100km equivalent). Six `Box` bars are normalized to the maximum sample; `MaterialTheme.colorScheme.primary` is used below the average and `tertiary` at/above it, with a text legend and chart content description.
- **Touch targets:** The `清空` row uses `RoadbookTheme.Size.touchMin` (48dp) and `SectionHeader`'s 48dp action; `EmptyState` uses its 48dp `Button`.
- **Copy:** There are no Chinese literals in the Kotlin source. Units, dates, clocks, metric labels, empty state and chart copy are resources.
- **Previews:** `Trips light` and `Trips dark`, each 390×844 with `RoadbookTheme`.

## How to verify

Gradle was not run for this task. Resource and Kotlin checks used cached SDK/toolchain artifacts directly:

```text
AAPT2 compile of features/trips/src/main/res: EXIT=0
K2JVMCompiler 2.0.21 + Compose compiler plugin 2.0.21: EXIT=0, 12 class files
API smoke `RoadbookTheme { TripsScreen() }`: EXIT=0, 3 class files
```

When the integration window allows:

```powershell
./gradlew.bat :features:trips:compileDebugKotlin
./gradlew.bat :app:assembleDebug
```

Manual UI check:

1. Open the Trips destination. Expect the top notice `演示模式 · 数据为示例`, four summary tiles and four trip cards.
2. Check each card shows its date, start–end time, distance, duration and energy.
3. Tap `清空`. Expect the four cards to be replaced by `暂无行程` and the `恢复示例` action.
4. Tap `恢复示例`. Expect the four static trips to return.
5. Scroll to the energy card. Expect 电耗 / 油耗 / 平均 and six bars; verify primary/tertiary bars switch in dark mode.
6. Enable TalkBack: the clear action, each trip card and the chart should have readable labels/descriptions.

## Test output

No Gradle build, unit test, lint or emulator run, per the task constraint.

Static verification:

```text
strings.xml: 37 strings, 37 unique, XML parsed
R.string references: 37 declared / 37 referenced / 0 missing / 0 unused
ValueTile calls: 4
Energy samples: 6
@Preview: 2
Scaffold occurrences: 0
TODO / FIXME: 0
Color literals: 0
.sp / fontSize / maxLines literals: 0
Chinese characters in Kotlin: 0
```

Manual compile output:

```text
K2JVMCompiler EXIT=0, 12 class files
API smoke EXIT=0, 3 class files
AAPT2 EXIT=0, resource zip 2594 bytes
```

## Screenshots

None. No APK, emulator or rendered preview was produced because Gradle was not run; light/dark visual review remains with T018.

## Known issues

- This is a static T016 demo slice: no repository, loading, error, stale or offline state. T040 must wire trip segmentation, cloud energy data and persistence.
- `清空` only affects the visible list and its `rememberSaveable` flag; today's summary remains as the aggregate. Re-entering the composition may restore the demo list because there is no repository write.
- The energy card is inline in `TripsScreen` per this task's explicit requirements, rather than a separate second-level page mentioned in the BOARD row.
- No rendered screenshots or real-device font-scale/TalkBack pass yet.

## Next

- **T017** integration: replace the AppShell Trips placeholder with `TripsScreen()`; keep `Scaffold` and window insets in `:app`.
- **T018** visual review: light/dark, 200% font, landscape and TalkBack for the Trips screen.
- **T040** data task: replace `demoTrips`, derived totals and energy samples with repository/cloud-backed state; persist clear and add loading/error/stale handling.
