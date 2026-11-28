# TASK-014 Handoff

> Account 浅骨架 · `features/account` + handoff。

## Status

`done`

## Summary

Implemented the demo-only Account destination as a no-argument `@Composable fun AccountScreen()` without a `Scaffold`. The screen exposes the key status card (`已授权（演示）` / `未授权`), a scan-authorization `BottomSheet` with a hand-drawn fake QR and three steps, a removal confirmation dialog, three account fields with a four-step local test, and three static operation-log rows. All visible copy lives in `features/account/src/main/res/values/strings.xml`; all colors, typography, spacing and shapes resolve through `RoadbookTheme` / `MaterialTheme`.

## Changed files

- `features/account/src/main/kotlin/com/dphonor/roadbook/feature/account/AccountScreen.kt` — complete Account screen, local demo state, QR illustration, four-step progress, dialogs and light/dark previews.
- `features/account/src/main/res/values/strings.xml` — 55 Account strings, including the demo notice, key/account labels, test statuses and log copy.
- `docs/handoff/TASK-014.md` — this handoff.

No app, core, designsystem, other feature, version-catalog or root-build files were changed by this task.

## How to verify

Gradle was intentionally not run, per the task constraint. The integrator can run:

```powershell
.\gradlew.bat :features:account:compileDebugKotlin
.\gradlew.bat :features:account:lintDebug
.\gradlew.bat :app:assembleDebug
```

UI checks after `AccountScreen()` is wired into the shell (T017):

1. Open the Account destination. The first row must read `演示模式 · 不连接真实账号`; the key card must show `已授权（演示）`, `DK`, `汉 L EV 730`.
2. Tap `扫码授权钥匙`. A `BottomSheet` opens with a square fake QR, exactly three numbered steps and visible `关闭` actions; both the top close action and the bottom button dismiss it.
3. Tap `移除授权`, cancel once, reopen, then confirm. The pill changes to `未授权`; the removal action becomes disabled. The demo notice and scan action remain available.
4. Check the three text fields. `手机号/邮箱` and `6 位 PIN` are present; the password renders masked; the PIN accepts at most six digits and only digits.
5. Tap `保存并测试`. Progress appears as `本地进度 0/4` and advances through `账户校验` → `身份` → `VIN` → `蓝牙钥匙`; every row ends at `演示通过` and the success ribbon shows `4 项演示校验全部通过`.
6. Check the log card contains three rows for `解锁`, `锁车`, `车况`, each with time, channel and result.
7. Open the light/dark Compose previews `AccountScreenLightPreview` and `AccountScreenDarkPreview` at 390 dp width for the visual pass.

## Test output

Gradle test/lint output is not available because Gradle was not run.

Manual Kotlin type-check completed without Gradle against the project's cached Android/Compose dependencies:

```text
Kotlin compiler: 2.0.21
Compose compiler plugin: 2.0.21
JVM target: 17
Android platform: 35
Compose Material3: 1.3.1
Source: AccountScreen.kt + generated R stub for the 55 Account strings
Result: EXIT=0
Classes: 36
Warnings: 0
```

Static checks:

```text
R.string references: 55 used / 55 defined; missing 0; unused 0
Hardcoded color literals: 0
Chinese string literals in Kotlin: 0
Scaffold usage: 0
TODO / FIXME: 0
Preview annotations: 2 (light + dark)
Public AccountScreen signatures: 1, zero parameters
```

## Screenshots

None. Gradle/preview rendering and APK installation were not run in this task, so no `design/review/TASK-014-*.png` artifacts exist. The two `@Preview` entry points are ready for T018's visual review.

## Known issues

- **Shell integration is intentionally pending.** `app/` still renders the placeholder Account page. T017 must import and compose `com.dphonor.roadbook.feature.account.AccountScreen()` inside the existing Shell content area.
- **Log placement conflicts with the blueprint.** `docs/BLUEPRINT.md` §4.1 says logs move to Settings, while this task explicitly requires a three-row operation-log card on Account. The task requirement was implemented; the card is isolated in `OperationLogCard()` so T015/T019 can move it later without touching key/account cards.
- **The QR is illustrative only.** It is a deterministic Canvas drawing with a content description, not an encoded payload and not scannable. The sheet and caption both state that it cannot be used for real authorization.
- **Credentials are memory-only.** Account, password and PIN use `remember`, not `rememberSaveable`, so they are discarded when the screen leaves composition or the process dies. This avoids persisting secrets in saved state; no server, cloud or BLE call exists.
- **No Gradle compile/lint or runtime screenshot.** The source passed a manual Kotlin 2.0.21 + Compose plugin type-check against cached Material3 1.3.1; Android resource linking and lint still need the integration build.

## Next

- T017 — wire `AccountScreen()` into the shell and run the integration build.
- T018 — capture light/dark visual review at 390 dp and large font scale.
- T019 — decide whether the demo operation-log card remains on Account or moves to Settings after T015 lands.
