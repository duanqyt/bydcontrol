# TASK-011 Handoff

## Status

`done`

## Summary

Implemented the B component library for forms and feedback under `:designsystem`: `SwitchRow`, `SliderRow`, `SegmentedControl`, `BottomSheet`, `EmptyState`, `ErrorBanner`, `ResultRibbon` and `Skeleton`. All colors, typography, spacing, radii and motion durations come from `RoadbookTheme` / `MaterialTheme`; components have no `core` imports, no icon-library imports and no literal palette values. Interactive targets use `RoadbookTheme.Size.touchMin` (48dp), and all body/title/label text is allowed to wrap.

## Changed files

- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/components/forms/SwitchRow.kt` — title/subtitle row with a display-only Material3 switch and a full-row toggle target; enabled/disabled and checked/unchecked states.
- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/components/forms/SliderRow.kt` — labelled Material3 slider, token-colored value, tabular number formatting, range/value guards and error copy.
- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/components/forms/SegmentedControl.kt` — single-choice segmented control with equal-width/equal-height cells, selected semantics, dividers and disabled styling.
- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/components/feedback/BottomSheet.kt` — `ModalBottomSheet` wrapper with Roadbook surface/overlay colors, drag handle, wrapping title, text close action and a scrollable content column.
- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/components/feedback/EmptyState.kt` — centered empty state with a self-drawn route mark, optional action and compact variant.
- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/components/feedback/ErrorBanner.kt` — assertive error live region using Material3 error slots, optional monospace code and 48dp retry action.
- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/components/feedback/ResultRibbon.kt` — animated result band with Neutral/Info/Success/Warning/Error/Stale tones, polite live-region semantics and `visible` control.
- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/components/feedback/Skeleton.kt` — token-colored shimmer block for loading placeholders; caller supplies width/height/shape.
- `docs/handoff/TASK-011.md` — this handoff.

## Component inventory

| Public API | States covered |
|---|---|
| `SwitchRow(title, subtitle?, checked, enabled, onCheckedChange)` | default, checked, unchecked, enabled, disabled |
| `SliderRow(title, value, range, unit, onChange)` | default, enabled, disabled, error (invalid range/value or caller `errorText`) |
| `SegmentedControl(options, selected, onSelect)` | default, selected, no selection (`selected = null`), enabled, disabled |
| `BottomSheet(title, onClose, content)` | modal open; loading/error content via `Skeleton` / `ErrorBanner` |
| `EmptyState(title, message, actionLabel?, onAction?)` | default, compact, action enabled/disabled |
| `ErrorBanner(message, code?, onRetry?)` | error, optional code, retry/no retry |
| `ResultRibbon(text, tone, visible)` | Neutral, Info, Success, Warning, Error, Stale; shown/hidden |
| `Skeleton(width, height)` | loading placeholder |

Shorthand signatures above omit optional `Modifier` and component-specific options (`enabled`, `closeLabel`, `compact`, `shape`, `errorText`). `ResultTone` is a public alias of `ResultRibbonTone`.

## Key decisions

- **Token-only color:** no component contains a hex or `Color(...)` literal. `ErrorBanner`, `SliderRow` errors and the Error tone use `MaterialTheme.colorScheme.error` / `errorContainer`; success uses `RoadbookColors.success` / `successSoft`.
- **Success vs tertiary:** the current Roadbook theme maps `secondary` to the green success token and `tertiary` to warning. `ResultRibbonTone.Success` therefore uses the green `success` pair; using M3 `tertiary` literally would render success as amber.
- **Segmented height:** the control uses a small one-pass `Layout` to measure equal-width cells and center shorter cells in the tallest row. This avoids double-measuring a `Measurable` while still supporting wrapped labels and 200% font scale.
- **Bottom sheet scrolling:** the whole sheet column scrolls inside `ModalBottomSheet`, so the sheet can stay short for small content and still handle long content at large text sizes. The close action remains a 48dp text button at the top.
- **Accessibility:** `SwitchRow` owns `Role.Switch` toggleable semantics; segments use `selectableGroup` + `Role.RadioButton`; error/result banners are merged live regions; titles use heading semantics; the decorative empty-state mark and error badge have no duplicate accessibility nodes.

## How to verify

Gradle was not executed in this task, per the task constraint. AStudio should run:

```powershell
.\gradlew.bat :designsystem:compileDebugKotlin
.\gradlew.bat :designsystem:lintDebug
```

For a visual pass, compose a preview under `RoadbookTheme` with:

1. `SwitchRow` checked, unchecked and disabled.
2. `SliderRow` at 20/40/80% and with `errorText = "保存失败"`.
3. `SegmentedControl` with a null selection, a selected middle option and `enabled = false`.
4. `EmptyState` with and without an action; `ErrorBanner` with a code and retry; `ResultRibbon` in Success/Error/Stale.
5. `BottomSheet` with a long wrapping title and enough content to scroll.

## Test output

Gradle test/lint output: not available because Gradle was not run.

Manual validation completed without Gradle:

```text
Kotlin 2.0.21 + Compose compiler plugin 2.0.21
Sources: 12 (4 theme + 3 forms + 5 feedback)
Compile target: JVM 17, Android 35
Cached Compose UI/foundation 1.7.x + Material3 1.3.1
Result: exit 0
```

Static checks:

```text
Public composables found: 8/8
Hardcoded color literals: 0
Icon-library imports: 0
com.dphonor.roadbook.core imports: 0
Unfinished work markers: 0
Component files with maxLines: 0
```

## Screenshots

None. No APK or Compose preview was built; visual light/dark review belongs to T018. The manual compile still type-checks all eight composables and their Material3 calls against the project's Compose versions.

## Known issues

- Gradle compile and Android lint have not been run; the handoff includes the commands above. The manual Kotlin/Compose probe passed with exit 0.
- `BottomSheet` uses `ModalBottomSheet` (Material3 1.3.1 experimental API) and must be composed conditionally while visible. Its content column is vertically scrollable; avoid nesting a second vertical lazy list inside it.
- `ErrorBanner` uses the default Chinese retry copy `重试`; `BottomSheet` exposes `closeLabel`, and `SliderRow` exposes `errorText` for caller copy overrides. Further localization can be added when the app's string resources are wired.
- The success tone intentionally uses the green `success` token rather than M3 `tertiary`, because the current theme maps `tertiary` to warning. See the decision above.
- `tasks/BOARD.md` was not edited because it is outside this task's owned files; T011 should be marked by the integrator.

## Next

T012 (Home), T013 (BLE), T015 (Settings); T018 should provide the light/dark visual review.
