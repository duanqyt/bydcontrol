# TASK-019 Handoff · 最终门禁与交付

## Status

`done`

## Summary

Final B3 gate: build, unit tests, lint, and a five-page smoke test on the `MVP_API_36` emulator.

## Results

- `:app:assembleDebug` — BUILD SUCCESSFUL.
- `test` — core 11, data 5, protocol 6, testing 6; all pass.
- `lintDebug` — 0 errors; 4 dependency/unused-resource warnings.
- `scripts/smoke-b3.ps1 -Device emulator-5556` — 5/5 PASS (home/ble/trips/account/settings).
- APK — `dist/BYD控车-v0.1.0-b3-demo.apk`, 10,009,461 bytes, versionCode 3, versionName 0.1.0-b3.

## Known issues

- Demo APK; no real BLE/Cloud/account.
- Physical-device B3 install was blocked by vivo PackageInstaller; phone rebooted and wireless ADB did not reconnect.
- Emulator GPU screenshots are black; semantics + physical Home/BLE screenshots used.

## Next

P1: real BLE adapter, auth, key QR, cloud login, vehicle mapping, manual control, safety interlocks, real-car smoke.
