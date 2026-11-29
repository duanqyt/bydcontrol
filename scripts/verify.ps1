# One-command gate for BYD Control v1: build, unit tests, lint, marker scan.
# Usage: .\scripts\verify.ps1 (works from any working directory; always uses the repo-root wrapper).
$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot

# Windows + non-ASCII workspace path breaks the Android unit-test worker classpath.
# When the ASCII junction exists, always build from it.
$asciiRoot = "C:\dev\byd-control-v1"
if (Test-Path -LiteralPath (Join-Path $asciiRoot "gradlew.bat") -PathType Leaf) {
    $repoRoot = $asciiRoot
}

$gradlew = Join-Path $repoRoot "gradlew.bat"

Write-Host "== BYD Control v1 verify ==" -ForegroundColor Cyan
Write-Host "repo root: $repoRoot"

if (-not (Test-Path -LiteralPath $gradlew -PathType Leaf)) {
    Write-Host "gradlew.bat not found at $gradlew" -ForegroundColor Red
    exit 1
}

$stopwatch = [System.Diagnostics.Stopwatch]::StartNew()

function Invoke-GradleStep {
    param(
        [Parameter(Mandatory = $true)][string]$Name,
        [Parameter(Mandatory = $true)][string[]]$GradleArguments
    )

    Write-Host "-- $Name --" -ForegroundColor Cyan
    # Gradle writes javac notes to stderr; PowerShell 5.1 would turn that into a
    # terminating NativeCommandError while ErrorActionPreference is Stop.
    $previous = $ErrorActionPreference
    $ErrorActionPreference = "SilentlyContinue"
    & $gradlew @GradleArguments --parallel --console=plain 2>&1 | Out-Host
    $exitCode = $LASTEXITCODE
    $ErrorActionPreference = $previous
    if ($exitCode -ne 0) {
        Write-Host "FAILED: $Name exited with code $exitCode" -ForegroundColor Red
        exit $exitCode
    }
}

Push-Location -LiteralPath $repoRoot
try {
    Invoke-GradleStep -Name ":app:assembleDebug" -GradleArguments @(":app:assembleDebug")
    Invoke-GradleStep -Name "test" -GradleArguments @("test")
    Invoke-GradleStep -Name "lintDebug" -GradleArguments @("lintDebug")

    Write-Host "-- marker guard (TODO/FIXME) --" -ForegroundColor Cyan
    $skipPathPattern = '[\\/](build|\.gradle)([\\/]|$)'
    $sourceFiles = @(
        Get-ChildItem -LiteralPath $repoRoot -Recurse -File -ErrorAction Stop |
            Where-Object {
                $_.Extension -in @(".kt", ".kts") -and
                $_.FullName -notmatch $skipPathPattern
            }
    )

    $markers = @(
        $sourceFiles |
            Select-String -Pattern '\b(TODO|FIXME)\b' -ErrorAction Stop |
            Sort-Object Path, LineNumber
    )

    if ($markers.Count -gt 0) {
        foreach ($hit in $markers) {
            Write-Host ("{0}:{1}: {2}" -f $hit.Path, $hit.LineNumber, $hit.Line.Trim()) -ForegroundColor Yellow
        }
        Write-Host "FAILED: $($markers.Count) TODO/FIXME marker(s) found." -ForegroundColor Red
        exit 1
    }

    Write-Host ("== OK ({0:n1}s) ==" -f $stopwatch.Elapsed.TotalSeconds) -ForegroundColor Green
}
finally {
    Pop-Location
}

exit 0
