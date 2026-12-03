param(
    [string]$Revision = "develop",
    [int]$PerCategory = 100,
    [string]$OutputPath = "out/catalog-crawl/techapi-products-snapshot.json"
)

$ErrorActionPreference = "Stop"
. (Join-Path $PSScriptRoot 'techapi-source-identity.ps1')
$repository = "GetTechAPI/TechAPI"
$sourceKey = "TECHAPI_CC_BY_SA_V1"
$apiHeaders = @{
    "Accept" = "application/vnd.github+json"
    "User-Agent" = "TechZoneCatalogImporter/1.0"
    "X-GitHub-Api-Version" = "2022-11-28"
}
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$outputFullPath = Join-Path $repoRoot $OutputPath
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)

function Get-Sha256Hex([byte[]]$Bytes) {
    $algorithm = [System.Security.Cryptography.SHA256]::Create()
    try {
        return ([System.BitConverter]::ToString($algorithm.ComputeHash($Bytes))).Replace("-", "").ToLowerInvariant()
    } finally {
        $algorithm.Dispose()
    }
}

function Get-Sha256Text([string]$Text) {
    return Get-Sha256Hex $utf8NoBom.GetBytes($Text)
}

function Get-GitHubJson([string]$Uri) {
    return Invoke-RestMethod -Headers $apiHeaders -Uri $Uri
}

function Select-Evenly([object[]]$Values, [int]$Count) {
    if ($Values.Count -lt $Count) {
        throw "Source has only $($Values.Count) record paths; $Count are required"
    }
    $selected = New-Object System.Collections.Generic.List[object]
    for ($index = 0; $index -lt $Count; $index++) {
        $sourceIndex = [Math]::Floor($index * $Values.Count / $Count)
        $selected.Add($Values[$sourceIndex])
    }
    return $selected.ToArray()
}

function Get-Records([string]$Category, [string]$TreeSha, [int]$RequiredCount, [string]$PinnedRevision) {
    $tree = Get-GitHubJson "https://api.github.com/repos/$repository/git/trees/$TreeSha`?recursive=1"
    $files = @($tree.tree | Where-Object { $_.type -eq "blob" -and $_.path.EndsWith(".json") } | Sort-Object path)
    # Sample source files; never collapse configurations just because the model/name matches.
    $candidateCount = [Math]::Min($files.Count, [Math]::Max($RequiredCount + 40, $RequiredCount))
    $candidates = Select-Evenly $files $candidateCount

    Add-Type -AssemblyName System.Net.Http
    $client = New-Object System.Net.Http.HttpClient
    $client.DefaultRequestHeaders.UserAgent.ParseAdd("TechZoneCatalogImporter/1.0")
    $downloaded = New-Object System.Collections.Generic.List[object]
    try {
        for ($offset = 0; $offset -lt $candidates.Count; $offset += 12) {
            $last = [Math]::Min($offset + 11, $candidates.Count - 1)
            $batch = @($candidates[$offset..$last] | ForEach-Object {
                $path = $_.path
                $url = "https://raw.githubusercontent.com/$repository/$PinnedRevision/data/$Category/$path"
                [pscustomobject]@{ Path = $path; Url = $url; Task = $client.GetStringAsync($url) }
            })
            foreach ($download in $batch) {
                $record = ($download.Task.GetAwaiter().GetResult() | ConvertFrom-Json)
                if ([string]::IsNullOrWhiteSpace($record.slug) -or
                    [string]::IsNullOrWhiteSpace($record.name) -or
                    [string]::IsNullOrWhiteSpace($record.brand) -or
                    $null -eq $record.source_urls -or @($record.source_urls).Count -eq 0) {
                    continue
                }
                $downloaded.Add([pscustomobject]@{
                    Path = $download.Path
                    Url = $download.Url
                    Record = $record
                    DedupeKey = Get-TechApiSourceIdentity $Category $record
                })
            }
        }
    } finally {
        $client.Dispose()
    }

    return @(Select-TechApiSourceRecords $downloaded.ToArray() $RequiredCount)
}

$commit = Get-GitHubJson "https://api.github.com/repos/$repository/commits/$Revision"
$pinnedRevision = $commit.sha
$rootTree = Get-GitHubJson "https://api.github.com/repos/$repository/git/trees/$pinnedRevision"
$dataSha = ($rootTree.tree | Where-Object path -eq "data").sha
$dataTree = Get-GitHubJson "https://api.github.com/repos/$repository/git/trees/$dataSha"

$categoryPlans = @(
    [pscustomobject]@{ Source = "laptop"; TechZone = "Computer" },
    [pscustomobject]@{ Source = "smartphone"; TechZone = "Smartphone" },
    [pscustomobject]@{ Source = "monitor"; TechZone = "Peripheral" },
    [pscustomobject]@{ Source = "watch"; TechZone = "UNMAPPED_WATCH" }
)

$previousCollectedAt = $null
if (Test-Path -LiteralPath $outputFullPath) {
    try {
        $previous = Get-Content -Raw -LiteralPath $outputFullPath | ConvertFrom-Json
        if ($previous.revision -eq $pinnedRevision) {
            $previousCollectedAt = $previous.collectedAt
        }
    } catch {
        $previousCollectedAt = $null
    }
}
$collectedAt = if ($previousCollectedAt) { $previousCollectedAt } else { [DateTime]::UtcNow.ToString("o") }
$items = New-Object System.Collections.Generic.List[object]
$counts = [ordered]@{}

foreach ($plan in $categoryPlans) {
    $categoryTree = $dataTree.tree | Where-Object path -eq $plan.Source
    if ($null -eq $categoryTree) {
        throw "TechAPI category tree is missing: $($plan.Source)"
    }
    $records = Get-Records $plan.Source $categoryTree.sha $PerCategory $pinnedRevision
    $counts[$plan.Source] = $records.Count
    foreach ($entry in $records) {
        $identityHash = Get-Sha256Text "$($plan.Source)/$($entry.Record.slug)"
        $sourceItemKey = "techapi-$($plan.Source)-$($identityHash.Substring(0, 20))"
        $items.Add([ordered]@{
            sourceItemKey = $sourceItemKey
            sourceCategory = $plan.Source
            repositoryPath = "data/$($plan.Source)/$($entry.Path)"
            recordUrl = $entry.Url
            record = $entry.Record
        })

    }
}

$snapshot = [ordered]@{
    schemaVersion = "1"
    sourceKey = $sourceKey
    revision = $pinnedRevision
    collectedAt = $collectedAt
    license = "CC-BY-SA-4.0"
    attribution = "Data from TechAPI (https://github.com/GetTechAPI/TechAPI)"
    repository = "https://github.com/GetTechAPI/TechAPI"
    counts = $counts
    items = $items
}
$snapshotJson = $snapshot | ConvertTo-Json -Depth 40
[System.IO.Directory]::CreateDirectory([System.IO.Path]::GetDirectoryName($outputFullPath)) | Out-Null
[System.IO.File]::WriteAllText($outputFullPath, $snapshotJson + "`n", $utf8NoBom)
$contentHash = Get-Sha256Hex ([System.IO.File]::ReadAllBytes($outputFullPath))

[pscustomobject]@{
    SourceKey = $sourceKey
    Revision = $pinnedRevision
    ContentHash = $contentHash
    Total = $items.Count
    Computer = $counts.laptop
    Smartphone = $counts.smartphone
    Peripheral = $counts.monitor
    WatchPendingCategoryReview = $counts.watch
    Snapshot = $OutputPath
} | Format-List
