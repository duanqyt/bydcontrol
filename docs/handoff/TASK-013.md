# TASK-013 Handoff

## Status

`done`

## Summary

Implemented the B3 BLE page as a self-contained demo surface. `BleScreen()` exposes no parameters, uses no `Scaffold`, and keeps every switch and threshold in local `remember` state. The page shows the demo/disconnected status, a signal-diagnosis bottom sheet, and the 走近 / 离开 / 暂停 scenes built from the Roadbook design-system components. No BLE, cloud or vehicle protocol is called.

## Changed files

- `features/ble/src/main/kotlin/com/dphonor/roadbook/feature/ble/BleScreen.kt` — connection status card, demo banner, scene segmented control, all three scene groups, signal-diagnosis sheet and local demo state.
- `features/ble/src/main/kotlin/com/dphonor/roadbook/feature/ble/BleScreenPreview.kt` — light and dark `@Preview` entry points wrapped in `RoadbookTheme`.
- `features/ble/src/main/res/values/strings.xml` — all page copy, status labels, threshold labels, scene descriptions and action text.
- `docs/handoff/TASK-013.md` — this handoff.

## Implementation notes

- Top banner reads `演示模式 · 自动动作未接入`; the status card shows `演示模式 / 未连接`, `信号 --` and `判定 未标定`.
- `信号诊断` opens the design-system `BottomSheet`; entering and leaving thresholds are `SliderRow` controls with dBm values and a local hysteresis guard.
- `SegmentedControl` switches between `走近`, `离开` and `暂停`; each scene uses `SwitchRow` for its settings.
- `上电方式` is a disabled `SwitchRow` with the `P1 接入` subtitle.
- `锁车链` is a read-only merged row showing `锁车→熄火→关窗`.
- `临时下车（演示）` produces an inline demo result ribbon and does not alter vehicle state.
- All interactive controls use `RoadbookTheme.Size.touchMin` or design-system components with a 48dp minimum target.
- Colors come from `RoadbookTheme.colors` / `MaterialTheme.colorScheme`; no literal colors are present.

## How to verify

Gradle was not run in this task. The integrator should run:

```powershell
.\gradlew.bat :features:ble:compileDebugKotlin
.\gradlew.bat :features:ble:lintDebug
```

Visual/manual steps:

1. Host `BleScreen()` in the BLE tab of `AppShell` and open it.
2. Confirm the banner, `演示模式 / 未连接`, `信号 --` and `判定 未标定` are visible at the top.
3. Tap `信号诊断`; confirm the bottom sheet opens and both threshold sliders move locally.
4. Switch between `走近 / 离开 / 暂停`; confirm the matching rows appear.
5. Toggle switches; confirm state changes only on screen and no command is sent.
6. In `离开`, confirm the lock chain row is read-only and the lock verification slider moves.
7. In `暂停`, tap `临时下车（演示）`; confirm the demo result ribbon appears.

## Test output

Gradle compile, lint and tests were not run because this task explicitly forbids running Gradle.

A manual Kotlin compile probe was run instead:

```text
Kotlin 2.0.21 + Compose compiler plugin 2.0.21
Target: JVM 17, Android 35
Classpath: cached Compose UI 1.7.5, Material3 1.3.1, designsystem debug classes
Result: exit 0
Output: 19 class files including BleScreenKt and BleScreenPreviewKt
```

Static checks completed:

```text
strings.xml: 46 strings parsed; 46 R.string references; 0 missing.
Kotlin user-visible Han literals: 0.
Color literals / hex colors: 0.
Scaffold imports/usages: 0.
Public BleScreen parameters: 0.
Unfinished-work markers: 0.
Preview entry points: 2 (light, dark).
```

## Screenshots

None. No APK or Compose preview render was produced because Gradle was not run.

## Known issues

- `BleScreen` is not wired into `AppShell`; that file is outside this task's ownership.
- Android lint and the full Gradle build remain for the integrator; the manual Kotlin compile passed.
- The page is intentionally demo-only: no connection, presence detection, persistence or real vehicle action exists yet.

## Next

Integrator: wire `BleScreen()` into the BLE tab and pass shell content padding. T018 should provide the light/dark visual review.
