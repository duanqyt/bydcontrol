# 资源监控 + 应急保护脚本（今晚测试期间使用）
# 用法：
#   powershell -File scripts\night_resource_monitor.ps1 -Once        # 采样一次并输出
#   powershell -File scripts\night_resource_monitor.ps1 -Watch 30    # 每 30 秒采样，写入日志
param(
    [switch]$Once,
    [int]$Watch = 0
)

$logFile = Join-Path $PSScriptRoot "night_monitor.log"

function Get-ResourceSnapshot {
    $os = Get-CimInstance Win32_OperatingSystem
    $freeGB = [math]::Round($os.FreePhysicalMemory / 1MB, 2)
    $totalGB = [math]::Round($os.TotalVisibleMemorySize / 1MB, 2)
    $cpu = (Get-CimInstance Win32_Processor | Measure-Object -Property LoadPercentage -Average).Average
    $emulatorProc = Get-Process -Name "emulator*" -ErrorAction SilentlyContinue |
        Select-Object -First 1
    $emulatorMem = if ($emulatorProc) { [math]::Round($emulatorProc.WorkingSet64 / 1MB, 0) } else { 0 }
    $javaProcs = Get-Process -Name "java" -ErrorAction SilentlyContinue
    $javaMem = if ($javaProcs) { [math]::Round(($javaProcs | Measure-Object WorkingSet64 -Sum).Sum / 1MB, 0) } else { 0 }
    $ts = Get-Date -Format "yyyy-MM-dd HH:mm:ss"
    $line = "[$ts] free=${freeGB}GB/${totalGB}GB cpu=${cpu}% emulator=${emulatorMem}MB gradle=${javaMem}MB"
    return $line
}

if ($Once) {
    Get-ResourceSnapshot
} elseif ($Watch -gt 0) {
    while ($true) {
        $line = Get-ResourceSnapshot
        Add-Content -Path $logFile -Value $line -Encoding UTF8
        # 应急保护：空闲内存 < 1.2GB 且有模拟器在跑 → 记录告警（不自动杀进程，人工决策）
        if ($line -match "free=([0-9.]+)GB" -and [double]$Matches[1] -lt 1.2) {
            Add-Content -Path $logFile -Value "  [WARN] free memory below 1.2GB - consider pausing gradle or closing emulator" -Encoding UTF8
        }
        Start-Sleep -Seconds $Watch
    }
}
