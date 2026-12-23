#requires -Version 7.0
[CmdletBinding()]
param([string]$QuestZip, [string]$LoreZip)

$ErrorActionPreference = 'Stop'
$questVersion = 'a3bf27d12377d5f6db5fbd959f2227f0511eb209'
$loreVersion = '1f4b757d66ef5a72476b2c260f2c5ac0856bf3d9'

function Open-Archive($Path, $Repo, $Version) {
    if ($Path) { return [IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $Path).Path) }
    $response = Invoke-WebRequest "https://api.github.com/repos/$Repo/zipball/$Version" -TimeoutSec 120
    return [IO.Compression.ZipArchive]::new($response.RawContentStream)
}

function Read-Entry($Entry) {
    $reader = [IO.StreamReader]::new($Entry.Open())
    try { return $reader.ReadToEnd() } finally { $reader.Dispose() }
}

function Measure-Chunks([int]$Length) {
    if (!$Length) { return 0 }
    # 600-character windows with an 80-character overlap, reset per document.
    return 1 + [Math]::Ceiling([Math]::Max(0, $Length - 600) / 520.0)
}

$sampleLines = [Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
$archive = Open-Archive $QuestZip 'AFewMoon/gi-text' $questVersion
try {
    $quests = foreach ($entry in $archive.Entries) {
        if ($entry.FullName -notmatch '^[^/]+/output/([^/]+)/([^/]+)/[^/]+\.txt$') { continue }
        $category, $chapter = $Matches[1], $Matches[2]
        $parts = (Read-Entry $entry) -split '\r?\n', 5
        if ($parts.Count -ne 5) { throw "Unexpected header: $($entry.FullName)" }
        $length = ($parts[4] -replace '\s', '').Length
        if ($chapter -eq '间章 第三幕 倾落伽蓝') {
            foreach ($line in ($parts[4] -split '\r?\n')) {
                if ($line -match '^.{1,16}：(.+)$') {
                    $quote = $Matches[1] -replace '[\s\p{P}]', ''
                    if ($quote.Length -ge 16) { [void]$sampleLines.Add($quote) }
                }
            }
        }
        [pscustomobject]@{ Category = $category; Chapter = $chapter; Length = $length
            Source = [regex]::Match($parts[3], 'https://wiki\.biligame\.com/ys/\S+').Value
            Chunks = Measure-Chunks $length }
    }
} finally { $archive.Dispose() }

$quests | Group-Object Category | Select-Object Name,Count | Format-Table
$links = @($quests.Source | Where-Object { $_ } | Sort-Object -Unique)
$questChunks = ($quests | Measure-Object Chunks -Sum).Sum
Write-Output "Quests: $($quests.Count); unique sources: $($links.Count); <=80 chars: $(@($quests | Where-Object Length -le 80).Count); chunks: $questChunks"

$archive = Open-Archive $LoreZip 'hbprotoss/genshin-story-data' $loreVersion
try {
    $secondary = foreach ($entry in $archive.Entries) {
        if ($entry.FullName -notlike '*/export/*_filtered.json') { continue }
        $rows = ConvertFrom-Json -InputObject (Read-Entry $entry) -NoEnumerate
        $chunks = $empty = 0
        foreach ($row in $rows) {
            $length = ($row.text -replace '\s', '').Length
            if (!$length) { $empty++ }
            $chunks += Measure-Chunks $length
            if ($entry.Name -eq 'mission_filtered.json' -and $row.id -eq '5794') {
                $sampleText = $row.text -replace '[\s\p{P}]', ''
            }
        }
        [pscustomobject]@{ File = $entry.Name; Rows = $rows.Count; Empty = $empty
            DistinctNames = @($rows.name | Sort-Object -Unique).Count; Chunks = $chunks }
    }
} finally { $archive.Dispose() }

$secondary | Format-Table -AutoSize
if (!$sampleText -or !$sampleLines.Count) { throw 'Missing comparison sample' }
$shared = @($sampleLines | Where-Object { $sampleText.Contains($_) }).Count
Write-Output "Interlude 3: $shared/$($sampleLines.Count) distinct long dialogue lines found in mission 5794."
$supplement = $secondary | Where-Object File -ne 'mission_filtered.json'
$total = $questChunks + ($supplement | Measure-Object Chunks -Sum).Sum
Write-Output "Quests + non-mission JSON: $total chunks. 1024-d float32 payload: $([Math]::Round($total * 1024 * 4 / 1MB, 1)) MiB."
