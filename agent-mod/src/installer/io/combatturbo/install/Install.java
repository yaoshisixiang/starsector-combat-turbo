package io.combatturbo.install;
import java.io.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.attribute.*;
import java.security.*;
import java.time.*;
import java.time.format.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
/** ASCII-token splice over a reversible byte-to-character mapping, with an install ledger for exact uninstall. */
public final class Install {
    static final String REL="mods/starsector-combat-turbo/agent/combat-turbo-agent.jar";
    static final String CORE_FLAG="-javaagent:../mods/starsector-combat-turbo/agent/combat-turbo-agent.jar";
    static final String ROOT_FLAG="-javaagent:"+REL;
    static final String FLAG=CORE_FLAG;
    static final String STATE="mods/starsector-combat-turbo/installer/state-v1";
    static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");
    static String shellFlag(Path jar){
        String path=jar.toAbsolutePath().toString().replace(java.io.File.separatorChar,'/');
        if(path.indexOf('\n')>=0||path.indexOf('\r')>=0)throw new IllegalArgumentException("newline in launcher path");
        String token="'-javaagent:"+path.replace("'","'\\''")+"'";
        return new String(token.getBytes(StandardCharsets.UTF_8),StandardCharsets.ISO_8859_1);
    }
    static String sha(byte[] b)throws Exception{
        byte[] d=MessageDigest.getInstance("SHA-256").digest(b);
        StringBuilder s=new StringBuilder();for(byte x:d)s.append(String.format("%02x",x&255));return s.toString();
    }
    record Change(Path path,byte[] orig,byte[] next,String rel){}
    record Rec(String rel,String preSha,String postSha){}
    static final class Plan{
        LauncherDiscovery.Chain chain;LaunchPlanner.Scan scan;byte[] orig,next;String flag;String status;
        List<String> codes=new ArrayList<>();boolean recognized;
    }
    static Path ledgerPath(Path root){return root.resolve(STATE).resolve("ledger.tsv");}
    static Path prePath(Path root,String sha){return root.resolve(STATE).resolve("pre").resolve(sha+".bin");}

    // ---- I-3: shared symlink/junction/reparse guard for every path we read, create or write ----
    static void requireSafePath(Path root,Path target){
        if(root==null||target==null)throw new IllegalArgumentException("refusing reparse point path: null");
        Path rootAbs=root.toAbsolutePath().normalize();
        Path rootReal;
        try{rootReal=rootAbs.toRealPath();}catch(IOException e){throw new IllegalArgumentException("cannot resolve GAME_ROOT: "+rootAbs,e);}
        Path t=target.toAbsolutePath().normalize();
        if(!t.startsWith(rootAbs))throw new IllegalArgumentException("refusing reparse point path (escapes GAME_ROOT): "+t);
        checkNoReparse(rootAbs,rootReal);
        Path rel=rootAbs.relativize(t);
        Path cur=rootAbs;
        for(Path part:rel){
            cur=cur.resolve(part);
            if(Files.exists(cur,NOFOLLOW_LINKS))checkNoReparse(cur,rootReal);
        }
    }
    static void checkNoReparse(Path p,Path rootReal){
        if(Files.isSymbolicLink(p))throw new IllegalArgumentException("refusing reparse point path: "+p);
        BasicFileAttributes a;
        try{a=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);}catch(IOException e){throw new IllegalArgumentException("cannot inspect path (reparse point check): "+p,e);}
        if(a.isSymbolicLink()||a.isOther())throw new IllegalArgumentException("refusing reparse point path: "+p);
        boolean rp=false,has=false;
        try{
            Object v=Files.getAttribute(p,"dos:reparsePoint",NOFOLLOW_LINKS);
            has=true;
            if(v instanceof Boolean)rp=(Boolean)v;
            else if(v!=null)rp=!v.toString().equalsIgnoreCase("false");
        }catch(UnsupportedOperationException|IOException|IllegalArgumentException ignored){}
        if(has&&rp)throw new IllegalArgumentException("refusing reparse point path: "+p);
        try{
            Path real=p.toRealPath();
            if(!real.startsWith(rootReal))throw new IllegalArgumentException("refusing reparse point path (escapes GAME_ROOT): "+p);
        }catch(IOException e){throw new IllegalArgumentException("cannot resolve path (reparse point check): "+p,e);}
    }

    static Map<String,Rec> loadLedger(Path root)throws IOException{
        Map<String,Rec> map=new LinkedHashMap<>();Path ledger=ledgerPath(root);
        requireSafePath(root,ledger);
        if(!Files.exists(ledger,NOFOLLOW_LINKS))return map;
        if(Files.isSymbolicLink(ledger)||!Files.isRegularFile(ledger,NOFOLLOW_LINKS))throw new IllegalArgumentException("corrupt installer ledger: "+ledger);
        for(String line:Files.readAllLines(ledger,StandardCharsets.UTF_8)){
            if(line.isEmpty())continue;String[] c=line.split("\t",-1);
            if(c.length!=3||!c[1].matches("[0-9a-f]{64}")||!c[2].matches("[0-9a-f]{64}"))throw new IllegalArgumentException("corrupt installer ledger: "+ledger);
            String rel=new String(Base64.getDecoder().decode(c[0]),StandardCharsets.UTF_8);
            if(rel.isEmpty()||Path.of(rel).isAbsolute()||rel.contains("..")||rel.indexOf('\0')>=0)throw new IllegalArgumentException("corrupt installer ledger path: "+ledger);
            map.put(rel,new Rec(rel,c[1],c[2]));
        }
        return map;
    }
    static String ledgerText(Map<String,Rec> map){
        StringBuilder b=new StringBuilder();
        for(Rec r:map.values())b.append(Base64.getEncoder().encodeToString(r.rel.getBytes(StandardCharsets.UTF_8))).append('\t').append(r.preSha).append('\t').append(r.postSha).append('\n');
        return b.toString();
    }
    static void writeLedger(Path root,Map<String,Rec> map)throws IOException{
        Path ledger=ledgerPath(root);
        requireSafePath(root,ledger);
        Path parent=ledger.getParent();
        Files.createDirectories(parent);
        requireSafePath(root,ledger);
        Path tmp=Files.createTempFile(parent,".ledger-",".tmp");
        try{
            requireSafePath(root,tmp);
            Files.write(tmp,ledgerText(map).getBytes(StandardCharsets.UTF_8));
            requireSafePath(root,ledger);
            Files.move(tmp,ledger,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(tmp);}
    }
    static List<Path> matchingBackups(Path root,Path p,byte[] expected)throws IOException{
        requireSafePath(root,p);
        List<Path> out=new ArrayList<>();Path dir=p.getParent();String prefix=p.getFileName()+".bak-combatturbo-";
        if(dir==null||!Files.isDirectory(dir,NOFOLLOW_LINKS))return out;
        requireSafePath(root,dir);
        try(var st=Files.list(dir)){
            for(Path q:st.sorted().toList()){
                if(!q.getFileName().toString().startsWith(prefix))continue;
                requireSafePath(root,q);
                if(Files.isSymbolicLink(q)||!Files.isRegularFile(q,NOFOLLOW_LINKS))continue;
                if(Arrays.equals(Files.readAllBytes(q),expected))out.add(q);
            }
        }
        return out;
    }
    static int lineNo(byte[] b,int off){
        String s=new String(b,StandardCharsets.ISO_8859_1);int n=1;int e=Math.min(off,s.length());
        for(int i=0;i<e;i++)if(s.charAt(i)=='\n')n++;
        return n;
    }
    static void replaceFile(Path root,Path p,byte[] next)throws IOException{
        requireSafePath(root,p);
        Path tmp=Files.createTempFile(p.getParent(),".combatturbo-",".tmp");
        try{
            requireSafePath(root,tmp);
            Files.copy(p,tmp,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.COPY_ATTRIBUTES);
            Files.write(tmp,next);
            requireSafePath(root,p);requireSafePath(root,tmp);
            Files.move(tmp,p,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            requireSafePath(root,p);
        }finally{Files.deleteIfExists(tmp);}
    }

    // ---- I-1: per-argfile flag encoding from proven consumer Java cwd ----
    static String argfileFlag(Path root,Path key,LauncherDiscovery.Result disc,List<String> codes){
        Path rootAbs=root.toAbsolutePath().normalize();
        List<LauncherDiscovery.Consumer> cs=disc.consumers.get(key.toAbsolutePath().normalize());
        if(cs==null||cs.isEmpty())return null;
        boolean known=true;LauncherDiscovery.Cwd effective=null;
        for(LauncherDiscovery.Consumer cons:cs){
            if(cons.cwd==LauncherDiscovery.Cwd.UNKNOWN||cons.cwdDir==null){known=false;break;}
            if(effective==null)effective=cons.cwd;
            else if(effective!=cons.cwd){known=false;break;}
        }
        if(known&&effective==LauncherDiscovery.Cwd.CORE)return CORE_FLAG;
        if(known&&effective==LauncherDiscovery.Cwd.ROOT)return ROOT_FLAG;
        String abs=rootAbs.resolve(REL).toAbsolutePath().normalize().toString().replace(java.io.File.separatorChar,'/');
        if(!encodableAgentPath(abs))codes.add("BLOCKED_AMBIGUOUS_CWD");
        return "-javaagent:"+abs;
    }
    static boolean encodableAgentPath(String path){
        if(path==null||path.isEmpty())return false;
        for(int i=0;i<path.length();i++){
            char c=path.charAt(i);
            if(c<=0x20||c==0x7F||c>0x7F||c=='"'||c=='\''||c=='='||c=='#')return false;
        }
        return true;
    }
    static List<Path> ownershipBases(LauncherDiscovery.Chain c,LauncherDiscovery.Result disc,Path key){
        List<Path> bases=new ArrayList<>();
        if(c.kind==LauncherDiscovery.Kind.ARGFILE){
            List<LauncherDiscovery.Consumer> cs=disc.consumers.get(key);
            if(cs!=null&&!cs.isEmpty()){
                for(LauncherDiscovery.Consumer cons:cs){
                    Path b=cons.cwdDir!=null?cons.cwdDir:key.getParent();
                    if(!bases.contains(b))bases.add(b);
                }
            }else bases.add(key.getParent());
        }else{
            if(c.wrapperCwdDir!=null)bases.add(c.wrapperCwdDir);
            if(!bases.contains(key.getParent()))bases.add(key.getParent());
        }
        return bases;
    }

    // ---- I-4: ledger-first uninstall restore state per ledger record ----
    enum RestoreKind{RESTORE,ALREADY,PREIMAGE_MISSING,PREIMAGE_MISMATCH,THIRD_STATE,MISSING_FILE,NOT_REGULAR,NOT_WRITABLE}
    static final class LedgerResult{
        Rec rec;Path path;RestoreKind kind;byte[] cur,pre;
    }
    static Map<String,LedgerResult> planRestores(Path root,Map<String,Rec> ledger)throws Exception{
        Map<String,LedgerResult> out=new LinkedHashMap<>();
        for(Rec rec:ledger.values()){
            Path target=root.resolve(rec.rel).toAbsolutePath().normalize();
            requireSafePath(root,target);
            LedgerResult lr=new LedgerResult();lr.rec=rec;lr.path=target;
            if(Files.isSymbolicLink(target)||!Files.exists(target,NOFOLLOW_LINKS)){lr.kind=RestoreKind.MISSING_FILE;out.put(rec.rel,lr);continue;}
            BasicFileAttributes at;
            try{at=Files.readAttributes(target,BasicFileAttributes.class,NOFOLLOW_LINKS);}catch(IOException e){throw new IllegalArgumentException("cannot inspect "+target,e);}
            if(at.isSymbolicLink()||at.isOther()||!at.isRegularFile()){lr.kind=RestoreKind.NOT_REGULAR;out.put(rec.rel,lr);continue;}
            byte[] cur;
            try{cur=Files.readAllBytes(target);}catch(IOException e){throw new IllegalArgumentException("cannot read "+target,e);}
            lr.cur=cur;
            String curSha=sha(cur);
            if(curSha.equals(rec.postSha)){
                Path pre=prePath(root,rec.preSha);
                requireSafePath(root,pre);
                if(Files.isSymbolicLink(pre)||!Files.exists(pre,NOFOLLOW_LINKS)||!Files.isRegularFile(pre,NOFOLLOW_LINKS)){
                    lr.kind=RestoreKind.PREIMAGE_MISSING;out.put(rec.rel,lr);continue;
                }
                byte[] preBytes;
                try{preBytes=Files.readAllBytes(pre);}catch(IOException e){throw new IllegalArgumentException("cannot read "+pre,e);}
                if(!sha(preBytes).equals(rec.preSha)){lr.kind=RestoreKind.PREIMAGE_MISMATCH;out.put(rec.rel,lr);continue;}
                lr.pre=preBytes;
                if(!Files.isWritable(target)||!Files.isWritable(target.getParent())){lr.kind=RestoreKind.NOT_WRITABLE;out.put(rec.rel,lr);continue;}
                lr.kind=RestoreKind.RESTORE;
            }else if(curSha.equals(rec.preSha)){
                lr.kind=RestoreKind.ALREADY;
            }else{
                lr.kind=RestoreKind.THIRD_STATE;
            }
            out.put(rec.rel,lr);
        }
        return out;
    }
    static List<String> javaagentTargets(byte[] b,LauncherDiscovery.Kind kind){
        String s=new String(b,StandardCharsets.ISO_8859_1);
        List<String> out=new ArrayList<>();
        if(kind==LauncherDiscovery.Kind.ARGFILE){
            for(LauncherTokens.Token t:LauncherTokens.argfile(s))addIfAgent(t.value(),out);
        }else{
            boolean sh=kind==LauncherDiscovery.Kind.SHELL;
            String work=LauncherTokens.bom(s,0)?"   "+s.substring(3):s;
            for(int[] g:LauncherTokens.logicalGroups(work,sh)){
                int gs=g[0],ge=g[1];
                if(LaunchPlanner.skipLine(work,gs,ge,sh))continue;
                int args=LaunchPlanner.javaArgsStart(work,gs,ge,sh);if(args<0)continue;
                for(LauncherTokens.Token t:LauncherTokens.words(work,args,ge)){
                    String v=t.value();
                    if(v.equals(LaunchPlanner.MAIN))break;
                    addIfAgent(v,out);
                }
            }
        }
        return out;
    }
    static void addIfAgent(String v,List<String> out){
        String s=LauncherTokens.stripOuterQuotes(v);
        if(!s.toLowerCase(Locale.ROOT).startsWith("-javaagent:"))return;
        String p=s.substring("-javaagent:".length());
        int eq=p.indexOf('=');if(eq>=0)p=p.substring(0,eq);
        out.add(LauncherTokens.stripOuterQuotes(p));
    }
    static LauncherDiscovery.Kind kindForPath(String rel){
        String l=rel.toLowerCase(Locale.ROOT);
        if(l.endsWith(".bat")||l.endsWith(".cmd"))return LauncherDiscovery.Kind.BATCH;
        if(l.endsWith(".sh")||l.endsWith(".command"))return LauncherDiscovery.Kind.SHELL;
        return LauncherDiscovery.Kind.ARGFILE;
    }

    public static void main(String[] a)throws Exception{
        if(a.length<1||a.length>3)
            throw new IllegalArgumentException("Usage: --dry-run|--install|--uninstall|--status|--tune|--untune [--dry-run] [GAME_ROOT]");
        String mode=null;boolean dryFlag=false;String rootArg=null;
        for(String tok:a){
            if(tok.equals("--dry-run"))dryFlag=true;
            else if(Set.of("--install","--uninstall","--status","--tune","--untune").contains(tok)){
                if(mode!=null)throw new IllegalArgumentException("Usage: --dry-run|--install|--uninstall|--status|--tune|--untune [--dry-run] [GAME_ROOT]");
                mode=tok;
            }else if(rootArg==null&&!tok.startsWith("-"))rootArg=tok;
            else throw new IllegalArgumentException("Usage: --dry-run|--install|--uninstall|--status|--tune|--untune [--dry-run] [GAME_ROOT]");
        }
        if(mode==null&&dryFlag)mode="--dry-run";
        if(mode==null)throw new IllegalArgumentException("Usage: --dry-run|--install|--uninstall|--status|--tune|--untune [--dry-run] [GAME_ROOT]");
        Path jar=Path.of(Install.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path argRoot=rootArg!=null?Path.of(rootArg):jar.getParent().getParent().getParent().getParent();
        String rawRoot=argRoot.toString();
        if(rawRoot.indexOf('\0')>=0||rawRoot.startsWith("\\\\")||rawRoot.startsWith("//"))throw new IllegalArgumentException("unsupported GAME_ROOT path: "+rawRoot);
        Path root=argRoot.toRealPath();
        boolean tune=mode.equals("--tune"),untune=mode.equals("--untune");
        boolean install=mode.equals("--install")||tune,uninstall=mode.equals("--uninstall")||untune;
        boolean dry=dryFlag||mode.equals("--dry-run"),status=mode.equals("--status");
        if(tune&&dry)install=false;
        if(untune&&dry)uninstall=true;
        long tuneRamMb=tune?HardwareTuner.detectRamMb():0L;
        Path payloadPath=root.resolve(REL).toAbsolutePath().normalize();
        requireSafePath(root,payloadPath);
        boolean payload=Files.isRegularFile(payloadPath,NOFOLLOW_LINKS);
        if(install&&!payload)throw new IllegalArgumentException("copy mod folder into GAME_ROOT/mods first");
        Map<String,Rec> ledger=loadLedger(root);
        LauncherDiscovery.Result disc=LauncherDiscovery.discover(root);
        for(String rep:disc.reports)System.out.println(rep);
        for(String note:disc.notes)System.out.println(note);
        long presetCount=disc.chains.stream().filter(c->c.preset).count();
        boolean missingPayload=dry&&!payload;
        Map<String,LedgerResult> restores=new LinkedHashMap<>();
        boolean uninstallFailure=false;
        if(uninstall){
            restores=planRestores(root,ledger);
            for(LedgerResult lr:restores.values())
                if(lr.kind!=RestoreKind.RESTORE&&lr.kind!=RestoreKind.ALREADY)uninstallFailure=true;
        }
        List<Plan> plans=new ArrayList<>();
        boolean anyRecognized=false,anySkipped=false,conflict=false;
        Set<String> chainRels=new HashSet<>();
        Map<String,LauncherDiscovery.Kind> chainKinds=new HashMap<>();
        for(LauncherDiscovery.Chain c:disc.chains){
            Path key=c.path.toAbsolutePath().normalize();
            String rel=root.relativize(key).toString();
            String flag=null;
            List<String> flagCodes=new ArrayList<>();
            if(c.kind==LauncherDiscovery.Kind.ARGFILE){
                flag=argfileFlag(root,key,disc,flagCodes);
                if(flag==null){
                    if(c.preset&&!(uninstall&&ledger.containsKey(rel))){
                        Plan p=new Plan();p.chain=c;p.orig=LauncherDiscovery.readLauncher(key,root);p.next=p.orig;p.status="preset";
                        p.codes.add("DETECTED_PRESET_NOT_EDITABLE");plans.add(p);conflict=true;chainRels.add(rel);chainKinds.put(rel,c.kind);
                        continue;
                    }
                    System.out.println("SKIP argfile without proven consumer: "+rel);
                    anySkipped=true;
                    continue;
                }
            }else if(c.kind==LauncherDiscovery.Kind.BATCH){
                Path parent=key.getParent();boolean sub=parent!=null&&!parent.equals(root);
                flag="\"-javaagent:%~dp0"+(sub?"../":"")+REL+"\"";
            }else flag=shellFlag(root.resolve(REL));
            chainRels.add(rel);chainKinds.put(rel,c.kind);
            boolean ledgerManaged=uninstall&&ledger.containsKey(rel);
            LaunchPlanner.Scan scan;byte[] orig;String work;
            orig=LauncherDiscovery.readLauncher(key,root);
            work=LauncherDiscovery.parseWork(orig);
            Rec rec=ledger.get(rel);
            boolean ledgerPost=rec!=null&&sha(orig).equals(rec.postSha);
            List<Path> bases=ownershipBases(c,disc,key);
            LaunchPlanner.Ownership own=LaunchPlanner.ownership(root,payloadPath,
                c.kind==LauncherDiscovery.Kind.ARGFILE?null:key.getParent(),bases,ledgerPost);
            scan=c.kind==LauncherDiscovery.Kind.ARGFILE?LaunchPlanner.analyzeArgfile(work,flag,key,own)
                 :LaunchPlanner.analyzeWrapper(work,flag,c.kind==LauncherDiscovery.Kind.SHELL,key,own);
            Plan p=new Plan();p.chain=c;p.scan=scan;p.orig=orig;p.flag=flag;
            p.codes.addAll(flagCodes);
            if(!scan.foreignTokens.isEmpty())p.codes.add("SKIPPED_FOREIGN_SAME_NAME_AGENT");
            p.recognized=scan.accepted;
            if(scan.accepted)anyRecognized=true;
            if(!scan.accepted&&c.frozenByStarfG)anyRecognized=true;
            if(!ledgerManaged){
                if(c.frozenByStarfG)p.codes.add("MANAGED_STARFG_REJECTS_OR_STRIPS_AGENT");
                if(c.preset&&!(scan.accepted&&presetCount==1&&c.referenced))
                    p.codes.add("DETECTED_PRESET_NOT_EDITABLE");
                if(c.conflictStarCore)p.codes.add("CONFLICT_STARCORE_DETECTED");
            }
            if(!p.codes.isEmpty())conflict=true;
            if(!scan.accepted){
                if(c.preset&&p.codes.contains("DETECTED_PRESET_NOT_EDITABLE")){/* already reported below */}
                else if(!c.frozenByStarfG&&!c.conflictStarCore&&!ledgerManaged)System.out.println("SKIP unrecognized launcher: "+key.getFileName());
            }
            p.status=scan.owned+"/"+scan.known+" launch line(s) currently installed";
            p.next=orig;
            if(!p.codes.isEmpty()){plans.add(p);continue;}
            if(uninstall){
                if(!ledgerManaged){
                    if(scan.accepted&&scan.ownedToken!=null&&scan.known>0){
                        byte[] cand=LaunchPlanner.apply(orig,LaunchPlanner.uninstallEdits(scan,flag,orig));
                        List<Path> matches=matchingBackups(root,key,cand);
                        if(matches.size()==1)p.next=cand;
                        else throw new IllegalArgumentException("cannot restore "+rel+": no install ledger and "+(matches.isEmpty()?"no pre-install .bak-combatturbo-* backup matches the expected pre-install bytes":"multiple matching backups make recovery ambiguous")+"; file left unchanged");
                    }
                }else{
                    LedgerResult lr=restores.get(rel);
                    if(lr!=null&&lr.kind==RestoreKind.RESTORE)p.next=lr.pre;
                }
            }else{
                List<LaunchPlanner.Edit> edits=LaunchPlanner.installEdits(scan,flag,orig,key);
                p.next=LaunchPlanner.apply(orig,edits);
                if(tune&&scan.accepted&&scan.foreignTokens.isEmpty()){
                    HardwareTuner.TuneOutcome to=HardwareTuner.tune(root,key,p.next,c.kind,own,flag,tuneRamMb);
                    p.next=to.bytes;
                    for(String w:to.warnings)System.out.println("WARNING "+w);
                    if(to.tuned)System.out.println("  [TUNE] "+rel+": "+to.summary);
                }
            }
            plans.add(p);
        }
        for(Map.Entry<Path,LauncherDiscovery.Kind> e:disc.allWrappers.entrySet())
            chainKinds.putIfAbsent(root.relativize(e.getKey().toAbsolutePath().normalize()).toString(),e.getValue());
        if(!anyRecognized&&!conflict&&!disc.starfg&&!disc.ssoptimizer&&!(uninstall&&!ledger.isEmpty())&&!(anySkipped&&!uninstall))throw new IllegalArgumentException("no recognizable launcher under "+root);
        if(!uninstall&&disc.starfg&&plans.stream().noneMatch(p->p.codes.contains("MANAGED_STARFG_REJECTS_OR_STRIPS_AGENT")))conflict=true;
        if(missingPayload)System.out.println("BLOCKED_MISSING_PAYLOAD "+REL+" absent; preview only");
        List<Change> changes=new ArrayList<>();
        Set<String> changeRels=new HashSet<>();
        for(Plan p:plans){
            boolean diff=!Arrays.equals(p.orig,p.next);String rel=root.relativize(p.chain.path.toAbsolutePath().normalize()).toString();
            boolean ledgerManaged=uninstall&&ledger.containsKey(rel);
            String base=rel+" "+p.status;
            if(!p.codes.isEmpty())System.out.println(base+" ["+String.join(",",p.codes)+"]");
            else if(diff)System.out.println(base+" -> "+(dry?"would change":"change"));
            else System.out.println(base+((install||(dry&&!uninstall))?" (unchanged; already installed)":" (unchanged)"));
            if(!p.codes.isEmpty())continue;
            if(dry){
                if(uninstall){
                    if(diff)System.out.println("  plan: restore pre-install bytes from "+(ledgerManaged?"install ledger":"backup"));
                }else if(p.scan.accepted){
                    if(p.scan.ownedToken!=null&&!p.scan.canonical){
                        System.out.println("  plan: replace stale token at line "+lineNo(p.orig,p.scan.ownedToken.start())+" with "+p.flag);
                    }else if(!diff){
                        System.out.println("  plan: already installed; no change");
                    }else{
                        System.out.println("  plan: "+(p.scan.argfile?"insert":"insert before -classpath")+" '"+p.flag+"' before -classpath at line "+lineNo(p.orig,p.scan.cpStart));
                    }
                }
                if(diff&&!missingPayload&&(p.scan.argfile||p.chain.kind!=LauncherDiscovery.Kind.ARGFILE)){
                    Path parent=p.chain.path.getParent();
                    if(!Files.isWritable(parent)||!Files.isWritable(p.chain.path))throw new IllegalArgumentException("not writable: "+p.chain.path);
                }
            }
            if(diff&&!ledgerManaged){changes.add(new Change(p.chain.path,p.orig,p.next,rel));changeRels.add(rel);}
        }
        if(uninstall){
            for(LedgerResult lr:restores.values()){
                if(lr.kind!=RestoreKind.RESTORE)continue;
                if(!chainRels.contains(lr.rec.rel)&&!status)
                    System.out.println(lr.rec.rel+(dry?" -> would change":" -> change"));
                if(!changeRels.contains(lr.rec.rel)){
                    changes.add(new Change(lr.path,lr.cur,lr.pre,lr.rec.rel));changeRels.add(lr.rec.rel);
                }
            }
            for(LedgerResult lr:restores.values()){
                String rel=lr.rec.rel;
                if(lr.kind==RestoreKind.PREIMAGE_MISSING)
                    System.out.println("cannot restore "+rel+": ledger preimage missing: "+prePath(root,lr.rec.preSha)+"; file left unchanged");
                else if(lr.kind==RestoreKind.PREIMAGE_MISMATCH)
                    System.out.println("cannot restore "+rel+": ledger preimage checksum mismatch: "+prePath(root,lr.rec.preSha)+"; file left unchanged");
                else if(lr.kind==RestoreKind.THIRD_STATE)
                    System.out.println("cannot restore "+rel+": file changed since install (third state); original preimage is "+prePath(root,lr.rec.preSha)+", manual merge required; file left unchanged");
                else if(lr.kind==RestoreKind.MISSING_FILE)
                    System.out.println("cannot restore "+rel+": file is missing; left unchanged");
                else if(lr.kind==RestoreKind.NOT_REGULAR)
                    System.out.println("cannot restore "+rel+": not a regular file; left unchanged");
                else if(lr.kind==RestoreKind.NOT_WRITABLE)
                    System.out.println("cannot restore "+rel+": file is not writable; left unchanged");
            }
        }
        if(!status&&!dry){
            for(Change c:changes){
                requireSafePath(root,c.path);requireSafePath(root,c.path.getParent());
                if(!Files.isWritable(c.path.getParent())||!Files.isWritable(c.path))throw new IllegalArgumentException("not writable: "+c.path);
            }
            if(install&&!changes.isEmpty()){
                Path preDir=prePath(root,"x").getParent();
                requireSafePath(root,preDir);
                Files.createDirectories(preDir);
                requireSafePath(root,preDir);
                for(Change c:changes){
                    String curSha=sha(c.orig),postSha=sha(c.next);
                    Rec existing=ledger.get(c.rel);
                    String preSha=(tune&&existing!=null&&existing.postSha.equals(curSha))?existing.preSha:curSha;
                    Path pre=prePath(root,preSha);
                    requireSafePath(root,pre);
                    if(Files.exists(pre,NOFOLLOW_LINKS)){
                        if(Files.isSymbolicLink(pre)||!Files.isRegularFile(pre,NOFOLLOW_LINKS)||!sha(Files.readAllBytes(pre)).equals(preSha))
                            throw new IllegalArgumentException("installer ledger preimage checksum mismatch: "+pre);
                    }else Files.write(pre,c.orig);
                    requireSafePath(root,pre);
                    ledger.put(c.rel,new Rec(c.rel,preSha,postSha));
                }
                writeLedger(root,ledger);
            }
            for(Change c:changes){
                requireSafePath(root,c.path);
                if(!Arrays.equals(Files.readAllBytes(c.path),c.orig))throw new IllegalStateException("launcher changed during planning: "+c.path);
                Path backup=c.path.resolveSibling(c.path.getFileName()+".bak-combatturbo-"+DATE.format(LocalDateTime.now())+"-"+UUID.randomUUID().toString().substring(0,8));
                requireSafePath(root,backup);
                Files.copy(c.path,backup,StandardCopyOption.COPY_ATTRIBUTES);
                replaceFile(root,c.path,c.next);
            }
        }
        if(uninstall){
            if(!status&&!dry){
                LauncherDiscovery.Result after=LauncherDiscovery.discover(root);
                Map<Path,LauncherDiscovery.Kind> scan=new LinkedHashMap<>();
                Map<Path,LauncherDiscovery.Chain> chainByPath=new HashMap<>();
                for(LauncherDiscovery.Chain c:after.chains){
                    Path key=c.path.toAbsolutePath().normalize();
                    scan.put(key,c.kind);chainByPath.put(key,c);
                }
                for(Map.Entry<Path,LauncherDiscovery.Kind> e:after.allWrappers.entrySet())scan.putIfAbsent(e.getKey(),e.getValue());
                for(Rec rec:ledger.values()){
                    Path p=root.resolve(rec.rel).toAbsolutePath().normalize();
                    if(Files.isSymbolicLink(p)||!Files.isRegularFile(p,NOFOLLOW_LINKS)||!Files.isReadable(p))continue;
                    scan.putIfAbsent(p,kindForPath(rec.rel));
                }
                int remaining=0;
                for(Map.Entry<Path,LauncherDiscovery.Kind> e:scan.entrySet()){
                    Path key=e.getKey();LauncherDiscovery.Kind kind=e.getValue();
                    byte[] b=LauncherDiscovery.readLauncher(key,root);
                    String rel=root.relativize(key).toString();
                    Rec rec=ledger.get(rel);
                    boolean ledgerPost=rec!=null&&sha(b).equals(rec.postSha);
                    LauncherDiscovery.Chain ch=chainByPath.get(key);
                    List<Path> bases=new ArrayList<>();
                    if(ch!=null)bases=ownershipBases(ch,after,key);else bases.add(key.getParent());
                    LaunchPlanner.Ownership own=LaunchPlanner.ownership(root,payloadPath,kind==LauncherDiscovery.Kind.ARGFILE?null:key.getParent(),bases,ledgerPost);
                    for(String target:javaagentTargets(b,kind)){
                        if(LaunchPlanner.sameNameAgent(target)||LaunchPlanner.owns(own,"-javaagent:"+target)){
                            System.out.println("REMAINING_JAVAAGENT "+rel+": "+target);
                            remaining++;
                        }else{
                            System.out.println("THIRD_PARTY_JAVAAGENT "+rel+": "+target+" (not a Combat Turbo reference; do not delete third-party agents)");
                        }
                    }
                }
                boolean restoredToken=false;
                for(LedgerResult lr:restores.values()){
                    if(lr.kind!=RestoreKind.RESTORE)continue;
                    LauncherDiscovery.Kind k=chainKinds.getOrDefault(lr.rec.rel,kindForPath(lr.rec.rel));
                    List<String> targets=javaagentTargets(lr.pre,k);
                    if(targets.isEmpty())continue;
                    Path key=lr.path;
                    LauncherDiscovery.Chain ch=chainByPath.get(key);
                    List<Path> bases=new ArrayList<>();
                    if(ch!=null)bases=ownershipBases(ch,after,key);else bases.add(key.getParent());
                    boolean ledgerPost=lr.cur!=null&&sha(lr.cur).equals(lr.rec.postSha);
                    LaunchPlanner.Ownership own=LaunchPlanner.ownership(root,payloadPath,k==LauncherDiscovery.Kind.ARGFILE?null:key.getParent(),bases,ledgerPost);
                    boolean hasCt=false,hasThird=false;
                    for(String target:targets){
                        if(LaunchPlanner.sameNameAgent(target)||LaunchPlanner.owns(own,"-javaagent:"+target))hasCt=true;else hasThird=true;
                    }
                    if(hasCt){
                        System.out.println("RESTORED_PREIMAGE_WITH_EXISTING_TOKEN "+lr.rec.rel);
                        restoredToken=true;
                    }else if(hasThird){
                        System.out.println("RESTORED_PREIMAGE_WITH_THIRD_PARTY_AGENT "+lr.rec.rel);
                    }
                }
                if(remaining>0||restoredToken||uninstallFailure||conflict)System.exit(2);
            }else if(!status&&dry){
                if(conflict||uninstallFailure)System.exit(2);
            }
        }else if(conflict&&!status)System.exit(2);
    }
}
