# One-command verification. T022 will harden this.
$ErrorActionPreference = "Stop"

Write-Host "== BYD Control v1 verify ==" -ForegroundColor Cyan

if (-not (Test-Path ".\gradlew.bat")) {
    throw "gradlew.bat not found. Run this from the repo root after scaffold (T001)."
}

Write-Host "-- assembleDebug --"
.\gradlew.bat :app:assembleDebug

Write-Host "-- unit tests --"
.\gradlew.bat test

Write-Host "-- lint --"
.\gradlew.bat lintDebug

Write-Host "-- TODO/FIXME guard --"
$bad = Get-ChildItem -Recurse -Include *.kt,*.kts -File |
    Where-Object { $_.FullName -notmatch "\\build\\|\\.gradle\\" } |
    Select-String -Pattern "TODO\(|FIXME\(" -SimpleMatch:$false
if ($bad) {
    $bad | ForEach-Object { Write-Host $_.Path":"$_.LineNumber" "$_.Line -ForegroundColor Yellow }
    throw "TODO/FIXME found; remove or convert to tracked issue."
}

Write-Host "== OK ==" -ForegroundColor Green
