param(
    [string]$PackageName = "com.example.facerecognition",
    [int]$DurationMinutes = 12,
    [int]$IntervalSeconds = 60,
    [string]$OutDir = "docs/eval",
    [string]$RunTag = "after"
)

$ErrorActionPreference = "Continue"

# Check adb and connected Android device
$adbCmd = Get-Command adb -ErrorAction SilentlyContinue
if (-not $adbCmd) {
    Write-Error "adb not found in PATH. Add Android SDK platform-tools to PATH first."
    exit 1
}

$devices = (& adb devices) | Select-String -Pattern "\tdevice$"
if (-not $devices) {
    Write-Error "No connected Android device found (adb devices is empty)."
    exit 1
}

if (-not (Test-Path $OutDir)) {
    New-Item -ItemType Directory -Path $OutDir -Force | Out-Null
}

# Unique timestamped filenames so previous C10 runs are NEVER overwritten
$stamp = Get-Date -Format "yyyyMMdd_HHmmss"
$safeTag = ($RunTag -replace "[^a-zA-Z0-9_-]", "_")
if ([string]::IsNullOrWhiteSpace($safeTag)) {
    $baseName = "c10_sys_stats_$stamp"
} else {
    $baseName = "c10_sys_stats_${safeTag}_$stamp"
}

$txtPath = Join-Path $OutDir "$baseName.txt"
$csvPath = Join-Path $OutDir "$baseName.csv"
$historyPath = Join-Path $OutDir "c10_sys_stats_history.txt"

# Write CSV header
"minute,timestamp,pss_kb,pss_mb,cpu_pct,battery_pct,temp_c" | Out-File -FilePath $csvPath -Encoding utf8

$headerBlock = @(
    "============================================================"
    "C10 ENDURANCE RUN | tag=$safeTag | start=$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')"
    "Package: $PackageName | Duration: ${DurationMinutes}m | Interval: ${IntervalSeconds}s"
    "TXT: $txtPath"
    "CSV: $csvPath"
    "============================================================"
) -join [Environment]::NewLine

$headerBlock | Out-File -FilePath $txtPath -Encoding utf8
Add-Content -Path $historyPath -Value ("`n" + $headerBlock) -Encoding utf8

Write-Host $headerBlock -ForegroundColor Cyan
Write-Host "Min  | Time     | RAM PSS (MB) | CPU (%) | Bat (%) | Temp (C)" -ForegroundColor Yellow
Write-Host "-----+----------+--------------+---------+---------+---------" -ForegroundColor Yellow

$totalSamples = [Math]::Max(1, [int][Math]::Floor(($DurationMinutes * 60) / $IntervalSeconds) + 1)

for ($i = 0; $i -lt $totalSamples; $i++) {
    $nowStr = Get-Date -Format "HH:mm:ss"
    $minuteMark = [Math]::Round(($i * $IntervalSeconds) / 60.0, 2)

    # 1. RAM TOTAL PSS (KB)
    $memLines = & adb shell dumpsys meminfo $PackageName 2>$null
    $pssLine = ($memLines | Select-String -Pattern "TOTAL PSS:" | Select-Object -First 1)
    $pssKb = ""
    $pssMb = ""
    if ($pssLine -and ($pssLine.Line -match "TOTAL PSS:\s+(\d+)")) {
        $pssKb = [int]$Matches[1]
        $pssMb = [Math]::Round($pssKb / 1024.0, 1)
    }

    # 2. Live CPU % (extract only the primary live process line, not historical stats)
    $cpuLines = & adb shell dumpsys cpuinfo 2>$null
    $escapedPkg = [Regex]::Escape($PackageName)
    $cpuMatch = ($cpuLines | Select-String -Pattern "^\s*([0-9]+(?:\.[0-9]+)?)%\s+\d+/$escapedPkg" | Select-Object -First 1)
    $cpuPct = ""
    $cpuRawLine = ""
    if ($cpuMatch) {
        $cpuRawLine = $cpuMatch.Line.Trim()
        if ($cpuRawLine -match "^([0-9]+(?:\.[0-9]+)?)%") {
            $cpuPct = $Matches[1]
        }
    }

    # 3. Battery level (%) and temperature (C)
    $batLines = & adb shell dumpsys battery 2>$null
    $levelLine = ($batLines | Select-String -Pattern "^\s*level:\s*(\d+)" | Select-Object -First 1)
    $tempLine = ($batLines | Select-String -Pattern "^\s*temperature:\s*(\d+)" | Select-Object -First 1)
    $batPct = ""
    $tempC = ""
    if ($levelLine -and ($levelLine.Line -match "level:\s*(\d+)")) {
        $batPct = [int]$Matches[1]
    }
    if ($tempLine -and ($tempLine.Line -match "temperature:\s*(\d+)")) {
        $tempC = [Math]::Round(([int]$Matches[1]) / 10.0, 1)
    }

    # Append immediately so partial runs (Ctrl+C) are never lost
    $csvRow = "$minuteMark,$nowStr,$pssKb,$pssMb,$cpuPct,$batPct,$tempC"
    Add-Content -Path $csvPath -Value $csvRow -Encoding utf8

    $pssText = if ($pssLine) { $pssLine.Line.Trim() } else { "TOTAL PSS: N/A" }
    $cpuText = if ($cpuRawLine) { $cpuRawLine } else { "N/A" }
    $snapshot = @(
        "=== Minute $minuteMark ($nowStr) ==="
        "  $pssText"
        "  CPU: $cpuText"
        "  Battery: level=${batPct}% | temperature=${tempC}C"
    ) -join [Environment]::NewLine

    Add-Content -Path $txtPath -Value $snapshot -Encoding utf8
    Add-Content -Path $historyPath -Value $snapshot -Encoding utf8

    $displayLine = "{0,4} | {1,8} | {2,12} | {3,7} | {4,7} | {5,8}" -f `
        $minuteMark, $nowStr, $pssMb, $cpuPct, $batPct, $tempC
    Write-Host $displayLine

    if ($i -lt ($totalSamples - 1)) {
        Start-Sleep -Seconds $IntervalSeconds
    }
}

Write-Host ""
Write-Host "Done! Saved safely without overwriting previous runs:" -ForegroundColor Green
Write-Host "  - Run TXT : $txtPath"
Write-Host "  - Run CSV : $csvPath"
Write-Host "  - History : $historyPath"
