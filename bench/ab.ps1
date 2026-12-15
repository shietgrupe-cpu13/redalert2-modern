# SPDX-License-Identifier: GPL-3.0-or-later
# A matched PLAN1 U6 A/B (the TotalAnnihilationAndroid recipe): the same scene and
# phone for A and B, alternating their order across the repeats so thermal drift
# falls on both sides, then medians and the paired change. Only differences inside
# one A/B count; identical scenes can swing several percent between sessions.
#
#   .\bench\ab.ps1 -Scene skirmish-idle -Game yr -ApkA ..\baseline.apk -ApkB ..\candidate.apk -Pairs 3
param(
    [Parameter(Mandatory = $true)][string]$Scene,
    [Parameter(Mandatory = $true)][string]$ApkA,
    [Parameter(Mandatory = $true)][string]$ApkB,
    [ValidateSet('ra2', 'yr', 'keep')][string]$Game = 'yr',
    [int]$Pairs = 3,
    [int]$Seconds = 0,
    [string]$LabelA = 'A',
    [string]$LabelB = 'B',
    [string]$Root = ''
)
$ErrorActionPreference = 'Stop'
$bench = Split-Path -Parent $MyInvocation.MyCommand.Path
if (-not $Root) { $Root = Join-Path $env:TEMP ("ra2ab\$Scene-" + (Get-Date -Format 'yyyyMMdd-HHmmss')) }
New-Item -ItemType Directory -Force $Root | Out-Null
$metrics = @('fps', 'p95', 'low1', 'logic', 'rss', 'in_avg', 'game_avg', 'present_avg')
$perSide = @{ $LabelA = @(); $LabelB = @() }
for ($pair = 1; $pair -le $Pairs; $pair++) {
    $order = if ($pair % 2 -eq 1) { @($LabelA, $LabelB) } else { @($LabelB, $LabelA) }
    foreach ($side in $order) {
        $apk = if ($side -eq $LabelA) { $ApkA } else { $ApkB }
        $out = Join-Path $Root ("pair$pair-$side")
        & (Join-Path $bench 'run.ps1') -Scene $Scene -Game $Game -Seconds $Seconds -Install -Apk $apk -Tag "ab$pair-$side" -OutDir $out | Out-Null
        $summary = Get-Content (Join-Path $out 'summary.json') -Raw | ConvertFrom-Json
        $row = [ordered]@{ pair = $pair; side = $side }
        foreach ($m in $metrics) { $row[$m] = if ($summary.summary.$m) { $summary.summary.$m.median } else { $null } }
        $perSide[$side] += [pscustomobject]$row
    }
}
function Median($values) { if (-not $values) { return $null }; ($values | Sort-Object)[[int]($values.Count / 2)] }
$table = @{}
foreach ($side in @($LabelA, $LabelB)) {
    $table[$side] = [ordered]@{}
    foreach ($m in $metrics) { $table[$side][$m] = Median @($perSide[$side] | ForEach-Object { $_.$m }) }
}
Write-Output ("scene {0}, {1} pairs, medians" -f $Scene, $Pairs)
$line = "{0,-10}" -f 'metric'
foreach ($side in @($LabelA, $LabelB)) { $line += "{0,10}" -f $side }
$line += "{0,10}" -f 'B-A %'
Write-Output $line
foreach ($m in $metrics) {
    $a = $table[$LabelA][$m]; $b = $table[$LabelB][$m]
    $line = "{0,-10}" -f $m
    $line += "{0,10}" -f ($(if ($null -ne $a) { [math]::Round($a, 1) } else { '-' }))
    $line += "{0,10}" -f ($(if ($null -ne $b) { [math]::Round($b, 1) } else { '-' }))
    $line += "{0,10}" -f ($(if ($null -ne $a -and $null -ne $b -and $a -ne 0) { [math]::Round(($b - $a) * 100 / $a, 1) } else { '-' }))
    Write-Output $line
}
@{ scene = $Scene; pairs = $Pairs; labels = @($LabelA, $LabelB); apk_a = $ApkA; apk_b = $ApkB
   medians = $table; runs = $perSide } | ConvertTo-Json -Depth 8 |
    Set-Content (Join-Path $Root 'ab.json')
Write-Output "receipts: $Root"
