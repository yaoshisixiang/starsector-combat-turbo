package io.combatturbo.agent;

import io.combatturbo.agent.ai.MissileCandidateRegistry;
import io.combatturbo.agent.ai.ThreatShipSnapshot;
import java.util.List;
import java.util.Properties;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.EngineTests.*;
import static io.combatturbo.agent.TurboRuntime.State.*;

/** Exercises transaction failure injection without loading any game classes. */
final class PatchCommitTests {
    private enum Outcome { DRIFT, VERIFY, STRICT, POST, MARKER, ACCEPT }

    private static final class Child extends ClassLoader {
        int engineLoads;
        Child(){super(SYS);}
        @Override protected Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException{
            if(name.equals("com.fs.starfarer.combat.CombatEngine"))engineLoads++;
            return super.loadClass(name,resolve);
        }
    }

    private static final class CommitProbe implements CombatPatch {
        Outcome outcome;
        int attempts, postAttempts, commits;
        private final CombatPatch[] delegates={
            new FighterAiReturningRaceGuardPatch(),
            new FighterMissileSquadCachePatch(),
            new ThreatShipSnapshotPatch()
        };
        CommitProbe(Outcome outcome){this.outcome=outcome;}
        public String id(){return "test-commit-probe";}
        public String description(){return "transaction commit regression";}
        public boolean defaultEnabled(){return true;}
        public boolean targetCandidateFilter(String name){return NAME.equals(name);}
        public MatchPlan inspect(ClassNode n){
            for(MethodNode method:n.methods)if(method.name.equals("caption"))
                for(var insn:method.instructions)if(insn instanceof LdcInsnNode literal&&"stable".equals(literal.cst))
                    return MatchPlan.hit("tick","(I)I");
            return MatchPlan.miss("missing stable fixture caption anchor");
        }

        public void apply(ClassNode n,MatchPlan plan){
            attempts++;
            var m=n.methods.stream().filter(x->x.name.equals("tick")).findFirst().orElseThrow();
            if(outcome==Outcome.VERIFY){
                // ASM can write this successfully; the return type fails bytecode analysis.
                m.instructions.set(m.instructions.getLast(),new InsnNode(ARETURN));
            }else{
                String name=outcome==Outcome.STRICT?"bad.field":"extra";
                n.fields.add(new FieldNode(ACC_PRIVATE|ACC_STATIC,name,"I",null,null));
            }
        }
        public boolean postVerify(ClassNode n){
            postAttempts++;
            if(outcome==Outcome.MARKER)n.invisibleAnnotations=null;
            return outcome!=Outcome.POST;
        }
        public void onReject(ClassLoader loader,String name){
            for(CombatPatch patch:delegates)patch.onReject(loader,name);
        }
        public void onCommit(ClassLoader loader,String name){
            commits++;
            for(CombatPatch patch:delegates)patch.onCommit(loader,name);
        }
    }

    private static void state(ClassLoader loader,boolean expected){
        ok(FighterAiReturningRaceGuardPatch.isApplied(loader)==expected,"returning guard commit state");
        ok(FighterMissileSquadCachePatch.isApplied(loader)==expected,"missile cache batch admission state");
        ok(ThreatShipSnapshot.isEnabled(loader)==expected,"threat snapshot publication state");
    }

    static void run(){
        // A loader is a capability identity, never an equals/hashCode key.
        class Alias extends ClassLoader{
            public boolean equals(Object other){return other instanceof Alias;}
            public int hashCode(){return 1;}
        }
        CommittedLoaders ownership=new CommittedLoaders();
        Alias first=new Alias(),second=new Alias();
        ownership.add(first,null);ownership.add(first,"");ownership.add(first,"D");ownership.add(second,"M");
        ok(ownership.contains(first,"")&&ownership.contains(first,null)&&!ownership.contains(second,"D"),"carrier and loader identity");
        ownership.remove(first,null);ownership.remove(first,"");
        ok(!ownership.contains(first,"")&&ownership.contains(first,"D")&&ownership.contains(second,"M"),"idempotent precise revoke");
        ownership.remove(first,"D");ownership.remove(second,"M");ok(!ownership.any(),"last carrier removed");
        byte[] input=fixture("stable",false,false);
        Child child=new Child();
        Child independent=new Child();
        long epoch=MissileCandidateRegistry.epoch();
        for(Outcome outcome:List.of(Outcome.VERIFY,Outcome.STRICT,Outcome.POST,Outcome.MARKER)){
            CommitProbe p=new CommitProbe(outcome);
            PatchEngine e=new PatchEngine(new Config(new Properties()),List.of(p),true);
            ok(e.transform(child,NAME,null,null,input)==null,"discard rejected bytes: "+outcome);
            ok(p.attempts==1&&p.commits==0,"failed transformation activated runtime: "+outcome);
            ok(p.postAttempts==(outcome==Outcome.POST||outcome==Outcome.MARKER?1:0),"unexpected postVerify: "+outcome);
            ok(TurboRuntime.entry(p.id()).state()==(outcome==Outcome.STRICT?SKIPPED_STRUCTURAL:FAILED_VERIFY),
                "unexpected rejection stage: "+outcome);
            state(child,false);
            ThreatShipSnapshot.publish(child);
            ok(!ThreatShipSnapshot.isActive()&&child.engineLoads==0,"uncommitted loader attempted snapshot publication");
            ok(MissileCandidateRegistry.epoch()==epoch,"rejection opened a missile batch");
        }
        CommitProbe p=new CommitProbe(Outcome.ACCEPT);
        PatchEngine e=new PatchEngine(new Config(new Properties()),List.of(p),true);
        byte[] accepted=e.transform(child,NAME,null,null,input);
        ok(accepted!=null&&p.attempts==1&&p.postAttempts==1&&p.commits==1,"valid patch did not commit");
        state(child,true);
        state(SYS,false);
        state(independent,false);
        state(null,false);
        ThreatShipSnapshot.publish(child);
        ok(child.engineLoads==1,"committed loader did not enter the snapshot publication path");
        ThreatShipSnapshot.publish(SYS);
        ok(!ThreatShipSnapshot.isActive(),"child commit enabled system-loader publication");
        ok(MissileCandidateRegistry.epoch()==epoch,"child commit opened a system missile batch");

        ok(e.transform(independent,NAME,null,null,accepted)==null
            &&p.attempts==1&&p.postAttempts==1&&p.commits==2,"already-owned bytes did not restore per-loader commit state");
        state(independent,true);
        state(SYS,false);

        ok(e.transform(null,NAME,null,null,accepted)==null&&p.commits==3,"bootstrap marker path did not commit");
        state(null,true);
        state(SYS,false);
        for(Outcome failure:List.of(Outcome.DRIFT,Outcome.VERIFY)){
            state(child,true);
            p.outcome=failure;
            int engineLoads=child.engineLoads;
            byte[] nextInput=failure==Outcome.DRIFT?fixture("changed",false,false):input;
            ok(e.transform(child,NAME,null,null,nextInput)==null,"previously accepted carrier not rejected: "+failure);
            ok(TurboRuntime.entry(p.id()).state()==(failure==Outcome.DRIFT?SKIPPED_STRUCTURAL:FAILED_VERIFY),"rejection stage");
            state(child,false);state(independent,true);state(null,true);state(SYS,false);
            ThreatShipSnapshot.publish(child);
            ok(child.engineLoads==engineLoads&&!ThreatShipSnapshot.isActive(),"rejected loader attempted publish");
            p.outcome=Outcome.ACCEPT;
            ok(e.transform(child,NAME,null,null,input)!=null,"recommit same carrier: "+failure);
            state(child,true);
        }
        ThreatShipSnapshotPatch snapshot=new ThreatShipSnapshotPatch();
        Child multi=new Child();
        snapshot.onCommit(multi,ThreatShipSnapshotPatch.D);snapshot.onCommit(multi,ThreatShipSnapshotPatch.OO8);
        snapshot.onReject(multi,ThreatShipSnapshotPatch.D);
        ok(ThreatShipSnapshot.isEnabled(multi),"one carrier survives D revoke");
        snapshot.onReject(multi,ThreatShipSnapshotPatch.OO8);
        ok(!ThreatShipSnapshot.isEnabled(multi),"last carrier retired");
        snapshot.onCommit(multi,ThreatShipSnapshotPatch.D);
        ok(ThreatShipSnapshot.isEnabled(multi),"D recommitted");
        pass("M04 commit, revoke on inspect drift/verify failure, recommit; independent/bootstrap and multi-carrier isolation");
    }
}
