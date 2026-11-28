# TASK-010 Handoff

## Status

`done`

## Summary

Implemented component library A in `designsystem/components/actions` using Compose Material3 and the Roadbook theme only. The package now exposes `AppBar`, `SectionHeader`, `StatusPill`, `PrimaryActionCard`, `QuickActionGrid`, `ValueTile`, the component-local `QuickAction` model and the `StatusTone` enum. Action surfaces and buttons meet the 48dp touch minimum, all text is allowed to wrap, danger paths use the Material3 error palette, and no icon dependency was added.

## Changed files

- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/components/actions/QuickAction.kt` — component-local `@Immutable QuickAction(id, label, enabled, danger)` data class; no core dependency.
- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/components/actions/StatusPill.kt` — `StatusTone` (`Neutral`, `Info`, `Success`, `Warning`, `Danger`, `Stale`) and tonal status capsule with a leading dot.
- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/components/actions/SectionHeader.kt` — title + route marker + optional 48dp text action.
- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/components/actions/PrimaryActionCard.kt` — whole-card click target with enabled, disabled and loading variants.
- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/components/actions/QuickActionGrid.kt` — two-column, equal-height shortcut grid with enabled, disabled and danger tiles.
- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/components/actions/ValueTile.kt` — metric tile with unit, missing-value marker and stale treatment.
- `designsystem/src/main/kotlin/com/dphonor/roadbook/designsystem/components/actions/AppBar.kt` — 56dp-minimum top bar with optional back callback and always-present settings action, using text labels instead of icons.
- `docs/handoff/TASK-010.md` — this file.

## Public API

```kotlin
@Composable
fun SectionHeader(
    title: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
)

@Composable
fun StatusPill(
    text: String,
    tone: StatusTone,
    modifier: Modifier = Modifier
)

@Composable
fun PrimaryActionCard(
    title: String,
    subtitle: String,
    actionLabel: String,
    enabled: Boolean = true,
    loading: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
)

@Composable
fun QuickActionGrid(
    items: List<QuickAction>,
    onAction: (QuickAction) -> Unit,
    modifier: Modifier = Modifier
)

@Composable
fun ValueTile(
    label: String,
    value: String,
    unit: String? = null,
    stale: Boolean = false,
    modifier: Modifier = Modifier
)

@Composable
fun AppBar(
    title: String,
    onSettings: () -> Unit,
    back: (() -> Unit)? = null,
    modifier: Modifier = Modifier
)
```

`QuickAction` fields: `id: String`, `label: String`, `enabled: Boolean = true`, `danger: Boolean = false`.

## State coverage

| Component | States / variants | Notes |
|---|---|---|
| `SectionHeader` | default, optional action | Title and action label wrap; action is 48dp minimum. |
| `StatusPill` | Neutral / Info / Success / Warning / Danger / Stale | Danger uses `colorScheme.error` + `errorContainer`; stale uses sunken surface and strong border. |
| `PrimaryActionCard` | enabled / disabled / loading | Loading disables the click, replaces the trailing affordance with a progress indicator, and keeps the card readable. |
| `QuickActionGrid` | enabled / disabled / danger | Fixed two columns; disabled tiles block taps; danger tiles use error fill/text and a literal `!` marker. |
| `ValueTile` | default / stale / missing value | Blank values render `--`; stale adds `过期`, a warning dot, sunken surface and strong border. |
| `AppBar` | default / with back | Title wraps; back and settings actions are 48dp minimum and use short text, not icons. |

## Token usage

- Colors come only from `MaterialTheme.colorScheme` or `RoadbookTheme.colors`; no color literals.
- Typography comes only from `MaterialTheme.typography`; no font-size literals.
- Spacing, radii, elevation, top-bar height and touch minimum come from `RoadbookTheme` or `MaterialTheme.shapes`.
- Text has no `maxLines` or `TextOverflow.Ellipsis`; long strings wrap.
- Click targets use `RoadbookTheme.Size.touchMin` (48dp) on `AppBar` actions, `SectionHeader` actions, `PrimaryActionCard` and quick-action tiles.
- No icon library import; short text (`返回`, `设置`, `!`, `›`) and simple `Box` markers are used.

## How to verify

Gradle was intentionally not run for this task. Verification used the cached Android/Compose dependencies directly with the Kotlin compiler and the Compose compiler plugin:

```text
:designsystem theme + components/actions
K2JVMCompiler, jvm-target 17, Compose plugin
cached Compose UI 1.7.x + Material3 1.3.1 + Android 35
EXIT=0
36 class files
```

An external API smoke file also compiled against those classes:

```text
AppBar (with and without back)
SectionHeader (with and without action)
StatusPill (Success, Stale)
PrimaryActionCard (enabled, loading)
QuickActionGrid (enabled, disabled, danger)
ValueTile (default, missing + stale)
EXIT=0
4 class files
```

Static checks:

```text
forbidden color literals: 0
font-size / .sp literals: 0
material-icons imports: 0
core imports: 0
TODO / FIXME: 0
maxLines / ellipsis: 0
```

When a full build is available, run:

```powershell
./gradlew.bat :designsystem:compileDebugKotlin
./gradlew.bat :designsystem:lintDebug
```

## Screenshots

None. No APK, emulator or preview render was produced because Gradle was not run in this task. Light/dark visual review remains with the integration and visual-review tasks (T017/T018).

## Known issues

- Full Gradle compile, lint, runtime layout, TalkBack and 1.3x font-scale checks are still pending the integration gate.
- `StatusPill` uses dark text for the `Warning` tone (with an amber dot and border) so 12sp text keeps contrast against `warningSoft`; amber remains the tone signal.
- `AppBar` labels (`返回`, `设置`) and the `ValueTile` stale label (`过期`) are component literals because `strings.xml` is outside this task's owned files. Centralize them when the app-level string pass happens.
- `tasks/BOARD.md` was not edited because it is not an owned file; set T010 to `review`/`done` at merge.

## Next

- **T012 / T013** can consume `PrimaryActionCard`, `QuickActionGrid`, `StatusPill`, `ValueTile` and `AppBar` directly from `components.actions`.
- **T011** owns the form/feedback components; keep the same token and touch rules.
- Visual review (T018) should check the two-column grid with wrapped labels and the loading card at 1.3x font scale.
