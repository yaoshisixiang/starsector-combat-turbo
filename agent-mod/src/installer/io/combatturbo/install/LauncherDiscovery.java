package io.combatturbo.install;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.regex.Matcher;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
/** Enumerates launch chains and non-destructively detects managers/agents that reject or own Turbo. */
public final class LauncherDiscovery {
    private LauncherDiscovery(){}
    public enum Kind{ARGFILE,BATCH,SHELL}
    public enum Cwd{ROOT,CORE,UNKNOWN}
    /** One wrapper->argfile reference edge. All edges are kept: a shared argfile can have several consumers. */
    public static final class Consumer{
        public final Path wrapper;public final Path wrapperDir;
        public final Cwd cwd;public final Path cwdDir;
        public final String context;public final int line;
        Consumer(Path wrapper,Path wrapperDir,Cwd cwd,Path cwdDir,String context,int line){
            this.wrapper=wrapper;this.wrapperDir=wrapperDir;this.cwd=cwd;this.cwdDir=cwdDir;this.context=context;this.line=line;
        }
    }
    public static final class Chain{
        public final Path path;public final String rel;public final Kind kind;public final boolean preset;
        public boolean referenced;public String refBy;
        public boolean frozenByStarfG;public boolean conflictStarCore;
        public Cwd wrapperCwd=Cwd.UNKNOWN;public Path wrapperCwdDir;
        Chain(Path path,Kind kind,boolean preset){this.path=path;this.rel=path.toString();this.kind=kind;this.preset=preset;}
    }
    public static final class Result{
        public final List<Chain> chains=new ArrayList<>();
        public final List<String> reports=new ArrayList<>();
        public final List<String> notes=new ArrayList<>();
        public final Map<Path,List<Consumer>> consumers=new LinkedHashMap<>();
        public final Map<Path,Kind> allWrappers=new LinkedHashMap<>();
        public boolean starfg,ssoptimizer;
    }
    static String rel(Path root,Path p){return root.relativize(p).toString();}
    static String lowerName(Path p){return p.getFileName().toString().toLowerCase(Locale.ROOT);}
    public static boolean presetName(Path p){
        String n=lowerName(p);return n.equals("miko_simple.txt")||n.equals("miko_lite.txt");
    }
    public static void checkTextBytes(byte[] b,Path p){
        if(b.length>=2&&((b[0]==(byte)0xFF&&b[1]==(byte)0xFE)||(b[0]==(byte)0xFE&&b[1]==(byte)0xFF)))
            throw new IllegalArgumentException("unsupported binary/UTF-16 launcher: "+p);
        for(byte x:b)if(x==0)throw new IllegalArgumentException("unsupported binary/UTF-16 launcher: "+p);
    }
    public static void checkRegularNoReparse(Path p,Path root){
        Install.requireSafePath(root,p);
        if(Files.isSymbolicLink(p))throw new IllegalArgumentException("refusing reparse point launcher: "+p);
        BasicFileAttributes a;
        try{a=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);}catch(IOException e){throw new IllegalArgumentException("cannot read launcher: "+p);}
        if(a.isSymbolicLink()||a.isOther())throw new IllegalArgumentException("refusing reparse point launcher: "+p);
        if(!a.isRegularFile())throw new IllegalArgumentException("not regular launcher: "+p);
        try{
            Path real=p.toRealPath();
            if(!real.startsWith(root))throw new IllegalArgumentException("launcher escapes GAME_ROOT: "+p);
            if(!real.equals(p.toAbsolutePath().normalize()))throw new IllegalArgumentException("refusing reparse point launcher: "+p);
        }catch(IOException e){throw new IllegalArgumentException("cannot resolve launcher: "+p);}
    }
    static byte[] readLauncher(Path p,Path root){
        checkRegularNoReparse(p,root);
        try{byte[] b=Files.readAllBytes(p);checkTextBytes(b,p);return b;}catch(IOException e){throw new IllegalArgumentException("cannot read launcher: "+p);}
    }
    static String parseWork(byte[] b){
        String s=new String(b,StandardCharsets.ISO_8859_1);
        return LauncherTokens.bom(s,0)?"   "+s.substring(3):s;
    }
    public record Ref(String target,String raw){}
    /** Conservative Java cwd classification of an already-normalized absolute directory. */
    public static Cwd classifyCwd(Path dir,Path root){
        if(dir==null)return Cwd.UNKNOWN;
        Path rn=root.toAbsolutePath().normalize();Path n=dir.toAbsolutePath().normalize();
        if(n.equals(rn))return Cwd.ROOT;
        Path sc=rn.resolve("starsector-core"),al=rn.resolve("core");
        if(n.equals(sc)&&physicalDir(sc,rn))return Cwd.CORE;
        if(n.equals(al)&&physicalDir(al,rn))return Cwd.CORE;
        return Cwd.UNKNOWN;
    }
    static boolean physicalDir(Path d,Path root){
        if(Files.isSymbolicLink(d)||!Files.isDirectory(d,NOFOLLOW_LINKS))return false;
        try{return d.toRealPath().startsWith(root.toRealPath());}catch(IOException e){return false;}
    }
    static boolean nativePhysicalFile(Path p,Path root){
        try{
            if(Files.isSymbolicLink(p)||!Files.isRegularFile(p,NOFOLLOW_LINKS))return false;
            Install.checkNoReparse(p,root);
            return true;
        }catch(Exception e){return false;}
    }
    static boolean nativePhysicalDir(Path d,Path root){
        if(Files.isSymbolicLink(d)||!Files.isDirectory(d,NOFOLLOW_LINKS))return false;
        try{Install.checkNoReparse(d,root);return true;}catch(Exception e){return false;}
    }
    static String expandDp0(String s,Path wrapperDir){
        String rep=wrapperDir.toAbsolutePath().toString();
        if(!rep.endsWith(java.io.File.separator))rep+=java.io.File.separator;
        return s.replaceAll("(?i)%~dp0",Matcher.quoteReplacement(rep));
    }
    /** Apply a literal cd/chdir/pushd target. Returns null when the resulting directory cannot be proven. */
    static Path applyCd(Path current,String target,Path wrapperDir,Path root){
        String t=LauncherTokens.stripOuterQuotes(target).trim();
        if(t.isEmpty())return current;
        if(t.equals("-"))return null;
        String exp=expandDp0(t,wrapperDir);
        if(exp.indexOf('%')>=0||exp.indexOf('$')>=0||exp.indexOf('`')>=0||exp.indexOf('!')>=0
           ||exp.indexOf('~')>=0||exp.indexOf('^')>=0)return null;
        if(exp.matches("^[A-Za-z]:(?![\\\\/]).*"))return null;
        Path p;
        try{
            Path tp=Path.of(exp);
            if(tp.isAbsolute())p=tp.normalize();
            else if(current!=null)p=current.resolve(tp).normalize();
            else return null;
        }catch(Exception e){return null;}
        return classifyCwd(p,root)==Cwd.UNKNOWN?null:p;
    }
    static int javaTokenIndex(List<LauncherTokens.Token> toks){
        for(int k=0;k<toks.size();k++){
            LauncherTokens.Token t=toks.get(k);
            String lv=t.value().toLowerCase(Locale.ROOT);
            if(lv.equals("^")||lv.equals("\\"))continue;
            String norm=lv.replace('\\','/');int s=norm.lastIndexOf('/');
            String base=s>=0?norm.substring(s+1):norm;
            if(base.equals("java")||base.equals("java.exe")||base.equals("javaw")||base.equals("javaw.exe")
               ||base.equals("$java")||base.equals("$javacmd")||base.equals("${java}")||base.equals("${javacmd}")
               ||base.equals("%java%")||base.equals("%javacmd%"))return k;
        }
        return -1;
    }
    static final class Inv{
        final List<Ref> refs;final Cwd cwd;final Path cwdDir;final String context;final int line;
        Inv(List<Ref> refs,Cwd cwd,Path cwdDir,String context,int line){
            this.refs=refs;this.cwd=cwd;this.cwdDir=cwdDir;this.context=context;this.line=line;
        }
    }
    static int lineAt(String work,int off){
        int n=1;for(int i=0;i<off&&i<work.length();i++)if(work.charAt(i)=='\n')n++;return n;
    }
    /** All java invocations in the wrapper with their literal-cwd classification and @argfile references. */
    static List<Inv> wrapperInvocations(String work,boolean sh,Path wrapperDir,Path root){
        List<Inv> out=new ArrayList<>();
        Path wrapperDirAbs=wrapperDir.toAbsolutePath().normalize();
        Path state=wrapperDirAbs;
        for(int[] g:LauncherTokens.logicalGroups(work,sh)){
            int gs=g[0],ge=g[1];
            if(LaunchPlanner.skipLine(work,gs,ge,sh))continue;
            String low=work.substring(gs,ge).stripLeading().toLowerCase(Locale.ROOT);
            boolean conditional=low.startsWith("if ")||low.startsWith("if(")||low.startsWith("@if ")
                ||low.startsWith("for ")||low.startsWith("@for ")||low.startsWith("call ")||low.startsWith("@call ")
                ||low.contains("goto ");
            if(conditional&&(low.contains("cd ")||low.contains("pushd")||low.contains("chdir")))state=null;
            List<LauncherTokens.Token> toks=LauncherTokens.words(work,gs,ge);
            int jidx=javaTokenIndex(toks);
            int upto=jidx<0?toks.size():jidx;
            if(!conditional){
                for(int k=0;k<upto;k++){
                    LauncherTokens.Token t=toks.get(k);
                    String v=LauncherTokens.stripOuterQuotes(t.raw()).trim();
                    String lv=v.toLowerCase(Locale.ROOT);
                    if(lv.startsWith("@"))lv=lv.substring(1);
                    if(lv.equals("^")||lv.equals("\\"))continue;
                    if(lv.equals("cd")||lv.equals("chdir")||lv.equals("pushd")){
                        int j=k+1;
                        if((lv.equals("cd")||lv.equals("chdir"))&&j<upto
                           &&LauncherTokens.stripOuterQuotes(toks.get(j).raw()).trim().equalsIgnoreCase("/d"))j++;
                        if(j<upto){
                            String tvl=LauncherTokens.stripOuterQuotes(toks.get(j).raw()).trim().toLowerCase(Locale.ROOT);
                            if(tvl.equals("&&")||tvl.equals("&")||tvl.equals("||")||tvl.equals("|")){/* no target */}
                            else state=applyCd(state,toks.get(j).value(),wrapperDirAbs,root);
                            k=j;
                        }else{
                            if(sh||lv.equals("pushd"))state=null;
                        }
                    }else if(lv.equals("popd")){
                        state=null;
                    }
                }
            }
            if(jidx<0)continue;
            int args=toks.get(jidx).end();
            List<Ref> refs=new ArrayList<>();
            for(LauncherTokens.Token t:LauncherTokens.words(work,args,ge)){
                String v=t.value();
                if(v.equals("^")||v.equals("\\"))continue;
                if(v.equals(LaunchPlanner.MAIN))break;
                if(v.toLowerCase(Locale.ROOT).equals("-jar"))break;
                if(v.startsWith("@")&&v.length()>1){
                    if(v.startsWith("@@"))continue;
                    refs.add(new Ref(v.substring(1),t.raw()));
                }
            }
            Cwd cwd=state==null?Cwd.UNKNOWN:classifyCwd(state,root);
            Path cwdDir=cwd==Cwd.UNKNOWN?null:state;
            out.add(new Inv(refs,cwd,cwdDir,work.substring(gs,ge).strip(),lineAt(work,gs)));
        }
        return out;
    }
    static Path resolveRef(Ref ref,Inv inv,Path dir,Path root,Result r,String wrapperRel){
        String raw=ref.target();
        Path wrapperDirAbs=dir.toAbsolutePath().normalize();
        String dirText=wrapperDirAbs.toString();
        if(!dirText.endsWith(java.io.File.separator))dirText+=java.io.File.separator;
        String refPath=raw.replaceAll("(?i)%~dp0",Matcher.quoteReplacement(dirText));
        if(refPath.indexOf('\0')>=0)throw new IllegalArgumentException("invalid @argfile reference: "+raw);
        Path p;
        try{p=Path.of(refPath);}catch(Exception e){r.notes.add("UNRESOLVED_ARG_FILE "+wrapperRel+" @"+raw+" (invalid path)");return null;}
        Path chosen;
        if(p.isAbsolute()){
            chosen=p.normalize();
            if(!Files.exists(chosen,NOFOLLOW_LINKS)){r.notes.add("UNRESOLVED_ARG_FILE "+wrapperRel+" @"+raw+" (not found: "+chosen+")");return null;}
        }else{
            Path base;String basis;
            if(inv.cwdDir!=null){base=inv.cwdDir.toAbsolutePath().normalize();basis="proven Java cwd";}
            else{
                base=wrapperDirAbs;basis="wrapper directory (consumer cwd not proven)";
                r.notes.add("ARG_FILE_CWD_UNKNOWN "+wrapperRel+" @"+raw+" (consumer cwd is not proven; resolved relative to wrapper directory "+base+")");
            }
            chosen=base.resolve(refPath).normalize();
            if(!Files.exists(chosen,NOFOLLOW_LINKS)){r.notes.add("UNRESOLVED_ARG_FILE "+wrapperRel+" @"+raw+" (not found relative to "+basis+" "+base+": "+chosen+")");return null;}
        }
        if(!chosen.toAbsolutePath().normalize().startsWith(root.toAbsolutePath().normalize()))throw new IllegalArgumentException("argument file escapes GAME_ROOT: "+raw);
        checkRegularNoReparse(chosen,root);
        return chosen;
    }
    static boolean galaxyToken(String raw){
        String v=LauncherTokens.stripOuterQuotes(raw).toLowerCase(Locale.ROOT);
        return v.startsWith("-javaagent:")&&v.contains("galaxy-kernel-agent.jar");
    }
    public static boolean hasGalaxyKernel(byte[] pre,Kind kind){
        String s=new String(pre,StandardCharsets.ISO_8859_1);String work=LauncherTokens.bom(s,0)?"   "+s.substring(3):s;
        if(kind==Kind.ARGFILE){
            for(LauncherTokens.Token t:LauncherTokens.argfile(s))if(galaxyToken(t.raw()))return true;
            return false;
        }
        boolean sh=kind==Kind.SHELL;
        for(int[] g:LauncherTokens.logicalGroups(work,sh)){
            int gs=g[0],ge=g[1];
            if(LaunchPlanner.skipLine(work,gs,ge,sh))continue;
            int args=LaunchPlanner.javaArgsStart(work,gs,ge,sh);if(args<0)continue;
            for(LauncherTokens.Token t:LauncherTokens.words(work,args,ge))if(galaxyToken(t.raw()))return true;
        }
        return false;
    }
    public static Result discover(Path root){
        Result r=new Result();
        Path core=root.resolve("starsector-core");
        boolean coreDir=Files.isDirectory(core,NOFOLLOW_LINKS)&&!Files.isSymbolicLink(core);
        if(coreDir){try{if(!core.toRealPath().startsWith(root))throw new IllegalArgumentException("starsector-core escapes GAME_ROOT: "+core);}catch(IOException e){throw new IllegalArgumentException("cannot resolve starsector-core: "+core);}}
        Path alias=root.resolve("core");
        boolean aliasDir=false;
        if(!alias.equals(core)&&Files.isDirectory(alias,NOFOLLOW_LINKS)&&!Files.isSymbolicLink(alias)){
            try{
                boolean same=coreDir&&Files.isSameFile(alias,core);
                if(!same&&alias.toRealPath().startsWith(root))aliasDir=true;
            }catch(IOException ignored){}
        }
        List<Path> scanDirs=new ArrayList<>();scanDirs.add(root);if(coreDir)scanDirs.add(core);
        Set<Path> refWrappers=new HashSet<>();
        Map<Path,Boolean> wrapperIsSh=new HashMap<>();
        Map<Path,Cwd> wrapperCwds=new HashMap<>();
        Map<Path,Path> wrapperCwdDirs=new HashMap<>();
        Map<Path,byte[]> cache=new HashMap<>();
        // 1. supported wrapper scripts and their literal @argfile references (all edges kept)
        for(Path dir:scanDirs){
            List<Path> cand;
            try(var paths=Files.list(dir)){cand=paths.sorted().toList();}catch(IOException e){throw new IllegalArgumentException("cannot list "+dir);}
            for(Path p:cand){
                String n=lowerName(p);
                boolean bat=n.endsWith(".bat"),sh=n.equals("starsector.sh")||n.equals("starsector.command");
                boolean known=sh||n.equals("starsector.bat")||n.equals("starsector_minimal.bat")||n.equals("fr.bat")
                    ||(bat&&dir.equals(root)&&n.matches("(?:miko|mikohime)(?:[-_].*)?\\.bat"));
                if(!known)continue;
                byte[] bytes=readLauncher(p,root);cache.put(p,bytes);
                wrapperIsSh.put(p,sh&&!bat);
                r.allWrappers.put(p.toAbsolutePath().normalize(),sh&&!bat?Kind.SHELL:Kind.BATCH);
                String work=new String(bytes,StandardCharsets.ISO_8859_1);
                if(LauncherTokens.bom(work,0))work="   "+work.substring(3);
                List<Inv> invs=wrapperInvocations(work,sh&&!bat,p.getParent(),root);
                Cwd wc=null;Path wcd=null;
                for(Inv inv:invs){
                    if(inv.cwd==Cwd.UNKNOWN||(wc!=null&&wc!=inv.cwd)){wc=Cwd.UNKNOWN;wcd=null;}
                    else if(wc==null){wc=inv.cwd;wcd=inv.cwdDir;}
                }
                wrapperCwds.put(p,wc==null?Cwd.UNKNOWN:wc);wrapperCwdDirs.put(p,wc==null||wc==Cwd.UNKNOWN?null:wcd);
                boolean anyRefs=false;
                for(Inv inv:invs)if(!inv.refs.isEmpty()){anyRefs=true;break;}
                if(!anyRefs)continue;
                refWrappers.add(p);
                Path wrapperAbs=p.toAbsolutePath().normalize(),wrapperDirAbs=p.getParent().toAbsolutePath().normalize();
                for(Inv inv:invs){
                    for(Ref ref:inv.refs){
                        Path target=resolveRef(ref,inv,p.getParent(),root,r,rel(root,p));
                        if(target==null)continue;
                        Path tk=target.toAbsolutePath().normalize();
                        r.consumers.computeIfAbsent(tk,k->new ArrayList<>()).add(new Consumer(wrapperAbs,wrapperDirAbs,inv.cwd,inv.cwdDir,inv.context,inv.line));
                        r.notes.add(rel(root,p)+": wrapper references @"+ref.target()+" -> "+rel(root,target)+" (JVM argument-file consumer edge; wrapper edit is handled separately)");
                    }
                }
            }
        }
        // 1b. Windows native launcher: root starsector.exe reads root vmparams and runs Java with cwd starsector-core
        Path exe=root.resolve("starsector.exe"),vm=root.resolve("vmparams");
        if(coreDir&&nativePhysicalFile(exe,root)&&nativePhysicalDir(core,root)&&nativePhysicalFile(vm,root)){
            Path vmKey=vm.toAbsolutePath().normalize();
            r.consumers.computeIfAbsent(vmKey,k->new ArrayList<>()).add(new Consumer(
                exe.toAbsolutePath().normalize(),root.toAbsolutePath().normalize(),Cwd.CORE,core.toAbsolutePath().normalize(),
                "starsector.exe reads root vmparams and runs Java with cwd starsector-core",0));
            r.notes.add("NATIVE_CONSUMER starsector.exe -> vmparams (cwd starsector-core)");
        }
        // 2. candidate argument files (root, starsector-core, physical core/ alias)
        LinkedHashMap<Path,Chain> map=new LinkedHashMap<>();
        java.util.function.BiConsumer<Path,Kind> add=(p,k)->{
            if(Files.exists(p,NOFOLLOW_LINKS)){
                checkRegularNoReparse(p,root);
                map.putIfAbsent(p.toAbsolutePath().normalize(),new Chain(p.toAbsolutePath().normalize(),k,presetName(p)));
            }
        };
        for(String n:List.of("vmparams","fr.vmparams","Miko_Simple.txt","Miko_Lite.txt"))add.accept(root.resolve(n),Kind.ARGFILE);
        if(coreDir)for(String n:List.of("vmparams","fr.vmparams","Miko_Simple.txt","Miko_Lite.txt"))add.accept(core.resolve(n),Kind.ARGFILE);
        if(aliasDir)add.accept(alias.resolve("fr.vmparams"),Kind.ARGFILE);
        for(Path target:r.consumers.keySet()){
            if(Files.exists(target,NOFOLLOW_LINKS))add.accept(target.toAbsolutePath().normalize(),Kind.ARGFILE);
        }
        // 3. direct wrapper candidates (those not consumed by @argfile)
        for(Map.Entry<Path,Boolean> e:wrapperIsSh.entrySet()){
            if(refWrappers.contains(e.getKey()))continue;
            map.putIfAbsent(e.getKey().toAbsolutePath().normalize(),new Chain(e.getKey().toAbsolutePath().normalize(),e.getValue()?Kind.SHELL:Kind.BATCH,false));
        }
        for(Chain c:map.values()){
            Path key=c.path;
            List<Consumer> cs=r.consumers.get(key);
            if(cs!=null&&!cs.isEmpty()){
                c.referenced=true;
                LinkedHashSet<String> ws=new LinkedHashSet<>();
                for(Consumer cons:cs)ws.add(rel(root,cons.wrapper));
                c.refBy=String.join(", ",ws);
            }
            if(c.kind!=Kind.ARGFILE){
                c.wrapperCwd=wrapperCwds.getOrDefault(key,Cwd.UNKNOWN);
                c.wrapperCwdDir=wrapperCwdDirs.get(key);
            }
            byte[] pre=cache.containsKey(key)?cache.get(key):Files.exists(key,NOFOLLOW_LINKS)?readLauncher(key,root):null;
            if(pre!=null)c.conflictStarCore=hasGalaxyKernel(pre,c.kind);
            r.chains.add(c);
        }
        // 4. StarFG: Runtime.ps1 / Launch.ps1 presence freezes managed launch files
        List<Path> scripts=new ArrayList<>();
        try(var walk=Files.walk(root,2)){
            walk.filter(p->Files.isRegularFile(p,NOFOLLOW_LINKS)).filter(p->{
                String n=lowerName(p);return n.equals("runtime.ps1")||n.equals("launch.ps1");
            }).filter(p->!rel(root,p).startsWith("mods"+java.io.File.separator)&&!rel(root,p).equals("mods")).forEach(scripts::add);
        }catch(IOException ignored){}
        if(!scripts.isEmpty()){
            r.starfg=true;
            for(Path s:scripts){
                r.reports.add("MANAGED_STARFG_REJECTS_OR_STRIPS_AGENT "+rel(root,s)+" (StarFG manages launch arguments and may reject/strip extra agents; managed launch files are frozen)");
            }
            for(Chain c:map.values())c.frozenByStarfG=true;
        }
        // 5. SSOptimizer: warning only, never touch its files
        for(String relp:List.of("ssoptimizer/agent.jar","starsector-core/ssoptimizer/agent.jar")){
            Path sso=root.resolve(relp);
            if(Files.isRegularFile(sso,NOFOLLOW_LINKS)){
                r.ssoptimizer=true;
                r.reports.add("CONFLICT_SSOPTIMIZER_DETECTED "+root.relativize(sso)+" (SSOptimizer has its own launcher/agent; its files are left untouched)");
            }
        }
        // stable output order
        r.chains.sort(Comparator.comparing(c->c.rel));
        return r;
    }
}
