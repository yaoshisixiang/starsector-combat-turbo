. "$PSScriptRoot/common.ps1"
# Invalidate the previous success before even compiling: a failed retry cannot authorize packaging.
$resultPath=Join-Path (Split-Path -Parent $testTranscript) 'last-test-result.json'
if(Test-Path -LiteralPath $resultPath){Remove-Item -LiteralPath $resultPath -Force}
$passCount=0
$localTemp=Join-Path $Root ('build/test-temp-'+[guid]::NewGuid().ToString('N'))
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
Push-Location -LiteralPath $Root
try {
& "$Root/build.ps1"
$w=[IO.File]::ReadAllText($latestBuild)
$t=Join-Path $Root ('build/test-'+[guid]::NewGuid().ToString('N'))
Mk $t
Start-Transcript -Path $testTranscript -Force | Out-Null
try {
& {
Write-Output ("Shell="+$PSVersionTable.PSVersion.ToString())
$agent="$dist/agent/combat-turbo-agent.jar"
$agentRelative=$agent.Substring($Root.Length+1).Replace('\','/')
$mod="$dist/jars/combat-turbo-mod.jar"
$installer="$dist/installer/combat-turbo-installer.jar"
Compile 'src/test-engine' "$t/engine" "$w/agent;$lib"
$lwjgl="$Game/starsector-core/lwjgl_util.jar"
Compile 'src/test-grid' "$t/grid" "$w/agent;$lib;$Api;$lwjgl"
Compile 'src/test-wave' "$t/wave" "$w/agent;$lib;$Api;$lwjgl"
Compile 'src/test-fow' "$t/fow" "$w/agent;$lib;$lwjgl"
Compile 'src/test-host' "$t/host" "$agent;$mod;$Api"
Compile 'src/test-wave4-ai' "$t/wave4-ai" "$w/agent;$lib;$Game/starsector-core/*"
# Compile the actual stock scripts without annotation processing, game loading, or output into the game tree.
$proofScripts=@('BurnDriveStats','AmmoFeedStats','HighEnergyFocusStats') | ForEach-Object { Join-Path "$Game/starsector-core/data/shipsystems/scripts" ($_+'.java') }
$proofRoot=Join-Path $t 'phase2e-compiled'
foreach($release in @('17','21')){
    $compiler=if($release -eq '17' -and $env:TURBO_JDK17_BIN){Join-Path $env:TURBO_JDK17_BIN 'javac.exe'}else{Join-Path $bin 'javac.exe'}
    foreach($lower in @('inline','indyWithConstants')){
        $out=Join-Path $proofRoot ($release+'-'+$lower);Mk $out
        Write-Output "Phase2E compiler=$compiler release=$release concat=$lower sources=$($proofScripts -join ',')"
        RunNative $compiler (@('--release',$release,('-XDstringConcat='+$lower),'-encoding','UTF-8','-proc:none','-implicit:none','-sourcepath',$out,'-classpath',$Api,'-d',$out)+$proofScripts)
    }
}
Compile 'src/test-wave4-campaign' "$t/wave4-campaign" "$w/agent;$lib;$Game/starsector-core/*"
$listing=@(RunNative "$bin/jar.exe" @('tf',$agent))
if(!($listing -contains 'io/combatturbo/shaded/org/objectweb/asm/ClassReader.class') -or ($listing -match '^org/objectweb/asm/|^fixture/|^com/fs/')){throw 'relocation/distribution audit failed'}
$jars=Get-ChildItem -LiteralPath $dist -Filter '*.jar' -Recurse
Add-Type -AssemblyName System.IO.Compression.FileSystem
foreach($j in $jars){
    $z=[IO.Compression.ZipFile]::OpenRead($j.FullName)
    try{foreach($e in $z.Entries){if(!$e.FullName.EndsWith('.class')){continue}
        if($e.FullName -match '^(?!io/combatturbo/)|^io/combatturbo/agent/(ai/(?:[A-Za-z0-9]+Tests)|campaign/Wave4CampaignTests|AttackPatchEngineTests|SnapshotPatchEngineTests|ThreatParallelPatchTests|GridTests|GridBench|GridV2Tests|GridV2Bench|GridBaseline040|GridPremain|RefGrid|EngineTests|WaveTests|WaveBehavior|FixtureGroup|FixtureShip|WaveShipAudit|FowTests|FowPremain)(\$|\.class)'){throw "unexpected class in package: $e"}
        $st=$e.Open();try{$head=[byte[]]::new(8);$br=[IO.BinaryReader]::new($st);$head=$br.ReadBytes(8);if (($head[6]*256+$head[7]) -gt 61){throw "too-new class: $e"}}finally{$st.Dispose()}
    }}finally{$z.Dispose()}
}
Write-Output 'PASS distribution audit: all classes <= Java 17, no game/test/unrelocated ASM classes'
# v0.9.5 R04/DSH Minor 4: the hard-conflict TurboModPlugin text must not tell users to rerun install.bat;
# the non-conflict branch must still contain install.bat (counter-example proving the parser picked the right blocks).
$modPluginText=[IO.File]::ReadAllText((Join-Path $Root 'src/mod/io/combatturbo/mod/TurboModPlugin.java'))
$modPluginBranch=[regex]::Match($modPluginText,'if\s*\(\s*reason\.startsWith\("CONFLICT_"\)[^{]*\{(?<conflict>.*?)\}\s*else\s*\{(?<normal>.*?)\}',[Text.RegularExpressions.RegexOptions]::Singleline)
if(!$modPluginBranch.Success){throw 'TurboModPlugin CONFLICT_* if/else branch not found'}
$modPluginMsg='msg\s*=\s*"(?<msg>(?:[^"\\]|\\.)*)"'
$conflictMsgMatch=[regex]::Match($modPluginBranch.Groups['conflict'].Value,$modPluginMsg)
$normalMsgMatch=[regex]::Match($modPluginBranch.Groups['normal'].Value,$modPluginMsg)
if(!$conflictMsgMatch.Success -or !$normalMsgMatch.Success){throw 'TurboModPlugin msg assignment missing in CONFLICT_* or non-conflict branch'}
if($conflictMsgMatch.Groups['msg'].Value -match 'install\.bat'){throw ('TurboModPlugin hard-conflict text must not mention install.bat: '+$conflictMsgMatch.Groups['msg'].Value)}
if($modPluginBranch.Groups['normal'].Value -notmatch 'install\.bat'){throw ('TurboModPlugin non-conflict branch must still mention install.bat (counter-example): '+$modPluginBranch.Groups['normal'].Value)}
Write-Output 'PASS TurboModPlugin source text: CONFLICT_* branch has no install.bat instruction; inactive non-conflict branch still points to install.bat (parser counter-example)'
function Assert-BatCrlf([string]$path,[switch]$ReturnError){
    $b=[IO.File]::ReadAllBytes($path)
    $errorText=$null
    if($b.Length -eq 0){$errorText="empty BAT: $path"}
    elseif($b.Length -ge 3 -and $b[0] -eq 0xEF -and $b[1] -eq 0xBB -and $b[2] -eq 0xBF){$errorText="UTF-8 BOM in BAT: $path"}
    else{
        for($i=0;$i -lt $b.Length;$i++){
            if($b[$i] -eq 0x0A -and ($i -eq 0 -or $b[$i-1] -ne 0x0D)){$errorText="bare LF in BAT at byte $i`: $path";break}
        }
    }
    if($ReturnError){return $errorText}
    if($errorText){throw $errorText}
}
$batSamples=Join-Path $t 'bat-crlf-samples'
Mk $batSamples
$utf8=[Text.Encoding]::UTF8
$bom=[byte[]]@(0xEF,0xBB,0xBF)
$hitSamples=[ordered]@{
    'bare-lf'=($utf8.GetBytes("@echo off`n"))
    'bom-crlf'=([byte[]]($bom+$utf8.GetBytes("@echo off`r`n")))
    'bom-bare-lf'=([byte[]]($bom+$utf8.GetBytes("@echo off`n")))
}
$okSamples=[ordered]@{
    'crlf-ascii'=($utf8.GetBytes("@echo off`r`n"))
    'crlf-utf8-cjk'=($utf8.GetBytes("@echo off`r`necho "+[char]0x4E2D+[char]0x6587+"`r`n"))
    'single-line-no-newline'=($utf8.GetBytes("@echo off"))
}
try {
    foreach($k in $hitSamples.Keys){
        $p=Join-Path $batSamples ("hit-"+$k+".bat")
        [IO.File]::WriteAllBytes($p,[byte[]]$hitSamples[$k])
        $errText=Assert-BatCrlf $p -ReturnError
        if(!$errText){throw "CRLF guard false-negative: $k"}
    }
    foreach($k in $okSamples.Keys){
        $p=Join-Path $batSamples ("ok-"+$k+".bat")
        [IO.File]::WriteAllBytes($p,[byte[]]$okSamples[$k])
        $errText=Assert-BatCrlf $p -ReturnError
        if($errText){throw "CRLF guard false-positive: $k ($errText)"}
    }
} finally {Remove-Item -LiteralPath $batSamples -Recurse -Force -ErrorAction SilentlyContinue}
Assert-BatCrlf (Join-Path $Root 'pack/install.bat')
Assert-BatCrlf (Join-Path $Root 'pack/uninstall.bat')
Write-Output 'PASS Assert-BatCrlf .bat guard: 3 positive counterexamples rejected, 3 negative samples accepted, pack install/uninstall pure CRLF no BOM'
function AssertSame([string]$p,[byte[]]$b){if([Convert]::ToBase64String([IO.File]::ReadAllBytes($p)) -cne [Convert]::ToBase64String($b)){throw "byte mismatch: $p"}}
. "$PSScriptRoot/release-metadata.ps1"
$expectedVersion=Get-TurboGameVersion $Game
$expectedProfile=if($expectedVersion -eq '0.98.5a-RC10'){'RC10'}else{'RC8'}
if($env:TURBO_TEST_SLOT -and $expectedProfile -cne $env:TURBO_TEST_SLOT.ToUpperInvariant()){throw 'Independent matrix slot disagrees with input game version'}
RunNative "$bin/java.exe" @('-Xverify:all','-cp',"$t/wave;$w/agent;$lib",'io.combatturbo.agent.Wave3DistAudit',$dist,$w,$expectedVersion) | ForEach-Object {Write-Host $_}
$waveBlocked=@()
$entityBitBlocked=@()
$admissionMissing=@()
$benchTargetMiss=@()
foreach($pair in @(@('jdk21',"$bin/java.exe"),@('zulu17',"$Game/jre/bin/java.exe"))){
    $name=$pair[0];$java=$pair[1]
    Write-Output "=== $name : $java ==="
    $prevEap=$ErrorActionPreference; $ErrorActionPreference='Continue'
    try { $version=(& $java -version 2>&1 | Out-String) } finally { $ErrorActionPreference=$prevEap }
    Write-Output $version
    if($name -eq 'jdk21' -and $version -notmatch 'version "21\.') {throw 'expected JDK 21'}
    if($name -eq 'zulu17' -and ($version -notmatch 'version "17\.0\.10"' -or $version -notmatch 'Zulu')){throw 'expected Zulu JRE 17.0.10'}
    RunNative $java @('-Xverify:all','-Dcombatturbo.testFixtures=true','-cp',"$t/engine;$w/agent;$lib",'io.combatturbo.agent.EngineTests') | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',"$t/wave;$w/agent;$lib;$Game/starsector-core/*",'io.combatturbo.agent.DualReleaseMatrix',"$dist/config/combat_turbo.properties",$expectedProfile) | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',"$t/wave;$w/agent;$lib",'io.combatturbo.agent.UserConfigAndRuntimeBridgeTest') | ForEach-Object {Write-Host $_}
    # Track B offline verification (fighter-ai target fastpath / returning race guard / leader threat snapshot / missile squad cache).
    RunNative $java @('-Xverify:all','-cp',"$t/wave;$w/agent;$lib;$Game/starsector-core/*",'io.combatturbo.agent.Item4FighterAiBytecodeTest',"$t/wave",$expectedProfile) | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',"$t/wave;$w/agent;$lib;$Game/starsector-core/*",'io.combatturbo.agent.Item2FighterAdvanceBytecodeTest',"$t/wave",$expectedProfile) | ForEach-Object {Write-Host $_}
    # The original stock classes have illegal dotted member names; this isolated behavioral
    # fixture does not replace the strict bytecode verification suite above.
    RunNative $java @('-XX:+UnlockDiagnosticVMOptions','-XX:-BytecodeVerificationRemote','-cp',"$t/wave;$w/agent;$lib;$Game/starsector-core/*",'io.combatturbo.agent.ai.RealWingPrepareFixture',$expectedProfile) | ForEach-Object {Write-Host $_}
    $frCompatCP="$t/wave;$w/agent;$lib;$Game/starsector-core/*"
    foreach($diag in @('false','true')){
        $diagFlags=if($diag -eq 'true'){@('-Dcombatturbo.ai.shadow=true','-Dcombatturbo.grid.diag=true')}else{@()}
        RunNative $java (@('-XX:+UnlockDiagnosticVMOptions','-XX:-BytecodeVerificationRemote')+$diagFlags+@('-cp',$frCompatCP,'io.combatturbo.agent.ai.Doc08ProbeTests',$diag)) | ForEach-Object {if($_ -notlike 'DOC08_SHADOW_KEYS*'){Write-Host $_}}
    }
    $frOverlays=Join-Path $t "fr-compat-$name"
    RunNative $java @('-XX:+UnlockDiagnosticVMOptions','-XX:-BytecodeVerificationRemote','-cp',$frCompatCP,'io.combatturbo.agent.ai.Phase2DFrCompatTests',$expectedProfile,$frOverlays) | ForEach-Object {Write-Host $_}
    if($expectedProfile -ceq 'RC8'){
        foreach($branch in @('typed','other')){
            $overlay=if($branch -eq 'typed'){'starfarer_obf.jar'}else{'other.jar'}
            RunNative $java @('-XX:+UnlockDiagnosticVMOptions','-XX:-BytecodeVerificationRemote','-cp',"$frOverlays/$overlay;$frCompatCP",'io.combatturbo.agent.ai.RealWingPrepareFixture',$expectedProfile,$branch) | ForEach-Object {Write-Host $_}
        }
    }
    RunNative $java @('-Xverify:all','-cp',"$t/wave;$w/agent;$lib;$Game/starsector-core/*",'io.combatturbo.agent.Item1ThreatSnapshotTest',"$t/wave",$expectedProfile) | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',"$t/wave;$w/agent;$lib;$Game/starsector-core/*",'io.combatturbo.agent.Item3MissileCacheTest',"$t/wave",$expectedProfile) | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',"$t/wave;$w/agent;$lib;$Game/starsector-core/*",'io.combatturbo.agent.GroupOverrideAndStrictCflhTest',"$Root/pack/config/combat_turbo.properties",$expectedProfile) | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',"$t/wave;$w/agent;$lib",'io.combatturbo.agent.RetiredExperimentalGateTest',"$Root/pack/config/combat_turbo.properties") | ForEach-Object {Write-Host $_}
    # SettingsAPI signatures mention Vector2f (lwjgl_util/lwjgl) and org.json types; Proxy scans them all.
    RunNative $java @('-Xverify:all','-cp',"$t/host;$agent;$mod;$Api;$Game/starsector-core/*",'io.combatturbo.mod.ModUiPrefsTest',"$Root/src/mod/io/combatturbo/mod") | ForEach-Object {Write-Host $_}
    $peer = "$t/retransform-peer.jar"
    $peerManifest = "$t/retransform-peer.mf"
    [IO.File]::WriteAllText($peerManifest,"Manifest-Version: 1.0`r`nPremain-Class: fixture.CoexistProbe`r`nCan-Retransform-Classes: true`r`nCan-Redefine-Classes: true`r`n`r`n",[Text.UTF8Encoding]::new($false))
    if (!(Test-Path -LiteralPath $peer)) {
        RunNative "$bin/jar.exe" @('--create','--file',$peer,'--manifest',$peerManifest,'-C',"$t/host",'fixture')
    }
    $coexistCfg="$t/$name-coexist.properties"
    [IO.File]::WriteAllText($coexistCfg,"patch.method-timing.enabled=true`ntelemetry.enabled=true`nlog.path=`n",[Text.UTF8Encoding]::new($false))
    $coexistArg="-javaagent:$agentRelative="+$coexistCfg.Substring($Root.Length+1)
    $coexistOut=@(& $java @('-Xverify:all','-Dcombatturbo.testFixtures=true',$coexistArg,"-javaagent:$peer",'-cp',"$t/host;$agent",'fixture.CoexistProbe') 2>&1 | ForEach-Object {$s="$($_)"; Write-Host $s; $s})
    if($LASTEXITCODE -ne 0){throw "CoexistProbe exited $LASTEXITCODE"}
    $coexistText=$coexistOut -join "`n"
    if($coexistText -notmatch 'Startup summary: Combat Turbo 1\.0\.0 java=\d+ vendor=.+? \| co-loaded agents=\[[^\]]*retransform-peer\.jar[^\]]*\] mods=(?:not-located|\[[^\]]*\]) clues=\[[^\]]*\]'){throw "missing co-loaded startup summary in $name CoexistProbe output"}
    RunNative $java @('-Xverify:all',$coexistArg,'-cp',"$t/host;$agent",'fixture.FixtureGate') | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',"$t/host",'fixture.InstallerCases',$installer,$t) | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',"$t/host",'fixture.InstallerV095Cases',$installer,$t,"$Root/src/test-host/fixture-data") | ForEach-Object {Write-Host $_}
    $javaHome=Split-Path (Split-Path $java -Parent) -Parent
    $javaLink=Join-Path $t 'java-home'
    if(!(Test-Path -LiteralPath $javaLink)){New-Item -ItemType Junction -Path $javaLink -Target $javaHome | Out-Null}
    $relJava=(Join-Path $javaLink 'bin\java.exe').Substring($Root.Length+1)
    $savedTurboTestJava=$env:TURBO_TEST_JAVA
    $env:TURBO_TEST_JAVA=$relJava
    try {
        RunNative $java @('-Xverify:all','-cp',"$t/host;$agent",'fixture.PremainCases',$agent,$t) | ForEach-Object {Write-Host $_}
    } finally { $env:TURBO_TEST_JAVA=$savedTurboTestJava }

    RunNative $java @('-Xverify:all','-cp',"$t/grid;$w/agent;$lib;$Api;$lwjgl",'io.combatturbo.agent.GridTests',"$Game/starsector-core/starfarer_obf.jar","$t/grid-specimen") | ForEach-Object {Write-Host $_}
    & $java -Xverify:all -cp "$t/wave;$w/agent;$lib;$Game/starsector-core/*" io.combatturbo.agent.WaveTests "$Game/starsector-core" | ForEach-Object {Write-Host $_}
    if($LASTEXITCODE -eq 42){$waveBlocked+=$name; Write-Output "STRICT RELEASE GATE BLOCKED on $name; continuing independent regression checks"}
    elseif($LASTEXITCODE -ne 0){throw "WaveTests failed: $LASTEXITCODE"}
    foreach($cls in @('EpochMembershipSetTests','ShipWave3BehaviorTests','ShipWave3Drift','AiIncomingThreatTests','ThreatTests','DeployedMemberIndexTests','AttackAIWaveTests')){
        # Attack fixture defines a legally remapped real Utils with its own loader.
        $classPath=if($cls -eq 'AttackAIWaveTests'){"$t/wave;$w/agent;$lib;$lwjgl"}else{"$t/wave;$w/agent;$lib;$Game/starsector-core/*"}
        RunNative $java @('-Xverify:all','-cp',$classPath,"io.combatturbo.agent.$cls","$Game/starsector-core") | ForEach-Object {Write-Host $_}
    }
    $core="$Game/starsector-core"
    $isolatedWave="$t/wave;$w/agent;$lib"
    $waveClassPath="$t/wave;$w/agent;$lib;$core/*"
    Mk "$t/wave4-ai-$name"
    Mk "$t/wave4-campaign-$name"
    $wave4CP="$t/wave4-ai;$w/agent;$lib;$core/*"
    RunNative $java @('-Xverify:all','-cp',$wave4CP,'io.combatturbo.agent.ai.Phase2EStatusTests',$proofRoot) | ForEach-Object {Write-Host $_}
    RunNative $java @('-XX:+UnlockDiagnosticVMOptions','-XX:-BytecodeVerificationRemote','-cp',$wave4CP,'io.combatturbo.agent.Phase2EStateTests') | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-Dcombatturbo.dev.allowRetiredExperimental=true','-cp',$wave4CP,'io.combatturbo.agent.Wave4StackTests',$core) | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',$wave4CP,'io.combatturbo.agent.NextGenProbeTests',$core) | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',"$t/wave4-ai;$w/agent;$lib",'io.combatturbo.agent.ai.VanillaBodyWorkerTests',$core) | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',$wave4CP,'io.combatturbo.agent.ai.FullBodyWorkerTests',$core) | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',$wave4CP,'io.combatturbo.agent.LegacyConcurrentTests') | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',$wave4CP,'io.combatturbo.agent.ai.P0ZeroAllocTests') | ForEach-Object {Write-Host $_}
    # Actual JVM ClassFileLoadHook -> production PatchEngine -> dedicated Janino witness only.
    # The isolated test premain installs a greedy InputWitness as a negative control, not game patches.
    $pm="$t/phase2a-fixture.mf";$pa="$t/phase2a-fixture.jar"
    if(!(Test-Path -LiteralPath $pa)){
        [IO.File]::WriteAllText($pm,"Premain-Class: io.combatturbo.agent.Phase2APremain`r`n`r`n",[Text.Encoding]::ASCII)
        RunNative "$bin/jar.exe" @('cfm',$pa,$pm,'-C',"$t/wave4-ai",'io/combatturbo/agent/Phase2APremain.class')
    }
    foreach($pure in @('true','false')){
        RunNative $java @('-XX:+UnlockDiagnosticVMOptions','-XX:-BytecodeVerificationRemote',"-javaagent:$pa",'-Dphase2a.prepare=true',"-Dcombatturbo.ai.pureSystemScripts=$pure",'-cp',"$t/wave;$wave4CP",'io.combatturbo.agent.ai.Phase2AOfflineTests') | ForEach-Object {Write-Host $_}
    }
    RunNative $java @('-XX:+UnlockDiagnosticVMOptions','-XX:-BytecodeVerificationRemote','-Dcombatturbo.ai.telemetry=true','-cp',"$t/wave;$wave4CP",'io.combatturbo.agent.ai.RealWingPrepareFixture',$expectedProfile) | ForEach-Object {Write-Host $_}
    RunNative $java @('-XX:+UnlockDiagnosticVMOptions','-XX:-BytecodeVerificationRemote','-cp',$wave4CP,'io.combatturbo.agent.Phase2BTests') | ForEach-Object {Write-Host $_}
    RunNative $java @('-XX:+UnlockDiagnosticVMOptions','-XX:-BytecodeVerificationRemote','-cp',$wave4CP,'io.combatturbo.agent.Route1ATests') | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',$wave4CP,'io.combatturbo.agent.ai.ShipWeaponSummaryTests',$core,"$dist/config/combat_turbo.properties") | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',$wave4CP,'io.combatturbo.agent.Wave4PerShipIsolationTests',$core,"$dist/config/combat_turbo.properties") | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',$wave4CP,'io.combatturbo.agent.RealWeaponFreezeTests',$core) | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',$wave4CP,'io.combatturbo.agent.Wave4BucketFreezeTests',$core) | ForEach-Object {Write-Host $_}
  RunNative $java @('-Xverify:all','-cp',$wave4CP,'io.combatturbo.agent.Breakout4RenderTests',$core,"$dist/config/combat_turbo.properties") | ForEach-Object {Write-Host $_}
  RunNative $java @('-Xverify:all','-cp',$wave4CP,'io.combatturbo.agent.GeomScalarFastpathTests',$core,"$dist/config/combat_turbo.properties") | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',$wave4CP,'io.combatturbo.agent.ParallelSnapshotOrderTests',$core,"$t/wave4-ai-$name") | ForEach-Object {Write-Host $_}
    $w4Output=@(& $java -Xverify:all '-Dcombatturbo.ai.telemetry=true' -cp $wave4CP io.combatturbo.agent.ai.Wave4AiTests $core "$t/wave4-ai-$name" | ForEach-Object { Write-Host $_; $_ })
    # Always finish the independent suites on both JVMs, but a failed AI test still fails the full run.
    $w4Exit=$LASTEXITCODE
    if($w4Exit -ne 0){
        $benchTargetMiss+=("$name (Wave4AiTests exit "+$w4Exit+")")
        Write-Output "STRICT WAVE4 AI GATE FAILED on $name; continuing independent regression checks"
    }
    # A synthetic scheduler pass cannot certify direct, effectful vanilla execution.
    if($w4Output -match '^BLOCK Task11 real vanilla worker admission:' -or !($w4Output -match "^PASS offline $expectedProfile AI admission:")){$admissionMissing+=$name}
    $w4CertLog="$t/wave4-ai-$name-cert.log"
    RunNative $java @('-Xverify:all','-cp',"$t/wave4-ai;$w/agent;$lib",'io.combatturbo.agent.Wave4CertificationTests',$w4CertLog) | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-Dcombatturbo.dev.allowRetiredExperimental=true','-cp',"$t/wave4-campaign;$w/agent;$lib;$core/*",'io.combatturbo.agent.campaign.Wave4CampaignTests',$core,"$t/wave4-campaign-$name") | ForEach-Object {Write-Host $_}
    foreach($newTest in @('DamageColorTests','TessWaveTests')){
        RunNative $java @('-Xverify:all','-cp',$waveClassPath,"io.combatturbo.agent.$newTest",$core) | ForEach-Object {Write-Host $_}
    }
    # Raw JAR bytes always go through the three ASM verifiers. Runtime fixtures legalize preexisting dotted member names only.
    RunNative $java @('-Xverify:all','-cp',$isolatedWave,'io.combatturbo.agent.TaskManagerReadonlyViewTests',$core) | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-Xint','-cp',$isolatedWave,'io.combatturbo.agent.EntitiesANoBoxingTests',$core) | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',$isolatedWave,'io.combatturbo.agent.EntitiesANoBoxingTests',$core,'--jit') | ForEach-Object {Write-Host $_}
    if($name -eq 'zulu17'){
        RunNative $java @('-Xms256m','-Xmx256m','-Xverify:all','-cp',$waveClassPath,'io.combatturbo.agent.TessWaveTests',$core,'--bench') | ForEach-Object {Write-Host $_}
        RunNative $java @('-Xms256m','-Xmx256m','-Xverify:all','-cp',$waveClassPath,'io.combatturbo.agent.DamageColorBench') | ForEach-Object {Write-Host $_}
        RunNative $java @('-Xms256m','-Xmx256m','-Xverify:all','-cp',$isolatedWave,'io.combatturbo.agent.EntitiesANoBoxingTests',$core,'--bench') | ForEach-Object {Write-Host $_}
    }
    RunNative $java @('-XX:+UnlockDiagnosticVMOptions','-XX:-BytecodeVerificationRemote','-cp',"$t/host;$agent;$Game/starsector-core/*",'fixture.BatchBPackaged',$core,$t) | ForEach-Object {Write-Host $_}
    RunNative $java @('-XX:+UnlockDiagnosticVMOptions','-XX:-BytecodeVerificationRemote','-Dcombatturbo.ai.escortSnapshot=false','-Dcombatturbo.ai.threatCache=false','-Dcombatturbo.ai.fastFlags=false','-Dcombatturbo.ai.fastDynamicStats=false','-Dcombatturbo.ai.fastWeaponTag=false','-cp',"$t/host;$agent;$Game/starsector-core/*",'fixture.Wave3Packaged',"$Game/starsector-core",$t) | ForEach-Object {Write-Host $_}
    if($name -eq 'zulu17'){RunNative $java @('-Xverify:all','-cp',"$t/wave;$w/agent",'io.combatturbo.agent.Wave3Bench') | ForEach-Object {Write-Host $_}}
    $gridCfg="$t/$name-grid.properties"
    [IO.File]::WriteAllText($gridCfg,"log.path=`n",[Text.UTF8Encoding]::new($false))
    $gridArg="-javaagent:$agentRelative="+$gridCfg.Substring($Root.Length+1)
    RunNative $java @('-Xverify:all',$gridArg,'-cp',"$t/grid;$t/grid-specimen;$agent;$Api;$lwjgl",'io.combatturbo.agent.GridPremain') | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',"$t/fow;$w/agent;$lib;$Game/starsector-core/*",'io.combatturbo.agent.FowTests',"$Game/starsector-core/starfarer_obf.jar","$t/fow-specimen") | ForEach-Object {Write-Host $_}
    foreach($fowOn in @('true','false')){
        $opts=@('-Xverify:all',$gridArg,"-Dcombatturbo.patch.fow-reveal-zero-alloc=$fowOn","-Dcombatturbo.patch.fow-engine-cache=$fowOn",'-cp',"$t/fow;$t/fow-specimen;$agent;$lwjgl",'io.combatturbo.agent.FowPremain',$fowOn)
        RunNative $java $opts | ForEach-Object {Write-Host $_}
    }
    if($name -eq 'zulu17'){
        RunNative $java @('-Xverify:all','-cp',"$t/grid;$w/agent",'io.combatturbo.agent.GridV2Bench') | ForEach-Object {Write-Host $_}
        Write-Output 'FOW allocation diagnostic only: escape analysis disabled; NOT default JVM performance'
        RunNative $java @('-Xverify:all','-XX:-DoEscapeAnalysis','-cp',"$t/fow;$w/agent;$lib;$Game/starsector-core/*",'io.combatturbo.agent.FowTests',"$Game/starsector-core/starfarer_obf.jar") | ForEach-Object {Write-Host $_}
    }
    foreach($mode in @('on','off','patch-off','telemetry-off','verify-off','defaults')){
        $on=$mode -eq 'on'
        $cfg="$t/$name-$mode.properties";$log="$t/$name-$mode.log"
        # Java properties use forward slashes.
        $path=$log.Replace('\','/')
        $settings="enabled=$($mode -ne 'off')`npatch.method-timing.enabled=$($mode -ne 'patch-off')`ntelemetry.enabled=$($mode -ne 'telemetry-off')`nverify.bytecode=$($mode -ne 'verify-off')`nlog.path=$path`n"
        if($mode -eq 'defaults') {
           $sandbox="$t/default-$name"; Mk "$sandbox/config"; Mk "$sandbox/agent"
           Copy-Item -LiteralPath $agent -Destination "$sandbox/agent/agent.jar"
           Copy-Item -LiteralPath "$dist/config/combat_turbo.properties" -Destination "$sandbox/config/combat_turbo.properties"
           $arg="-javaagent:$sandbox/agent/agent.jar";$log="$sandbox/logs/combat-turbo.log"
        }else{
           [IO.File]::WriteAllText($cfg,$settings,[Text.UTF8Encoding]::new($false));$arg="-javaagent:$agentRelative="+$cfg.Substring($Root.Length+1)
        }
        $expected=if($on){'APPLIED'}else{'DISABLED'}
        $fixtureJvm=if($on){@('-Dcombatturbo.testFixtures=true')}else{@()}
        RunNative $java (@('-Xverify:all')+@($fixtureJvm | Where-Object {$_})+@($arg,'-classpath',"$t/host;$mod;$Api;$core/*",'fixture.Runner',$expected)) | ForEach-Object {Write-Host $_}

        $msg=[IO.File]::ReadAllText($log);if(!$msg.Contains($expected) -or !($msg.Contains('Combat Turbo 1.0.0: Patch states at application load') -or $msg.Contains('Patch snapshot at application load'))){throw "missing state in $log"}
        if($msg -notmatch 'Startup summary: Combat Turbo 1\.0\.0 java=\d+ vendor=.+? \| co-loaded agents=\[\] mods=(?:not-located|\[[^\]]*\]) clues=\[[^\]]*\]'){throw "missing startup summary in $log"}
        if($mode -ne 'off' -and $msg -notmatch '\[combat-turbo\] Patch (?:summary|snapshot): applied=\d+ disabled=\d+ skipped_structural=\d+ failed_verify=\d+ required_ok=\d+/17'){throw "missing patch summary in $log"}
        Write-Output "PASS $name e2e $mode"
    }
    RunNative $java @('-Xverify:all','-cp',"$t/host;$mod;$Api",'fixture.NoAgent') | ForEach-Object {Write-Host $_}
    # v0.9.4 E2E: verify runtime CFLH probe under strict vs relaxed verification and on real starfarer_obf.jar
    $cflhCfg="$t/$name-cflh.properties";$cflhLog="$t/$name-cflh.log"
    [IO.File]::WriteAllText($cflhCfg,"log.path="+$cflhLog.Replace('\','/')+"`n",[Text.UTF8Encoding]::new($false))
    $cflhArg="-javaagent:$agentRelative="+$cflhCfg.Substring($Root.Length+1)
    RunNative $java @('-Xverify:all',$cflhArg,'-cp',"$t/wave;$w/agent;$lib",'io.combatturbo.agent.CflhProbeTest','probe','true') | ForEach-Object {Write-Host $_}
    if(!(Test-Path -LiteralPath $cflhLog) -or [IO.File]::ReadAllText($cflhLog) -notmatch 'CflhNameVerifierProbe: strict=true java=\d+ vendor='){throw "missing CflhNameVerifierProbe strict=true line in $cflhLog"}
    Remove-Item -LiteralPath $cflhLog -ErrorAction SilentlyContinue
    RunNative $java @('-XX:+UnlockDiagnosticVMOptions','-XX:-BytecodeVerificationRemote','-XX:-BytecodeVerificationLocal',$cflhArg,'-cp',"$t/wave;$w/agent;$lib",'io.combatturbo.agent.CflhProbeTest','probe','false') | ForEach-Object {Write-Host $_}
    if(!(Test-Path -LiteralPath $cflhLog) -or [IO.File]::ReadAllText($cflhLog) -notmatch 'CflhNameVerifierProbe: strict=false java=\d+ vendor='){throw "missing CflhNameVerifierProbe strict=false line in $cflhLog"}
    RunNative $java @('-Xverify:all','-cp',"$t/wave;$w/agent;$lib",'io.combatturbo.agent.CflhProbeTest','jar',$core,$expectedProfile) | ForEach-Object {Write-Host $_}

    $base=Join-Path $Root ('build/test-install/'+$name+'-'+[guid]::NewGuid().ToString('N'))
    Mk "$base/mods/starsector-combat-turbo/agent"
    Mk "$base/starsector-core"
    [IO.File]::WriteAllBytes("$base/starsector.exe",[byte[]]@(77,90))
    Copy-Item -LiteralPath $agent -Destination "$base/mods/starsector-combat-turbo/agent/combat-turbo-agent.jar"
    [IO.File]::WriteAllText("$base/vmparams","-Xms512m -Xmx4g -classpath starfarer.api.jar com.fs.starfarer.StarfarerLauncher`r`n",[Text.UTF8Encoding]::new($false))
    [IO.File]::WriteAllBytes("$base/fr.vmparams",[Text.Encoding]::UTF8.GetBytes("java -javaagent:faster.jar -classpath x Foo`r`n"))
    [IO.File]::WriteAllBytes("$base/Miko_Rouge.bat",[Text.Encoding]::UTF8.GetBytes("@echo off`r`nrem java -classpath comment`r`necho java -classpath msg com.fs.starfarer.StarfarerLauncher`r`njava -cp other.jar Helper`r`n`"jre/bin/java.exe`" -javaagent:other.jar ^`r`n -classpath x com.fs.starfarer.StarfarerLauncher`r`n"))
    [IO.File]::WriteAllBytes("$base/Miko_Silent.bat",[Text.Encoding]::UTF8.GetBytes("@echo off`njavaw -cp x com.fs.starfarer.StarfarerLauncher`n"))
    $orig=@{};$patched=@{};Get-ChildItem -LiteralPath $base -File | ForEach-Object {$orig[$_.Name]=[IO.File]::ReadAllBytes($_.FullName)}
    # v0.9.5: fr.vmparams with a bogus main ("Foo") is an unrecognized-launcher negative case: reported, never edited.
    $dryOut=@(RunNative $java @('-jar',$installer,'--dry-run',$base) | ForEach-Object {Write-Host $_; "$_"})
    if(($dryOut -join "`n") -notmatch 'SKIP (?:unrecognized launcher|argfile without proven consumer): fr\.vmparams'){throw 'dry run did not report skipped fr.vmparams'}

    foreach($n in $orig.Keys){AssertSame "$base/$n" $orig[$n]}
    if(@(Get-ChildItem -LiteralPath $base -Filter '*.bak-combatturbo-*').Count -ne 0){throw 'dry run left backups'}
    RunNative $java @('-jar',$installer,'--install',$base) | ForEach-Object {Write-Host $_}

    $flag='-javaagent:../mods/starsector-combat-turbo/agent/combat-turbo-agent.jar'
    $payload=(Resolve-Path -LiteralPath "$base/mods/starsector-combat-turbo/agent/combat-turbo-agent.jar").Path
    foreach($n in $orig.Keys){
        $patched[$n]=[IO.File]::ReadAllBytes("$base/$n")
        $str=[Text.Encoding]::UTF8.GetString($patched[$n])
        if($n -eq 'starsector.exe'){
            if([Convert]::ToBase64String($patched[$n]) -cne [Convert]::ToBase64String($orig[$n])){throw 'starsector.exe must stay unmodified'}
            continue
        }
        if($n -eq 'fr.vmparams'){
            if($str.Contains('combat-turbo-agent.jar')){throw 'unrecognized fr.vmparams must stay unmodified'}
            continue
        }
        if($n.EndsWith('.bat',[StringComparison]::OrdinalIgnoreCase)){
            $expectedFlag='"-javaagent:%~dp0mods/starsector-combat-turbo/agent/combat-turbo-agent.jar"'
            if(([regex]::Matches($str,[regex]::Escape($expectedFlag))).Count -ne 1 -or $str -notmatch ([regex]::Escape($expectedFlag)+' -(classpath|cp)\s')){throw "bad insertion: $n"}
        }elseif($n -eq 'vmparams'){
            # B01: root vmparams is consumed by the native starsector.exe launcher, whose Java working directory is
            # starsector-core. The token must be exactly the core-relative ../mods/... path and resolve to the payload
            # from starsector-core only (no root-OR-core "either resolves" acceptance, no absolute-path token).
            $m=[regex]::Match($str,'-javaagent:([^\s"]+?combat-turbo-agent\.jar)')
            if(!$m.Success -or ([regex]::Matches($str,'-javaagent:')).Count -ne 1){throw "bad insertion: $n (no single -javaagent token)"}
            $tok=$m.Value;$relPath=$m.Groups[1].Value
            if($relPath -cne '../mods/starsector-combat-turbo/agent/combat-turbo-agent.jar'){throw "root vmparams token must be ../mods/... from the starsector.exe consumer cwd (starsector-core), got: $relPath"}
            $fromCore=Join-Path "$base/starsector-core" $relPath
            if(!(Test-Path -LiteralPath $fromCore) -or ((Resolve-Path -LiteralPath $fromCore).Path -ine $payload)){throw "root vmparams token does not resolve to the payload from starsector-core: $relPath"}
            $fromRoot=Join-Path $base $relPath
            if((Test-Path -LiteralPath $fromRoot) -and ((Resolve-Path -LiteralPath $fromRoot).Path -ieq $payload)){throw "root vmparams token also resolves from GAME_ROOT; ../mods must only be valid from starsector-core: $relPath"}
            if($str -notmatch ([regex]::Escape($tok)+' -(classpath|cp)\s')){throw "bad insertion: $n (token not immediately before -classpath)"}
        }else{
            throw "unexpected launcher file: $n"
        }
    }
    RunNative $java @('-jar',$installer,'--install',$base) | ForEach-Object {Write-Host $_}

    foreach($n in $orig.Keys){AssertSame "$base/$n" $patched[$n]}
    RunNative $java @('-jar',$installer,'--status',$base) | ForEach-Object {Write-Host $_}

    if(@(Get-ChildItem -LiteralPath $base -Filter '*.bak-combatturbo-*').Count -ne 3){throw 'wrong backup count'}
    # Test the distributed Windows wrapper itself, including default root discovery.
    $mockMod="$base/mods/starsector-combat-turbo"
    Mk "$mockMod/installer"
    Copy-Item -LiteralPath "$dist/install.bat" -Destination "$mockMod/install.bat"
    Copy-Item -LiteralPath "$dist/uninstall.bat" -Destination "$mockMod/uninstall.bat"
    Copy-Item -LiteralPath $installer -Destination "$mockMod/installer/combat-turbo-installer.jar"
    $savedPath=$env:PATH
    try {
        $env:PATH=(Split-Path -Parent $java)+';'+$env:PATH
        & "$mockMod/install.bat" --status
        if($LASTEXITCODE -ne 0){throw "install.bat --status exited $LASTEXITCODE"}
        & "$mockMod/uninstall.bat" --status
        if($LASTEXITCODE -ne 0){throw "uninstall.bat --status exited $LASTEXITCODE"}
    } finally {$env:PATH=$savedPath}
    # v0.9.5 R03: the restored preimage of Miko_Rouge.bat still carries its own third-party -javaagent:other.jar
    # (and root fr.vmparams carries -javaagent:faster.jar); a third-party agent alone is not a Combat Turbo residual,
    # so a correct uninstall restores bytes exactly and exits 0 without any CT residual marker.
    $unOut=@(& $java '-jar' $installer '--uninstall' $base 2>&1 | ForEach-Object {$s="$($_)"; Write-Host $s; $s})
    $unRc=$LASTEXITCODE
    $unText=$unOut -join "`n"
    if($unRc -ne 0){throw "uninstall exited $unRc (expected 0: restored preimages carry only third-party -javaagent:other.jar / faster.jar)"}
    if($unText -match 'RESTORED_PREIMAGE_WITH_EXISTING_TOKEN|REMAINING_JAVAAGENT'){throw 'uninstall reported a CT residual although only third-party agents remain in the restored preimages'}

    foreach($n in $orig.Keys){AssertSame "$base/$n" $orig[$n]}
    if(@(Get-ChildItem -LiteralPath $base -Filter '*.bak-combatturbo-*').Count -ne 6){throw 'uninstall missing backup'}
    Write-Output "PASS $name installer: native starsector.exe consumer + physical starsector-core (root vmparams token exactly ../mods/... and resolves only from starsector-core), Miko_Rouge/Miko_Silent root wrappers (%~dp0mods/...), 1 skipped fr.vmparams (untouched), starsector.exe untouched, dry-run no writes, install twice, status, uninstall byte-identical with exit 0 (third-party other.jar/faster.jar only, no RESTORED_PREIMAGE_WITH_EXISTING_TOKEN/REMAINING_JAVAAGENT), 6 backups"
}
$gateFailures=@()
if($benchTargetMiss.Count){$gateFailures+=("Wave 4 AI test failed (includes 3x scheduler gate): "+($benchTargetMiss -join ", "))}
if($admissionMissing.Count){$gateFailures+=("v0.9.4: missing offline game-profile AI admission result on "+($admissionMissing -join ", ")+". See docs/analysis/10_AI_CALLGRAPH_CONCURRENCY_AUDIT.md.")}
if($waveBlocked.Count){$gateFailures+= ("Release gate blocked: raw Ship.class rejected by stock CheckClassAdapter on "+($waveBlocked -join ", ")+". See WaveTests diagnostics.")}
if($entityBitBlocked.Count){$gateFailures+= ("Release gate blocked on "+($entityBitBlocked -join ", ")+": mixed NaN raw-bit mismatch. All remaining checks completed on both runtimes.")}
Write-Output 'Both JVM regression suites finished.'
if($gateFailures.Count){throw ($gateFailures -join '; ')}
Write-Output 'ALL TESTS PASSED (2/2 runtimes)'
} 6>&1 | ForEach-Object {
    # Count emitted PASS records directly, independent of host/transcript flushing.
    foreach($line in ([string]$_ -split '\r?\n')){if($line -cmatch '^PASS '){$passCount++}}
    if($_ -is [System.Management.Automation.InformationRecord]){Write-Host $_.MessageData}
    else{Write-Output $_}
}
} finally {Stop-Transcript | Out-Null}
} finally {Pop-Location}
} finally {
    $env:TMP=$savedTMP
    $env:TEMP=$savedTEMP
    $env:TMPDIR=$savedTMPDIR
    $env:JAVA_TOOL_OPTIONS=$savedJavaOptions
}
# Publish the receipt only after all gates and cleanup complete.
if($passCount -lt 1){throw 'no PASS records captured'}
$jarHashes=[ordered]@{}
foreach($rel in @('agent/combat-turbo-agent.jar','jars/combat-turbo-mod.jar','installer/combat-turbo-installer.jar')){
    $jarHashes[$rel]=(Get-FileHash -LiteralPath (Join-Path $dist $rel) -Algorithm SHA256).Hash
}
$receipt=[ordered]@{exitCode=0;status='ALL TESTS PASSED (2/2 runtimes)';passCount=$passCount;jarHashes=$jarHashes;timestampUtc=[DateTime]::UtcNow.ToString('o')}
$tmpResult=$resultPath+'.'+[guid]::NewGuid().ToString('N')+'.tmp'
try{
    [IO.File]::WriteAllText($tmpResult,($receipt | ConvertTo-Json -Depth 4),[Text.UTF8Encoding]::new($false))
    [IO.File]::Move($tmpResult,$resultPath)
}finally{if(Test-Path -LiteralPath $tmpResult){Remove-Item -LiteralPath $tmpResult -Force}}
