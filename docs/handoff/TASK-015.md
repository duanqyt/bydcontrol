# TASK-015 Handoff

## Status

`done` — Settings body implemented in `:features:settings` only. Gradle was intentionally not executed in this task.

Scope note: the task brief defines a local-demo Settings page with a title search, four health rows, four groups, module strings and previews. It does not wire the `core` `SettingsRegistry`, a ViewModel or application persistence; those remain integration / T042 work. `:app`, `:core`, `:designsystem` and the other features were not touched.

## Summary

Added a public `SettingsScreen()` with no parameters and no app chrome. It shows the `演示模式 · 设置不落盘` banner, an `OutlinedTextField` that filters setting row titles locally, a four-row health-check card with green/amber states and per-row `去处理` actions, and four `SectionHeader` groups (日常 / 自动化 / 排障 / 关于) built from seven `SwitchRow`s, one `SliderRow`, a demo diagnostics action and read-only about rows. Every visible string is in the feature module's `strings.xml`; colors, typography, spacing and touch minimums come from `RoadbookTheme` / `MaterialTheme`. Three previews cover a full light page plus light/dark phone frames.

## Changed files

- `features/settings/src/main/kotlin/com/dphonor/roadbook/feature/settings/SettingsScreen.kt` — `SettingsScreen()`, searchable local entry model, health card (4 rows, green/amber status, local fix toggle + hint), four setting groups, 7 `SwitchRow`s, 1 `SliderRow`, diagnostics `OutlinedButton`, read-only about rows, bottom demo-hint `ResultRibbon`, empty search state and 3 `@Preview`s.
- `features/settings/src/main/res/values/strings.xml` — 38 user-facing strings: demo banner, search label/placeholder/empty state, health titles/status/action/hints, group titles, all row titles, version `0.1.0-b3 · 演示版`, build `B3`, architecture-doc row and diagnostics export hint.
- `docs/handoff/TASK-015.md` — this handoff.

No `build.gradle.kts`, manifest, version catalog, app, core, designsystem or other feature file was changed by this task. The existing worktree modifications in those areas belong to other tasks.

## Implemented surface

| Area | Content |
|---|---|
| Public API | `@Composable fun SettingsScreen()` — no parameters, no Scaffold |
| Top | `StatusPill(Warning)` with `演示模式 · 设置不落盘`; `OutlinedTextField` labeled `搜索设置` |
| Health | `健康检查` + one card with `蓝牙权限`, `通知权限`, `电池白名单`, `钥匙状态`; each row has a colored status dot, `正常` / `待处理` text and a 48dp `去处理` text button |
| 日常 | `跟随系统主题`, `操作确认`, `音效` — `SwitchRow` |
| 自动化 | `走近解锁`, `离开锁车` — `SwitchRow`; `锁车复核` — `SliderRow` (1–10 秒, default 5) |
| 排障 | `常驻扫描`, `快速连接` — `SwitchRow`; `导出诊断包` — `OutlinedButton` |
| 关于 | `版本` = `0.1.0-b3 · 演示版`; `构建` = `B3`; `查看架构文档` = `只读` |
| Search | Trims the query, matches setting row titles case-insensitively, hides empty groups, shows `EmptyState` with `清空搜索` when nothing matches |
| Demo actions | Health pending rows flip to green and show a local hint; healthy rows show a `当前正常` hint; export shows a `演示：…` hint in a bottom `ResultRibbon` |

Initial health mask is `0b1100`: Bluetooth permission and notification permission start amber; battery allowlist and key status start green.

## Key decisions

- **Searchable row model.** Each group is built from a small sealed `SettingsEntry` model (`Toggle`, `Slider`, `Action`, `ReadOnly`). Filtering is a pure `contains(trimmed, ignoreCase = true)` over `title` only, so a query cannot accidentally match a value or helper copy. Empty groups disappear; the health card remains visible because it is not a setting group.
- **One local state source.** All switches, the slider, health mask, search query and hint are `rememberSaveable`; the page therefore survives configuration changes but never writes to disk, matching the banner. No ViewModel or repository is used.
- **Health is interactive but simulated.** `去处理` on an amber row sets its bit in the health mask and shows `演示：已模拟处理「…」`; on a green row it shows `演示：「…」当前正常` without changing state. TalkBack gets per-row descriptions such as `去处理：蓝牙权限`.
- **Demo hint placement.** The hint is a bottom-aligned `ResultRibbon` overlay with extra scroll padding beneath it, so tapping `导出诊断包` near the bottom of the page still produces a visible result without scrolling back to the top.
- **No hardcoded palette.** Status colors use `RoadbookColors.success` / `warning`; surfaces, text, borders, search-field colors and the button use theme tokens. The only literal dimensions are `1.dp` border strokes and preview frame sizes.
- **Touch and wrapping.** Interactive rows and buttons use `RoadbookTheme.Size.touchMin` (48dp). `SwitchRow`, `SliderRow`, `SectionHeader` and `OutlinedTextField` provide their own minimums. No `maxLines` or ellipsis is used; strings wrap at large font scales.
- **App chrome stays outside.** The body owns no top bar, bottom bar or Scaffold. `:app` should pass the settings `innerPadding` to a wrapper around `SettingsScreen()`.

## How to verify

Gradle was not run here, per the task constraint. When the integration gate allows:

```powershell
.\gradlew.bat :features:settings:compileDebugKotlin
.\gradlew.bat :features:settings:lintDebug
```

After wiring the body into `AppShell` (outside this task's owned files):

```powershell
.\gradlew.bat :app:assembleDebug
```

Manual check:

1. Open Settings. Expect the demo pill, search field and a four-row health card; Bluetooth and notification are amber (`待处理`), battery and key are green (`正常`).
2. Tap `去处理` on an amber row. Expect the row to turn green and a bottom `演示：已模拟处理「…」` ribbon. Tap it again; expect `演示：「…」当前正常`.
3. Search `锁车`. Expect only the 自动化 group with the `锁车复核` slider. Search `版本`. Expect only the 关于 group with the version row. Search an unmatched word; expect `没有匹配的设置项` and a working `清空搜索` action.
4. Toggle all seven switches and move the slider. Leave and re-enter Settings or rotate; expect state to survive via `rememberSaveable`. Force-stop and relaunch; expect defaults (no disk persistence).
5. Tap `导出诊断包`. Expect a visible bottom `演示：诊断包导出为演示操作，未连接真实服务` ribbon.
6. Check 关于: version `0.1.0-b3 · 演示版`, build `B3`, and `查看架构文档` with `只读`; the doc row must not be clickable.
7. Switch system dark mode. Expect the Roadbook dark palette with the same hierarchy; no hardcoded light colors.
8. Enable TalkBack. Expect `去处理` buttons to announce the row name and switches to expose checked state.

## Test output

Gradle compile, unit tests and Android lint were not run because the task forbids Gradle execution. Manual verification:

```text
Kotlin 2.0.21 + Compose compiler plugin 2.0.21
K2JVMCompiler, JVM target 17, Android 35
Current designsystem classes + cached Compose 1.7.5 / Material3 1.3.1
Generated R stub from the 38 strings.xml names
EXIT=0
20 class files
```

```text
aapt2 compile --dir features/settings/src/main/res
EXIT=0
settings-res.zip 2,958 bytes
```

Static checks:

```text
strings: 38, duplicates: 0
R.string references: 38/38 matched, missing: 0, unused: 0
SwitchRow entries: 7
SliderRow entries: 1
@Preview functions: 3
TODO / FIXME: 0
Color(...) literals: 0
.sp literals: 0
Scaffold API usage: 0
Touch-min usage: 5 explicit heightIn checks plus component-owned minimums
```

The manual compile used a generated `R` object and existing `designsystem` build outputs, so it type-checks the Kotlin but is not a substitute for Gradle resource linking or lint.

## Screenshots

None. No APK, emulator or Compose preview render was produced without Gradle. Light/dark visual review belongs to T018.

## Known issues

- **Demo only:** switches, health states, slider and hints are local `rememberSaveable` state. Nothing is written to disk and no real permission, BLE, key or diagnostics service is called, by design.
- **Theme switch is UI-only:** `跟随系统主题` records a local boolean; it does not wrap or override the host `RoadbookTheme`. The app still follows the system theme.
- **Not wired into AppShell:** `:app` is outside this task's owned files. T017/integrator must place `SettingsScreen()` in the settings push branch and pass `innerPadding`; the `B2 AppShell OK` placeholder remains until then.
- **Registry and log entry deferred:** the BOARD row mentions registry-generated settings and a log entry. This task's brief specifies local rows and a diagnostics export, so no `SettingsRegistry` binding or log row was added. T042 should connect the eight user knobs and add the log entry if still required.
- **Search scope:** only setting row titles are filtered. The health card stays visible while searching; its rows are intentionally not part of the setting-group result set.
- **Gradle gates pending:** compile, lint, runtime layout, TalkBack and 1.3x/2.0x font checks still need the integration build.
- `tasks/BOARD.md` was not edited because it is not an owned file; mark T015 `review` / `done` at integration.

## Next

- **T017** — replace the `PlaceholderScreen` in the AppShell settings branch with `SettingsScreen()` and verify the full app build.
- **T018** — capture light/dark screenshots and check the 4-row health card, 200% text, landscape and the bottom hint overlay.
- **T042** — bind the local entries to `SettingsRegistry` / persisted settings, add the operation-log entry if required, and implement real diagnostics export.
