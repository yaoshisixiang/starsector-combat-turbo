package io.combatturbo.agent;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.instrument.Instrumentation;
import java.lang.management.ManagementFactory;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.CodeSource;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.stream.Stream;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.Manifest;

/** Premain entry point with startup conflict guards before any transformer can be registered. */
public final class CombatTurboPremain {
    private CombatTurboPremain(){}
    static final String LOADED_PROPERTY="io.combatturbo.agent.loaded";
    private static final String CONFLICT_PROPERTY="io.combatturbo.conflictDisabled";
    private static final String CODE_PROPERTY="io.combatturbo.conflictCode";
    private static final String DETAIL_PROPERTY="io.combatturbo.conflictDetail";
    static final String DIAG_MOD_CONFLICTS_PROPERTY="io.combatturbo.diag.modConflicts";
    private static final AtomicBoolean LOADED=new AtomicBoolean();
    private static volatile boolean conflictDisabled;
    private static volatile Path detectedModsDir;
    private static final String[] STARCORE_TOKENS={"galaxy-kernel","galaxy_kernel","starcore","star-core","star_core"};
    private static final String[] SSOPTIMIZER_TOKENS={"ssoptimizer","ss-optimizer","ss_optimizer"};
    private record AgentHit(String token,String source,String jarPath){}
    private record ConflictInfo(String code,String detail,String jarPath){}

    public static void premain(String options,Instrumentation inst){
        try{
            if(!guardPremain(options,inst))return;
        }catch(Throwable failure){
            reportGuardFailure(options,failure);
            return;
        }
        AgentMain.runPremain(options,inst);
    }

    static void setRoot(Path root){
        try{
            Path mods=locateModsDir(root);
            if(mods!=null)detectedModsDir=mods;
        }catch(Throwable ignored){}
    }

    /** Shared guard for the public premain and direct AgentMain entry. */
    static boolean guardPremain(String options,Instrumentation inst){
        if(conflictDisabled||Boolean.getBoolean(CONFLICT_PROPERTY)){
            String code=System.getProperty(CODE_PROPERTY,"conflict");
            String detail=System.getProperty(DETAIL_PROPERTY,"Combat Turbo disabled after an earlier startup conflict");
            writeError(options,code,detail);
            System.setProperty("io.combatturbo.inactiveReason",code+": "+detail);
            return false;
        }
        if(Boolean.getBoolean(LOADED_PROPERTY)||!LOADED.compareAndSet(false,true)){
            latchConflict(options,"duplicate","Combat Turbo agent is already loaded in this JVM",null);
            return false;
        }
        System.setProperty(LOADED_PROPERTY,"true");
        ConflictInfo conflict=detectConflict();
        if(conflict!=null){
            latchConflict(options,conflict.code(),conflict.detail(),conflict.jarPath());
            return false;
        }
        return true;
    }

    private static void latchConflict(String options,String code,String detail,String jarPath){
        conflictDisabled=true;
        System.setProperty(CONFLICT_PROPERTY,"true");
        System.setProperty(CODE_PROPERTY,code);
        System.setProperty(DETAIL_PROPERTY,detail);
        System.setProperty("io.combatturbo.inactiveReason",code+": "+detail);
        try{
            Path mods=detectedModsDir!=null?detectedModsDir:locateModsDir(agentRoot(CombatTurboPremain.class));
            String resolved=jarPath!=null&&!jarPath.isBlank()?resolveModNameForJar(jarPath,mods):code;
            TurboRuntime.recordModConflict("PREMAIN_AGENT",resolved,"premain",code+": "+detail);
        }catch(Throwable ignored){}
        writeError(options,code,detail);
    }

    static void resetForTests(){
        LOADED.set(false);
        conflictDisabled=false;
        detectedModsDir=null;
        System.clearProperty(LOADED_PROPERTY);
        System.clearProperty(CONFLICT_PROPERTY);
        System.clearProperty(CODE_PROPERTY);
        System.clearProperty(DETAIL_PROPERTY);
        System.clearProperty(DIAG_MOD_CONFLICTS_PROPERTY);
        System.clearProperty("io.combatturbo.inactiveReason");
        TurboRuntime.resetDiagForTests();
    }

    static void reportGuardFailure(String options,Throwable failure){
        String detail="premain guard failed before installation: "+failure;
        System.setProperty("io.combatturbo.inactiveReason","AGENT_GUARD_FAILURE: "+detail);
        writeError(options,"AGENT_GUARD_FAILURE",detail);
    }

    private static void writeError(String options,String code,String detail){
        String line=Instant.now()+" [combat-turbo] ERROR code="+code+" "+detail;
        System.err.println(line);
        try{
            Path log=resolveLogPath(options);
            if(log!=null){
                Path parent=log.getParent();
                if(parent!=null)Files.createDirectories(parent);
                Files.writeString(log,line+System.lineSeparator(),StandardOpenOption.CREATE,StandardOpenOption.APPEND);
            }
        }catch(Throwable ignored){}
    }

    private static ConflictInfo detectConflict(){
        List<String> args;
        try{args=ManagementFactory.getRuntimeMXBean().getInputArguments();}
        catch(Throwable ignored){args=List.of();}
        String command=System.getProperty("sun.java.command","");
        String classpath=System.getProperty("java.class.path","");
        String mine=codeSourcePath(CombatTurboPremain.class);
        if(mine==null)mine=codeSourcePath(AgentMain.class);

        AgentHit hit=findAgentHit(args,STARCORE_TOKENS,false,mine);
        if(hit==null)hit=findCommandHit(command,STARCORE_TOKENS);
        if(hit!=null)return new ConflictInfo("CONFLICT_STARCORE_DETECTED","token '"+hit.token()+"' detected via "+hit.source(),hit.jarPath());
        hit=findAgentHit(args,SSOPTIMIZER_TOKENS,true,mine);
        if(hit==null)hit=findCommandHit(command,SSOPTIMIZER_TOKENS);
        if(hit!=null)return new ConflictInfo("CONFLICT_SSOPTIMIZER_DETECTED","token '"+hit.token()+"' detected via "+hit.source(),hit.jarPath());

        String[] propToken=findPropertyToken(STARCORE_TOKENS);
        if(propToken!=null)return new ConflictInfo("CONFLICT_STARCORE_DETECTED","token '"+propToken[0]+"' detected via system property "+propToken[1],null);
        propToken=findPropertyToken(SSOPTIMIZER_TOKENS);
        if(propToken!=null)return new ConflictInfo("CONFLICT_SSOPTIMIZER_DETECTED","token '"+propToken[0]+"' detected via system property "+propToken[1],null);

        String agentMain=codeSourcePath(AgentMain.class);
        if(mine!=null&&agentMain!=null&&!mine.equalsIgnoreCase(agentMain)){
            return new ConflictInfo("CONFLICT_AGENTMAIN_SHADOWED","AgentMain CodeSource "+agentMain+" differs from Combat Turbo CodeSource "+mine,agentMain);
        }
        String foreign=externalCtSource(args,command,classpath,mine);
        if(foreign!=null)return new ConflictInfo("CONFLICT_EXTERNAL_CT_SOURCE","external Combat Turbo class source "+foreign,foreign);
        return null;
    }

    private static String lower(String s){return s==null?"":s.toLowerCase(Locale.ROOT);}

    /** Extracts the agent JAR target from a -javaagent: argument (options and outer quotes removed). */
    private static String agentTarget(String arg){
        if(arg==null||!arg.startsWith("-javaagent:"))return "";
        String target=arg.substring("-javaagent:".length()).trim();
        if(target.length()>=2&&(target.charAt(0)=='"'||target.charAt(0)=='\'')){
            char quote=target.charAt(0);
            int close=target.indexOf(quote,1);
            if(close>0)return target.substring(1,close).trim();
        }
        int eq=target.indexOf('=');
        if(eq>=0)target=target.substring(0,eq).trim();
        if(target.length()>=2&&(target.charAt(0)=='"'&&target.charAt(target.length()-1)=='"'
            ||target.charAt(0)=='\''&&target.charAt(target.length()-1)=='\'')){
            target=target.substring(1,target.length()-1).trim();
        }
        return target;
    }

    private static String baseName(String path){
        String s=path==null?"":path.trim();
        int cut=Math.max(s.lastIndexOf('/'),s.lastIndexOf('\\'));
        if(cut>=0&&cut+1<s.length())return s.substring(cut+1);
        return s;
    }

    private static String normalizedPath(String raw){
        try{
            return Path.of(raw).toAbsolutePath().normalize().toString();
        }catch(RuntimeException ex){
            return raw;
        }
    }

    private static boolean isOwnJar(String raw,String mine){
        if(mine==null||raw==null)return false;
        try{
            Path path=Path.of(raw);
            String abs=path.toAbsolutePath().normalize().toString();
            if(abs.equalsIgnoreCase(mine))return true;
            try{
                if(path.toRealPath().toString().equalsIgnoreCase(mine))return true;
            }catch(Exception ignored){}
            return false;
        }catch(RuntimeException ex){
            return normalizedPath(raw).equalsIgnoreCase(mine);
        }
    }

    private static List<String> pathSegments(String path){
        List<String> out=new ArrayList<>();
        if(path==null)return out;
        for(String part:path.split("[\\\\/]+"))if(!part.isEmpty())out.add(part);
        return out;
    }

    private static String[] manifestStrings(Manifest manifest){
        if(manifest==null)return new String[0];
        List<String> out=new ArrayList<>();
        Attributes main=manifest.getMainAttributes();
        if(main!=null)for(var entry:main.entrySet()){
            Object key=entry.getKey();
            if(key!=null)out.add(lower(key.toString()));
            if(entry.getValue()!=null)out.add(lower(entry.getValue().toString()));
        }
        for(var perEntry:manifest.getEntries().entrySet()){
            if(perEntry.getKey()!=null)out.add(lower(perEntry.getKey()));
            Attributes attrs=perEntry.getValue();
            if(attrs!=null)for(var entry:attrs.entrySet()){
                Object key=entry.getKey();
                if(key!=null)out.add(lower(key.toString()));
                if(entry.getValue()!=null)out.add(lower(entry.getValue().toString()));
            }
        }
        return out.toArray(new String[0]);
    }

    /** Inspects an existing JAR manifest and entry names; missing/unreadable JARs yield no content hit. */
    private static AgentHit inspectJar(String raw,String[] tokens){
        Path file;
        try{file=Path.of(raw);}catch(RuntimeException ex){return null;}
        if(!Files.isRegularFile(file))return null;
        try(JarFile jar=new JarFile(file.toFile())){
            Manifest manifest=jar.getManifest();
            String[] strings=manifestStrings(manifest);
            for(String token:tokens){
                for(String value:strings)if(value.contains(token))return new AgentHit(token,"agent jar manifest",raw);
            }
            Enumeration<JarEntry> entries=jar.entries();
            while(entries.hasMoreElements()){
                String name=lower(entries.nextElement().getName());
                for(String token:tokens)if(name.contains(token))return new AgentHit(token,"agent jar entry",raw);
            }
            return null;
        }catch(Throwable ignored){return null;}
    }

    private static AgentHit findAgentHit(List<String> args,String[] tokens,boolean allowDirectorySegments,String mine){
        for(String arg:args){
            if(arg==null||!arg.startsWith("-javaagent:"))continue;
            String target=agentTarget(arg);
            if(target.isEmpty())continue;
            if(isOwnJar(target,mine))continue;
            String base=lower(baseName(target));
            for(String token:tokens)if(base.contains(token))return new AgentHit(token,"agent jar name",target);
            if(allowDirectorySegments){
                for(String segment:pathSegments(target)){
                    for(String token:tokens)if(segment.equalsIgnoreCase(token))return new AgentHit(token,"agent jar name",target);
                }
            }
            AgentHit hit=inspectJar(target,tokens);
            if(hit!=null)return hit;
        }
        return null;
    }

    private static List<String> commandTokens(String command){
        List<String> out=new ArrayList<>();
        if(command==null||command.isEmpty())return out;
        StringBuilder current=new StringBuilder();
        char quote=0;
        for(int i=0;i<command.length();i++){
            char c=command.charAt(i);
            if(quote!=0){
                if(c==quote)quote=0;
                else current.append(c);
            }else if(c=='"'||c=='\''){
                quote=c;
            }else if(Character.isWhitespace(c)){
                if(current.length()>0){out.add(current.toString());current.setLength(0);}
            }else{
                current.append(c);
            }
        }
        if(current.length()>0)out.add(current.toString());
        return out;
    }

    /** Main class name or -jar/main token basename from sun.java.command, never the whole raw string. */
    private static String commandIdentityName(String command){
        List<String> tokens=commandTokens(command);
        if(tokens.isEmpty())return "";
        String first=tokens.get(0);
        if("-jar".equalsIgnoreCase(first)&&tokens.size()>1)return baseName(tokens.get(1));
        String base=baseName(first);
        return lower(base).endsWith(".jar")?base:first;
    }

    private static AgentHit findCommandHit(String command,String[] tokens){
        String identity=lower(commandIdentityName(command));
        if(identity.isEmpty())return null;
        for(String token:tokens)if(identity.contains(token))return new AgentHit(token,"sun.java.command",null);
        return null;
    }

    private static boolean pathLikeProperty(String key,String value){
        String k=lower(key);
        if(k.equals("java.class.path")||k.equals("java.library.path")||k.equals("java.io.tmpdir")
            ||k.equals("java.home")||k.equals("user.dir")||k.equals("user.home")
            ||k.equals("sun.boot.library.path")||k.equals("sun.java.command")
            ||k.equals("jdk.module.path")||k.equals("jdk.module.upgrade.path"))return true;
        if(value.indexOf('/')>=0||value.indexOf('\\')>=0)return true;
        return value.length()>=2&&value.charAt(1)==':';
    }

    private static String[] findPropertyToken(String[] tokens){
        Properties props=System.getProperties();
        for(String key:props.stringPropertyNames()){
            String k=lower(key);
            if(k.startsWith("io.combatturbo.")||k.startsWith("combatturbo."))continue;
            String value=lower(props.getProperty(key,""));
            if(pathLikeProperty(key,value))continue;
            for(String token:tokens)if(k.contains(token)||value.contains(token))return new String[]{token,key};
        }
        return null;
    }

    private static String externalCtSource(List<String> args,String command,String classpath,String mine){
        // -javaagent entries are intentionally not matched by file name: the running agent's
        // own jar is one of them, and duplicate CT loading is already refused by LOADED.
        String[] cpParts=classpath.split(java.util.regex.Pattern.quote(java.io.File.pathSeparator));
        for(String entry:cpParts){
            String bad=foreignJar(entry,mine);
            if(bad!=null)return bad+" (from java.class.path)";
        }
        for(String part:command.split("[\\s\\\"']+")){
            String bad=foreignJar(part,mine);
            if(bad!=null)return bad+" (from sun.java.command)";
        }
        return null;
    }

    private static String foreignJar(String raw,String mine){
        if(raw==null)return null;
        String value=raw.trim();
        if(value.length()>=2&&value.startsWith("\"")&&value.endsWith("\""))value=value.substring(1,value.length()-1);
        if(!lower(value).endsWith(".jar"))return null;
        String base;
        try{base=lower(Path.of(value).getFileName().toString());}catch(RuntimeException ex){return null;}
        // Only another Combat Turbo *agent* jar is a foreign agent source; the mod JAR
        // (combat-turbo-mod.jar) is normally on java.class.path by design and is not one.
        if(!(base.contains("combat-turbo-agent")||base.contains("combatturbo-agent")||base.contains("combat_turbo-agent")))return null;
        if(isOwnJar(value,mine))return null;
        try{
            String normalized=Path.of(value).toAbsolutePath().normalize().toString();
            return normalized;
        }catch(RuntimeException ex){return null;}
    }

    private static String codeSourcePath(Class<?> type){
        try{
            CodeSource cs=type.getProtectionDomain().getCodeSource();
            if(cs==null)return null;
            java.net.URL location=cs.getLocation();
            if(location==null)return null;
            URI uri=location.toURI();
            if(uri==null)return null;
            if("file".equalsIgnoreCase(uri.getScheme()))return Path.of(uri).toAbsolutePath().normalize().toString();
            String text=uri.toString();
            if(text.startsWith("jar:file:")){
                int end=text.indexOf("!/");
                text=end>0?text.substring(4,end):text.substring(4);
                try{return Path.of(URI.create(text)).toAbsolutePath().normalize().toString();}catch(RuntimeException ignored){}
            }
            return null;
        }catch(Throwable ignored){return null;}
    }

    private static Path agentRoot(Class<?> type){
        try{
            String path=codeSourcePath(type);
            if(path==null)return null;
            Path parent=Path.of(path).getParent();
            if(parent==null)return null;
            return parent.getParent();
        }catch(Throwable ignored){return null;}
    }

    private static Path resolveLogPath(String options){
        try{
            Path root=agentRoot(CombatTurboPremain.class);
            if(root==null)root=agentRoot(AgentMain.class);
            boolean explicit=options!=null&&!options.isBlank();
            Properties props=new Properties();
            if(explicit){
                loadProperties(props,Path.of(options).toAbsolutePath());
            }else if(root!=null){
                loadProperties(props,root.resolve("config/combat_turbo.properties"));
                try{
                    Path user=Config.resolveUserOverridePath(root);
                    if(user!=null)loadProperties(props,user);
                }catch(Throwable ignored){}
            }
            String log=System.getProperty("combatturbo.log.path");
            if(log==null)log=props.getProperty("log.path");
            if(log==null)log="logs/combat-turbo.log";
            log=log.trim();
            if(log.isEmpty())return null;
            Path p=Path.of(log);
            if(p.isAbsolute())return p.normalize();
            Path base=root!=null?root:Path.of("").toAbsolutePath();
            return base.resolve(p).normalize();
        }catch(Throwable ignored){return null;}
    }

    private static void loadProperties(Properties props,Path file){
        if(file==null||!Files.isRegularFile(file))return;
        try(InputStream in=Files.newInputStream(file)){
            props.load(new InputStreamReader(in,StandardCharsets.UTF_8));
        }catch(Throwable ignored){}
    }

    private static final Map<String,String[]> KNOWN_CLUES=createKnownClues();

    private static Map<String,String[]> createKnownClues(){
        Map<String,String[]> clues=new LinkedHashMap<>();
        clues.put("galaxy-kernel",new String[]{"galaxy-kernel","galaxy_kernel"});
        clues.put("starcore",new String[]{"starcore","star-core","star_core"});
        clues.put("ssoptimizer",new String[]{"ssoptimizer","ss-optimizer","ss_optimizer"});
        clues.put("mixinlib",new String[]{"mixinlib","mixin-lib"});
        clues.put("patchlib",new String[]{"patchlib","patch-lib"});
        clues.put("starfg",new String[]{"starfg"});
        clues.put("fast-rendering",new String[]{"fast-rendering","fast_rendering"});
        clues.put("hypernova",new String[]{"hypernova"});
        clues.put("vram-optimizer",new String[]{"vram-optimizer","vram_optimizer"});
        clues.put("clean-sector",new String[]{"clean-sector","clean_sector"});
        clues.put("speedup",new String[]{"speedup"});
        clues.put("fr.jar",new String[]{"fr.jar"});
        return Collections.unmodifiableMap(clues);
    }

    private static void addCluesFromIdentity(String identity,LinkedHashSet<String> clues){
        if(identity==null||identity.isEmpty())return;
        String name=lower(identity);
        for(var entry:KNOWN_CLUES.entrySet()){
            for(String variant:entry.getValue()){
                if(name.contains(variant)){clues.add(entry.getKey());break;}
            }
        }
    }

    /** One human-readable startup block written to combat-turbo.log (stderr when no file is configured). */
    static void logStartupSummary(Path root){
        try{
            String version="unknown";
            try{
                Package p=AgentMain.class.getPackage();
                String v=p==null?null:p.getImplementationVersion();
                if(v!=null&&!v.isBlank())version=v;
            }catch(Throwable ignored){}
            List<String> args;
            try{args=ManagementFactory.getRuntimeMXBean().getInputArguments();}
            catch(Throwable ignored){args=List.of();}
            String command=System.getProperty("sun.java.command","");
            String mine=codeSourcePath(CombatTurboPremain.class);
            if(mine==null)mine=codeSourcePath(AgentMain.class);

            List<String> agents=new ArrayList<>();
            LinkedHashSet<String> clues=new LinkedHashSet<>();
            for(String arg:args){
                if(arg==null||!arg.startsWith("-javaagent:"))continue;
                String target=agentTarget(arg);
                if(target.isEmpty())continue;
                if(isOwnJar(target,mine))continue;
                try{
                    String name=baseName(target);
                    if(!name.isEmpty()){
                        agents.add(name);
                        addCluesFromIdentity(name,clues);
                    }
                }catch(Throwable ignored){}
            }
            addCluesFromIdentity(commandIdentityName(command),clues);
            String mods="not-located";
            Path modsDir=locateModsDir(root);
            if(modsDir!=null)detectedModsDir=modsDir;
            if(modsDir!=null){
                try(Stream<Path> entries=Files.list(modsDir)){
                    TreeSet<String> names=new TreeSet<>();
                    Path rootPath=root==null?null:root.toAbsolutePath().normalize();
                    entries.filter(Files::isDirectory).forEach(p->{
                        Path normalized=p.toAbsolutePath().normalize();
                        if(rootPath!=null&&normalized.equals(rootPath))return;
                        Path n=p.getFileName();
                        if(n!=null)names.add(n.toString());
                    });
                    mods=names.toString();
                }catch(Throwable ignored){
                    mods="not-located";
                }
            }
            String message="Startup summary: Combat Turbo "+version+" java="+Runtime.version().feature()
                +" vendor="+System.getProperty("java.vendor","unknown")
                +" | co-loaded agents="+agents+" mods="+mods+" clues="+clues;
            TurboRuntime.log(Level.INFO,message);
        }catch(Throwable ignored){}
    }

    static Path locateModsDir(Path root){
        try{
            Path modsDir=null;
            if(root!=null){
                Path name=root.getFileName();
                Path parent=root.getParent();
                if(name!=null&&"mods".equalsIgnoreCase(name.toString()))modsDir=root;
                else if(parent!=null&&parent.getFileName()!=null&&"mods".equalsIgnoreCase(parent.getFileName().toString()))modsDir=parent;
            }
            if(modsDir==null){
                Path candidate=Path.of("").toAbsolutePath().resolve("mods");
                if(Files.isDirectory(candidate))modsDir=candidate;
            }
            return modsDir;
        }catch(Throwable ignored){return null;}
    }

    /** Returns non-self -javaagent JAR targets in declaration order. */
    static List<String> coLoadedAgentJars(){
        List<String> out=new ArrayList<>();
        List<String> args;
        try{args=ManagementFactory.getRuntimeMXBean().getInputArguments();}
        catch(Throwable ignored){return out;}
        String mine=codeSourcePath(CombatTurboPremain.class);
        if(mine==null)mine=codeSourcePath(AgentMain.class);
        for(String arg:args){
            if(arg==null||!arg.startsWith("-javaagent:"))continue;
            String target=agentTarget(arg);
            if(target.isEmpty()||isOwnJar(target,mine))continue;
            out.add(target);
        }
        return out;
    }

    /** Resolves a live class-transform conflict to a mod display name or co-loaded agent JAR name. */
    static String attributeLiveConflict(java.security.ProtectionDomain pd,Path modsDir){
        Path effectiveMods=modsDir!=null?modsDir:detectedModsDir;
        if(effectiveMods==null)effectiveMods=locateModsDir(agentRoot(CombatTurboPremain.class));
        if(pd!=null){
            try{
                CodeSource cs=pd.getCodeSource();
                if(cs!=null&&cs.getLocation()!=null){
                    URI uri=cs.getLocation().toURI();
                    String path=null;
                    if("file".equalsIgnoreCase(uri.getScheme()))path=Path.of(uri).toAbsolutePath().normalize().toString();
                    else{
                        String text=uri.toString();
                        if(text.startsWith("jar:file:")){
                            int end=text.indexOf("!/");
                            text=end>0?text.substring(4,end):text.substring(4);
                            path=Path.of(URI.create(text)).toAbsolutePath().normalize().toString();
                        }
                    }
                    if(path!=null&&!lower(path).contains("starsector-core")&&!lower(baseName(path)).startsWith("starfarer")){
                        String mine=codeSourcePath(CombatTurboPremain.class);
                        if(!isOwnJar(path,mine)){
                            String resolved=resolveModNameForJar(path,effectiveMods);
                            if(!resolved.isEmpty())return resolved;
                        }
                    }
                }
            }catch(Throwable ignored){}
        }
        List<String> agents=coLoadedAgentJars();
        if(!agents.isEmpty()){
            LinkedHashSet<String> names=new LinkedHashSet<>();
            for(String jar:agents){
                String resolved=resolveModNameForJar(jar,effectiveMods);
                if(!resolved.isEmpty())names.add(resolved);
            }
            if(!names.isEmpty())return String.join(",",names);
        }
        return "unknown-transformer";
    }

    /** Maps a JAR path inside mods/&lt;dir&gt;/... to its mod_info.json display name (or JAR basename). */
    static String resolveModNameForJar(String jarPath,Path modsDir){
        if(jarPath==null||jarPath.isBlank())return "";
        String fallback=baseName(jarPath);
        try{
            Path p=Path.of(jarPath).toAbsolutePath().normalize();
            Path cur=p.getParent();
            Path matchedModDir=null;
            Path normMods=modsDir==null?null:modsDir.toAbsolutePath().normalize();
            while(cur!=null){
                Path parent=cur.getParent();
                if(normMods!=null&&normMods.equals(parent)){matchedModDir=cur;break;}
                if(parent!=null&&parent.getFileName()!=null&&"mods".equalsIgnoreCase(parent.getFileName().toString())){
                    matchedModDir=cur;
                    break;
                }
                cur=parent;
            }
            if(matchedModDir!=null){
                Path info=matchedModDir.resolve("mod_info.json");
                if(Files.isRegularFile(info)){
                    String raw=Files.readString(info,StandardCharsets.UTF_8);
                    String name=parseModInfoDisplayName(raw);
                    if(name!=null&&!name.isBlank())return name.trim();
                }
                Path dirName=matchedModDir.getFileName();
                if(dirName!=null&&!dirName.toString().isBlank())return dirName.toString();
            }
        }catch(Throwable ignored){}
        return fallback;
    }

    /** Zero-dependency Starsector mod_info.json parser supporting //, #, /* *\/ comments and trailing commas. */
    static String parseModInfoDisplayName(String json){
        if(json==null||json.isEmpty())return null;
        String cleaned=stripJsonComments(json);
        String name=extractJsonStringField(cleaned,"name");
        if(name!=null&&!name.isBlank())return name;
        String id=extractJsonStringField(cleaned,"id");
        return id!=null&&!id.isBlank()?id:null;
    }

    private static String stripJsonComments(String input){
        String s=input.startsWith("\uFEFF")?input.substring(1):input;
        StringBuilder out=new StringBuilder(s.length());
        boolean inStr=false;
        int n=s.length();
        for(int i=0;i<n;i++){
            char c=s.charAt(i);
            if(inStr){
                out.append(c);
                if(c=='\\'&&i+1<n){out.append(s.charAt(++i));}
                else if(c=='"'){inStr=false;}
                continue;
            }
            if(c=='"'){inStr=true;out.append(c);continue;}
            if(c=='/'&&i+1<n&&s.charAt(i+1)=='/'){
                while(i<n&&s.charAt(i)!='\n')i++;
                if(i<n)out.append('\n');
                continue;
            }
            if(c=='#'){
                while(i<n&&s.charAt(i)!='\n')i++;
                if(i<n)out.append('\n');
                continue;
            }
            if(c=='/'&&i+1<n&&s.charAt(i+1)=='*'){
                i+=2;
                while(i+1<n&&!(s.charAt(i)=='*'&&s.charAt(i+1)=='/'))i++;
                i++;
                continue;
            }
            out.append(c);
        }
        return out.toString();
    }

    private static String extractJsonStringField(String json,String fieldName){
        int n=json.length();
        boolean inStr=false;
        int depth=0;
        for(int i=0;i<n;i++){
            char c=json.charAt(i);
            if(c=='{'||c=='['){if(!inStr)depth++;continue;}
            if(c=='}'||c==']'){if(!inStr)depth--;continue;}
            if(c=='"'){
                if(depth!=1){
                    int end=skipJsonString(json,i);
                    if(end<0)return null;
                    i=end;
                    continue;
                }
                int keyEnd=skipJsonString(json,i);
                if(keyEnd<0)return null;
                String key=unescapeJsonString(json.substring(i+1,keyEnd));
                int p=keyEnd+1;
                while(p<n&&Character.isWhitespace(json.charAt(p)))p++;
                if(p<n&&json.charAt(p)==':'){
                    p++;
                    while(p<n&&Character.isWhitespace(json.charAt(p)))p++;
                    if(fieldName.equals(key)&&p<n&&json.charAt(p)=='"'){
                        int valEnd=skipJsonString(json,p);
                        if(valEnd<0)return null;
                        return unescapeJsonString(json.substring(p+1,valEnd));
                    }
                    i=p-1;
                }else{
                    i=keyEnd;
                }
            }
        }
        return null;
    }

    private static int skipJsonString(String s,int quoteStart){
        int n=s.length();
        for(int i=quoteStart+1;i<n;i++){
            char c=s.charAt(i);
            if(c=='\\'&&i+1<n){i++;continue;}
            if(c=='"')return i;
        }
        return -1;
    }

    private static String unescapeJsonString(String s){
        StringBuilder out=new StringBuilder(s.length());
        int n=s.length();
        for(int i=0;i<n;i++){
            char c=s.charAt(i);
            if(c=='\\'&&i+1<n){
                char next=s.charAt(++i);
                switch(next){
                    case '"','\\','/' -> out.append(next);
                    case 'n' -> out.append(' ');
                    case 'r' -> out.append(' ');
                    case 't' -> out.append(' ');
                    case 'u' -> {
                        if(i+4<n){
                            try{out.append((char)Integer.parseInt(s.substring(i+1,i+5),16));i+=4;}
                            catch(NumberFormatException ignored){out.append(next);}
                        }
                    }
                    default -> out.append(next);
                }
            }else out.append(c);
        }
        return out.toString();
    }
}
