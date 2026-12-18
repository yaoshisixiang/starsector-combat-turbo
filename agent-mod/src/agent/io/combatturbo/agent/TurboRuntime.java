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
    public enum State { WAITING, APPLIED, DISABLED, SKIPPED_STRUCTURAL, FAILED_VERIFY }
    public record Entry(State state,String reason,String target,long durationNanos){}
    private static final ConcurrentMap<String,Entry> status=new ConcurrentHashMap<>();
    private static final LongAdder samples=new LongAdder(), nanos=new LongAdder();
    private static volatile boolean timing=false;
    private static final java.util.logging.Logger MOD_LOGGER=java.util.logging.Logger.getLogger("starsector_combat_turbo");
    private static boolean handlerInstalled;
    private static Path file;
    private static Level level=Level.INFO;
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
                            +" snapshot="+snapshot();
                        log(Level.INFO,diag);
                        return;
                    }
                    if(msg.startsWith("Combat Turbo"))log(r.getLevel(),msg);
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
    private static final Map<String,Map<String,Entry>> outcomes=new TreeMap<>();
    public static synchronized String snapshot(){return new TreeMap<>(status)+" targets="+outcomes;}
    static synchronized void report(String id, State state,String why,String target,long duration){
        Entry e=new Entry(state,why,target,duration);
        if(target.isEmpty()){outcomes.remove(id);status.put(id,e);}
        else{
            var byTarget=outcomes.computeIfAbsent(id,k->new TreeMap<>());byTarget.put(target,e);
            var worst=byTarget.values().stream().filter(x->x.state()==State.FAILED_VERIFY).findFirst()
                .orElseGet(()->byTarget.values().stream().filter(x->x.state()==State.SKIPPED_STRUCTURAL).findFirst().orElse(e));
            status.put(id,worst);
        }
        int a=0,d=0,w=0,sk=0,fa=0;
        for(Entry cur:status.values()){
            switch(cur.state()){
                case APPLIED -> a++;
                case DISABLED -> d++;
                case WAITING -> w++;
                case SKIPPED_STRUCTURAL -> sk++;
                case FAILED_VERIFY -> fa++;
            }
        }
        System.setProperty("io.combatturbo.counts","applied="+a+",disabled="+d+",waiting="+w+",skipped="+sk+",failed="+fa);
        System.setProperty("io.combatturbo.snapshot",snapshot());
        log(state==State.SKIPPED_STRUCTURAL||state==State.FAILED_VERIFY?Level.WARNING:Level.INFO,id+" "+e);
    }
    public static synchronized void log(Level severity,String msg){
        if(severity.intValue()<level.intValue())return;
        String line=Instant.now()+" [combat-turbo] "+severity+" "+msg;
        try{if(file!=null){Path p=file.getParent();if(p!=null)Files.createDirectories(p);Files.writeString(file,line+System.lineSeparator(),StandardOpenOption.CREATE,StandardOpenOption.APPEND);return;}}
        catch(Exception ignored){} System.err.println(line);
    }
}
