param(
    [string]$ConfigDir = "x:\Files\Works\Input\configs",
    [string]$OutLayout = "x:\Files\Works\Input\generated\shengmu_layouts.json",
    [string]$OutMovement = "x:\Files\Works\Input\reports\movement-report.json"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

function Read-JsonFile {
    param([string]$Path)
    if (-not (Test-Path $Path)) { throw "Missing file: $Path" }
    return (Get-Content -Raw -Path $Path -Encoding UTF8 | ConvertFrom-Json)
}

$master = Read-JsonFile (Join-Path $ConfigDir "yunmu_master_layout.json")
$map = Read-JsonFile (Join-Path $ConfigDir "shengmu_valid_yunmu_map.json")
$rules = Read-JsonFile (Join-Path $ConfigDir "layout_generation_rules.json")
$override = Read-JsonFile (Join-Path $ConfigDir "manual_layout_override.json")

$slots = @($master.masterLayout.slots)
$rowSlots = @{}
$slotByYunmu = @{}

foreach ($s in $slots) {
    $rowKey = [string]$s.rowIndex
    if (-not $rowSlots.ContainsKey($rowKey)) { $rowSlots[$rowKey] = @() }
    $rowSlots[$rowKey] += $s
    $slotByYunmu[[string]$s.yunmuId] = $s
}

$maxStretch = [double]$rules.generation.maxStretchRatio
$mode = [string]$rules.generation.mode
$hiddenStandaloneDisplayYunmu = @("i", "u", "v")
$locked = @{}
foreach ($y in @($rules.generation.longKeyRules.lockedYunmuIds)) { $locked[[string]$y] = $true }

# Build override index
$slotOverrideIndex = @{}
$widthOverrideIndex = @{}
$pinnedIndex = @{}
foreach ($ov in @($override.overrides)) {
    $scope = [string]$ov.targetScope
    $sid = if ($scope -eq "shengmu_specific") { [string]$ov.targetShengmuId } else { "*" }
    $k = "$scope|$sid"

    if (-not $slotOverrideIndex.ContainsKey($k)) { $slotOverrideIndex[$k] = @{} }
    if (-not $widthOverrideIndex.ContainsKey($k)) { $widthOverrideIndex[$k] = @{} }
    if (-not $pinnedIndex.ContainsKey($k)) { $pinnedIndex[$k] = @{} }

    foreach ($so in @($ov.slotOverrides)) {
        $slotOverrideIndex[$k][[string]$so.yunmuId] = [string]$so.slotId
    }
    foreach ($wo in @($ov.widthOverrides)) {
        $widthOverrideIndex[$k][[string]$wo.yunmuId] = [double]$wo.widthWeight
    }
    foreach ($py in @($ov.pinnedYunmuIds)) {
        $pinnedIndex[$k][[string]$py] = $true
    }
}

function Get-OverrideKeyOrder {
    param([string]$ShengmuId)
    return @("shengmu_specific|$ShengmuId", "global_template|*")
}

function Find-SlotById {
    param([array]$AllSlots, [string]$SlotId)
    foreach ($s in $AllSlots) {
        if ([string]$s.slotId -eq $SlotId) { return $s }
    }
    return $null
}

function Convert-ToDisplayYunmu {
    param(
        [string]$ShengmuId,
        [string]$YunmuId
    )
    $u_uml   = [string][char]0x00FC
    $sidNorm = [string]$ShengmuId
    $yunmuNorm = ([string]$YunmuId).Normalize([Text.NormalizationForm]::FormC)
    if (($sidNorm -eq "y") -or ($sidNorm -eq "j") -or ($sidNorm -eq "q") -or ($sidNorm -eq "x")) {
        if ($yunmuNorm -eq $u_uml)              { return "u" }
        if ($yunmuNorm -eq ($u_uml + "e"))      { return "ue" }
        if ($yunmuNorm -eq ($u_uml + "an"))     { return "uan" }
        if ($yunmuNorm -eq ($u_uml + "n"))      { return "un" }
    }
    return $yunmuNorm
}

$allLayouts = @()
$movementEntries = @()

foreach ($entry in @($map.shengmuMap)) {
    $sid = [string]$entry.shengmuId
    $valid = @($entry.validYunmuIds)
    if ($sid -in @("d", "t", "n", "l") -and -not ($valid -contains "ian")) {
        # Keep this in generation too, so regenerated layouts never drop dian/tian/nian/lian.
        $valid += "ian"
    }
    $validSet = @{}
    foreach ($y in $valid) { $validSet[[string]$y] = $true }

    $keys = @()

    foreach ($rk in ($rowSlots.Keys | Sort-Object {[int]$_})) {
        $row = @($rowSlots[$rk] | Sort-Object columnIndex)
        $eligible = @($row | Where-Object { $validSet.ContainsKey([string]$_.yunmuId) })
        if ($eligible.Count -eq 0) { continue }

        $occupied = @{}
        $placed = @()

        foreach ($k in $eligible) {
            $orig = [int]$k.columnIndex
            $yunmu = [string]$k.yunmuId
            $target = $orig

            if ($mode -eq "compact") {
                $isPinned = $false
                foreach ($ok in (Get-OverrideKeyOrder -ShengmuId $sid)) {
                    if ($pinnedIndex.ContainsKey($ok) -and $pinnedIndex[$ok].ContainsKey($yunmu)) {
                        $isPinned = $true
                        break
                    }
                }

                if (-not $isPinned) {
                    foreach ($cand in @(($orig - 1), $orig, ($orig + 1))) {
                        if ($cand -lt 1) { continue }
                        if (-not $occupied.ContainsKey([string]$cand)) {
                            $target = $cand
                            break
                        }
                    }
                }
            }

            $occupied[[string]$target] = $true

            $placed += [pscustomobject]@{
                shengmuId = $sid
                yunmuId = $yunmu
                rowIndex = [int]$rk
                sourceCol = $orig
                targetCol = $target
                groupId = [string]$k.groupId
                slotId = [string]$k.slotId
                baseWidthWeight = [double]$k.baseWidthWeight
            }
        }

        $rowOriginalWidth = ($row | Measure-Object -Property baseWidthWeight -Sum).Sum
        $rowUsedWidth = ($placed | Measure-Object -Property baseWidthWeight -Sum).Sum
        $stretch = if ($rowUsedWidth -gt 0) { [double]$rowOriginalWidth / [double]$rowUsedWidth } else { 1.0 }

        foreach ($p in $placed) {
            $displayYunmu = Convert-ToDisplayYunmu -ShengmuId $sid -YunmuId $p.yunmuId
            if ($hiddenStandaloneDisplayYunmu -contains $displayYunmu) {
                continue
            }
            $finalWidth = [double]$p.baseWidthWeight * $stretch
            $cap = [double]$p.baseWidthWeight * $maxStretch
            if ($finalWidth -gt $cap) { $finalWidth = $cap }

            # apply manual overrides (slot and width)
            foreach ($ok in (Get-OverrideKeyOrder -ShengmuId $sid)) {
                if ($slotOverrideIndex.ContainsKey($ok) -and $slotOverrideIndex[$ok].ContainsKey($p.yunmuId)) {
                    $forcedSlotId = $slotOverrideIndex[$ok][$p.yunmuId]
                    $forcedSlot = Find-SlotById -AllSlots $slots -SlotId $forcedSlotId
                    if ($null -ne $forcedSlot) {
                        $p.targetCol = [int]$forcedSlot.columnIndex
                        $p.rowIndex = [int]$forcedSlot.rowIndex
                        $p.groupId = [string]$forcedSlot.groupId
                    }
                }
                if ($widthOverrideIndex.ContainsKey($ok) -and $widthOverrideIndex[$ok].ContainsKey($p.yunmuId)) {
                    $forcedWidth = [double]$widthOverrideIndex[$ok][$p.yunmuId]
                    $forcedCap = [double]$p.baseWidthWeight * $maxStretch
                    if ($forcedWidth -gt $forcedCap) { $forcedWidth = $forcedCap }
                    $finalWidth = $forcedWidth
                }
            }

            $p | Add-Member -NotePropertyName finalWidthWeight -NotePropertyValue $finalWidth

            $src = $slotByYunmu[$p.yunmuId]
            $dist = [Math]::Abs([int]$p.rowIndex - [int]$src.rowIndex) + [Math]::Abs([int]$p.targetCol - [int]$src.columnIndex)

            $movementEntries += [pscustomobject]@{
                shengmuId = $sid
                yunmuId = $p.yunmuId
                sourceSlotId = [string]$src.slotId
                sourceRow = [int]$src.rowIndex
                sourceCol = [int]$src.columnIndex
                targetRow = [int]$p.rowIndex
                targetCol = [int]$p.targetCol
                manhattanDistance = $dist
                finalWidthWeight = [double]$p.finalWidthWeight
            }

            $keys += [pscustomobject]@{
                yunmuId = $displayYunmu
                rowIndex = [int]$p.rowIndex
                columnIndex = [int]$p.targetCol
                groupId = [string]$p.groupId
                baseSlotId = [string]$p.slotId
                widthWeight = [double]$p.finalWidthWeight
            }
        }
    }

    $allLayouts += [pscustomobject]@{
        shengmuId = $sid
        layoutId = "generated_$sid"
        keys = @($keys | Sort-Object rowIndex, columnIndex, yunmuId)
    }
}

$layoutOut = [pscustomobject]@{
    schemaVersion = "1.0.0"
    configVersion = [string]$master.configVersion
    generatedAt = (Get-Date).ToString("o")
    sourceLayoutId = [string]$master.masterLayout.layoutId
    generationMode = $mode
    shengmuLayouts = $allLayouts
}

$movementOut = [pscustomobject]@{
    schemaVersion = "1.0.0"
    configVersion = [string]$master.configVersion
    generatedAt = (Get-Date).ToString("o")
    stats = [pscustomobject]@{
        totalEntries = $movementEntries.Count
        movedEntries = @($movementEntries | Where-Object { $_.manhattanDistance -gt 0 }).Count
        maxDistance = if ($movementEntries.Count -gt 0) { ($movementEntries | Measure-Object -Property manhattanDistance -Maximum).Maximum } else { 0 }
    }
    entries = @($movementEntries | Sort-Object shengmuId, yunmuId)
}

$layoutOut | ConvertTo-Json -Depth 12 | Set-Content -Path $OutLayout -Encoding UTF8
$movementOut | ConvertTo-Json -Depth 12 | Set-Content -Path $OutMovement -Encoding UTF8

Write-Host "Generated layouts: $OutLayout"
Write-Host "Generated movement report: $OutMovement"
