param(
    [string]$BundlePath = "x:\Files\Works\Input\generated\runtime_bundle.json",
    [string]$OutReport = "x:\Files\Works\Input\reports\smoke-test-report.json"
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

function Add-Error {
    param([System.Collections.Generic.List[string]]$Errors, [string]$Message)
    $Errors.Add($Message) | Out-Null
}

function Add-Warn {
    param([System.Collections.Generic.List[string]]$Warnings, [string]$Message)
    $Warnings.Add($Message) | Out-Null
}

if (-not (Test-Path $BundlePath)) {
    Write-Error "Missing runtime bundle: $BundlePath"
    exit 1
}

$bundle = Get-Content -Raw -Path $BundlePath -Encoding UTF8 | ConvertFrom-Json
$errors = New-Object System.Collections.Generic.List[string]
$warnings = New-Object System.Collections.Generic.List[string]

if (-not $bundle.layouts -or @($bundle.layouts).Count -eq 0) {
    Add-Error $errors "runtime bundle has no layouts"
}

# Build lookup: shengmu -> set(yunmu)
$layoutLookup = @{}
foreach ($l in @($bundle.layouts)) {
    $sid = [string]$l.shengmuId
    $set = @{}
    foreach ($k in @($l.keys)) {
        $set[[string]$k.yunmuId] = $true

        if ([double]$k.width -le 0) {
            Add-Error $errors "Invalid width <= 0 for $sid/$($k.yunmuId)"
        }
    }
    $layoutLookup[$sid] = $set
}

# Check normalization map contains no v
$displayToInternal = $bundle.normalization.displayToInternal.PSObject.Properties
$internalToQuery = $bundle.normalization.internalToQuery.PSObject.Properties
foreach ($p in $displayToInternal) {
    if ([string]$p.Name -eq "v" -or [string]$p.Value -eq "v") {
        Add-Error $errors "displayToInternal still contains v mapping"
    }
}
foreach ($p in $internalToQuery) {
    if ([string]$p.Name -eq "v" -or [string]$p.Value -eq "v") {
        Add-Error $errors "internalToQuery still contains v mapping"
    }
}

# Smoke cases for major families
$umlaut = [string]([char]0x00FC)
$umlautE = "$umlaut" + "e"

$cases = @(
    @{ shengmu = "b"; yunmu = "ao"; expectedQueryYunmu = "ao" },
    @{ shengmu = "zh"; yunmu = "uang"; expectedQueryYunmu = "uang" },
    @{ shengmu = "j"; yunmu = $umlaut; expectedQueryYunmu = "u" },
    @{ shengmu = "x"; yunmu = $umlautE; expectedQueryYunmu = $umlautE },
    @{ shengmu = "y"; yunmu = $umlaut; expectedQueryYunmu = "u" },
    @{ shengmu = "w"; yunmu = "uo"; expectedQueryYunmu = "uo" }
)

$caseResults = @()
foreach ($c in $cases) {
    $sid = [string]$c.shengmu
    $yunmu = [string]$c.yunmu

    $exists = $layoutLookup.ContainsKey($sid) -and $layoutLookup[$sid].ContainsKey($yunmu)
    if (-not $exists) {
        Add-Error $errors "Missing key in layout for $sid/$yunmu"
    }

    $queryYunmu = $yunmu
    foreach ($r in @($bundle.normalization.initialSpecificRules)) {
        if ([string]$r.shengmuId -eq $sid -and [string]$r.fromYunmuId -eq $yunmu) {
            $queryYunmu = [string]$r.toQueryYunmuId
        }
    }

    if ($queryYunmu -ne [string]$c.expectedQueryYunmu) {
        Add-Error $errors "Query yunmu mismatch for $sid/$yunmu, expected $($c.expectedQueryYunmu), got $queryYunmu"
    }

    $caseResults += [pscustomobject]@{
        shengmu = $sid
        yunmu = $yunmu
        existsInLayout = $exists
        queryYunmu = $queryYunmu
        expectedQueryYunmu = [string]$c.expectedQueryYunmu
        passed = ($exists -and $queryYunmu -eq [string]$c.expectedQueryYunmu)
    }
}

if (@($bundle.layouts).Count -ne 23) {
    Add-Warn $warnings "Expected 23 shengmu layouts, got $(@($bundle.layouts).Count)"
}

$report = [pscustomobject]@{
    timestamp = (Get-Date).ToString("o")
    passed = ($errors.Count -eq 0)
    errorCount = $errors.Count
    warningCount = $warnings.Count
    stats = [pscustomobject]@{
        layoutCount = @($bundle.layouts).Count
        caseCount = $cases.Count
        casePassed = @($caseResults | Where-Object { $_.passed }).Count
    }
    errors = $errors
    warnings = $warnings
    caseResults = $caseResults
}

$report | ConvertTo-Json -Depth 10 | Set-Content -Path $OutReport -Encoding UTF8

if ($errors.Count -gt 0) {
    Write-Host "Smoke test failed. Report: $OutReport"
    exit 2
}

Write-Host "Smoke test passed. Report: $OutReport"
exit 0
