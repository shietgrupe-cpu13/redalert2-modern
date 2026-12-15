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
$scene = $scenes.scenes.$Scene
if (-not $scene) { throw "no scene $Scene (bench/scenes.json)" }
if ($Seconds -le 0) { $Seconds = [int]$scene.seconds }
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
$tag = if ($Tag) { "-$Tag" } else { '' }
if (-not $OutDir) { $OutDir = Join-Path $env:TEMP "ra2bench\$Scene-$stamp$tag" }
New-Item -ItemType Directory -Force $OutDir | Out-Null

function Adb { adb @args }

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
try {
    if ($Game -ne 'keep') {
        Adb shell "sed -i 's/^game=.*/game=$Game/' $settingsPath"
    }
    Adb shell "grep -q '^enh_controls=' $settingsPath && sed -i 's/^enh_controls=.*/enh_controls=mobile/' $settingsPath || echo enh_controls=mobile >> $settingsPath"

    # ---- the input script ---------------------------------------------------------
    $envPairs = @()
    foreach ($p in $scene.env.PSObject.Properties) { $envPairs += "$($p.Name)=$($p.Value)" }
    if ($scene.script) {
        $scriptFile = Join-Path $bench "scripts\$($scene.script)"
        if (-not (Test-Path $scriptFile)) { throw "no script $scriptFile" }
        $deviceScript = "/storage/emulated/0/Documents/Ra2Native/bench/$($scene.script)"
        Adb shell "mkdir -p /storage/emulated/0/Documents/Ra2Native/bench"
        Adb push $scriptFile $deviceScript | Out-Null
        $envPairs += "RA2_NATIVE_INPUT_SCRIPT=$deviceScript"
    }
    $envPairs += 'RA2_NATIVE_INPUT_LOG=30'   # the harness state lines every 30 frames
    $ra2Env = $envPairs -join ';'

    # ---- launch and measure ---------------------------------------------------------
    Adb logcat -c
    Adb shell am force-stop io.github.ra2native.RA2
    $startArgs = "am start -n io.github.ra2native.RA2/.RA2Activity --es ra2_env `"$ra2Env`" -f 0x10000000"
    Adb shell $startArgs | Out-Null
    $deadline = (Get-Date).AddSeconds($Seconds + 30)
    $started = Get-Date
    while ((Get-Date) -lt $deadline) {
        $appPid = (Adb shell pidof io.github.ra2native.RA2) -join ''
        if (-not $appPid.Trim()) { break }
        if (((Get-Date) - $started).TotalSeconds -ge $Seconds) {
            Adb shell am force-stop io.github.ra2native.RA2
            break
        }
        Start-Sleep -Seconds 2
    }
    $measured = ((Get-Date) - $started).TotalSeconds

    # ---- the log and the summary ------------------------------------------------------
    $log = Join-Path $OutDir 'ra2-native.log'
    cmd /c "adb exec-out cat /storage/emulated/0/Documents/Ra2Native/Logs/ra2-native.log > `"$log`""
    $manifest = [ordered]@{
        scene = $Scene; tag = $Tag; started = $started.ToString('o'); measured_seconds = [math]::Round($measured, 1)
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
    $warmup = if ($null -ne $scene.warmup) { [int]$scene.warmup } else { 0 }
    python (Join-Path $bench 'analyze.py') --log $log --scene $Scene --warmup $warmup --json (Join-Path $OutDir 'summary.json') | Tee-Object -FilePath (Join-Path $OutDir 'summary.txt')
    Write-Output "manifest: $(Join-Path $OutDir 'manifest.json')"
} finally {
    # Only the lines this runner changed: the whole file is put back from the backup.
    if (Test-Path $settingsBackup) {
        cmd /c "adb push `"$settingsBackup`" $settingsPath >nul 2>&1"
    }
}
