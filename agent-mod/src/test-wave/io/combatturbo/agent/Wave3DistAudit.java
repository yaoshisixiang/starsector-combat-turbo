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
        Set<String> allowed=Set.of("agent/combat-turbo-agent.jar","jars/combat-turbo-mod.jar","installer/combat-turbo-installer.jar","config/combat_turbo.properties","mod_info.json","README.md","LICENSE","CHANGELOG.md","install.bat","uninstall.bat","install.sh","THIRD-PARTY-ASM.txt");
        try(var files=Files.walk(dist)){var contents=new HashSet<String>();files.filter(Files::isRegularFile).forEach(p->contents.add(dist.relativize(p).toString().replace('\\','/'))); if(!contents.equals(allowed))throw new AssertionError("unexpected dist contents "+contents);}
        try(var siblings=Files.list(dist.toAbsolutePath().getParent())) { if(siblings.count()!=1)throw new AssertionError("stale files alongside built mod in dist"); }
        for(var pair:Map.of("agent/combat-turbo-agent.jar","agent","jars/combat-turbo-mod.jar","mod","installer/combat-turbo-installer.jar","installer").entrySet()){
            boolean agent=pair.getValue().equals("agent"); Set<String> production=new TreeSet<>(), found=new TreeSet<>();
            var base=build.resolve(pair.getValue());
            try(var files=Files.walk(base)){files.filter(p->p.toString().endsWith(".class")).forEach(p->production.add(base.relativize(p).toString().replace('\\','/')));}
            try(var jar=new JarFile(dist.resolve(pair.getKey()).toFile())){
                int major=0,shaded=0,classes=0;
                if(agent&&!"0.9.5".equals(jar.getManifest().getMainAttributes().getValue("Implementation-Version")))throw new AssertionError("manifest version");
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
        if(!json.matches("(?s).*?\"version\"\\s*:\\s*\"0\\.9\\.5\".*"))throw new AssertionError("mod_info version");
        if(!json.matches("(?s).*?\"utility\"\\s*:\\s*\"true\".*"))throw new AssertionError("mod_info utility flag");
        String version = "(?:0\\.98a-RC8|0\\.98\\.5a-RC10)";
        if(args.length>2) version = java.util.regex.Pattern.quote(args[2]);
        if(!json.matches("(?s).*?\"gameVersion\"\\s*:\\s*\""+version+"\".*"))throw new AssertionError("mod_info gameVersion");
        if(!readme.contains("0.98a-RC8")||!readme.contains("0.98.5a-RC10")||
           !Files.readString(dist.resolve("CHANGELOG.md")).contains("## 0.9.5"))throw new AssertionError("dual release docs");
        Properties props=new Properties();try(var reader=Files.newBufferedReader(dist.resolve("config/combat_turbo.properties"))){props.load(reader);}
        Set<String> perf = Set.of("collision-grid","listener-range-fastpath","ship-advance-empty-modules-guard","repo-getlist-cache","fow-reveal-zero-alloc","fow-engine-cache","ship-advance-commands-fastpath","ai-incoming-threat-nocopy","ai-threat-eval-fastloop","fleet-manager-deployed-index","attack-ai-fastpath","tesselator-bounds-cache","damage-color-cache","entities-a-no-boxing","task-manager-readonly-view");
        Set<String> defaultOnConfig = Set.of("wave4-ai-parallel-loop","wave4-ai-guard-profiler","wave4-ai-guard-oo0o","wave4-ai-guard-attack-flag","wave4-ai-guard-bounds","wave4-ai-guard-mutable-stat","wave4-ai-guard-stat-bonus","wave4-ai-guard-ai-flags","wave4-ai-guard-ship-target","wave4-ai-guard-custom-data","wave4-ai-guard-timeout-map","wave4-ai-guard-behavior-commit","wave4-ai-guard-dynamic-stats","fighter-ai-target-wing-fastpath","fighter-ai-returning-race-guard","fighter-ai-leader-threat-snapshot","fighter-ai-missile-squad-cache","campaign-market-fastpath","campaign-entity-scripts-empty-guard","campaign-memory-empty-guard");
        Set<String> actual = new HashSet<>();
        for (String k:props.stringPropertyNames()) if (k.startsWith("patch.")) actual.add(k.substring(6).replaceFirst("\\.enabled$",""));
        Set<String> expect=new HashSet<>(perf);expect.addAll(defaultOnConfig);expect.add("mod-profiler");
        if(!actual.equals(expect)||!"false".equals(props.getProperty("patch.mod-profiler")))throw new AssertionError("unexpected switch set "+actual);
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
        expectedRegistered.add("mod-profiler");expectedRegistered.addAll(Config.RETIRED_EXPERIMENTAL);
        if(perf.size()+defaultOnConfig.size()!=35)throw new AssertionError("expected 35 default-on patches");
        var config = new Config(props);
        for (var patch : registered) {
            String id = patch.id();
            String key = "combatturbo.patch." + id;
            boolean render=Config.WAVE5_RENDER.contains(id), campaign5=Config.WAVE5_CAMPAIGN.contains(id);
            boolean retired=Config.RETIRED_EXPERIMENTAL.contains(id);
            String group = "combatturbo.patch." + (render ? "wave5-render" :
                campaign5 ? "wave5-campaign" : id.startsWith("wave4-ai-") ? "wave4-ai" :
                id.startsWith("fighter-ai-") ? "fighter-ai" : "wave4-campaign");
            String legacyKey="combatturbo.patch.wave4-campaign";
            String savedLegacy=campaign5?System.clearProperty(legacyKey):null;
            String savedKey = System.clearProperty(key), savedGroup = System.clearProperty(group);
            boolean expectedDefault = defaultOnConfig.contains(id);
            try {
                if (!actualWave4.add(id) || config.enabled(patch) != expectedDefault ||
                    (!retired&&!Boolean.toString(expectedDefault).equals(props.getProperty("patch."+id)))) throw new AssertionError("Wave 4 default: "+id);
                if(!retired&&(render||campaign5)&&(patch.defaultEnabled()!=expectedDefault||!readme.contains("patch."+id)))
                    throw new AssertionError("Undocumented or incorrect built-in default for Wave 5 patch: "+id);
                if(retired){
                    if(System.getProperty("combatturbo.patch."+id+".enabled")!=null)throw new AssertionError("stale retired .enabled override: "+id);
                    if(campaign5){
                        System.setProperty(legacyKey,"true");
                        if(config.enabled(patch))throw new AssertionError("retired legacy campaign opt-in: "+id);
                    }
                    System.setProperty(group,"true");
                    if(config.enabled(patch))throw new AssertionError("retired group override: "+id);
                    System.setProperty(key,"true");
                    if(config.enabled(patch))throw new AssertionError("retired individual override: "+id);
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
        System.out.println("W094AUDIT versions agree (0.9.5); utility=true; LICENSE+CHANGELOG present; retired config keys absent; 35 default-on verified; mod-profiler default off; experimental overrides ignored; overrides verified");
    }
}
