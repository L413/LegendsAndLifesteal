$ErrorActionPreference = 'Stop'

$projectRoot = Split-Path -Parent $PSScriptRoot
$packDirectory = Join-Path $projectRoot 'LegendsAndLifestealPack'
$archivePath = Join-Path $projectRoot 'LegendsAndLifestealPack.zip'
$temporaryPath = Join-Path $projectRoot ('.resource-pack-' + [Guid]::NewGuid().ToString('N') + '.tmp')
$metadataPath = Join-Path $packDirectory 'pack.mcmeta'

if (-not (Test-Path -LiteralPath $packDirectory -PathType Container)) {
    throw "Resource pack folder not found: $packDirectory"
}
if (-not (Test-Path -LiteralPath $metadataPath -PathType Leaf)) {
    throw "Resource pack metadata not found: $metadataPath"
}

$metadata = Get-Content -LiteralPath $metadataPath -Raw | ConvertFrom-Json
if (-not $metadata.pack) {
    throw "Resource pack metadata has no pack section: $metadataPath"
}

$packEntries = @(Get-Item -LiteralPath $packDirectory) + @(Get-ChildItem -LiteralPath $packDirectory -Force -Recurse)
foreach ($entry in $packEntries) {
    if (($entry.Attributes -band [System.IO.FileAttributes]::ReparsePoint) -ne 0) {
        throw "Resource pack contains a symbolic link or junction: $($entry.FullName)"
    }
}

Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
try {
    $archive = [System.IO.Compression.ZipFile]::Open($temporaryPath, [System.IO.Compression.ZipArchiveMode]::Create)
    try {
        foreach ($entry in ($packEntries | Where-Object { -not $_.PSIsContainer } | Sort-Object FullName)) {
            $entryName = $entry.FullName.Substring($packDirectory.Length + 1).Replace('\', '/')
            [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
                $archive, $entry.FullName, $entryName, [System.IO.Compression.CompressionLevel]::Optimal
            ) | Out-Null
        }
    } finally {
        $archive.Dispose()
    }

    $archive = [System.IO.Compression.ZipFile]::OpenRead($temporaryPath)
    try {
        if ($null -eq $archive.GetEntry('pack.mcmeta')) {
            throw 'The ZIP is missing pack.mcmeta at its root.'
        }
    } finally {
        $archive.Dispose()
    }

    if (Test-Path -LiteralPath $archivePath -PathType Leaf) {
        [System.IO.File]::Replace($temporaryPath, $archivePath, [System.Management.Automation.Language.NullString]::Value)
    } else {
        [System.IO.File]::Move($temporaryPath, $archivePath)
    }
    Write-Host "Resource pack ZIP created: $archivePath"
} finally {
    if (Test-Path -LiteralPath $temporaryPath) {
        Remove-Item -LiteralPath $temporaryPath -Force
    }
}
