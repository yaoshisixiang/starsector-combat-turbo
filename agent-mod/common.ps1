$ErrorActionPreference='Stop'
$Root=$PSScriptRoot
$bin=if ($env:TURBO_JDK_BIN) {$env:TURBO_JDK_BIN} else {'F:/jdk21/jdk21.0.13_0/bin'}
# ASCII script also works under Windows PowerShell 5.1 without an encoding BOM.
$Game=if ($env:TURBO_GAME_ROOT) {$env:TURBO_GAME_ROOT} else {'E:/'+(-join [char[]](0x8fdc,0x884c,0x661f,0x53f7))+'0.98.2'}
$Api=Join-Path $Game 'starsector-core/starfarer.api.jar'
$toolsDir=Join-Path (Split-Path -Parent $Root) 'tools'
$Asms=@('asm','asm-tree','asm-commons','asm-util','asm-analysis') | ForEach-Object {Join-Path $toolsDir ($_+'-9.7.1.jar')}
$lib=$Asms -join ';'
$dist=Join-Path $Root 'dist/starsector-combat-turbo'
# Independent output slots let two real-root regression runs use the same sources without racing.
$latestBuild=Join-Path $Root 'build/latest-build.txt'
$testTranscript=Join-Path $Root 'build/last-test.log'
if ($env:TURBO_TEST_SLOT) {
    if ($env:TURBO_TEST_SLOT -cnotin @('rc8','rc10')) {throw 'invalid TURBO_TEST_SLOT'}
    $slot=Join-Path $Root ("build/matrix-"+$env:TURBO_TEST_SLOT)
    [void][IO.Directory]::CreateDirectory($slot)
    $dist=Join-Path $slot 'dist/starsector-combat-turbo'
    $latestBuild=Join-Path $slot 'latest-build.txt'
    $testTranscript=Join-Path $slot 'last-test.log'
}
function RunNative([string]$exe,[string[]]$arguments){
    & $exe @arguments
    if($LASTEXITCODE -ne 0){throw "$exe exited $LASTEXITCODE"}
}
function Mk([string]$p){[void][IO.Directory]::CreateDirectory($p)}
function Compile([string]$sub,[string]$out,[string]$cp){
    Mk $out
    $files=@(Get-ChildItem -LiteralPath (Join-Path $Root $sub) -Recurse -File -Filter '*.java' | ForEach-Object {$_.FullName})
    $a=@('--release','17','-encoding','UTF-8','-d',$out)
    if($cp){$a+=@('-classpath',$cp)}
    RunNative "$bin/javac.exe" ($a+$files)
}
