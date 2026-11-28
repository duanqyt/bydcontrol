# TASK-003 Handoff

## Status

`done`

Integrated by AStudio from the ASCII junction `C:\dev\byd-control-v1`: `:app:assembleDebug`, `test`, and `lintDebug` are green (0 errors).

## Summary

Mapped the Roadbook v1.1 design tokens into a Compose theme inside `:designsystem`: full light/dark Material3 color schemes derived from the route-blue accent (`#1D4ED8` / `#60A5FA`), system-sans typography with tabular figures, 12/16/24dp shapes, and a `RoadbookTheme` entry point with no dynamic color. The module now applies the Compose compiler and ships a minimal light/dark preview.

## Changed files

- `designsystem/build.gradle.kts` — applies `com.android.library`, `org.jetbrains.kotlin.android`, `org.jetbrains.kotlin.plugin.compose`; `buildFeatures { compose = true }`; version-catalog deps for BOM, Compose UI, Material3, tooling-preview, plus debug-only tooling.
- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/theme/Color.kt` — all 29 light + 29 dark color tokens, `RoadbookColors`, full 36-slot Material3 light/dark schemes, `LocalRoadbookColors`.
- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/theme/Type.kt` — `RoadbookTypeScale` (display/title/subtitle/body/bodyStrong/caption/mono), full 15-slot Material3 `Typography`, `tnum` on every sans style.
- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/theme/Shape.kt` — Material3 `Shapes` using only 12/16/24dp.
- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/theme/RoadbookTheme.kt` — `RoadbookTheme(darkTheme = isSystemInDarkTheme(), content)` plus spacing/radius/size/elevation/motion token accessors.
- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/theme/ThemePreview.kt` — light/dark previews showing one title, one primary button and one danger text.
- `docs/handoff/TASK-003.md` — this file.

## Key decisions

- **Single source of truth:** the Material3 `ColorScheme`s are built from the `RoadbookColors` instances, so a palette value is written once and reused by both the M3 slots and component-level tokens.
- **Accent vs danger:** `primary`/`surfaceTint` use route blue; `error`/`errorContainer` use danger red. No red accent value exists in the module.
- **Secondary/tertiary:** mapped to success and warning tokens so Material3's secondary/tertiary slots stay inside the Roadbook palette instead of falling back to purple.
- **Surface containers:** the five `surfaceContainer*` slots are filled from the token surface ramp (light `#FFFFFF → #ECE7DC`, dark `#0E1116 → #232B36`) so elevation tints stay warm/neutral.
- **Typography:** `FontFamily.SansSerif` for the type scale; `fontFeatureSettings = "tnum"` on display/title/subtitle/body/bodyStrong/caption so live numbers do not jitter. `mono` uses `FontFamily.Monospace`.
- **Shapes:** every Material3 slot is one of 12/16/24dp (`extraSmall`/`small` 12, `medium` 16, `large`/`extraLarge` 24).
- **No dynamic color:** `RoadbookTheme` only chooses between the fixed light/dark schemes.

## How to verify

```powershell
.\gradlew.bat :designsystem:compileDebugKotlin
.\gradlew.bat :designsystem:lintDebug
```

Preview:

1. Open `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/theme/ThemePreview.kt`.
2. Check the `Roadbook light` and `Roadbook dark` panes.
3. Expect a warm paper/near-black background, title `车辆已锁定`, a route-blue `解锁车辆` button, and a red `车门未关，请检查` caption.

Static checks already run (no Gradle):

- Compared `design/tokens.json` against `Color.kt` programmatically: 29/29 light and 29/29 dark keys matched, 0 mismatches.
- Both `ColorScheme`s assign the same 36 named slots (no Material3 defaults left).
- Typography covers 15/15 Material3 slots; caption is 12sp / lineHeight 16 / weight 500.
- Shape radii resolve to exactly `12,16,24`dp.
- Preview contains exactly one title, one `Button`, one `colorScheme.error` text; no `app`/`features` imports.
- No `TODO`, `FIXME`, `dynamicColor`, or old red accent value in the theme sources.

## Test output

Gradle not executed in this task (explicit constraint to avoid concurrent locks). Static verification output:

```text
light: 29 token keys checked
dark: 29 token keys checked
MISMATCHES: 0
lightColorScheme named args: 36
darkColorScheme named args: 36
Light/dark scheme slots identical: 36
```

## Screenshots

None. No APK was built; the previews above are the UI evidence. Light/dark screenshots belong to the integration/visual-review task (T018).

## Known issues

- Compile and lint are not yet confirmed locally; run the two commands above before merging.
- The 200% font-scale rule from BLUEPRINT §4.4 (`Display 32/600 → 28/600`) is not implemented. Compose scales the 32sp style with `fontScale`; a downgrade needs layout-level logic in a later UI task.
- The motion easing token (`cubic-bezier(0.2, 0, 0, 1)`) is not mapped to a Compose `Easing` because `androidx.compose.animation:animation-core` is not in this task's approved dependency list. Durations (150/250/400ms) are exposed via `RoadbookTheme.Motion`.
- `implementation(project(":core"))` is kept for the upcoming T008 registry work; theme code does not use it yet.
- `tasks/BOARD.md` was not edited (not an owned file); set T003 to `review`/`done` when merging.

## Next

- **T008** — add `designsystem/registry` seeds on top of these tokens.
- **T010 / T011** — components should use `MaterialTheme.colorScheme`, `MaterialTheme.typography`, `MaterialTheme.shapes`, and `RoadbookTheme.colors` / `RoadbookTheme.Spacing` instead of literal values.
- **T009** — wrap the app shell content in `RoadbookTheme { ... }`.

