param(
    [string]$ConfigDir = "x:\Files\Works\Input\configs",
    [string]$ReportPath = "x:\Files\Works\Input\reports\validation-report.json"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

function Add-Error {
    param([System.Collections.Generic.List[string]]$Errors, [string]$Message)
    $Errors.Add($Message) | Out-Null
}

function Read-JsonFile {
    param([string]$Path)
    if (-not (Test-Path $Path)) {
        throw "Missing file: $Path"
    }
    return (Get-Content -Raw -Path $Path -Encoding UTF8 | ConvertFrom-Json)
}

$errors = New-Object System.Collections.Generic.List[string]
$warnings = New-Object System.Collections.Generic.List[string]

try {
    $master = Read-JsonFile (Join-Path $ConfigDir "yunmu_master_layout.json")
    $map = Read-JsonFile (Join-Path $ConfigDir "shengmu_valid_yunmu_map.json")
    $rules = Read-JsonFile (Join-Path $ConfigDir "layout_generation_rules.json")
    $override = Read-JsonFile (Join-Path $ConfigDir "manual_layout_override.json")
    $norm = Read-JsonFile (Join-Path $ConfigDir "normalization_rules.json")
} catch {
    Write-Error $_
    exit 1
}

$requiredTop = @("schemaVersion", "configVersion", "updatedAt", "author")
foreach ($cfg in @($master, $map, $rules, $override, $norm)) {
    foreach ($k in $requiredTop) {
        if (-not $cfg.PSObject.Properties.Name.Contains($k)) {
            Add-Error $errors "Missing top-level field '$k'"
        }
    }
}

$slots = @($master.masterLayout.slots)
if ($slots.Count -eq 0) {
    Add-Error $errors "masterLayout.slots is empty"
}

$slotIdSet = @{}
$yunmuSet = @{}
$slotByYunmu = @{}
$rowSlots = @{}

foreach ($s in $slots) {
    if ($slotIdSet.ContainsKey($s.slotId)) {
        Add-Error $errors "Duplicate slotId: $($s.slotId)"
    } else {
        $slotIdSet[$s.slotId] = $true
    }

    if ($yunmuSet.ContainsKey($s.yunmuId)) {
        Add-Error $errors "Duplicate yunmu in master layout: $($s.yunmuId)"
    } else {
        $yunmuSet[$s.yunmuId] = $true
        $slotByYunmu[$s.yunmuId] = $s
    }

    $rk = [string]$s.rowIndex
    if (-not $rowSlots.ContainsKey($rk)) { $rowSlots[$rk] = @() }
    $rowSlots[$rk] += $s
}

$maxStretch = [double]$rules.generation.maxStretchRatio
$maxDist = [int]$rules.generation.maxManhattanDistance
$disallowCrossGroup = [bool]$rules.generation.disallowCrossGroupMove
$locked = @{}
foreach ($y in @($rules.generation.longKeyRules.lockedYunmuIds)) { $locked[$y] = $true }

$generated = @{}
$movementCount = 0
$maxObservedDist = 0

foreach ($entry in @($map.shengmuMap)) {
    $sid = [string]$entry.shengmuId
    $valid = @($entry.validYunmuIds)
    if ($valid.Count -eq 0) { Add-Error $errors "shengmu '$sid' has empty validYunmuIds"; continue }

    $seen = @{}
    foreach ($y in $valid) {
        if ($seen.ContainsKey($y)) { Add-Error $errors "shengmu '$sid' has duplicate yunmu '$y'" }
        $seen[$y] = $true
        if (-not $yunmuSet.ContainsKey($y)) {
            Add-Error $errors "shengmu '$sid' references unknown yunmu '$y'"
        }
    }

    $keys = @()
    foreach ($rowKey in ($rowSlots.Keys | Sort-Object {[int]$_})) {
        $row = @($rowSlots[$rowKey] | Sort-Object columnIndex)
        $eligible = @($row | Where-Object { $seen.ContainsKey($_.yunmuId) })
        if ($eligible.Count -eq 0) { continue }

        # compact with at-most-1-cell shift to the left
        $occupied = @{}
        $placed = @()
        foreach ($k in $eligible) {
            $orig = [int]$k.columnIndex
            $target = $orig
            foreach ($cand in @(($orig - 1), $orig, ($orig + 1))) {
                if ($cand -lt 1) { continue }
                if (-not $occupied.ContainsKey([string]$cand)) { $target = $cand; break }
            }
            $occupied[[string]$target] = $true

            $dist = [Math]::Abs($target - $orig)
            if ($dist -gt $maxDist) {
                Add-Error $errors "shengmu '$sid' yunmu '$($k.yunmuId)' moved too far: dist=$dist"
            }
            if ($dist -gt $maxObservedDist) { $maxObservedDist = $dist }
            if ($dist -gt 0) { $movementCount++ }

            if ($disallowCrossGroup -and $k.groupId -ne $slotByYunmu[$k.yunmuId].groupId) {
                Add-Error $errors "shengmu '$sid' yunmu '$($k.yunmuId)' crossed group"
            }

            if ($locked.ContainsKey($k.yunmuId) -and $dist -gt 1) {
                Add-Error $errors "locked long key '$($k.yunmuId)' moved too far for '$sid'"
            }

            $placed += [pscustomobject]@{
                yunmuId = $k.yunmuId
                rowIndex = [int]$rowKey
                sourceCol = $orig
                targetCol = $target
                groupId = $k.groupId
                baseWidthWeight = [double]$k.baseWidthWeight
            }
        }

        $rowOriginalWidth = ($row | Measure-Object -Property baseWidthWeight -Sum).Sum
        $rowUsedWidth = ($placed | Measure-Object -Property baseWidthWeight -Sum).Sum
        $stretchFactor = if ($rowUsedWidth -gt 0) { [double]$rowOriginalWidth / [double]$rowUsedWidth } else { 1.0 }

        foreach ($p in $placed) {
            $proposed = [double]$p.baseWidthWeight * $stretchFactor
            $cap = [double]$p.baseWidthWeight * $maxStretch
            if ($proposed -gt $cap) {
                $warnings.Add("Width capped for '$sid/$($p.yunmuId)': proposed=$proposed cap=$cap") | Out-Null
                $p | Add-Member -NotePropertyName finalWidthWeight -NotePropertyValue $cap
            } else {
                $p | Add-Member -NotePropertyName finalWidthWeight -NotePropertyValue $proposed
            }

            if ([double]$p.finalWidthWeight -gt $cap + 0.0001) {
                Add-Error $errors "Width exceeds cap for '$sid/$($p.yunmuId)'"
            }

            $keys += $p
        }
    }

    $generated[$sid] = $keys
}

# normalization sanity
$umlaut = [string]([char]0x00FC)
$displayToInternalProps = @($norm.normalization.displayToInternal.PSObject.Properties.Name)
if (-not ($displayToInternalProps -contains $umlaut)) {
    Add-Error $errors "normalization.displayToInternal missing ü mapping"
}

$report = [pscustomobject]@{
    timestamp = (Get-Date).ToString("o")
    passed = ($errors.Count -eq 0)
    errorCount = $errors.Count
    warningCount = $warnings.Count
    stats = [pscustomobject]@{
        shengmuCount = @($map.shengmuMap).Count
        masterYunmuCount = $yunmuSet.Keys.Count
        movementCount = $movementCount
        maxObservedDistance = $maxObservedDist
    }
    errors = $errors
    warnings = $warnings
}

$report | ConvertTo-Json -Depth 10 | Set-Content -Path $ReportPath -Encoding UTF8

if ($errors.Count -gt 0) {
    Write-Host "Validation failed. See report: $ReportPath"
    exit 2
}

Write-Host "Validation passed. Report: $ReportPath"
exit 0
