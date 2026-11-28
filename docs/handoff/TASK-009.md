# TASK-009 Handoff

## Status

`done` — AppShell slice implemented in `:app` only. Gradle was intentionally not executed in this task.

Scope note: this task explicitly asked for a state-switched settings push page and five placeholder screens with no `data` / `protocol` wiring. The broader BOARD row also mentions NavHost, manual DI and registry rendering; those were not part of this task's requirements, `navigation-compose` is not in the version catalog, and T008 was still in progress when this shell was written. The shell is structured so those can replace the placeholder body later without changing `MainActivity`.

## Summary

Replaced the native `TextView` B0 activity with a single-activity Compose shell wrapped in `RoadbookTheme`. The shell has a `Scaffold`, a top app bar with `BYD 控车` and a settings action, a four-item `NavigationBar` (车辆 / 蓝牙 / 行程 / 账户), and a state-switched settings push page with both a top-bar back action and system back handling. All five destinations render `PlaceholderScreen(title, subtitle)`; the settings body shows `B2 AppShell OK`.

## Changed files

- `app/build.gradle.kts` — applies `org.jetbrains.kotlin.plugin.compose`, enables `buildFeatures.compose`, adds Compose BOM, Compose UI, Material3 and `activity-compose`; keeps the `:designsystem` project dependency.
- `app/src/main/kotlin/com/dphonor/roadbook/MainActivity.kt` — moved from `app/src/main/java/...` to the owned Kotlin source root; now a `ComponentActivity` with `enableEdgeToEdge()` and `setContent { RoadbookTheme { AppShell() } }`.
- `app/src/main/kotlin/com/dphonor/roadbook/shell/AppShell.kt` — `AppTab` enum (label, short icon text, subtitle resource), `Scaffold`, top bar, four-item bottom navigation, settings push state, back handling, saved state.
- `app/src/main/kotlin/com/dphonor/roadbook/shell/PlaceholderScreen.kt` — shared placeholder body using theme typography, colors, spacing and max content width.
- `app/src/main/res/values/strings.xml` — every visible string, including `B2 AppShell OK`, tab labels and the `车 / 蓝 / 行 / 账` short icon texts.
- `docs/handoff/TASK-009.md` — this file.

## Key decisions

- **Settings is a push state, not a tab.** `settingsOpen` is `rememberSaveable`; opening it hides the bottom bar and shows a back action. Returning restores the previously selected tab. `BackHandler` makes system back behave the same as the top-bar back action.
- **No icon library.** Each `NavigationBarItem` icon is a short localized `Text` (`车 / 蓝 / 行 / 账`). The icon text is marked decorative with `clearAndSetSemantics` so TalkBack announces the full tab label once.
- **Touch targets.** Settings, back and navigation items use `RoadbookTheme.Size.touchMin` (48dp) as a minimum height. Material3 also applies its interactive-component minimum.
- **Theme only.** No literal colors or font sizes. Surfaces, text and selected states come from `MaterialTheme` / `RoadbookTheme`; dark and light follow `RoadbookTheme`'s system-driven scheme.
- **State restoration.** Selected tab and settings visibility survive configuration changes via `rememberSaveable`.
- **No contract wiring.** The app module imports `:designsystem` only for the theme. No `data`, `protocol` or fake types are referenced.

## How to verify

Gradle was not run here. When the integration window allows:

```powershell
.\gradlew.bat :app:assembleDebug
```

Manual check:

1. Launch the app. Expect the `BYD 控车` top bar, content title `车辆`, and four bottom items `车辆 / 蓝牙 / 行程 / 账户` with `车 / 蓝 / 行 / 账` as icon text.
2. Tap each tab. Expect the title and subtitle to switch to that destination; the selected item stays highlighted.
3. Tap `设置`. Expect a pushed settings page titled `设置` with body `B2 AppShell OK`, a `返回` action and no bottom bar.
4. Tap `返回`, then use system back again after reopening settings. Both should return to the previously selected tab.
5. Toggle system dark mode. Expect the same layout with Roadbook dark surfaces/text; no hardcoded light colors.
6. Enable TalkBack. Expect each tab to be announced as `车辆`, `蓝牙`, `行程`, `账户` without a duplicated icon character.

Static checks already run (no Gradle):

- Parsed `strings.xml` as XML: 17 strings, 0 duplicates.
- Scanned all Kotlin sources for `R.string.*`: 17 unique references (18 occurrences), 0 missing.
- Confirmed Compose plugin, `compose = true`, BOM, UI, Material3, activity-compose and `:designsystem`.
- Confirmed no forbidden task markers in owned source files.
- Confirmed no hardcoded `Color.parseColor` / `Color.Red` / `Color.Black` / `Color.White` usage.

## Test output

No Gradle build, unit test or lint run, per the task constraint. Compile/lint confirmation belongs to the integration gate.

## Known issues and follow-ups

- The `:app` manifest still uses the platform `Theme.Material.Light.NoActionBar`; Compose draws the Roadbook palette inside it. A dedicated splash/window theme is outside this task's owned resource set.
- Concurrent tasks added changes under `core/` and `data/` after this task started. None of those files were touched, staged or reverted here.
- `tasks/BOARD.md` was not edited because it is not an owned file; set T009 to `review` / `done` during integration.
- Registry-driven sections, NavHost and manual DI remain for the integrating task once the registries are merged and the feature screens exist.

## Next

- T010 / T011 components can be dropped into `PlaceholderScreen` slots without changing the shell contract.
- T012–T016 feature screens can replace the four placeholder bodies while keeping `AppShell` navigation and settings push semantics.
- T015 settings can replace the settings placeholder body and keep `B2 AppShell OK` only as a temporary smoke marker until the real settings content lands.
