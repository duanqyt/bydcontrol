# TASK-001 Handoff

## Status

`done`

## Summary

Scaffolded the 14-module Android project for BYD 控车 v1 (Roadbook). The app builds, installs, and launches on the connected device. Gradle wrapper, version catalog, CI workflow, and a dependency-free B0 placeholder screen are in place.

## Changed files

- `settings.gradle.kts` — 14 module includes, Aliyun mirrors.
- `build.gradle.kts` — AGP/Kotlin plugin aliases.
- `gradle/libs.versions.toml` — AGP 8.7.3, Kotlin 2.0.21, SDK 35.
- `gradle/wrapper/*`, `gradlew`, `gradlew.bat` — Gradle 8.9 wrapper (Tencent mirror).
- `gradle.properties` — JVM args, parallel/caching, path check override.
- `app/` — application module, placeholder `MainActivity`, icon, strings, backup rules.
- `core/` — pure JVM module.
- `data/`, `protocol/`, `designsystem/`, `features/{home,ble,trips,account,settings,onboarding}`, `widget/`, `service/`, `testing/` — Android library modules with namespaces and dependency edges.
- `.github/workflows/android.yml` — assembleDebug/test/lint.
- `.gitattributes`, `.gitignore` — line endings/artifacts.
- `README.md`, `tasks/BOARD.md` — status updated.

## How to verify

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat test lintDebug
```

Device:

```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
adb shell am start -n com.dphonor.roadbook/.MainActivity
```

## Test output

- `:app:assembleDebug` — BUILD SUCCESSFUL.
- `test` — BUILD SUCCESSFUL (no test sources yet).
- `lintDebug` — `No issues found.`
- Offline build — `:app:assembleDebug --offline` BUILD SUCCESSFUL.
- Device — installed; `topResumedActivity=com.dphonor.roadbook/.MainActivity`; UI text `BYD 控车 v1 / B0 scaffold OK / 14 modules`.

## Known issues

- Project path contains Chinese characters; AGP needs `android.overridePathCheck=true`. If a tool still fails, move the repo to an ASCII path.
- Gradle wrapper uses Tencent mirror (`mirrors.cloud.tencent.com`) because `services.gradle.org` is unreachable locally; CI can switch to the official URL.
- `applicationId` is `com.dphonor.roadbook` to coexist with the old `com.dphonor.bydcontrol`; final release id is TBD.
- No unit tests yet; T002/T004 add the contract and test harness.
- No Compose yet; T003 adds the design system.

## Next

T002 (contract pack) + T003 (tokens/theme) + T004 (testing/verify) + T005 (fake protocol) in B1.
