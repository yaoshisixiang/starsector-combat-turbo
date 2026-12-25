package io.combatturbo.agent;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;

/** Inspect symbolic references, not inert matcher strings naming targets. */
public final class Wave3DistAudit {
    public static void main(String[] args)throws Exception {
        Path dist=Path.of(args[0]),build=Path.of(args[1]);
        Set<String> allowed=Set.of("agent/combat-turbo-agent.jar","jars/combat-turbo-mod.jar","installer/combat-turbo-installer.jar","config/combat_turbo.properties","mod_info.json","README.md","LICENSE","CHANGELOG.md","install.bat","tune.bat","uninstall.bat","install.sh","THIRD-PARTY-ASM.txt");
        try(var files=Files.walk(dist)){var contents=new HashSet<String>();files.filter(Files::isRegularFile).forEach(p->contents.add(dist.relativize(p).toString().replace('\\','/'))); if(!contents.equals(allowed))throw new AssertionError("unexpected dist contents "+contents);}
        try(var siblings=Files.list(dist.toAbsolutePath().getParent())) { if(siblings.count()!=1)throw new AssertionError("stale files alongside built mod in dist"); }
        for(var pair:Map.of("agent/combat-turbo-agent.jar","agent","jars/combat-turbo-mod.jar","mod","installer/combat-turbo-installer.jar","installer").entrySet()){
            boolean agent=pair.getValue().equals("agent"); Set<String> production=new TreeSet<>(), found=new TreeSet<>();
            var base=build.resolve(pair.getValue());
            try(var files=Files.walk(base)){files.filter(p->p.toString().endsWith(".class")).forEach(p->production.add(base.relativize(p).toString().replace('\\','/')));}
            try(var jar=new JarFile(dist.resolve(pair.getKey()).toFile())){
                int major=0,shaded=0,classes=0;
                if(agent&&!"1.0.0".equals(jar.getManifest().getMainAttributes().getValue("Implementation-Version")))throw new AssertionError("manifest version");
                if(agent&&!"true".equalsIgnoreCase(jar.getManifest().getMainAttributes().getValue("Can-Retransform-Classes")))throw new AssertionError("manifest retransform capability");
                for(var entry:Collections.list(jar.entries())){
                    String name=entry.getName();if(!name.endsWith(".class"))continue;
                    if(agent && name.matches("io/combatturbo/agent/ai/(?:CombatFrameSnapshot|FrozenSpatialGrid|GridReader|IdentityOrdinals|SnapshotPatch|SparseCsrGrid|SparseFrameResults|Wave4Snapshot|Wave4SnapshotCapture)(?:\\$[^/]*)?\\.class"))throw new AssertionError("obsolete AI snapshot class: "+name);
                    byte[] bytes;try(var in=jar.getInputStream(entry)){bytes=in.readAllBytes();}
                    ClassReader r=new ClassReader(bytes);int v=r.readUnsignedShort(6);major=Math.max(major,v);classes++;
                    if(v>61||!name.equals(r.getClassName()+".class")||name.matches("^(com/fs/|org/lwjgl/|org/objectweb/asm/|fixture/).*"))throw new AssertionError(name);
                    if(agent&&name.startsWith("io/combatturbo/shaded/org/objectweb/asm/"))shaded++;
                    else if(!production.contains(name)||!found.add(name))throw new AssertionError("non-production class "+name);
                    if(name.startsWith("io/combatturbo/mod/")){
                        r.accept(new ClassVisitor(Opcodes.ASM9) {
                            @Override public MethodVisitor visitMethod(int access,String method,String descriptor,String signature,String[] exceptions) {
                                return new MethodVisitor(Opcodes.ASM9) {
                                    @Override public void visitMethodInsn(int op,String owner,String called,String desc,boolean itf) {
                                        if(owner.startsWith("java/lang/reflect/")||owner.startsWith("java/lang/invoke/MethodHandles")||owner.equals("java/lang/ClassLoader")||
                                           owner.equals("java/lang/Class")&&(called.equals("forName")||called.equals("newInstance")||called.startsWith("getDeclared")||
                                           called.startsWith("getConstructor")||called.startsWith("getField")||called.startsWith("getMethod")))
                                            throw new AssertionError("mod bridge reflection: "+owner+"."+called);
                                    }
                                };
                            }
                        },0);
                    }
                    if(agent){
                        Remapper refs=new Remapper(){@Override public String map(String n){
                            if(n.startsWith("com/fs/")||n.startsWith("org/lwjgl/")||n.startsWith("org/objectweb/asm/")||n.startsWith("fixture/"))throw new AssertionError(name+" links to "+n);
                            return n;
                        }};
                        r.accept(new ClassRemapper(new ClassWriter(0),refs),0);
                        char[] buf=new char[r.getMaxStringLength()];
                        for(int i=1;i<r.getItemCount();i++){int pos=r.getItem(i);
                            if(pos>0&&r.readByte(pos-1)==7){String cn=r.readUTF8(pos,buf); if(cn.startsWith("["))refs.mapDesc(cn);else refs.map(cn);}}
                    }
                }
                if(!production.equals(found)||agent&&shaded==0)throw new AssertionError("dist/source mismatch "+pair+" "+production.removeAll(found));
                System.out.printf("W060AUDIT %s classes=%d shaded=%d maxMajor=%d production-set exact; symbol/constant-pool check=%s%n",pair.getKey(),classes,shaded,major,agent?"PASS":"non-agent (mod may import API)");
            }
        }
        String readme=Files.readString(dist.resolve("README.md")),json=Files.readString(dist.resolve("mod_info.json"));
        if(!json.matches("(?s).*?\"version\"\\s*:\\s*\"1\\.0\\.0\".*"))throw new AssertionError("mod_info version");
        if(!json.matches("(?s).*?\"utility\"\\s*:\\s*\"true\".*"))throw new AssertionError("mod_info utility flag");
        String version = "(?:0\\.98a-RC8|0\\.98\\.5a-RC10)";
        if(args.length>2) version = java.util.regex.Pattern.quote(args[2]);
        if(!json.matches("(?s).*?\"gameVersion\"\\s*:\\s*\""+version+"\".*"))throw new AssertionError("mod_info gameVersion");
        if(!readme.contains("0.98a-RC8")||!readme.contains("0.98.5a-RC10")||
           !Files.readString(dist.resolve("CHANGELOG.md")).contains("## 1.0.0"))throw new AssertionError("dual release docs");
        Properties props=new Properties();try(var reader=Files.newBufferedReader(dist.resolve("config/combat_turbo.properties"))){props.load(reader);}
        Path over=Files.createTempFile(build,"fleet-user-", ".properties");
        try{
            String old15="patch.collision-grid.enabled=false\n"+
                "patch.listener-range-fastpath.enabled=false\n"+
                "patch.ship-advance-empty-modules-guard.enabled=false\n"+
                "patch.repo-getlist-cache.enabled=false\n"+
                "patch.fow-reveal-zero-alloc=false\n"+
                "patch.fow-engine-cache=false\n"+
                "patch.ship-advance-commands-fastpath=false\n"+
                "patch.ai-incoming-threat-nocopy=false\n"+
                "patch.ai-threat-eval-fastloop=false\n"+
                "patch.fleet-manager-deployed-index=false\n"+
                "patch.attack-ai-fastpath=false\n"+
                "patch.tesselator-bounds-cache=false\n"+
                "patch.damage-color-cache=false\n"+
                "patch.entities-a-no-boxing=false\n"+
                "patch.task-manager-readonly-view=false\n";
            String[] overrides={"", "patch.ai-fleet-strength-sets=true\n","patch.ai-fleet-strength-sets=false\n",
                "patch.ai-fleet-strength-sets.enabled=true\n","patch.ai-fleet-strength-sets=true\npatch.ai-fleet-strength-sets.enabled=false\n"};
            boolean[] expected={false,true,false,true,false};
            for(int i=0;i<overrides.length;i++){
                Files.writeString(over,old15+overrides[i]);var cfg=Config.load(dist.resolve("config/combat_turbo.properties"),over);
                if(cfg.requestedCore("ai-fleet-strength-sets",true)!=expected[i]||cfg.enabled(new AiFleetStrengthSetPatch())!=expected[i])
                    throw new AssertionError("agent fleet migration "+i);
            }
            for(String[] row:new String[][]{{"patch.collision-grid.enabled=false\npatch.fow-reveal-zero-alloc=true","false"},
                {"patch.fow-reveal-zero-alloc=false\npatch.tesselator-bounds-cache=true","false"},
                {"patch.tesselator-bounds-cache=false","false"},{"patch.damage-color-cache=false","true"}}){
                Files.writeString(over,row[0]);if(Config.load(dist.resolve("config/combat_turbo.properties"),over).enabled(new AiFleetStrengthSetPatch())!=Boolean.parseBoolean(row[1]))
                    throw new AssertionError("priority "+row[0]);
            }
        }finally{Files.deleteIfExists(over);}
        System.out.println("PASS agent fleet migration: requestedCore/enabled agree on old-15 and explicit bare/suffix priority");
        Set<String> perf = Set.of("collision-grid","listener-range-fastpath","ship-advance-empty-modules-guard","repo-getlist-cache","fow-reveal-zero-alloc","fow-engine-cache","ship-advance-commands-fastpath","ai-incoming-threat-nocopy","ai-fleet-strength-sets","ai-threat-eval-fastloop","fleet-manager-deployed-index","attack-ai-fastpath","tesselator-bounds-cache","damage-color-cache","entities-a-no-boxing","task-manager-readonly-view");
        Set<String> defaultOnConfig = Set.of("ai-escort-single-read","ai-escort-single-read-sequence","ai-threat-memo","ai-fast-flag-slots","ai-fast-dynamic-stats","ai-fast-dynamic-dp","ai-fast-weapon-tag","ai-listener-manager-fastbits","ai-ship-shuttlepod-cache","ai-ship-weapon-summary","geom-scalar-fastpath","wave4-ai-parallel-loop","wave4-ai-guard-profiler","wave4-ai-guard-oo0o","wave4-ai-guard-attack-flag","wave4-ai-guard-bounds","wave4-ai-guard-mutable-stat","wave4-ai-guard-stat-bonus","wave4-ai-guard-ai-flags","wave4-ai-guard-ship-target","wave4-ai-guard-custom-data","wave4-ai-guard-timeout-map","wave4-ai-guard-behavior-commit","wave4-ai-guard-dynamic-stats","fighter-ai-target-wing-fastpath","fighter-ai-returning-race-guard","fighter-ai-leader-threat-snapshot","fighter-ai-missile-squad-cache","campaign-market-fastpath","campaign-entity-scripts-empty-guard","campaign-memory-empty-guard");
        Set<String> actual = new HashSet<>();
        for (String k:props.stringPropertyNames()) if (k.startsWith("patch.")) actual.add(k.substring(6).replaceFirst("\\.enabled$",""));
        Set<String> expect=new HashSet<>(perf);expect.addAll(defaultOnConfig);expect.add("mod-profiler");expect.add("wave4-ai-deferred-system-ai");expect.add("render-contrail-cull");expect.add("render-shaderlib-cache");
        if(!actual.equals(expect)||!"false".equals(props.getProperty("patch.mod-profiler"))||!"true".equals(props.getProperty("patch.ai-ship-shuttlepod-cache"))||!"true".equals(props.getProperty("patch.ai-ship-weapon-summary"))||!"false".equals(props.getProperty("patch.wave4-ai-deferred-system-ai"))||!"false".equals(props.getProperty("patch.render-contrail-cull"))||!"false".equals(props.getProperty("patch.render-shaderlib-cache"))||!"true".equals(props.getProperty("patch.geom-scalar-fastpath")))throw new AssertionError("unexpected switch set "+actual);
        if(props.containsKey("telemetry.enabled")||props.containsKey("patch.method-timing.enabled")||props.containsKey("patch.method-timing"))throw new AssertionError("removed method-timing/telemetry keys still present");
        for(String id:Config.RETIRED_EXPERIMENTAL){
            if(props.containsKey("patch."+id)||props.containsKey("patch."+id+".enabled"))throw new AssertionError("retired config key still present: "+id);
        }
        for(String id:perf){
            String k="patch."+id;
            if(!readme.contains(k)||!"true".equals(props.getProperty(k,props.getProperty(k+".enabled"))))throw new AssertionError(k);
        }
        var registered=AgentMain.patches(true).stream()
            .filter(p->!perf.contains(p.id())&&!p.id().equals("method-timing")).toList();
        Set<String> actualWave4 = new HashSet<>();
        Set<String> expectedRegistered=new HashSet<>(defaultOnConfig);
        expectedRegistered.add("mod-profiler");expectedRegistered.add("wave4-ai-deferred-system-ai");expectedRegistered.add("render-contrail-cull");expectedRegistered.add("render-shaderlib-cache");
        if(perf.size()+defaultOnConfig.size()!=47)throw new AssertionError("expected 47 default-on patches");
        var config = new Config(props);
        for (var patch : registered) {
            String id = patch.id();
            String key = "combatturbo.patch." + id;
            boolean campaign5=Config.WAVE5_CAMPAIGN.contains(id);
            String group = "combatturbo.patch." + (campaign5 ? "wave5-campaign" : id.startsWith("wave4-ai-") ? "wave4-ai" :
                id.startsWith("fighter-ai-") ? "fighter-ai" : "wave4-campaign");
            String legacyKey="combatturbo.patch.wave4-campaign";
            String savedLegacy=campaign5?System.clearProperty(legacyKey):null;
            String savedKey = System.clearProperty(key), savedGroup = System.clearProperty(group);
            boolean expectedDefault = defaultOnConfig.contains(id);
            try {
                if (!actualWave4.add(id) || config.enabled(patch) != expectedDefault ||
                    !Boolean.toString(expectedDefault).equals(props.getProperty("patch."+id))) throw new AssertionError("Wave 4 default: "+id);
                if(campaign5&&(patch.defaultEnabled()!=expectedDefault||!readme.contains("patch."+id)))
                    throw new AssertionError("Undocumented or incorrect built-in default for Wave 5 patch: "+id);
                if("wave4-ai-deferred-system-ai".equals(id)||"render-contrail-cull".equals(id)||"render-shaderlib-cache".equals(id)){
                    System.setProperty(group,"true");if(config.enabled(patch))throw new AssertionError("opt-in inherited unrelated group");
                    System.setProperty(key,"true");if(!config.enabled(patch))throw new AssertionError("opt-in independent opt-in failed");
                }else if("ai-listener-manager-fastbits".equals(id)||"ai-ship-shuttlepod-cache".equals(id)||"ai-ship-weapon-summary".equals(id)||"geom-scalar-fastpath".equals(id)){
                    System.setProperty(group,"false");if(!config.enabled(patch))throw new AssertionError("promoted patch inherited unrelated group");
                    System.setProperty(key,"false");if(config.enabled(patch))throw new AssertionError("promoted patch individual disable failed");
                    System.setProperty(key,"true");if(!config.enabled(patch))throw new AssertionError("promoted patch individual enable failed");
                }else {
                    if(campaign5){
                        System.setProperty(legacyKey,"true");
                        if(!config.enabled(patch))throw new AssertionError("legacy campaign opt-in: "+id);
                        System.setProperty(group,"false");
                        if(config.enabled(patch))throw new AssertionError("Wave 5 group precedence: "+id);
                    }
                    System.setProperty(group, "true");
                    if (!config.enabled(patch)) throw new AssertionError("Wave 4 group override: "+id);
                    System.setProperty(key, "false");
                    if (config.enabled(patch)) throw new AssertionError("Wave 4 individual precedence: "+id);
                    System.setProperty(group, "false"); System.setProperty(key, "true");
                    if (!config.enabled(patch)) throw new AssertionError("Wave 4 VM override: "+id);
                }
            } finally {
                if(campaign5){
                    if(savedLegacy==null)System.clearProperty(legacyKey);else System.setProperty(legacyKey,savedLegacy);
                }
                if (savedKey == null) System.clearProperty(key); else System.setProperty(key, savedKey);
                if (savedGroup == null) System.clearProperty(group); else System.setProperty(group, savedGroup);
            }
        }
        if (!expectedRegistered.equals(actualWave4)) throw new AssertionError("Wave 4/5 registration: "+actualWave4);
        Path staleOver=Files.createTempFile(build,"stale-user-",".properties");
        try{
            Files.writeString(staleOver,"patch.render-sprite-batch=true\npatch.render-engine-flame-batch=true\npatch.render-v2-diag=true\npatch.render-v2-engine=true\npatch.render-v2-corridor=true\npatch.render-v2-sprite=true\npatch.shaderlib-missile-render-cache.enabled=true\npatch.shaderlib-texture-key-cache.enabled=true\npatch.shaderlib-weapon-texture-cache.enabled=true\npatch.lunalib-settings-boolean-cache.enabled=true\npatch.campaign-pattern-cache=true\npatch.campaign-reach-economy-cache=true\npatch.campaign-fleet-broadphase=true\npatch.ai-threat-los-scalar=true\npatch.ai-threat-memo-exclusive=true\npatch.ai-hulk-los-fastscan=true\n");
            var staleCfg=Config.load(dist.resolve("config/combat_turbo.properties"),staleOver);
            int enabledCount=0;
            for(var p:AgentMain.patches(true))if(staleCfg.enabled(p))enabledCount++;
            if(enabledCount!=47)throw new AssertionError("stale removed keys altered enabled count: "+enabledCount);
            if(staleCfg.requestedCore("campaign-pattern-cache",false)!=true)throw new AssertionError("sanity check");
        }finally{Files.deleteIfExists(staleOver);}
        System.out.println("W094AUDIT versions agree (1.0.0); utility=true; LICENSE+CHANGELOG present; retired/dead config keys absent; 47 default-on verified; 4 opt-ins default off (mod-profiler, wave4-ai-deferred-system-ai, render-contrail-cull, render-shaderlib-cache); stale user keys ignored; overrides verified");
    }
}
