# Release metadata is separate from runtime detection. Probe only version markers
# in the selected build input so localization edits to unrelated classes do not matter.
function Get-TurboGameVersion([string]$gameRoot) {
    if ($env:TURBO_GAME_VERSION) {
        if ($env:TURBO_GAME_VERSION -cnotin @('0.98a-RC8','0.98.5a-RC10')) {
            throw 'TURBO_GAME_VERSION must be 0.98a-RC8 or 0.98.5a-RC10'
        }
        return $env:TURBO_GAME_VERSION
    }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $jarPath=Join-Path $gameRoot 'starsector-core/starfarer_obf.jar'
    $gameJar=[IO.Compression.ZipFile]::OpenRead($jarPath)
    try {
        $rc8=($null -ne $gameJar.GetEntry('com/fs/starfarer/combat/O.class')) -and
             ($null -ne $gameJar.GetEntry('com/fs/starfarer/combat/ai/OO0O.class')) -and
             ($null -ne $gameJar.GetEntry('com/fs/starfarer/combat/new/T.class'))
        $rc10=($null -ne $gameJar.GetEntry('com/fs/starfarer/combat/while.class')) -and
              ($null -ne $gameJar.GetEntry('com/fs/starfarer/combat/ai/N.class')) -and
              ($null -ne $gameJar.GetEntry('com/fs/starfarer/combat/new/S.class'))
        if ($rc10 -and !$rc8) { return '0.98.5a-RC10' }
        if ($rc8 -and !$rc10) { return '0.98a-RC8' }
        throw "Unknown or ambiguous game profile in $jarPath (set TURBO_GAME_VERSION to override packaging metadata)"
    } finally { $gameJar.Dispose() }
}

function Set-TurboGameVersion([string]$metadataPath,[string]$gameVersion) {
    $metadata=Get-Content -LiteralPath $metadataPath -Raw -Encoding UTF8 | ConvertFrom-Json
    if($metadata.version -cne '0.9.3' -or $metadata.utility -isnot [string] -or $metadata.utility -cne 'true') {
        throw "Invalid release metadata: $metadataPath"
    }
    $metadata.gameVersion=$gameVersion
    [IO.File]::WriteAllText($metadataPath,($metadata | ConvertTo-Json -Depth 8)+[Environment]::NewLine,[Text.UTF8Encoding]::new($false))
}
