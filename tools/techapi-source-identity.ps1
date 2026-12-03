function Get-TechApiSourceIdentity([string]$Category, [object]$Record) {
    if ([string]::IsNullOrWhiteSpace($Record.slug)) { throw 'Missing upstream slug' }
    return "$Category/$($Record.slug)".ToLowerInvariant()
}

function Select-TechApiSourceRecords([object[]]$Records, [int]$RequiredCount) {
    $unique = @($Records | Group-Object DedupeKey | ForEach-Object {
        $payloads = @($_.Group | ForEach-Object { $_.Record | ConvertTo-Json -Depth 40 -Compress } | Sort-Object -Unique)
        if ($payloads.Count -gt 1) { throw "Conflicting upstream source identity requires REVIEW: $($_.Name)" }
        $_.Group[0]
    } | Sort-Object Path)
    if ($unique.Count -lt $RequiredCount) { throw "Only $($unique.Count) distinct source records; $RequiredCount required" }
    return @($unique | Select-Object -First $RequiredCount)
}
