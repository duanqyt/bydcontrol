# B3/B4/B5 smoke test: install the demo APK and verify every tab via intent extras.
param(
    [string]$Device = "",
    [string]$Apk = "app\build\outputs\apk\debug\app-debug.apk"
)

$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
$asciiRoot = "C:\dev\byd-control-v1"
if (Test-Path -LiteralPath (Join-Path $asciiRoot "gradlew.bat") -PathType Leaf) {
    $repoRoot = $asciiRoot
}
Set-Location -LiteralPath $repoRoot

$adb = (Get-Command adb -ErrorAction Stop).Source
if ([string]::IsNullOrWhiteSpace($Device)) {
    $line = (& $adb devices) |Where-Object { $_ -match "\sdevice$" } |Select-Object -First 1
    if (-not $line) { throw "No adb device/emulator online." }
    $Device = ($line -split "\s+")[0]
}

if (-not (Test-Path -LiteralPath $Apk)) {
    throw "APK not found: $Apk"
}

Write-Host "device: $Device" -ForegroundColor Cyan
Write-Host "apk:    $Apk" -ForegroundColor Cyan

& $adb -s $Device install -r -d $Apk | Out-Host

$cases = @(
    @{ Name = "home";     Extra = @("--es", "tab", "VEHICLE"); Expect = "常用操作" },
    @{ Name = "ble";      Extra = @("--es", "tab", "BLE");     Expect = "走近" },
    @{ Name = "trips";    Extra = @("--es", "tab", "TRIPS");   Expect = "今日统计" },
    @{ Name = "account";  Extra = @("--es", "tab", "ACCOUNT"); Expect = "车辆钥匙" },
    @{ Name = "settings"; Extra = @("--ez", "settings", "true"); Expect = "健康检查" }
)

$failed = 0
foreach ($case in $cases) {
    Write-Host "-- $($case.Name) --" -ForegroundColor Cyan
    & $adb -s $Device shell input keyevent 224 | Out-Null
    & $adb -s $Device shell wm dismiss-keyguard | Out-Null
    & $adb -s $Device shell am start -S -n com.dphonor.roadbook/.MainActivity @($case.Extra) | Out-Null
    Start-Sleep -Seconds 4

    $remote = "/sdcard/smoke-$($case.Name).xml"
    $local = Join-Path $repoRoot "build\smoke-$($case.Name).xml"
    $dumped = $false
    for ($i = 0; $i -lt 3; $i++) {
        & $adb -s $Device shell uiautomator dump --compressed $remote | Out-Null
        if ($LASTEXITCODE -eq 0) { $dumped = $true; break }
        Start-Sleep -Seconds 1
    }
    if (-not $dumped) {
        Write-Host "FAIL $($case.Name): uiautomator dump failed" -ForegroundColor Red
        $failed++
        continue
    }
    $previousEap = $ErrorActionPreference
    $ErrorActionPreference = "SilentlyContinue"
    & $adb -s $Device pull $remote $local 2>$null | Out-Null
    $ErrorActionPreference = $previousEap
    $xml = Get-Content -LiteralPath $local -Encoding UTF8 -Raw
    if ($xml.Contains("com.dphonor.roadbook") -and $xml.Contains($case.Expect)) {
        Write-Host "PASS $($case.Name): found '$($case.Expect)'" -ForegroundColor Green
    } else {
        Write-Host "FAIL $($case.Name): missing '$($case.Expect)'" -ForegroundColor Red
        $failed++
    }
}

if ($failed -gt 0) {
    Write-Host "$failed smoke case(s) failed" -ForegroundColor Red
    exit 1
}
Write-Host "B3 smoke: all 5 pages passed" -ForegroundColor Green
exit 0
