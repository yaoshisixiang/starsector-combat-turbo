package io.combatturbo.agent;
import java.util.*;
import java.lang.instrument.Instrumentation;
import org.objectweb.asm.tree.ClassNode;
/** Tests use the production PatchEngine under the real instrumentation callback with a deliberately greedy witness. */
public final class Phase2APremain implements CombatPatch, InputWitness {
    static PatchEngine engine;public static volatile int scripts,observes,filters;
    public static void premain(String opts,Instrumentation inst){
        engine=new PatchEngine(new Config(new Properties()),List.of(new Phase2APremain()));
        inst.addTransformer(engine,false);
        inst.addTransformer(new java.lang.instrument.ClassFileTransformer(){
            public byte[] transform(ClassLoader l,String name,Class<?> c,java.security.ProtectionDomain pd,byte[] bytes){
                if(name!=null&&name.startsWith("data/shipsystems/scripts/"))scripts++;return null;}
        },false);
    }
    public boolean observes(String n){if(n.startsWith("data/shipsystems/scripts/")){observes++;return true;}return false;}
    public void observe(ClassLoader l,String n,java.security.ProtectionDomain p,byte[] raw){throw new AssertionError("leaked");}
    public boolean targetCandidateFilter(String n){if(n.startsWith("data/shipsystems/scripts/"))filters++;return false;}
    public String id(){return "phase2a-test-witness";}
    public String description(){return id();}
    public boolean defaultEnabled(){return true;}
    public MatchPlan inspect(ClassNode n){throw new AssertionError();}
    public void apply(ClassNode n,MatchPlan p){throw new AssertionError();}
    public boolean postVerify(ClassNode n){return false;}
    public static void checkNoEdits(ClassLoader loader,String n,byte[] bytes){
        if(engine.transform(loader,n,null,null,bytes)!=null||observes!=0||filters!=0)throw new AssertionError("dedicated route");
    }
}
