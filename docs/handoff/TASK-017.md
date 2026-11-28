# TASK-017 Handoff · 集成与 APK

## Status

`done`

## Summary

Wired Home/BLE/Trips/Account/Settings into the Compose AppShell, fixed the content-over-bottomBar issue with `clipToBounds()`, and built the B3 demo APK.

## Changed files

- `app/src/main/kotlin/com/dphonor/roadbook/shell/AppShell.kt` — feature screen wiring + clip.
- `app/src/main/kotlin/com/dphonor/roadbook/MainActivity.kt` — debug `tab`/`settings` intent extras.
- `app/build.gradle.kts` — version `0.1.0-b3` (code 3).
- `features/*` — page screens (T012–T016).
- `dist/BYD控车-v0.1.0-b3-demo.apk` — debug APK.

## How to verify

```powershell
.\gradlew.bat :app:assembleDebug
adb install -r dist\BYD控车-v0.1.0-b3-demo.apk
```

## Test output

`assembleDebug` BUILD SUCCESSFUL; APK 10,009,461 bytes; versionCode 3 / versionName 0.1.0-b3.

## Known issues

- Demo data only; no real BLE/Cloud.
- Emulator GPU screenshots are black; uiautomator semantics work.
- vivo PackageInstaller blocked the B3 over-install; wireless ADB dropped after reboot.

## Next

T019 final gate.
