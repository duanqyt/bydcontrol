# TASK-012 Handoff

## Status

`done` — Home demo screen implemented. Gradle was intentionally not run, per the task constraint.

## Summary

Implemented the no-argument `HomeScreen` in `:features:home` on top of `DemoGarage`. The screen collects the demo snapshot with `collectAsStateWithLifecycle()`, renders the demo-only notice, Hero, primary lock action, six quick actions, climate card and vehicle-condition grid, and exposes light/dark Compose previews wrapped in `RoadbookTheme`.

The page owns no Scaffold, top bar or navigation. AppShell remains responsible for window chrome and bottom navigation, so the new screen can replace its current vehicle placeholder at integration time.

## Changed files

- `features/home/src/main/kotlin/com/dphonor/roadbook/feature/home/HomeScreen.kt` — complete Home page, demo interactions, adaptive metric typography, light/dark previews.
- `features/home/src/main/res/values/strings.xml` — all 57 user-facing strings used by the page, including status, action, climate, condition and demo-feedback copy.
- `docs/handoff/TASK-012.md` — this handoff.

No app, core, designsystem, other feature, version-catalog or root build file was edited by this task. The existing uncommitted `features/home/build.gradle.kts` Compose wiring was already present and was left untouched.

## Requirement coverage

| Requirement | Implementation |
|---|---|
| Public `HomeScreen()` with no parameters | `fun HomeScreen()` at `HomeScreen.kt` |
| Collects demo state internally | `val snapshot by DemoGarage.state.collectAsStateWithLifecycle()` |
| No Scaffold | Zero Scaffold references in the file; content is a `LazyColumn` |
| Demo notice at top | Warning-soft banner with `演示模式 · 未连接车辆` and `本地演示数据，不会控制实车` |
| Hero | Model, plate chip, battery percentage, range, route-style battery rail and exactly four `StatusPill`s (lock / windows / trunk / charging) |
| Primary action | Locked → title `车辆已锁定`, action `解锁`; unlocked → title `车辆已解锁`, action `锁车`; both call `DemoGarage.toggleLock` |
| Six quick actions | Lock/unlock, trunk, flash, windows, climate, find; two-column `QuickActionGrid` |
| Trunk interaction | `DemoGarage.toggleTrunk()` |
| Climate card | `SwitchRow` calls `DemoGarage.toggleAc`; shows target `24℃`, cabin and outside readings |
| Vehicle condition | `ValueTile` grid: four tyre pressures, total mileage, inside temperature, outside temperature |
| Design system / colors | `PrimaryActionCard`, `QuickActionGrid`, `StatusPill`, `ValueTile`, `SwitchRow`, `SectionHeader`, `ResultRibbon`; colors only from `MaterialTheme` / `RoadbookTheme` |
| Localized copy | All static copy comes from the module `strings.xml`; data values and units are formatted at render time |
| Touch targets | Every interactive surface uses a designsystem component that enforces `RoadbookTheme.Size.touchMin` (48dp); Home adds no raw `clickable` modifier |
| Preview | Light and dark `@Preview`s at 390 × 844, both wrapped in `RoadbookTheme` |
| No BLE / Cloud | Only `DemoGarage` and `VehicleSnapshot` are imported from `:core` |

## Interaction notes

- Locking from either the primary card or the first quick action updates the Hero lock pill and the opposite action label on the next snapshot emission.
- Opening/closing the trunk updates the Hero trunk pill immediately.
- The quick climate action and the climate switch both call `DemoGarage.toggleAc()`. The climate card refreshes its running/off subtitle and switch state from the snapshot.
- `DemoGarage` has no flash, window or find mutator. Those three quick actions therefore show a locally scoped `ResultRibbon` saying the demo recorded the operation; they never imply that a command was sent to a vehicle. The ribbon clears after three seconds.
- Missing numeric values render `--`; stale snapshots flow into `ValueTile(stale = snapshot.stale)` so the designsystem adds its own stale marker.

## Verification completed without Gradle

Manual Kotlin/Compose type-check:

```text
Kotlin 2.0.21
Compose compiler plugin 2.0.21
Compose UI/foundation 1.7.x + Material3 1.3.1 API jars
Android 35 android.jar
:core compiled classes + :designsystem compiled classes
R string stub generated from the module strings.xml
Result: exit 0, 19 class files
```

Resource validation:

```text
aapt2 compile (build-tools 36.0.0): exit 0
strings: 57
duplicate names: 0
unused names: 0
R.string references: 57
missing references: 0
```

Static checks on `HomeScreen.kt`:

```text
Scaffold references: 0
HomeScreen no-argument declarations: 1
collectAsStateWithLifecycle calls: 1
StatusPill calls in Hero: 4
QuickAction items: 6
Condition metrics: 7 (4 tyres + mileage + inside + outside)
Previews: 2
Color literals / hex colors: 0
font-size literals: 0
raw clickable modifiers: 0
unfinished work markers: 0
```

The manual compile is a type-check only. It does not replace AGP resource merging, lint, runtime layout or an APK build.

## Known issues / integration notes

- **AppShell not wired:** `app/src/main/kotlin/com/dphonor/roadbook/shell/AppShell.kt` is outside this task and still renders placeholders. Integration must import `com.dphonor.roadbook.feature.home.HomeScreen` and place it inside the Scaffold content with `innerPadding`; Home intentionally does not add its own window insets.
- **Scope note:** the T012 board row also mentions a Details entry and four visible UI states. This task brief specifies five sections and a demo-only data source, so no details destination, loading state or error state was invented. `DemoGarage` exposes neither loading nor an error flow; stale presentation is wired through `ValueTile`.
- **Demo feedback:** flash, windows and find are local demo records rather than simulated vehicle confirmations. This avoids claiming `CONFIRMED` for actions that have no demo mutator.
- **Runtime visual review:** no screenshot, emulator render or APK was produced because Gradle was not run. Light/dark layout, 200% font wrap, landscape and TalkBack still need the integration/visual-review pass.

## How to verify at integration

```powershell
.\gradlew.bat :features:home:compileDebugKotlin
.\gradlew.bat :app:assembleDebug
```

Manual checks after wiring:

1. Open the vehicle tab: demo notice, Hero, primary card, six quick actions, climate card and seven condition tiles appear in that order.
2. Tap the primary card: lock pill and primary label change between locked/unlocked.
3. Tap trunk: Hero trunk pill changes between `尾门已关` and `尾门开启`.
4. Toggle climate in either place: switch, subtitle and quick state stay in sync.
5. Tap flash/windows/find: an informational demo ribbon appears and clears after about three seconds.
6. Switch the system theme: no hardcoded light colors remain; the same hierarchy renders in Roadbook dark tokens.

## Next

- T017/T018 integration and visual review.
- P1 T027 can replace the demo action callbacks with routed commands while keeping the same component layout.
