package io.combatturbo.agent;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.nio.file.*;
import java.io.*;
import java.time.Instant;
import java.util.logging.Level;
/** The system-loader bridge has no ASM dependency; counters perform no file I/O. */
public final class TurboRuntime {
    public enum State { WAITING, APPLIED, DISABLED, SKIPPED_STRUCTURAL, SKIPPED_DRIFT, FOREIGN_OWNER, FAILED_VERIFY }
    public record Entry(State state,String reason,String target,long durationNanos){}
    private static final ConcurrentMap<String,Entry> status=new ConcurrentHashMap<>();
    private static final LongAdder samples=new LongAdder(), nanos=new LongAdder();
    private static volatile boolean timing=false;
    private static final java.util.logging.Logger MOD_LOGGER=java.util.logging.Logger.getLogger("starsector_combat_turbo");
    private static boolean handlerInstalled;
    private static Path file;
    private static Level level=Level.INFO;
    public static final String DIAG_MOD_CONFLICTS_PROP="io.combatturbo.diag.modConflicts";
    public static final String DIAG_COEXIST_PROP="io.combatturbo.diag.coexist";
    private static final int MAX_MOD_CONFLICTS=16;
    private static final int MAX_COEXIST=32;
    private static final LinkedHashSet<String> modConflicts=new LinkedHashSet<>();
    private static final LinkedHashSet<String> coexistEntries=new LinkedHashSet<>();
    // 17 ids; wave4-ai-guard-ship-target is the id carrying the transformed Ship.getAIFlags
    // entry, so its APPLIED state cannot be replaced by wave4-ai-guard-ai-flags alone.
    public static final List<String> WAVE4_REQUIRED_IDS=List.of(
        "wave4-ai-guard-profiler","wave4-ai-guard-oo0o","wave4-ai-guard-attack-flag","wave4-ai-guard-bounds",
        "wave4-ai-guard-mutable-stat","wave4-ai-guard-stat-bonus","collision-grid","fleet-manager-deployed-index",
        "repo-getlist-cache","wave4-ai-guard-ai-flags","wave4-ai-guard-ship-target","wave4-ai-guard-custom-data",
        "wave4-ai-guard-timeout-map","wave4-ai-guard-dynamic-stats","wave4-ai-guard-behavior-commit","wave4-ai-parallel-loop",
        "listener-range-fastpath");
    private TurboRuntime(){}
    static synchronized void configure(Path f,String l,boolean telemetry){
        file=f;timing=telemetry;
        try{level=Level.parse(l.trim().toUpperCase(Locale.ROOT));}catch(IllegalArgumentException e){
            level=Level.INFO;log(Level.WARNING,"Invalid log.level="+l+"; using INFO");}
        if(!handlerInstalled){
            handlerInstalled=true;
            MOD_LOGGER.addHandler(new java.util.logging.Handler(){
                @Override public void publish(java.util.logging.LogRecord r){
                    if(r==null||r.getMessage()==null)return;
                    String msg=r.getMessage();
                    if(msg.equals("Combat Turbo CMD: AI_PAUSE=true")){
                        io.combatturbo.agent.ai.ParallelAiRuntime.setLivePaused(true);
                        return;
                    }
                    if(msg.equals("Combat Turbo CMD: AI_PAUSE=false")){
                        io.combatturbo.agent.ai.ParallelAiRuntime.setLivePaused(false);
                        return;
                    }
                    if(msg.equals("Combat Turbo CMD: DUMP_DIAGNOSTICS")){
                        String diag="DIAGNOSTICS version="+System.getProperty("io.combatturbo.version","")
                            +" active="+System.getProperty("io.combatturbo.active","false")
                            +" counts="+System.getProperty("io.combatturbo.counts","")
                            +" userConfigLoaded="+System.getProperty("io.combatturbo.userConfigLoaded","false")
                            +" userConfigPath="+System.getProperty("io.combatturbo.userConfigPath","")
                            +" aiRequested="+System.getProperty("io.combatturbo.ai.requested","false")
                            +" aiWorkers="+System.getProperty("io.combatturbo.ai.workers","0")
                            +" aiPaused="+System.getProperty("io.combatturbo.ai.paused","false")
                            +" aiTrippedCount="+System.getProperty("io.combatturbo.ai.trippedCount","0")
                            +" aiLastTrip="+System.getProperty("io.combatturbo.ai.lastTrip","")
                            +" modConflicts="+System.getProperty(DIAG_MOD_CONFLICTS_PROP,"")
                            +" coexist="+System.getProperty(DIAG_COEXIST_PROP,"")
                            +" errorHulls="+System.getProperty("io.combatturbo.diag.errorHulls","")
                            +" snapshot="+snapshot();
                        log(Level.INFO,diag);
                        return;
                    }
                    if(msg.startsWith("Combat Turbo")||msg.startsWith("Patch summary:"))log(r.getLevel(),msg);
                }
                @Override public void flush(){}
                @Override public void close(){}
            });
        }
    }
    public static boolean timingEnabled(){return timing;}
    public static void sample(long start){if(timing){samples.increment();nanos.add(System.nanoTime()-start);}}
    public static long samples(){return samples.sum();}
    public static long totalNanos(){return nanos.sum();}
    public static Entry entry(String id){return status.get(id);}
    /** Number of patch ids currently in the given state (aggregate across targets). */
    public static synchronized int count(State state){int n=0;for(Entry e:status.values())if(e.state()==state)n++;return n;}
    public static synchronized int wave4RequiredOk(){
        int ok=0;
        for(String id:WAVE4_REQUIRED_IDS){
            Entry e=status.get(id);
            if(e!=null&&e.state()==State.APPLIED)ok++;
        }
        return ok;
    }
    public static synchronized String patchSummary(){
        return "Patch summary: applied="+count(State.APPLIED)+" disabled="+count(State.DISABLED)
            +" skipped_structural="+(count(State.SKIPPED_STRUCTURAL)+count(State.SKIPPED_DRIFT)+count(State.FOREIGN_OWNER))+" failed_verify="+count(State.FAILED_VERIFY)
            +" required_ok="+wave4RequiredOk()+"/"+WAVE4_REQUIRED_IDS.size();
    }
    private static final Map<String,Map<String,Entry>> outcomes=new TreeMap<>();
    public static synchronized String snapshot(){return new TreeMap<>(status)+" targets="+outcomes;}
    static synchronized void resetForTests(){
        status.clear();outcomes.clear();
        for(String key:List.of("counts","snapshot","patchSummary"))System.clearProperty("io.combatturbo."+key);
        resetDiagForTests();
    }
    public static synchronized void resetDiagForTests(){
        modConflicts.clear();
        coexistEntries.clear();
        System.clearProperty(DIAG_MOD_CONFLICTS_PROP);
        System.clearProperty(DIAG_COEXIST_PROP);
    }
    static String sanitizeDiagField(String raw,int maxLen){
        if(raw==null||raw.isEmpty())return "";
        StringBuilder sb=new StringBuilder(Math.min(raw.length(),maxLen));
        boolean prevSpace=false;
        for(int i=0;i<raw.length()&&sb.length()<maxLen;i++){
            char c=raw.charAt(i);
            if(c=='|')c='/';
            else if(c==';')c=',';
            else if(c=='\r'||c=='\n'||c=='\t')c=' ';
            if(c==' '){
                if(prevSpace||sb.length()==0)continue;
                prevSpace=true;
            }else prevSpace=false;
            sb.append(c);
        }
        int len=sb.length();
        while(len>0&&sb.charAt(len-1)==' ')len--;
        sb.setLength(len);
        return sb.toString();
    }
    public static synchronized void recordModConflict(String scope,String modOrJarName,String patchIdOrTarget,String reason){
        if(modConflicts.size()>=MAX_MOD_CONFLICTS)return;
        String entry=sanitizeDiagField(scope,32)+"|"+sanitizeDiagField(modOrJarName,96)+"|"+sanitizeDiagField(patchIdOrTarget,128)+"|"+sanitizeDiagField(reason,160);
        if(modConflicts.add(entry)){
            System.setProperty(DIAG_MOD_CONFLICTS_PROP,String.join(";",modConflicts));
        }
    }
    public static synchronized void recordCoexist(String patchId,State state){
        if(patchId==null||patchId.isBlank()||state==null||coexistEntries.size()>=MAX_COEXIST)return;
        String entry=sanitizeDiagField(patchId,96)+":"+state.name();
        if(coexistEntries.add(entry)){
            System.setProperty(DIAG_COEXIST_PROP,String.join(";",coexistEntries));
        }
    }
    static synchronized void report(String id, State state,String why,String target,long duration){
        Entry e=new Entry(state,why,target,duration);
        if(target.isEmpty()){outcomes.remove(id);status.put(id,e);}
        else{
            var byTarget=outcomes.computeIfAbsent(id,k->new TreeMap<>());byTarget.put(target,e);
            var worst=byTarget.values().stream().filter(x->x.state()==State.FAILED_VERIFY).findFirst()
                .orElseGet(()->byTarget.values().stream().filter(x->(x.state()==State.SKIPPED_STRUCTURAL||x.state()==State.SKIPPED_DRIFT||x.state()==State.FOREIGN_OWNER)).findFirst().orElse(e));
            status.put(id,worst);
        }
        if(state==State.SKIPPED_STRUCTURAL||state==State.SKIPPED_DRIFT){
            recordCoexist(id,state);
        }
        int a=0,d=0,w=0,sk=0,fa=0;
        for(Entry cur:status.values()){
            switch(cur.state()){
                case APPLIED -> a++;
                case DISABLED -> d++;
                case WAITING -> w++;
                case SKIPPED_STRUCTURAL,SKIPPED_DRIFT,FOREIGN_OWNER -> sk++;
                case FAILED_VERIFY -> fa++;
            }
        }
        System.setProperty("io.combatturbo.counts","applied="+a+",disabled="+d+",waiting="+w+",skipped="+sk+",failed="+fa);
        System.setProperty("io.combatturbo.snapshot",snapshot());
        System.setProperty("io.combatturbo.patchSummary",patchSummary());
        log(state==State.SKIPPED_STRUCTURAL||state==State.SKIPPED_DRIFT||state==State.FOREIGN_OWNER||state==State.FAILED_VERIFY?Level.WARNING:Level.INFO,id+" "+e);
    }
    public static synchronized void log(Level severity,String msg){
        boolean machine=msg.startsWith("RENDER_V2_DIAG ")||msg.startsWith("Patch summary:")||msg.startsWith("Wave 4 Dual-Lane scheduler:")||msg.startsWith("CflhNameVerifierProbe:");
        if(!machine&&severity.intValue()<level.intValue())return;
        // Startup summary is a single machine-readable line expected to start at column 0.
        String line=msg.startsWith("Startup summary:")?msg:Instant.now()+" [combat-turbo] "+(machine?"":severity+" ")+msg;
        try{if(file!=null){Path p=file.getParent();if(p!=null)Files.createDirectories(p);Files.writeString(file,line+System.lineSeparator(),StandardOpenOption.CREATE,StandardOpenOption.APPEND);return;}}
        catch(Exception ignored){} System.err.println(line);
    }
    /** Writes a probe line regardless of log.level; file if configured/writable, otherwise stderr. */
    public static synchronized void logAlways(String msg){
        String line=Instant.now()+" [combat-turbo] INFO "+msg;
        try{if(file!=null){Path p=file.getParent();if(p!=null)Files.createDirectories(p);Files.writeString(file,line+System.lineSeparator(),StandardOpenOption.CREATE,StandardOpenOption.APPEND);return;}}
        catch(Exception ignored){} System.err.println(line);
    }
}
