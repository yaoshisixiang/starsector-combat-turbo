package io.combatturbo.agent;
import java.util.*;
/** Core symbol presence only: never opens a whole JAR, loads a game class, or depends on UI translations. */
public enum VersionProfile {
    RC8,RC10,UNKNOWN;
    private static final Map<ClassLoader,VersionProfile> CACHE=Collections.synchronizedMap(new WeakHashMap<>());
    private static final ThreadLocal<VersionProfile> ACTIVE=new ThreadLocal<>();
    private static final String ROOT="com/fs/starfarer/combat/";
    private static boolean has(ClassLoader l,String n){return l.getResource(ROOT+n+".class")!=null;}
    public static VersionProfile detect(ClassLoader l){
        if(l==null)return UNKNOWN;
        var cached=CACHE.get(l);if(cached!=null)return cached;
        try{
            boolean a=has(l,"new/T")&&has(l,"O")&&has(l,"ai/OO0O");
            boolean b=has(l,"new/S")&&has(l,"while")&&has(l,"ai/N");
            var result=a==b?UNKNOWN:a?RC8:RC10;
            CACHE.put(l,result);return result;
        }catch(RuntimeException failure){return UNKNOWN;}
    }
    public boolean isRc10(){return this==RC10;}
    public static VersionProfile current(){var p=ACTIVE.get();return p!=null?p:detect(Thread.currentThread().getContextClassLoader());}
    public interface Scope extends AutoCloseable {void close();}
    public Scope enter(){var prev=ACTIVE.get();ACTIVE.set(this);return ()->{if(prev==null)ACTIVE.remove();else ACTIVE.set(prev);};}
    static boolean sensitive(String id){return id.startsWith("wave4-ai-")||id.startsWith("fighter-ai-")||switch(id){
        case "ai-incoming-threat-nocopy","ai-threat-eval-fastloop","attack-ai-fastpath","fow-reveal-zero-alloc","fow-engine-cache","entities-a-no-boxing","task-manager-readonly-view","tesselator-bounds-cache","damage-color-cache","campaign-memory-empty-guard","campaign-pattern-cache","render-sprite-batch","render-engine-flame-batch","mod-profiler","campaign-reach-economy-cache","campaign-fleet-broadphase" -> true;
        default -> false;};}
}
