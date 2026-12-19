. "$PSScriptRoot/common.ps1"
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
Compile 'src/test-wave4-campaign' "$t/wave4-campaign" "$w/agent;$lib;$Game/starsector-core/*"
Compile 'src/test-wave5-render' "$t/wave5-render" "$w/agent;$lib;$Game/starsector-core/*"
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
    $peer = "$t/retransform-peer.jar"
    $peerManifest = "$t/retransform-peer.mf"
    [IO.File]::WriteAllText($peerManifest,"Manifest-Version: 1.0`r`nPremain-Class: fixture.CoexistProbe`r`nCan-Retransform-Classes: true`r`nCan-Redefine-Classes: true`r`n`r`n",[Text.UTF8Encoding]::new($false))
    if (!(Test-Path -LiteralPath $peer)) {
        RunNative "$bin/jar.exe" @('--create','--file',$peer,'--manifest',$peerManifest,'-C',"$t/host",'fixture')
    }
    $coexistCfg="$t/$name-coexist.properties"
    [IO.File]::WriteAllText($coexistCfg,"patch.method-timing.enabled=true`ntelemetry.enabled=true`nlog.path=`n",[Text.UTF8Encoding]::new($false))
    $coexistArg="-javaagent:$agentRelative="+$coexistCfg.Substring($Root.Length+1)
    RunNative $java @('-Xverify:all','-Dcombatturbo.testFixtures=true',$coexistArg,"-javaagent:$peer",'-cp',"$t/host;$agent",'fixture.CoexistProbe') | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all',$coexistArg,'-cp',"$t/host;$agent",'fixture.FixtureGate') | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',"$t/host",'fixture.InstallerCases',$installer,$t) | ForEach-Object {Write-Host $_}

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
    RunNative $java @('-Xverify:all','-cp',$wave4CP,'io.combatturbo.agent.Wave4StackTests',$core) | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',"$t/wave4-ai;$w/agent;$lib",'io.combatturbo.agent.ai.VanillaBodyWorkerTests',$core) | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',$wave4CP,'io.combatturbo.agent.ai.FullBodyWorkerTests',$core) | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',$wave4CP,'io.combatturbo.agent.LegacyConcurrentTests') | ForEach-Object {Write-Host $_}
    $w4Output=@(& $java -Xverify:all '-Dcombatturbo.ai.telemetry=true' -cp $wave4CP io.combatturbo.agent.ai.Wave4AiTests $core "$t/wave4-ai-$name" | ForEach-Object { Write-Host $_; $_ })
    # Always finish the independent suites on both JVMs, but a failed AI test still fails the full run.
    $w4Exit=$LASTEXITCODE
    if($w4Exit -ne 0){
        $benchTargetMiss+=("$name (Wave4AiTests exit "+$w4Exit+")")
        Write-Output "STRICT WAVE4 AI GATE FAILED on $name; continuing independent regression checks"
    }
    # A synthetic scheduler pass cannot certify direct, effectful vanilla execution.
    if($w4Output -match '^BLOCK Task11 real vanilla worker admission:' -or !($w4Output -match "^PASS offline $expectedProfile AI admission:")){$admissionMissing+=$name}
    RunNative $java @('-Xverify:all','-cp',"$t/wave4-campaign;$w/agent;$lib;$core/*",'io.combatturbo.agent.campaign.Wave4CampaignTests',$core,"$t/wave4-campaign-$name") | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',"$t/wave5-render;$w/agent;$lib;$core/*",'io.combatturbo.agent.Wave5RenderTests',$core,$expectedProfile) | ForEach-Object {Write-Host $_}
    $renderCP="$t/wave5-render;$w/agent;$lib;$core/*"
    RunNative $java @('-Dcombatturbo.render.legacyScopes=false','-Xverify:all','-cp',$renderCP,'io.combatturbo.agent.render.FlameMockTest') | ForEach-Object {Write-Host $_}
    $dormantLog="$t/$name-render-dormant.log"
    RunNative $java @('-Xlog:class+load=info','-Xverify:all','-cp',$renderCP,'io.combatturbo.agent.RenderDormantTest',$core,"$dist/config/combat_turbo.properties",$expectedProfile) | Out-File -LiteralPath $dormantLog -Encoding utf8
    if(Select-String -LiteralPath $dormantLog -Pattern '\[class,load\]\s+(org\.lwjgl\.|io\.combatturbo\.agent\.render\.(RenderBatch|GlBridge)(\$|\s))'){throw "Dormant renderer loaded forbidden classes; see $dormantLog"}
    $witness=Select-String -LiteralPath $dormantLog -Pattern '^PASS render dormant'
    if(!$witness){throw "Missing render isolation witness in $dormantLog"}
    Write-Host $witness.Line
    RunNative $java @('-Dcombatturbo.render.telemetry=true','-Xverify:all','-cp',"$t/wave5-render;$w/agent;$lib;$core/*",'io.combatturbo.agent.render.PassTelemetryTest') | ForEach-Object {Write-Host $_}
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
    RunNative $java @('-XX:+UnlockDiagnosticVMOptions','-XX:-BytecodeVerificationRemote','-cp',"$t/host;$agent;$Game/starsector-core/*",'fixture.Wave3Packaged',"$Game/starsector-core",$t) | ForEach-Object {Write-Host $_}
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
        RunNative $java (@('-Xverify:all')+@($fixtureJvm | Where-Object {$_})+@($arg,'-classpath',"$t/host;$mod;$Api",'fixture.Runner',$expected)) | ForEach-Object {Write-Host $_}

        $msg=[IO.File]::ReadAllText($log);if(!$msg.Contains($expected) -or !$msg.Contains('Combat Turbo 0.9.4: Patch states at application load')){throw "missing state in $log"}
        Write-Output "PASS $name e2e $mode"
    }
    RunNative $java @('-Xverify:all','-cp',"$t/host;$mod;$Api",'fixture.NoAgent') | ForEach-Object {Write-Host $_}
    # v0.9.4 E2E: verify runtime CFLH probe under strict vs relaxed verification and on real starfarer_obf.jar
    RunNative $java @('-Xverify:all',$gridArg,'-cp',"$t/wave;$w/agent;$lib",'io.combatturbo.agent.CflhProbeTest','probe','true') | ForEach-Object {Write-Host $_}
    RunNative $java @('-XX:+UnlockDiagnosticVMOptions','-XX:-BytecodeVerificationRemote','-XX:-BytecodeVerificationLocal',$gridArg,'-cp',"$t/wave;$w/agent;$lib",'io.combatturbo.agent.CflhProbeTest','probe','false') | ForEach-Object {Write-Host $_}
    RunNative $java @('-Xverify:all','-cp',"$t/wave;$w/agent;$lib",'io.combatturbo.agent.CflhProbeTest','jar',$core,$expectedProfile) | ForEach-Object {Write-Host $_}

    $base=Join-Path $Root ('build/test-install/'+$name+'-'+[guid]::NewGuid().ToString('N'))
    Mk "$base/mods/starsector-combat-turbo/agent"
    Copy-Item -LiteralPath $agent -Destination "$base/mods/starsector-combat-turbo/agent/combat-turbo-agent.jar"
    [IO.File]::WriteAllText("$base/vmparams","-Xms512m -Xmx4g -classpath starfarer.api.jar com.fs.starfarer.StarfarerLauncher`r`n",[Text.UTF8Encoding]::new($false))
    [IO.File]::WriteAllBytes("$base/fr.vmparams",[Text.Encoding]::UTF8.GetBytes("java -javaagent:faster.jar -classpath x Foo`r`n"))
    [IO.File]::WriteAllBytes("$base/Miko_Rouge.bat",[Text.Encoding]::UTF8.GetBytes("@echo off`r`nrem java -classpath comment`r`necho java -classpath msg com.fs.starfarer.StarfarerLauncher`r`njava -cp other.jar Helper`r`n`"jre/bin/java.exe`" -javaagent:other.jar ^`r`n -classpath x com.fs.starfarer.StarfarerLauncher`r`n"))
    [IO.File]::WriteAllBytes("$base/Miko_Silent.bat",[Text.Encoding]::UTF8.GetBytes("@echo off`njavaw -cp x com.fs.starfarer.StarfarerLauncher`n"))
    $orig=@{};$patched=@{};Get-ChildItem -LiteralPath $base -File | ForEach-Object {$orig[$_.Name]=[IO.File]::ReadAllBytes($_.FullName)}
    RunNative $java @('-jar',$installer,'--dry-run',$base) | ForEach-Object {Write-Host $_}

    foreach($n in $orig.Keys){AssertSame "$base/$n" $orig[$n]}
    if(@(Get-ChildItem -LiteralPath $base -Filter '*.bak-combatturbo-*').Count -ne 0){throw 'dry run left backups'}
    RunNative $java @('-jar',$installer,'--install',$base) | ForEach-Object {Write-Host $_}

    $flag='-javaagent:../mods/starsector-combat-turbo/agent/combat-turbo-agent.jar'
    foreach($n in $orig.Keys){
        $patched[$n]=[IO.File]::ReadAllBytes("$base/$n")
        $str=[Text.Encoding]::UTF8.GetString($patched[$n])
        $expectedFlag=if($n.EndsWith('.bat',[StringComparison]::OrdinalIgnoreCase)){'"-javaagent:%~dp0mods/starsector-combat-turbo/agent/combat-turbo-agent.jar"'}else{$flag}
        if(([regex]::Matches($str,[regex]::Escape($expectedFlag))).Count -ne 1 -or $str -notmatch ([regex]::Escape($expectedFlag)+' -(classpath|cp)\s')){throw "bad insertion: $n"}
    }
    RunNative $java @('-jar',$installer,'--install',$base) | ForEach-Object {Write-Host $_}

    foreach($n in $orig.Keys){AssertSame "$base/$n" $patched[$n]}
    RunNative $java @('-jar',$installer,'--status',$base) | ForEach-Object {Write-Host $_}

    if(@(Get-ChildItem -LiteralPath $base -Filter '*.bak-combatturbo-*').Count -ne 4){throw 'wrong backup count'}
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
    RunNative $java @('-jar',$installer,'--uninstall',$base) | ForEach-Object {Write-Host $_}

    foreach($n in $orig.Keys){AssertSame "$base/$n" $orig[$n]}
    if(@(Get-ChildItem -LiteralPath $base -Filter '*.bak-combatturbo-*').Count -ne 8){throw 'uninstall missing backup'}
    Write-Output "PASS $name installer: 4 launchers, dry-run no writes, install twice, status, uninstall byte-identical, 8 backups"
}
$gateFailures=@()
if($benchTargetMiss.Count){$gateFailures+=("Wave 4 AI test failed (includes 3x scheduler gate): "+($benchTargetMiss -join ", "))}
if($admissionMissing.Count){$gateFailures+=("v0.9.4: missing offline game-profile AI admission result on "+($admissionMissing -join ", ")+". See docs/analysis/10_AI_CALLGRAPH_CONCURRENCY_AUDIT.md.")}
if($waveBlocked.Count){$gateFailures+= ("Release gate blocked: raw Ship.class rejected by stock CheckClassAdapter on "+($waveBlocked -join ", ")+". See WaveTests diagnostics.")}
if($entityBitBlocked.Count){$gateFailures+= ("Release gate blocked on "+($entityBitBlocked -join ", ")+": mixed NaN raw-bit mismatch. All remaining checks completed on both runtimes.")}
Write-Output 'Both JVM regression suites finished.'
if($gateFailures.Count){throw ($gateFailures -join '; ')}
Write-Output 'ALL TESTS PASSED (2/2 runtimes)'
} finally {Stop-Transcript | Out-Null}
} finally {Pop-Location}
} finally {
    $env:TMP=$savedTMP
    $env:TEMP=$savedTEMP
    $env:TMPDIR=$savedTMPDIR
    $env:JAVA_TOOL_OPTIONS=$savedJavaOptions
}
