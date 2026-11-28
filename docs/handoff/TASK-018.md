# TASK-018 Handoff · 视觉/页面验收

## Status

`done`

## Summary

Verified all five pages. Home and BLE were captured on the physical vivo device; Trips/Account/Settings were verified through the emulator's Compose semantics because the emulator's swiftshader GPU produced black `screencap` images.

## Evidence

- `build/b3-home2.png` — Home on vivo.
- `build/b3-ble4.png` — BLE on vivo.
- `build/ui-TRIPS.xml` / `ui-ACCOUNT.xml` / `ui-SET.xml` — emulator semantics.
- `scripts/smoke-b3.ps1` — 5/5 PASS.

## Findings

- Home is dense but within the intended 2.5-screen budget; primary action and 6 quick actions are clear.
- BLE uses 3 scene segments + signal-diagnosis sheet; no bottom-bar overlap after `clipToBounds()`.
- Trips/Account/Settings expose the expected sections and demo banners.
- All pages show a “演示模式” banner; no real car/account claims.

## Known issues

- Emulator screenshots black due GPU; use semantics or physical device for visual QA.
- Home demo values differ slightly from `DemoGarage` initial values; unify in P1.

## Next

T019 final gate.
