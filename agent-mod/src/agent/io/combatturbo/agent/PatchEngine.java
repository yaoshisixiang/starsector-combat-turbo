package io.combatturbo.agent;
import java.lang.instrument.*;
import java.security.*;
import java.util.*;
import org.objectweb.asm.tree.*;
import static io.combatturbo.agent.TurboRuntime.State.*;
/** Commit independently per patch. A rejected edit never replaces the last accepted bytes. */
public final class PatchEngine implements ClassFileTransformer {
    private final List<CombatPatch> active;
    private final boolean testFixtures=Boolean.getBoolean("combatturbo.testFixtures");
    private final boolean strictCflhDottedNames;
  private final boolean allowGraphicsLib;
    List<String> activeIds(){return active.stream().map(CombatPatch::id).toList();}
    private static final String TAG="Lio/combatturbo/agent/Ownership;";
    PatchEngine(Config c,List<CombatPatch> all){
        this(c,all,Boolean.getBoolean("combatturbo.test.strictCflh"));
    }
    PatchEngine(Config c,List<CombatPatch> all,boolean strictCflhDottedNames){
        this.strictCflhDottedNames=strictCflhDottedNames;
        var on=new ArrayList<CombatPatch>();var ids=new HashSet<String>();
        for(var p:all){if(!ids.add(p.id()))throw new IllegalArgumentException("duplicate id "+p.id());
            boolean ok=c.enabled(p);
            if(ok)on.add(p);
            TurboRuntime.report(p.id(),ok?WAITING:DISABLED,ok?"awaiting candidate":"disabled by configuration","",0);
        }active=List.copyOf(on);
    this.allowGraphicsLib=io.combatturbo.agent.probe.NextGenProbePatch.isEnabled()||on.stream().anyMatch(p->"render-shaderlib-cache".equals(p . id()));
    }
    private static AnnotationNode marker(ClassNode n){
        if(n.invisibleAnnotations!=null)for(var a:n.invisibleAnnotations)if(TAG.equals(a.desc))return a;return null;
    }
    @SuppressWarnings("unchecked") private static boolean marked(ClassNode n,String id){
        var a=marker(n);return a!=null&&((List<String>)a.values.get(1)).contains(id);
    }
    @SuppressWarnings("unchecked") private static void mark(ClassNode n,String id){
        var a=marker(n);
        if(a==null){
            if(n.invisibleAnnotations==null)n.invisibleAnnotations=new ArrayList<>();
            a=new AnnotationNode(TAG);a.values=new ArrayList<>(List.of("value",new ArrayList<String>()));n.invisibleAnnotations.add(a);
        }((List<String>)a.values.get(1)).add(id);
    }
    @Override public byte[] transform(ClassLoader loader,String name,Class<?> redefined,ProtectionDomain pd,byte[] bytes){
        if(name==null)return null;
        if(name.startsWith("data/shipsystems/scripts/")){
            try{if(io.combatturbo.agent.ai.PureSystemScriptMode.ENABLED)
                io.combatturbo.agent.ai.PureSystemScriptObserver.observe(loader,name,redefined,pd,bytes);
            }catch(Throwable ignored){/* Observation is optional and never alters script definition. */}
            return null;
        }
        if(!name.startsWith("com/fs/")&&!name.equals("org/lwjgl/util/vector/Vector2f")&&!name.equals("org/lwjgl/util/vector/Vector")&&!(allowGraphicsLib&&name.startsWith("org/dark/shaders/"))&&!(testFixtures&&name.startsWith("fixture/")))return null;
        var profile=VersionProfile.detect(loader);
        try(var scope=profile.enter()){
        byte[] current=bytes;
        Boolean hasDotted=null;
        for(CombatPatch p:active){
            long t=0;
            boolean candidate=false, committed=false;
            try{
                if(p instanceof InputWitness w && w.observes(name))w.observe(loader,name,pd,current);
                if(!p.targetCandidateFilter(name))continue;
                candidate=true;
                if(profile==VersionProfile.UNKNOWN && name.startsWith("com/fs/") && VersionProfile.sensitive(p.id())){
                    TurboRuntime.report(p.id(),SKIPPED_STRUCTURAL,"unknown or mixed core symbols",name,0);continue;
                }
                if(strictCflhDottedNames && name.startsWith("com/fs/")){
                    if(hasDotted==null)hasDotted=BytecodeChecks.hasDottedMemberName(current);
                    if(hasDotted){
                        TurboRuntime.report(p.id(),SKIPPED_STRUCTURAL,"JVM enforces strict ClassFileLoadHook name verification (Java "+Runtime.version().feature()+"); class has pre-existing dotted obfuscated member names",name,0);continue;
                    }
                }
                t=System.nanoTime();ClassNode probe=BytecodeChecks.read(current);
                if(!name.equals(probe.name))throw new IllegalArgumentException("candidate internal name mismatch");
                if(p instanceof SystemBridgePatch && loader!=ClassLoader.getSystemClassLoader()){
                    TurboRuntime.report(p.id(),SKIPPED_STRUCTURAL,"patch needs system-loader bridge visibility",name,System.nanoTime()-t);continue;
                }
                if(p instanceof OriginCheckedPatch checkedInput){
                    var tag=marker(probe);boolean claims=tag!=null&&tag.values!=null&&tag.values.size()==2&&tag.values.get(1) instanceof List<?> list&&list.contains(p.id());
                    String rejection=checkedInput.validateInput(loader,pd,probe,claims);
                    if(rejection!=null){
                        if(rejection.startsWith("FOREIGN_OWNER")){
                            TurboRuntime.recordModConflict("ENGINE_AGENT",CombatTurboPremain.attributeLiveConflict(pd,null),p.id()+":"+name,rejection);
                        }
                        TurboRuntime.report(p.id(),rejection.startsWith("FOREIGN_OWNER")?FOREIGN_OWNER:SKIPPED_DRIFT,rejection,name,System.nanoTime()-t);continue;
                    }
                }
                if(marked(probe,p.id())){
                    p.onCommit(loader,name);
                    committed=true;
                    TurboRuntime.report(p.id(),APPLIED,"ownership marker already present",name,System.nanoTime()-t);
                    continue;
                }
                MatchPlan plan=p.inspect(probe);
                if(!plan.matched()){TurboRuntime.report(p.id(),SKIPPED_STRUCTURAL,plan.reason(),name,System.nanoTime()-t);continue;}
                plan=p.inspectDependencies(loader,probe,plan);
                if(!plan.matched()){TurboRuntime.report(p.id(),SKIPPED_STRUCTURAL,plan.reason(),name,System.nanoTime()-t);continue;}
                ClassNode edit=BytecodeChecks.read(current);p.apply(edit,plan);mark(edit,p.id());
                Hierarchy h=new Hierarchy(loader,edit);var cw=new NonLoadingClassWriter(h);edit.accept(cw);byte[] trial=cw.toByteArray();
                if(strictCflhDottedNames){
                    boolean dottedHit=BytecodeChecks.hasDottedMemberName(trial);
                    if(!dottedHit)dottedHit=!BytecodeChecks.dottedNames(trial).isEmpty();
                    if(dottedHit){
                        TurboRuntime.report(p.id(),SKIPPED_STRUCTURAL,"post-transform dotted member name",name,System.nanoTime()-t);continue;
                    }
                }
                ClassNode checked=BytecodeChecks.verify(current,trial,h);
                if(!p.postVerify(BytecodeChecks.read(current),checked)||!marked(checked,p.id()))throw new IllegalStateException("patch postcondition");
                current=trial;
                p.onCommit(loader,name);
                committed=true;
                TurboRuntime.report(p.id(),APPLIED,plan.reason(),name,System.nanoTime()-t);
            } catch(Throwable e){
                String msg=e.getClass().getSimpleName()+": "+e.getMessage();
                TurboRuntime.recordModConflict("ENGINE_AGENT",CombatTurboPremain.attributeLiveConflict(pd,null),p.id()+":"+name,"FAILED_VERIFY: "+msg);
                TurboRuntime.report(p.id(),FAILED_VERIFY,msg,name,t==0?0:System.nanoTime()-t);
            }
            finally{if(candidate&&!committed)safeReject(p,loader,name);}
        }return current==bytes?null:current;}
    }
    private static void safeReject(CombatPatch patch,ClassLoader loader,String name){
        try{patch.onReject(loader,name);}catch(Throwable ignored){/* One observer cannot abort the transform. */}
    }
}
