package io.combatturbo.agent.ai;
import io.combatturbo.agent.CombatPatch;
import io.combatturbo.agent.VersionProfile;
import io.combatturbo.agent.TurboRuntime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;

/** The packaged scheduler request and a positive vanilla admission contract are separate. */
public final class Wave4Ai {
    private Wave4Ai(){}
    public static List<CombatPatch> patches(){
        var result=new ArrayList<CombatPatch>(SharedStatePatches.patches());
        result.add(new EscortSnapshotPatch(false));
        result.add(new EscortSnapshotPatch(true));
        result.add(new ThreatMemoPatch());
        result.add(new ShipWeaponSummaryPatch());
        result.add(new ListenerManagerFastBitsPatch());
        result.add(new ShipShuttlePodFastCachePatch());
        result.add(new FlagSlotsPatch());
        result.add(new DynamicFastPatch(DynamicFastPatch.D));
        result.add(new DynamicFastPatch(DynamicFastPatch.F));
        result.add(new WeaponTagPatch());
        result.add(new ParallelAiLoopPatch());
        result.add(new DeferredSystemAiPatch());
        return List.copyOf(result);
    }
    /** Vanilla FighterAI optimizations; default ON and independently switchable via the fighter-ai group. */
    public static List<CombatPatch> fighterPatches(){
        return List.of(new io.combatturbo.agent.FighterAiTargetWingFastpathPatch(),
            new io.combatturbo.agent.FighterAiReturningRaceGuardPatch(),
            new io.combatturbo.agent.ThreatShipSnapshotPatch(),
            new io.combatturbo.agent.FighterMissileSquadCachePatch());
    }
    // No opt-in property is allowed to override an absent proof. These are real
    // gameplay dependencies in the pinned jars, not a test-only timing threshold.
    // An accepted contract must cover the entire frame, including foreign ships,
    // mutate-before-read ordering and the loaded (possibly transformed) classes.
    interface FrameContract { boolean accepts(Object engine); }
    private static final List<FrameContract> REVIEWED=List.of(
        engine -> DualLaneGate.exact(engine, DualLaneGate.C + "CombatEngine")
    );
    public static int reviewedContractCount(){return REVIEWED.size();}
    private static final List<String> REQUIRED=TurboRuntime.WAVE4_REQUIRED_IDS;
    private static final ClassValue<Boolean> COLLECTION_CARRIERS=new ClassValue<>(){
        protected Boolean computeValue(Class<?> engine){
            try{
                // Force definition (not initialization) before certification, even for
                // a battle that has not encountered any first-touch dynamic stat.
                VersionProfile profile=VersionProfile.detect(engine.getClassLoader());
                if(profile==VersionProfile.UNKNOWN)return false;
                for(String name:List.of(CollectionGuardPatch.TIMEOUT,CollectionGuardPatch.DYNAMIC,BehaviorCommitPatch.target(profile)))
                    Class.forName(name.replace('/','.'),false,engine.getClassLoader());
                return true;
            }catch(ClassNotFoundException|LinkageError ex){return false;}
        }
    };
    private record Admission(boolean certified,int requiredOk,String reason){}
    private static final AtomicReference<String> LAST_ADMISSION_LOG=new AtomicReference<>();
    public static void resetForTests(){LAST_ADMISSION_LOG.set(null);}
    private static Admission admission(Object engine){
        int ok=0;StringBuilder missing=new StringBuilder();
        for(String id:REQUIRED){
            var entry=TurboRuntime.entry(id);
            if(entry!=null&&entry.state()==TurboRuntime.State.APPLIED)ok++;
            else missing.append(missing.length()==0?"":",").append(id);
        }
        String reason;
        if(engine==null)reason="no_engine";
        else if(REVIEWED.isEmpty())reason="no_exact_contract";
        else if(engine.getClass().getClassLoader()!=ClassLoader.getSystemClassLoader())reason="system_loader_unavailable";
        else if(VersionProfile.detect(engine.getClass().getClassLoader())==VersionProfile.UNKNOWN)reason="unknown_version_profile";
        else if(!COLLECTION_CARRIERS.get(engine.getClass()))reason="collection_carriers_unavailable";
        else if(ok<REQUIRED.size())reason="missing_required:"+missing;
        else{
            boolean accepted=false;
            for(var contract:REVIEWED)if(contract.accepts(engine)){accepted=true;break;}
            reason=accepted?null:"no_exact_contract";
        }
        return new Admission(reason==null,ok,reason);
    }
    public static boolean certified(Object engine){
        boolean certified=false;int ok=0;String reason="certification_error";
        try{
            Admission admission=admission(engine);
            certified=admission.certified();ok=admission.requiredOk();reason=admission.reason();
        }catch(Throwable failure){
            reason="certification_error:"+failure.getClass().getSimpleName();
            try{ok=TurboRuntime.wave4RequiredOk();}catch(Throwable ignored){}
        }
        boolean requested=Boolean.parseBoolean(System.getProperty("io.combatturbo.ai.requested","false"));
        String message="Wave 4 Dual-Lane scheduler: requested="+requested+" certified="+certified
            +" workers="+CombatWorkerPool.configuredWorkers()+" required_ok="+ok+"/"+REQUIRED.size()
            +(certified?"":" reason="+reason);
        if(!message.equals(LAST_ADMISSION_LOG.getAndSet(message)))
            TurboRuntime.log(Level.INFO,message);
        return certified;
    }
    public static final String ADMISSION_STATUS=
        "RC8/RC10 exact engine shape + 17 applied prerequisites (including wave4-ai-guard-ship-target), followed by per-actor/wing admission; not a proof of serial ordering";
}
