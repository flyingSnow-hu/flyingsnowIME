param(
    [string]$ConfigDir = "x:\Files\Works\Input\configs",
    [string]$GeneratedDir = "x:\Files\Works\Input\generated",
    [string]$OutBundle = "x:\Files\Works\Input\generated\runtime_bundle.json",
    [string]$OutReport = "x:\Files\Works\Input\reports\runtime-bundle-report.json",
    [string]$AssetBundlePath = "x:\Files\Works\Input\app\src\main\assets\runtime_bundle.json"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

function Read-JsonFile {
    param([string]$Path)
    if (-not (Test-Path $Path)) { throw "Missing file: $Path" }
    return (Get-Content -Raw -Path $Path -Encoding UTF8 | ConvertFrom-Json)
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

$master = Read-JsonFile (Join-Path $ConfigDir "yunmu_master_layout.json")
$map = Read-JsonFile (Join-Path $ConfigDir "shengmu_valid_yunmu_map.json")
$rules = Read-JsonFile (Join-Path $ConfigDir "layout_generation_rules.json")
$override = Read-JsonFile (Join-Path $ConfigDir "manual_layout_override.json")
$norm = Read-JsonFile (Join-Path $ConfigDir "normalization_rules.json")
$layouts = Read-JsonFile (Join-Path $GeneratedDir "shengmu_layouts.json")

$slotIndex = @{}
foreach ($s in @($master.masterLayout.slots)) {
    $slotIndex[[string]$s.yunmuId] = [pscustomobject]@{
        slotId = [string]$s.slotId
        rowIndex = [int]$s.rowIndex
        columnIndex = [int]$s.columnIndex
        groupId = [string]$s.groupId
        baseWidthWeight = [double]$s.baseWidthWeight
        movable = [bool]$s.movable
    }
}

$shengmuIndex = @{}
foreach ($entry in @($map.shengmuMap)) {
    $shengmuIndex[[string]$entry.shengmuId] = @($entry.validYunmuIds)
}

$runtimeLayouts = @()
foreach ($l in @($layouts.shengmuLayouts)) {
    $sid = [string]$l.shengmuId
    $keys = @()
    foreach ($k in @($l.keys)) {
        $displayYunmu = Convert-ToDisplayYunmu -ShengmuId $sid -YunmuId ([string]$k.yunmuId)
        $keys += [pscustomobject]@{
            yunmuId = $displayYunmu
            row = [int]$k.rowIndex
            col = [int]$k.columnIndex
            group = [string]$k.groupId
            width = [double]$k.widthWeight
            baseSlotId = [string]$k.baseSlotId
        }
    }

    $runtimeLayouts += [pscustomobject]@{
        shengmuId = $sid
        validYunmuIds = if ($shengmuIndex.ContainsKey($sid)) {
            @($shengmuIndex[$sid] | ForEach-Object { Convert-ToDisplayYunmu -ShengmuId $sid -YunmuId ([string]$_) } | Select-Object -Unique)
        } else { @() }
        keys = @($keys | Sort-Object row, col, yunmuId)
    }
}

$bundle = [pscustomobject]@{
    schemaVersion = "1.0.0"
    runtimeVersion = [string]$master.configVersion
    generatedAt = (Get-Date).ToString("o")
    source = [pscustomobject]@{
        masterLayoutId = [string]$master.masterLayout.layoutId
        generationMode = [string]$rules.generation.mode
        maxStretchRatio = [double]$rules.generation.maxStretchRatio
        maxManhattanDistance = [int]$rules.generation.maxManhattanDistance
    }
    normalization = $norm.normalization
    indexes = [pscustomobject]@{
        yunmuSlotIndex = $slotIndex
    }
    layouts = @($runtimeLayouts | Sort-Object shengmuId)
    overridesApplied = [pscustomobject]@{
        overrideCount = @($override.overrides).Count
    }
}

$layoutCount = @($bundle.layouts).Count
$keyCount = 0
$maxWidth = 0.0
foreach ($l in @($bundle.layouts)) {
    $keyCount += @($l.keys).Count
    foreach ($k in @($l.keys)) {
        if ([double]$k.width -gt $maxWidth) { $maxWidth = [double]$k.width }
    }
}

$report = [pscustomobject]@{
    timestamp = (Get-Date).ToString("o")
    passed = $true
    stats = [pscustomobject]@{
        layoutCount = $layoutCount
        keyCount = $keyCount
        maxObservedWidth = $maxWidth
        overrideCount = @($override.overrides).Count
    }
    outputs = [pscustomobject]@{
        runtimeBundle = $OutBundle
        report = $OutReport
    }
}

$bundle | ConvertTo-Json -Depth 12 | Set-Content -Path $OutBundle -Encoding UTF8
$report | ConvertTo-Json -Depth 10 | Set-Content -Path $OutReport -Encoding UTF8

$assetDir = Split-Path -Parent $AssetBundlePath
if (-not (Test-Path $assetDir)) {
    New-Item -ItemType Directory -Path $assetDir -Force | Out-Null
}
Copy-Item -Path $OutBundle -Destination $AssetBundlePath -Force

Write-Host "Runtime bundle generated: $OutBundle"
Write-Host "Runtime report generated: $OutReport"
Write-Host "Runtime bundle synced to assets: $AssetBundlePath"
