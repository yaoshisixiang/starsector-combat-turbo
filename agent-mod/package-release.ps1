# Run only after both build/test matrices pass. The input dist is not modified.
[CmdletBinding()]
param(
    [string]$Distribution = (Join-Path $PSScriptRoot 'dist/starsector-combat-turbo'),
    [string]$Release = (Join-Path (Split-Path -Parent $PSScriptRoot) 'release')
)
$ErrorActionPreference='Stop'
. "$PSScriptRoot/release-metadata.ps1"
Add-Type -AssemblyName System.IO.Compression.FileSystem
$Distribution=(Resolve-Path -LiteralPath $Distribution).Path
$Release=$ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Release)
$rootName='starsector-combat-turbo'
$jars=@('agent/combat-turbo-agent.jar','jars/combat-turbo-mod.jar','installer/combat-turbo-installer.jar')
# N17: packaging must be bound to the verified current build: both passing matrix slots, identical slot JARs,
# and a distribution whose 3 JAR SHA-256 values equal the verified slots. Never silently repack a stale dist.
$sourceMode=if($PSBoundParameters.ContainsKey('Distribution')){'explicit -Distribution'}else{'default dist'}
$slotJarHashes=@{}
foreach($slot in @('rc8','rc10')){
    $receiptFile=Join-Path $PSScriptRoot ("build/matrix-"+$slot+"/last-test-result.json")
    if(!(Test-Path -LiteralPath $receiptFile -PathType Leaf)){throw "package source verification failed: missing receipt: $receiptFile"}
    $r=[IO.File]::ReadAllText($receiptFile) | ConvertFrom-Json
    if(($r.exitCode -isnot [int] -and $r.exitCode -isnot [long]) -or $r.exitCode -ne 0 -or
        $r.status -cne 'ALL TESTS PASSED (2/2 runtimes)' -or $r.passCount -le 0 -or
        @($r.jarHashes.PSObject.Properties).Count -ne $jars.Count){throw "invalid test result: $receiptFile"}
    $slotDist=Join-Path $PSScriptRoot ("build/matrix-"+$slot+"/dist/starsector-combat-turbo")
    $slotHashes=@{}
    foreach($jar in $jars){
        $slotJar=Join-Path $slotDist $jar
        if(!(Test-Path -LiteralPath $slotJar -PathType Leaf)){throw "package source verification failed: matrix slot $slot is missing $jar ($slotJar)"}
        $slotHashes[$jar]=(Get-FileHash -LiteralPath $slotJar -Algorithm SHA256).Hash
        $field=$r.jarHashes.PSObject.Properties[$jar]
        if(!$field -or [string]$field.Value -notmatch '^[a-fA-F0-9]{64}$' -or $slotHashes[$jar] -ne $field.Value){
            throw "test receipt JAR mismatch: $slot $jar"
        }
        Write-Output ("VERIFIED_MATRIX_JAR slot="+$slot+" jar="+$jar+" sha256="+$slotHashes[$jar])
    }
    $slotJarHashes[$slot]=$slotHashes
}
foreach($jar in $jars){
    if($slotJarHashes['rc8'][$jar] -ne $slotJarHashes['rc10'][$jar]){
        throw "package source verification failed: $jar differs between matrix-rc8 and matrix-rc10 ("+$slotJarHashes['rc8'][$jar]+" vs "+$slotJarHashes['rc10'][$jar]+")"
    }
}
foreach($jar in $jars){
    $distJar=Join-Path $Distribution $jar
    if(!(Test-Path -LiteralPath $distJar -PathType Leaf)){throw "Missing $distJar"}
    $distHash=(Get-FileHash -LiteralPath $distJar -Algorithm SHA256).Hash
    if($distHash -ne $slotJarHashes['rc8'][$jar]){
        throw "package source verification failed: Distribution ($sourceMode) $jar sha256 $distHash does not match verified matrix slot sha256 "+$slotJarHashes['rc8'][$jar]+" ($distJar)"
    }
    Write-Output ("VERIFIED_DISTRIBUTION_JAR source="+$sourceMode+" jar="+$jar+" sha256="+$distHash)
}
$files=$jars+@('config/combat_turbo.properties','mod_info.json','README.md','LICENSE','CHANGELOG.md','install.bat','tune.bat','uninstall.bat','install.sh','THIRD-PARTY-ASM.txt')
$targets=[ordered]@{'0.98.5a'='0.98.5a-RC10';'0.98a'='0.98a-RC8'}
$work=Join-Path $PSScriptRoot ('build/release-'+[guid]::NewGuid().ToString('N'))
$expected=@{}
try {
    foreach($file in $files){
        $src=Join-Path $Distribution $file
        if(!(Test-Path -LiteralPath $src -PathType Leaf)){ throw "Missing $src" }
        $dest=Join-Path $work "$rootName/$file"
        [void][IO.Directory]::CreateDirectory((Split-Path -Parent $dest))
        Copy-Item -LiteralPath $src -Destination $dest
        if($file -ne 'mod_info.json'){
            $expected[$file]=(Get-FileHash -LiteralPath $src -Algorithm SHA256).Hash
        }
    }
    $agent=[IO.Compression.ZipFile]::OpenRead((Join-Path $work "$rootName/$($jars[0])"))
    try {
        $reader=[IO.StreamReader]::new($agent.GetEntry('META-INF/MANIFEST.MF').Open())
        try {
            if($reader.ReadToEnd() -notmatch '(?m)^Implementation-Version: 1\.0\.0\r?$'){
                throw 'Build v1.0.0 before packaging'
            }
        } finally { $reader.Dispose() }
    } finally { $agent.Dispose() }
    foreach($code in $targets.Keys){
        $ver=$targets[$code]
        Set-TurboGameVersion (Join-Path $work "$rootName/mod_info.json") $ver
        $temp=Join-Path $work "$rootName-1.0.0-$code.zip"
        # Explicit entry names keep ASCII-forward-slash ZIP paths even on .NET Framework.
        $writer=[IO.Compression.ZipFile]::Open($temp,[IO.Compression.ZipArchiveMode]::Create)
        try {
            foreach($file in $files){
                [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
                    $writer,(Join-Path $work "$rootName/$file"),"$rootName/$file",[IO.Compression.CompressionLevel]::Optimal)
            }
        } finally { $writer.Dispose() }
        $zip=[IO.Compression.ZipFile]::OpenRead($temp)
        try {
            $contents=@($zip.Entries | ForEach-Object {$_.FullName})
            $wanted=@($files | ForEach-Object {"$rootName/$_"})
            if($contents.Count -ne $wanted.Count -or (Compare-Object -ReferenceObject $wanted -DifferenceObject $contents -CaseSensitive)){
                throw "Unexpected ZIP layout: $temp"
            }
            foreach($file in $files){
                $stream=$zip.GetEntry("$rootName/$file").Open()
                try{
                    if($file -eq 'mod_info.json'){
                        $reader=[IO.StreamReader]::new($stream)
                        try { $meta=$reader.ReadToEnd() | ConvertFrom-Json } finally { $reader.Dispose() }
                        if($meta.version -cne '1.0.0' -or $meta.gameVersion -cne $ver -or $meta.utility -isnot [string] -or $meta.utility -cne 'true'){
                            throw "ZIP metadata mismatch: $temp"
                        }
                    }elseif((Get-FileHash -InputStream $stream -Algorithm SHA256).Hash -ne $expected[$file]){
                        throw "ZIP payload mismatch: $file"
                    }
                }finally{ $stream.Dispose() }
            }
        } finally { $zip.Dispose() }
    }
    [void][IO.Directory]::CreateDirectory($Release)
    foreach($code in $targets.Keys){
        $name="$rootName-1.0.0-$code.zip"
        $dest=Join-Path $Release $name
        if(Test-Path -LiteralPath $dest){ throw "Frozen release already exists: $dest" }
    }
    foreach($code in $targets.Keys){
        $name="$rootName-1.0.0-$code.zip"
        $dest=Join-Path $Release $name
        Copy-Item -LiteralPath (Join-Path $work $name) -Destination $dest
        Get-FileHash -LiteralPath $dest -Algorithm SHA256
    }
} finally {
    # Delete only this invocation's unique staging subtree (never a game/release folder).
    if(Test-Path -LiteralPath $work){
        $parent=(Resolve-Path -LiteralPath (Join-Path $PSScriptRoot 'build')).Path
        $resolved=(Resolve-Path -LiteralPath $work).Path
        if((Split-Path -Parent $resolved) -ceq $parent -and (Split-Path -Leaf $resolved) -cmatch '^release-[0-9a-f]{32}$'){
            Remove-Item -LiteralPath $resolved -Recurse -Force
        }
    }
}
