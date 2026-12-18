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
$files=$jars+@('config/combat_turbo.properties','mod_info.json','README.md','LICENSE','CHANGELOG.md','install.bat','uninstall.bat','install.sh','THIRD-PARTY-ASM.txt')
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
            if($reader.ReadToEnd() -notmatch '(?m)^Implementation-Version: 0\.9\.3\r?$'){
                throw 'Build v0.9.3 before packaging'
            }
        } finally { $reader.Dispose() }
    } finally { $agent.Dispose() }
    foreach($code in $targets.Keys){
        $ver=$targets[$code]
        Set-TurboGameVersion (Join-Path $work "$rootName/mod_info.json") $ver
        $temp=Join-Path $work "$rootName-0.9.3-$code.zip"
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
                        if($meta.version -cne '0.9.3' -or $meta.gameVersion -cne $ver -or $meta.utility -isnot [string] -or $meta.utility -cne 'true'){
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
        $name="$rootName-0.9.3-$code.zip"
        $dest=Join-Path $Release $name
        if(Test-Path -LiteralPath $dest){ throw "Frozen release already exists: $dest" }
    }
    foreach($code in $targets.Keys){
        $name="$rootName-0.9.3-$code.zip"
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
