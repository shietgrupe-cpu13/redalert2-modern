# SPDX-License-Identifier: GPL-3.0-or-later
# One PLAN1 U6 benchmark run on the Android device: the manifest, the launch, the
# log, the summary. The phone must be free and the game data installed.
#
#   .\bench\run.ps1 -Scene skirmish-idle -Game yr
#   .\bench\run.ps1 -Scene skirmish-pinch -Game yr -Seconds 300 -Install -Apk ..\app-debug.apk -Tag after
#
# The scene's env goes into the ra2_env extra (RA2_NATIVE_* only); the input script
# is pushed to Documents/Ra2Native/bench. The settings file is backed up and put
# back (only the game and controls lines change while the run lasts).
param(
    [Parameter(Mandatory = $true)][string]$Scene,
    [ValidateSet('ra2', 'yr', 'keep')][string]$Game = 'keep',
    [int]$Seconds = 0,
    [switch]$Install,
    [string]$Apk = '',
    [string]$Tag = '',
    [string]$OutDir = ''
)

$ErrorActionPreference = 'Stop'
$bench = Split-Path -Parent $MyInvocation.MyCommand.Path
$repo = Split-Path -Parent $bench
$scenes = Get-Content (Join-Path $bench 'scenes.json') -Raw | ConvertFrom-Json
$sceneDef = $scenes.scenes.$Scene
if (-not $sceneDef) { throw "no scene $sceneDef (bench/scenes.json)" }
if ($Seconds -le 0) { $Seconds = [int]$sceneDef.seconds }
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$tag = if ($Tag) { "-$Tag" } else { '' }
if (-not $OutDir) { $OutDir = Join-Path $env:TEMP "ra2bench\$Scene-$stamp$tag" }
New-Item -ItemType Directory -Force $OutDir | Out-Null

# .exe: not this function itself. adb writes progress to stderr, which the script's
# Stop preference would take as an error: merged and continued inside only.
function Adb { $ErrorActionPreference = 'Continue'; adb.exe @args 2>&1 }

# ---- the device and the manifest -------------------------------------------------
$props = @{}
foreach ($line in (Adb shell getprop | Select-String -Pattern 'ro.product.model|ro.build.version.sdk|ro.product.cpu.abi|ro.build.display.id')) {
    if ($line.Line -match '\[([^\]]+)\]: \[([^\]]*)\]') { $props[$Matches[1]] = $Matches[2] }
}
$wmSize = (Adb shell wm size) -join ' '
$wmDensity = (Adb shell wm density) -join ' '
if ($Install) {
    if (-not $Apk) { throw '-Install needs -Apk' }
    Adb install -r $Apk | Out-Null
}
$apkPath = (Adb shell pm path io.github.ra2native.RA2) -replace '^package:', '' -replace "`r", ''
$apkHash = ''
if ($apkPath) {
    $local = Join-Path $OutDir 'installed.apk'
    cmd /c "adb pull `"$apkPath`" `"$local`" >nul 2>&1"
    if (Test-Path $local) { $apkHash = (Get-FileHash $local -Algorithm SHA256).Hash; Remove-Item $local }
}

# ---- settings: back up, set the scene's game and the Mobile profile ---------------
$settingsPath = '/storage/emulated/0/Documents/Ra2Native/settings'
$settingsBackup = Join-Path $OutDir 'settings.backup'
cmd /c "adb exec-out cat $settingsPath > `"$settingsBackup`""
$settingsBefore = Get-Content $settingsBackup -Raw
# The phone prep (the TA recipe): awake, keyguard dismissed, screen kept on, so the app
# is never backgrounded (and its frames paused) in the middle of a measured run.
$stayOn = ((Adb shell settings get global stay_on_while_plugged_in) -join '').Trim()
# Not charging over wireless adb: stay-on-while-plugged-in alone lets the screen sleep,
# so the timeout is pinned for the run too (and put back).
$screenOff = ((Adb shell settings get system screen_off_timeout) -join '').Trim()
Adb shell input keyevent KEYCODE_WAKEUP | Out-Null
Adb shell wm dismiss-keyguard | Out-Null
Adb shell svc power stayon true | Out-Null
Adb shell settings put system screen_off_timeout 2147483647 | Out-Null
try {
    if ($Game -ne 'keep') {
        Adb shell "sed -i 's/^game=.*/game=$Game/' $settingsPath"
    }
    Adb shell "grep -q '^enh_controls=' $settingsPath && sed -i 's/^enh_controls=.*/enh_controls=mobile/' $settingsPath || echo enh_controls=mobile >> $settingsPath"

    # ---- the input script ---------------------------------------------------------
    $envPairs = @()
    foreach ($p in $sceneDef.env.PSObject.Properties) { $envPairs += "$($p.Name)=$($p.Value)" }
    if ($sceneDef.script) {
        $scriptFile = Join-Path $bench "scripts\$($sceneDef.script)"
        if (-not (Test-Path $scriptFile)) { throw "no script $scriptFile" }
        $deviceScript = "/storage/emulated/0/Documents/Ra2Native/bench/$($sceneDef.script)"
        Adb shell "mkdir -p /storage/emulated/0/Documents/Ra2Native/bench"
        Adb push $scriptFile $deviceScript | Out-Null
        $envPairs += "RA2_NATIVE_INPUT_SCRIPT=$deviceScript"
    }
    $envPairs += 'RA2_NATIVE_INPUT_LOG=30'   # the harness state lines every 30 frames
    $envPairs += 'RA2_NATIVE_ENHANCEMENTS=perflog=on'   # the stats lines the benchmark reads (the player default is off)
    # The measured window and the warm-up (host.cpp's bench markers): the runner waits for
    # the marker lines in the log, never for the process (the TA recipe).
    $warmup = if ($null -ne $sceneDef.warmup) { [int]$sceneDef.warmup } else { 0 }
    $envPairs += "RA2_NATIVE_BENCH_SECONDS=$Seconds"
    $envPairs += "RA2_NATIVE_BENCH_WARMUP=$warmup"
    $ra2Env = $envPairs -join '|'

    # ---- launch and measure ---------------------------------------------------------
    Adb logcat -c
    Adb shell am force-stop io.github.ra2native.RA2
    # Single quotes around the value: adb's shell quoting keeps them, while it breaks a
    # double-quoted value at '|' (verified on the device: only the first entry arrived).
    $startArgs = "am start -n io.github.ra2native.RA2/.RA2Activity --es ra2_env '$ra2Env' -f 0x10000000"
    Adb shell $startArgs | Out-Null
    Start-Sleep -Seconds 4     # the process appears after the activity starts
    $deadline = (Get-Date).AddSeconds($Seconds + $warmup + 240)
    $started = Get-Date
    $benchStarted = $false
    $benchDone = $false
    # The device monitors (thermal, CPU, memory) every five seconds while the run lasts:
    # a number without its thermal state is not a number.
    $monitor = Join-Path $OutDir 'monitors.csv'
    Set-Content -Path $monitor -Value 'seconds;battery_temp;thermal_status;cpu_max_mhz;mem_available_kb'
    $lastSample = $started
    while ((Get-Date) -lt $deadline) {
        $appPid = (Adb shell pidof io.github.ra2native.RA2) -join ''
        if (-not $appPid.Trim()) { break }
        $elapsed = ((Get-Date) - $started).TotalSeconds
        # The markers bound the measured window; the process is stopped after DONE.
        $tail = (Adb shell "tail -n 300 /storage/emulated/0/Documents/Ra2Native/Logs/ra2-native.log") -join "`n"
        if ($tail -match 'bench: STARTED') { $benchStarted = $true }
        if ($tail -match 'bench: DONE') { $benchDone = $true; Adb shell am force-stop io.github.ra2native.RA2; break }
        if (((Get-Date) - $lastSample).TotalSeconds -ge 5) {
            $lastSample = Get-Date
            $battery = (Adb shell dumpsys battery) -join "`n"
            $temp = if ($battery -match 'temperature:\s*(\d+)') { [int]$Matches[1] / 10.0 } else { 'n/a' }
            $thermal = (Adb shell dumpsys thermalservice) -join "`n"
            $status = if ($thermal -match 'Thermal Status:\s*(\d+)') { $Matches[1] } elseif ($thermal -match 'mStatus=(\d+)') { $Matches[1] } else { 'n/a' }
            $cpu = (Adb shell "cat /sys/devices/system/cpu/cpu*/cpufreq/scaling_cur_freq 2>/dev/null | sort -n | tail -1") -join ''
            $cpuMhz = if ($cpu.Trim() -match '^\d+$') { [int]$cpu.Trim() / 1000 } else { 'n/a' }
            $mem = (Adb shell "grep MemAvailable /proc/meminfo") -join ''
            $memKb = if ($mem -match '(\d+)') { $Matches[1] } else { 'n/a' }
            Add-Content -Path $monitor -Value "$([math]::Round($elapsed,1));$temp;$status;$cpuMhz;$memKb"
        }
        Start-Sleep -Seconds 2
    }
    $measured = ((Get-Date) - $started).TotalSeconds

    # ---- the log and the summary ------------------------------------------------------
    $log = Join-Path $OutDir 'ra2-native.log'
    cmd /c "adb exec-out cat /storage/emulated/0/Documents/Ra2Native/Logs/ra2-native.log > `"$log`""
    $manifest = [ordered]@{
        scene = $Scene; tag = $Tag; started = $started.ToString('o'); measured_seconds = [math]::Round($measured, 1)
        bench_started = $benchStarted; bench_done = $benchDone; warmup_seconds = $warmup
        commit = (git -C $repo rev-parse HEAD); branch = (git -C $repo rev-parse --abbrev-ref HEAD)
        dirty = (git -C $repo status --porcelain).Count -gt 0
        apk_sha256 = $apkHash; ra2_env = $ra2Env
        device = [ordered]@{ model = $props['ro.product.model']; sdk = $props['ro.build.version.sdk']
            build = $props['ro.build.display.id']; abi = $props['ro.product.cpu.abi']
            wm_size = $wmSize.Trim(); wm_density = $wmDensity.Trim() }
        thermal_before = ((Adb shell dumpsys thermalservice | Select-String -Pattern 'Thermal Status|mStatus' | Select-Object -First 2) -join ' ').Trim()
        battery_before = ((Adb shell dumpsys battery | Select-String -Pattern 'level|temperature') -join ' ').Trim()
    }
    $manifest | ConvertTo-Json -Depth 5 | Set-Content (Join-Path $OutDir 'manifest.json')
    if (-not $benchDone) { Write-Output 'benchmark: no bench: DONE marker: the run is not measured' }
    python (Join-Path $bench 'analyze.py') --log $log --scene $Scene --warmup $warmup --json (Join-Path $OutDir 'summary.json') | Tee-Object -FilePath (Join-Path $OutDir 'summary.txt')
    Write-Output "manifest: $(Join-Path $OutDir 'manifest.json')"
} finally {
    # Only the lines this runner changed: the whole file is put back from the backup.
    if (Test-Path $settingsBackup) {
        cmd /c "adb push `"$settingsBackup`" $settingsPath >nul 2>&1"
    }
    if ($stayOn -match '^\d+$') { Adb shell settings put global stay_on_while_plugged_in $stayOn | Out-Null }
    if ($screenOff -match '^\d+$') { Adb shell settings put system screen_off_timeout $screenOff | Out-Null }
}

