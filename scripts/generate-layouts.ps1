param(
    [string]$ConfigDir = "x:\Files\Works\Input\configs",
    [string]$OutLayout = "x:\Files\Works\Input\generated\shengmu_layouts.json",
    [string]$OutMovement = "x:\Files\Works\Input\reports\movement-report.json",
    [string]$DesignPath = "x:\Files\Works\Input\reports\yunmu_30key_design.txt"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

function Read-JsonFile {
    param([string]$Path)
    if (-not (Test-Path $Path)) { throw "Missing file: $Path" }
    return (Get-Content -Raw -Path $Path -Encoding UTF8 | ConvertFrom-Json)
}

function Get-YunmuGroupId {
    param([string]$YunmuId)
    $y = ([string]$YunmuId).Normalize([Text.NormalizationForm]::FormC)
    if ($y.StartsWith([string][char]0x00FC)) { return [string][char]0x00FC }
    if ([string]::IsNullOrEmpty($y)) { return "a" }
    return $y.Substring(0, 1)
}

function Read-DesignSlots {
    param(
        [string]$Path,
        [array]$FallbackSlots
    )

    if (-not (Test-Path $Path)) {
        return @($FallbackSlots)
    }

    $regex = '^R(\d+)C(\d+):\s*(.+)$'
    $lines = Get-Content -Path $Path -Encoding UTF8
    $designSlots = @()
    $seenYunmu = @{}

    $minRow = 1
    $maxRow = 4
    $minCol = 1
    $maxCol = 8

    foreach ($line in $lines) {
        $m = [regex]::Match($line, $regex)
        if (-not $m.Success) { continue }

        $r = [int]$m.Groups[1].Value
        $c = [int]$m.Groups[2].Value
        if ($r -lt $minRow -or $r -gt $maxRow -or $c -lt $minCol -or $c -gt $maxCol) { continue }
        $raw = [string]$m.Groups[3].Value
        $parts = @($raw -split '\|')
        $partIndex = 0

        foreach ($p in $parts) {
            $partIndex += 1
            $y = ([string]$p).Trim().Normalize([Text.NormalizationForm]::FormC)
            if ([string]::IsNullOrWhiteSpace($y)) { continue }
            if ($y -eq "BACKSPACE") { continue }
            if ($seenYunmu.ContainsKey($y)) { continue }

            $seenYunmu[$y] = $true
            $designSlots += [pscustomobject]@{
                slotId = "D_R${r}C${c}_$partIndex"
                rowIndex = $r
                columnIndex = $c
                groupId = (Get-YunmuGroupId -YunmuId $y)
                yunmuId = $y
                baseWidthWeight = 1.0
                movable = $true
            }
        }
    }

    # Keep compatibility: if template missed some yunmu, fall back to master slots for those ids.
    foreach ($s in @($FallbackSlots)) {
        $y = ([string]$s.yunmuId).Normalize([Text.NormalizationForm]::FormC)
        $r = [int]$s.rowIndex
        $c = [int]$s.columnIndex
        if ($r -lt $minRow -or $r -gt $maxRow -or $c -lt $minCol -or $c -gt $maxCol) { continue }
        if (-not $seenYunmu.ContainsKey($y)) {
            $designSlots += $s
            $seenYunmu[$y] = $true
        }
    }

    if ($designSlots.Count -eq 0) {
        return @($FallbackSlots)
    }
    return @($designSlots)
}

function Read-DesignBackspaceSlot {
    param([string]$Path)

    if (-not (Test-Path $Path)) { return $null }

    $regex = '^R(\d+)C(\d+):\s*(.+)$'
    $lines = Get-Content -Path $Path -Encoding UTF8
    foreach ($line in $lines) {
        $m = [regex]::Match($line, $regex)
        if (-not $m.Success) { continue }
        $raw = [string]$m.Groups[3].Value
        $parts = @($raw -split '\|')
        foreach ($p in $parts) {
            $token = ([string]$p).Trim().Normalize([Text.NormalizationForm]::FormC)
            if ($token -eq "BACKSPACE") {
                return [pscustomobject]@{
                    rowIndex = [int]$m.Groups[1].Value
                    columnIndex = [int]$m.Groups[2].Value
                    widthWeight = 1.0
                }
            }
        }
    }
    return $null
}

$master = Read-JsonFile (Join-Path $ConfigDir "yunmu_master_layout.json")
$map = Read-JsonFile (Join-Path $ConfigDir "shengmu_valid_yunmu_map.json")
$rules = Read-JsonFile (Join-Path $ConfigDir "layout_generation_rules.json")
$override = Read-JsonFile (Join-Path $ConfigDir "manual_layout_override.json")

$slots = Read-DesignSlots -Path $DesignPath -FallbackSlots @($master.masterLayout.slots)
$backspaceSlot = Read-DesignBackspaceSlot -Path $DesignPath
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

        $placed = @()

        # Keep designed positions; if a yunmu in this row is missing, neighbors will absorb width later.
        foreach ($k in $eligible) {
            $orig = [int]$k.columnIndex
            $yunmu = [string]$k.yunmuId
            $target = $orig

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

        $bonusByYunmu = @{}
        foreach ($p in $placed) {
            $bonusByYunmu[[string]$p.yunmuId] = 0.0
        }

        # Redistribute missing key columns by contiguous blocks:
        # if a column already has any placed key, it is considered occupied.
        $occupiedCols = @{}
        foreach ($p in $placed) {
            $occupiedCols[[int]$p.targetCol] = $true
        }

        $missingByCol = @{}
        foreach ($s in $row) {
            $col = [int]$s.columnIndex
            if ($occupiedCols.ContainsKey($col)) { continue }

            $w = [double]$s.baseWidthWeight
            if (-not $missingByCol.ContainsKey($col)) {
                $missingByCol[$col] = $w
            }
            elseif ($w -gt [double]$missingByCol[$col]) {
                # Multiple yunmu may share one physical key column; keep one column width.
                $missingByCol[$col] = $w
            }
        }

        $missing = @(
            $missingByCol.GetEnumerator() |
            Sort-Object Name |
            ForEach-Object {
                [pscustomobject]@{
                    columnIndex = [int]$_.Name
                    baseWidthWeight = [double]$_.Value
                }
            }
        )

        # Each contiguous missing-column block is split to nearest left/right keys as a whole.
        $blocks = @()
        $current = $null
        foreach ($m in $missing) {
            $col = [int]$m.columnIndex
            $w = [double]$m.baseWidthWeight
            if ($null -eq $current) {
                $current = [pscustomobject]@{
                    startCol = $col
                    endCol = $col
                    totalWidth = $w
                }
                continue
            }

            if ($col -eq ([int]$current.endCol + 1)) {
                $current.endCol = $col
                $current.totalWidth = [double]$current.totalWidth + $w
            }
            else {
                $blocks += $current
                $current = [pscustomobject]@{
                    startCol = $col
                    endCol = $col
                    totalWidth = $w
                }
            }
        }
        if ($null -ne $current) { $blocks += $current }

        foreach ($blk in $blocks) {
            $left = @(
                $placed |
                Where-Object { [int]$_.targetCol -lt [int]$blk.startCol } |
                Sort-Object targetCol -Descending
            ) | Select-Object -First 1

            $right = @(
                $placed |
                Where-Object { [int]$_.targetCol -gt [int]$blk.endCol } |
                Sort-Object targetCol
            ) | Select-Object -First 1

            $bw = [double]$blk.totalWidth
            if ($null -ne $left -and $null -ne $right) {
                $bonusByYunmu[[string]$left.yunmuId] += ($bw / 2.0)
                $bonusByYunmu[[string]$right.yunmuId] += ($bw / 2.0)
            }
            elseif ($null -ne $left) {
                $bonusByYunmu[[string]$left.yunmuId] += $bw
            }
            elseif ($null -ne $right) {
                $bonusByYunmu[[string]$right.yunmuId] += $bw
            }
        }

        foreach ($p in $placed) {
            $displayYunmu = Convert-ToDisplayYunmu -ShengmuId $sid -YunmuId $p.yunmuId
            $finalWidth = [double]$p.baseWidthWeight + [double]$bonusByYunmu[[string]$p.yunmuId]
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
        keys = @(
            @($keys)
            $(if ($null -ne $backspaceSlot) {
                [pscustomobject]@{
                    yunmuId = "__delete__"
                    rowIndex = [int]$backspaceSlot.rowIndex
                    columnIndex = [int]$backspaceSlot.columnIndex
                    groupId = "system"
                    baseSlotId = "BACKSPACE"
                    widthWeight = 1.5
                }
            })
        ) | Sort-Object rowIndex, columnIndex, yunmuId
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
