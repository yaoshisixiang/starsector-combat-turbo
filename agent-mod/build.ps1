. "$PSScriptRoot/common.ps1"
. "$PSScriptRoot/release-metadata.ps1"
$gameVersion=Get-TurboGameVersion $Game
$w=Join-Path $Root ('build/compile-'+[guid]::NewGuid().ToString('N'))
Mk $w
$localTemp="$w/tmp"
Mk $localTemp
$savedTMP=$env:TMP
$savedTEMP=$env:TEMP
$savedTMPDIR=$env:TMPDIR
$savedJavaOptions=$env:JAVA_TOOL_OPTIONS
try {
$env:TMP=$localTemp
$env:TEMP=$localTemp
$env:TMPDIR=$localTemp
$env:JAVA_TOOL_OPTIONS=("$savedJavaOptions -Djava.io.tmpdir=`"$localTemp`"").Trim()
Compile 'src/agent' "$w/agent" $lib
Compile 'src/build' "$w/build-tool" $lib
Compile 'src/mod' "$w/mod" "$Api;$Game/starsector-core/log4j-1.2.9.jar;$Game/starsector-core/lwjgl.jar"
Compile 'src/installer' "$w/installer" ''
Mk "$w/shaded"
# A standalone JRE can run the Java packaging step; javac/jar still come from the JDK.
$buildJava=if($env:TURBO_BUILD_JAVA){$env:TURBO_BUILD_JAVA}else{"$bin/java.exe"}
Write-Output "Shade runtime: $buildJava (javac --release 17 and jar: $bin)"
RunNative $buildJava (@('-cp',"$w/build-tool;$lib",'Shade',"$w/shaded","$w/agent")+$Asms)
Mk "$w/shaded/META-INF"
Copy-Item -LiteralPath "$Root/THIRD-PARTY-ASM.txt" -Destination "$w/shaded/META-INF/THIRD-PARTY-ASM.txt"
# Clear only this build's generated dist container, never pack/, release/, or a linked tree.
$rootPath=(Resolve-Path -LiteralPath $Root).Path
$relative=if ($env:TURBO_TEST_SLOT) {'build/matrix-'+$env:TURBO_TEST_SLOT+'/dist'} else {'dist'}
$allowed=[IO.Path]::GetFullPath((Join-Path $rootPath $relative))
$container=[IO.Path]::GetFullPath((Split-Path -Parent $dist))
if($allowed -cne $container -or (Split-Path -Leaf $dist) -cne 'starsector-combat-turbo'){throw "Unexpected dist path: $dist"}
$cursor=$rootPath
foreach($part in ($relative -split '/')){
    $cursor=Join-Path $cursor $part
    if([IO.Directory]::Exists($cursor) -and ((Get-Item -LiteralPath $cursor -Force).Attributes -band [IO.FileAttributes]::ReparsePoint)){throw "Refusing linked staging path: $cursor"}
}
if(Test-Path -LiteralPath $allowed){
    if((Resolve-Path -LiteralPath $allowed).Path -cne $allowed){throw "Invalid staging path: $allowed"}
    $links=@(Get-ChildItem -LiteralPath $allowed -Recurse -Force -Attributes ReparsePoint)
    if($links.Count){throw "Refusing to clean distribution containing reparse points: $allowed"}
    Remove-Item -LiteralPath $allowed -Recurse -Force
}
Mk "$dist/agent"; Mk "$dist/jars"; Mk "$dist/installer"; Mk "$dist/config"
Get-ChildItem -LiteralPath "$Root/pack" | ForEach-Object {Copy-Item -LiteralPath $_.FullName -Destination $dist -Recurse -Force}
Set-TurboGameVersion "$dist/mod_info.json" $gameVersion
Copy-Item -LiteralPath "$Root/THIRD-PARTY-ASM.txt" -Destination $dist -Force
Copy-Item -LiteralPath "$Root/README.md" -Destination $dist -Force
$mf="Manifest-Version: 1.0`r`nImplementation-Version: 0.9.5`r`nPremain-Class: io.combatturbo.agent.CombatTurboPremain`r`nCan-Redefine-Classes: true`r`nCan-Retransform-Classes: true`r`n`r`n"
[IO.File]::WriteAllText("$w/agent.mf",$mf,[Text.UTF8Encoding]::new($false))
RunNative "$bin/jar.exe" @('--create','--date=2020-01-01T00:00:00Z','--file',"$dist/agent/combat-turbo-agent.jar",'--manifest',"$w/agent.mf",'-C',"$w/shaded",'.')
RunNative "$bin/jar.exe" @('--create','--date=2020-01-01T00:00:00Z','--file',"$dist/jars/combat-turbo-mod.jar",'-C',"$w/mod",'.')
RunNative "$bin/jar.exe" @('--create','--date=2020-01-01T00:00:00Z','--file',"$dist/installer/combat-turbo-installer.jar",'--main-class','io.combatturbo.install.Install','-C',"$w/installer",'.')
# Host-side libraries are never redistributed, even when tests use either real game tree.
foreach($jar in @("$dist/agent/combat-turbo-agent.jar","$dist/jars/combat-turbo-mod.jar","$dist/installer/combat-turbo-installer.jar")){
    $entries=@(RunNative "$bin/jar.exe" @('tf',$jar))
    if($entries -match '^(org/lwjgl/|com/fs/|org/objectweb/asm/|fixture/)'){
        throw "forbidden package in distribution JAR: $jar"
    }
}
[IO.File]::WriteAllText($latestBuild,$w,[Text.UTF8Encoding]::new($false))
Write-Output "BUILT $dist ($gameVersion; --release 17; relocated ASM 9.9.1)"
} finally {
    $env:TMP=$savedTMP
    $env:TEMP=$savedTEMP
    $env:TMPDIR=$savedTMPDIR
    $env:JAVA_TOOL_OPTIONS=$savedJavaOptions
}
