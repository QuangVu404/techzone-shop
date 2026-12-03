param(
    [string]$SnapshotPath = "data/catalog/techapi-products-v1-snapshot.json",
    [string]$OutputPath = "out/techapi-review-manifest.json",
    [ValidateSet('PRODUCTION')][string]$Mode = 'PRODUCTION'
)
$ErrorActionPreference = 'Stop'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$snapshotFullPath = [IO.Path]::GetFullPath((Join-Path $repoRoot $SnapshotPath))
$outputFullPath = [IO.Path]::GetFullPath((Join-Path $repoRoot $OutputPath))
if ($snapshotFullPath -eq $outputFullPath -or (Test-Path -LiteralPath $outputFullPath)) {
    throw 'Output must be a new file; never overwrite a snapshot or a reviewed manifest'
}
$snapshot = Get-Content -Raw -Encoding UTF8 -LiteralPath $snapshotFullPath | ConvertFrom-Json
if ($snapshot.sourceKey -ne 'TECHAPI_CC_BY_SA_V1') { throw 'Expected a TechAPI snapshot' }
$approvals = @($snapshot.items | ForEach-Object {
    [ordered]@{
        sourceItemKey=$_.sourceItemKey; approved=$false; assignedSku=$null
        price=$null; salePrice=$null; warrantyMonths=$null; active=$null
    }
})
$manifest = [ordered]@{
    sourceKey=$snapshot.sourceKey
    contentHash=(Get-FileHash -LiteralPath $snapshotFullPath -Algorithm SHA256).Hash.ToLowerInvariant()
    purpose='PRODUCTION'
    reviewedBy=$null; reviewedAt=$null; approvals=$approvals
}
[IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($outputFullPath)) | Out-Null
[IO.File]::WriteAllText($outputFullPath, ($manifest | ConvertTo-Json -Depth 10) + "`n", (New-Object Text.UTF8Encoding($false)))
[pscustomobject]@{ Mode=$Mode; Purpose=$manifest.purpose; Items=$approvals.Count; Manifest=$outputFullPath }
