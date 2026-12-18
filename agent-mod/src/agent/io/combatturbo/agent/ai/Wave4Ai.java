package io.combatturbo.agent.ai;
import io.combatturbo.agent.CombatPatch;
import io.combatturbo.agent.VersionProfile;
import io.combatturbo.agent.TurboRuntime;
import java.util.ArrayList;
import java.util.List;

/** The packaged scheduler request and a positive vanilla admission contract are separate. */
public final class Wave4Ai {
    private Wave4Ai(){}
    public static List<CombatPatch> patches(){
        var result=new ArrayList<CombatPatch>(SharedStatePatches.patches());
        result.add(new ParallelAiLoopPatch());
        return List.copyOf(result);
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
    private static final String[] REQUIRED={"wave4-ai-guard-profiler","wave4-ai-guard-oo0o","wave4-ai-guard-attack-flag","wave4-ai-guard-bounds","wave4-ai-guard-mutable-stat","wave4-ai-guard-stat-bonus","collision-grid","fleet-manager-deployed-index","repo-getlist-cache","wave4-ai-guard-ai-flags","wave4-ai-guard-ship-target","wave4-ai-guard-custom-data","wave4-ai-guard-timeout-map","wave4-ai-guard-dynamic-stats","wave4-ai-guard-behavior-commit","wave4-ai-parallel-loop"};
    private static final ClassValue<Boolean> COLLECTION_CARRIERS=new ClassValue<>(){
        protected Boolean computeValue(Class<?> engine){
            try{
                // Force definition (not initialization) before certification, even for
                // a battle that has not encountered any first-touch dynamic stat.
                for(String name:List.of(CollectionGuardPatch.TIMEOUT,CollectionGuardPatch.DYNAMIC,BehaviorCommitPatch.target()))
                    Class.forName(name.replace('/','.'),false,engine.getClassLoader());
                return true;
            }catch(ClassNotFoundException|LinkageError ex){return false;}
        }
    };
    public static boolean certified(Object engine){
        if(engine==null||REVIEWED.isEmpty()||engine.getClass().getClassLoader()!=ClassLoader.getSystemClassLoader()
            ||VersionProfile.detect(engine.getClass().getClassLoader())==VersionProfile.UNKNOWN||!COLLECTION_CARRIERS.get(engine.getClass()))return false;
        for(var id:REQUIRED){var entry=TurboRuntime.entry(id);if(entry==null||entry.state()!=TurboRuntime.State.APPLIED)return false;}
        for(int i=0;i<REVIEWED.size();i++)if(REVIEWED.get(i).accepts(engine))return true;
        return false;
    }
    public static final String ADMISSION_STATUS=
        "RC8/RC10 exact engine shape + 16 applied prerequisites, followed by per-actor/wing admission; not a proof of serial ordering";
}

