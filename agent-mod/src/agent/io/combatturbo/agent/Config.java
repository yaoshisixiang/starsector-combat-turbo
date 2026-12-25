package io.combatturbo.agent;
import java.io.*;
import java.nio.file.*;
import java.util.*;
class Config {
    // Public configuration IDs (properties: patch.<id>, VM overrides: -Dcombatturbo.patch.<id>).
    static final String TESSELATOR_BOUNDS="tesselator-bounds-cache", DAMAGE_COLOR="damage-color-cache",
        ENTITIES_NO_BOXING="entities-a-no-boxing", TASK_READONLY="task-manager-readonly-view";
    private static final Set<String> CAMPAIGN = Set.of("mod-profiler", "campaign-market-fastpath");
    static final Set<String> WAVE5_CAMPAIGN=Set.of("campaign-entity-scripts-empty-guard", "campaign-memory-empty-guard");
    static final Set<String> RETIRED_EXPERIMENTAL=Set.of("render-sprite-batch", "render-engine-flame-batch", "campaign-pattern-cache", "campaign-reach-economy-cache", "campaign-fleet-broadphase");
    private static final Set<String> RETIRED_EXPERIMENTAL_WARNED=java.util.concurrent.ConcurrentHashMap.newKeySet();
    // Old panel saves contain these 15 individual combat keys, but no fleet-set key.
    private static final String FLEET_KEY="patch.ai-fleet-strength-sets";
    private static final Set<String> OLD_COMBAT_KEYS=Set.of(
        "patch.collision-grid.enabled","patch.listener-range-fastpath.enabled","patch.ship-advance-empty-modules-guard.enabled",
        "patch.repo-getlist-cache.enabled","patch.fow-reveal-zero-alloc","patch.fow-engine-cache",
        "patch.ship-advance-commands-fastpath","patch.ai-incoming-threat-nocopy","patch.ai-threat-eval-fastloop",
        "patch.fleet-manager-deployed-index","patch.attack-ai-fastpath","patch.tesselator-bounds-cache",
        "patch.damage-color-cache","patch.entities-a-no-boxing","patch.task-manager-readonly-view");
    private final Properties p;
    Config(Properties p){this.p=new Properties();this.p.putAll(p);}
    static void warn(String message){TurboRuntime.log(java.util.logging.Level.WARNING,message);}
    static Config load(Path f){
        Properties p=new Properties();
        readFileInto(p,f,true);
        return new Config(p);
    }
    static Config load(Path baseFile,Path userOverrideFile){
        Properties p=new Properties();
        readFileInto(p,baseFile,true);
        System.clearProperty("io.combatturbo.userConfigLoaded");
        System.clearProperty("io.combatturbo.userConfigPath");
        if(userOverrideFile!=null){
            Path normalized=userOverrideFile.toAbsolutePath().normalize();
            System.setProperty("io.combatturbo.userConfigPath",normalized.toString());
            if(Files.isRegularFile(normalized)){
                Properties u=new Properties();
                boolean ok=readFileInto(u,normalized,false);
                if(ok){
                    if(!u.containsKey(FLEET_KEY+".enabled")){
                        if(u.containsKey(FLEET_KEY))p.remove(FLEET_KEY+".enabled");
                        else if(!Collections.disjoint(u.keySet(),OLD_COMBAT_KEYS)){
                            String inherited=u.getProperty("patch.collision-grid.enabled",
                                u.getProperty("patch.fow-reveal-zero-alloc",u.getProperty("patch.tesselator-bounds-cache","true")));
                            p.remove(FLEET_KEY+".enabled");p.setProperty(FLEET_KEY,inherited);
                        }
                    }
                    p.putAll(u);
                }
                System.setProperty("io.combatturbo.userConfigLoaded",Boolean.toString(ok));
            }else{
                System.setProperty("io.combatturbo.userConfigLoaded","false");
            }
        }else{
            System.setProperty("io.combatturbo.userConfigLoaded","false");
        }
        return new Config(p);
    }
    static Path resolveUserOverridePath(Path modRoot){
        if(Boolean.getBoolean("combatturbo.ignoreUserConfig"))return null;
        String explicit=System.getProperty("combatturbo.userConfig");
        if(explicit!=null)return explicit.isBlank()?null:Path.of(explicit).toAbsolutePath().normalize();
        String saves=System.getProperty("com.fs.starfarer.settings.paths.saves");
        if(saves!=null&&!saves.isBlank()){
            Path common=Path.of(saves).toAbsolutePath().normalize().resolve("common");
            Path dataFile=common.resolve("combat_turbo_user.properties.data");
            Path plainFile=common.resolve("combat_turbo_user.properties");
            return !Files.isRegularFile(dataFile)&&Files.isRegularFile(plainFile)?plainFile:dataFile;
        }
        if(modRoot!=null){
            Path modsDir=modRoot.getParent();
            if(modsDir!=null&&modsDir.getFileName()!=null&&"mods".equalsIgnoreCase(modsDir.getFileName().toString())){
                Path gameRoot=modsDir.getParent();
                if(gameRoot!=null){
                    Path common=gameRoot.resolve("saves/common");
                    Path dataFile=common.resolve("combat_turbo_user.properties.data");
                    Path plainFile=common.resolve("combat_turbo_user.properties");
                    if(Files.isRegularFile(dataFile))return dataFile;
                    if(Files.isRegularFile(plainFile))return plainFile;
                    if(Files.isDirectory(gameRoot.resolve("saves")))return dataFile;
                }
            }
        }
        return null;
    }
    private static boolean readFileInto(Properties p,Path f,boolean isBase){
        try(var r=new PushbackReader(Files.newBufferedReader(f),1)){
            int first=r.read(); if(first!=-1&&first!=0xfeff)r.unread(first);
            try(var lines=new BufferedReader(r)){
                String line;StringBuilder logical=new StringBuilder();int number=0;
                while((line=lines.readLine())!=null){
                    number++;boolean comment=logical.length()==0&&(line.stripLeading().startsWith("#")||line.stripLeading().startsWith("!"));
                    logical.append(line).append('\n');
                    int i=line.length();while(i>0&&line.charAt(i-1)=='\\')i--;
                    if(!comment&&((line.length()-i)&1)!=0)continue;
                    loadLine(p,logical,f,number);logical.setLength(0);
                }
                if(logical.length()!=0)loadLine(p,logical,f,number);
            }
            if(isBase)System.clearProperty("io.combatturbo.configWarning");
            return true;
        }catch(IOException|SecurityException e){
            if(isBase){
                p.clear();String reason="Cannot read "+f+": "+e+"; using built-in defaults";
                System.setProperty("io.combatturbo.configWarning",reason);warn(reason);
            }else{
                warn("Cannot read user override "+f+": "+e+"; retaining base config");
            }
            return false;
        }
    }
    static void loadLine(Properties p,StringBuilder s,Path f,int line)throws IOException{
        try{p.load(new StringReader(s.toString()));}
        catch(IllegalArgumentException e){warn(f+":"+line+": skipping malformed property: "+e.getMessage());}
    }
    private static Boolean parse(String key,String value){
        String s=value.trim();
        if(s.equalsIgnoreCase("true"))return true;
        if(s.equalsIgnoreCase("false"))return false;
        warn("Invalid boolean "+key+"="+value+"; using default");return null;
    }
    boolean bool(String key,boolean def){
        String s=p.getProperty(key);if(s==null)return def;
        Boolean parsed=parse(key,s);return parsed!=null?parsed:def;
    }
    String get(String k,String d){return p.getProperty(k,d).trim();}
    private boolean patchEnabled(CombatPatch patch){
        return requested(patch.id(),patch.defaultEnabled());
    }
    private boolean requested(String id,boolean defaultOn){
        String opt=switch(id){
            case "ai-escort-single-read","ai-escort-single-read-sequence" -> "escortSnapshot";
            case "ai-threat-memo" -> "threatCache"; case "ai-fast-flag-slots" -> "fastFlags";
            case "ai-fast-dynamic-stats","ai-fast-dynamic-dp" -> "fastDynamicStats";
            case "ai-fast-weapon-tag" -> "fastWeaponTag";default -> null;};
        if(opt!=null&&!Boolean.parseBoolean(System.getProperty("combatturbo.ai."+opt,"true")))return false;
        boolean enabled=requestedCore(id,defaultOn);
        if(RETIRED_EXPERIMENTAL.contains(id)&&!Boolean.getBoolean("combatturbo.dev.allowRetiredExperimental")){
            if(enabled&&RETIRED_EXPERIMENTAL_WARNED.add(id)){
                warn("Patch "+id+" is retired in v0.9.5 and ignored unless -Dcombatturbo.dev.allowRetiredExperimental=true is set; remove obsolete patch."+id+" settings.");
            }
            return false;
        }
        return enabled;
    }
    boolean requestedCore(String id,boolean defaultOn){
        String k="patch."+id;
        String sys=System.getProperty("combatturbo."+k);
        if(sys==null)sys=System.getProperty("combatturbo."+k+".enabled");
        if(sys!=null){
            Boolean parsed=parse("combatturbo."+k,sys);if(parsed!=null)return parsed;
        }
        boolean guard=id.startsWith("wave4-ai-guard-"), ai=guard||id.equals("wave4-ai-parallel-loop");
        // A concrete loop switch activates its required hardening under the same
        // precedence as the loop itself. An explicit VM guard override still wins.
        if(guard && requested("wave4-ai-parallel-loop",false))return true;
        String group=ai?"wave4-ai":
            id.startsWith("fighter-ai-")?"fighter-ai":
            WAVE5_CAMPAIGN.contains(id)?"wave5-campaign":
            CAMPAIGN.contains(id)?"wave4-campaign":null;
        if(group!=null){
            Boolean grouped=groupOverride(group);
            if(grouped!=null)return grouped;
            if(group.equals("wave5-campaign")){
                Boolean legacy=groupOverride("wave4-campaign");
                if(legacy!=null)return legacy;
            }
        }
        return p.containsKey(k+".enabled")?bool(k+".enabled",defaultOn):bool(k,defaultOn);
    }
    private static Boolean groupOverride(String group){
        String key="combatturbo.patch."+group;
        String s=System.getProperty(key);
        return s==null?null:parse(key,s);
    }
    boolean enabled(CombatPatch patch){
        if(patch.id().equals("wave4-ai-guard-ship-target"))
            io.combatturbo.agent.ai.SharedStatePatches.bindSpriteRequest(patch,requested("render-v2-sprite",false));
        return bool("enabled",true)&&bool("verify.bytecode",true)&&patchEnabled(patch)&&(!(patch instanceof MethodTimingProbe)||bool("telemetry.enabled",false));}
}
