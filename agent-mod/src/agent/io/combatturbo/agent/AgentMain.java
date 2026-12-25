package io.combatturbo.agent;
import java.lang.instrument.Instrumentation;
import java.nio.file.*;
import java.util.*;
public final class AgentMain {
    public static void premain(String options,Instrumentation inst){
        try{
            if(!CombatTurboPremain.guardPremain(options,inst))return;
        }catch(Throwable failure){
            CombatTurboPremain.reportGuardFailure(options,failure);
            return;
        }
        runPremain(options,inst);
    }
    static void resetForTests(){
        CombatTurboPremain.resetForTests();
        TurboRuntime.resetForTests();
        io.combatturbo.agent.ai.Wave4Ai.resetForTests();
    }
    static void runPremain(String options,Instrumentation inst){
        try {
            Path root=Paths.get(AgentMain.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParent().getParent();
            CombatTurboPremain.setRoot(root);
            // Explicit paths are absolute or relative to the launcher JVM's working directory.
            // Only omitted/blank options fall back to the config beside the installed agent.
            boolean explicit=options!=null&&!options.isBlank();
            Path cfg=explicit?Path.of(options).toAbsolutePath():root.resolve("config/combat_turbo.properties");
            Config c=explicit?Config.load(cfg):Config.load(cfg,Config.resolveUserOverridePath(root));
            String log=System.getProperty("combatturbo.log.path",c.get("log.path","logs/combat-turbo.log")).trim();
            TurboRuntime.configure(log.isEmpty()?null:root.resolve(log),c.get("log.level","INFO"),c.bool("telemetry.enabled",false));
            boolean workersRequested=c.enabled(new io.combatturbo.agent.ai.ParallelAiLoopPatch());
            TurboRuntime.log(java.util.logging.Level.INFO,"Wave 4 Dual-Lane scheduler "+(workersRequested?
                "requested; worker execution requires runtime admission and active guards":"not requested; owner-only execution"));
            boolean strictCflh=CflhNameVerifierProbe.isStrict(inst);
            System.setProperty("io.combatturbo.cflhStrictDotted",Boolean.toString(strictCflh));
            TurboRuntime.logAlways("CflhNameVerifierProbe: strict="+strictCflh+" java="+Runtime.version().feature()
                +" vendor="+System.getProperty("java.vendor","unknown"));
            if(strictCflh){
                TurboRuntime.log(java.util.logging.Level.WARNING,"JVM enforces strict ClassFileLoadHook name verification (Java "+Runtime.version().feature()+"): Combat Turbo will reject its own edits that introduce or retain dotted member names in transformed classes (skip/fall back under strict CFLH to prevent ClassFormatError). This does not control external transformers or game classes. Use Java 17 / 21 / 23 / 24 for all 36 patches.");
            }
            var engine=new PatchEngine(c,patches(workersRequested),strictCflh);
            System.setProperty("io.combatturbo.enabled",Boolean.toString(c.bool("enabled",true)));
            System.setProperty("io.combatturbo.telemetry",Boolean.toString(c.bool("telemetry.enabled",false)));
            System.setProperty("io.combatturbo.ai.requested",Boolean.toString(workersRequested));
            System.setProperty("io.combatturbo.ai.workers",Integer.toString(io.combatturbo.agent.ai.CombatWorkerPool.configuredWorkers()));
            System.setProperty("io.combatturbo.ai.paused",Boolean.toString(io.combatturbo.agent.ai.ParallelAiRuntime.isLivePaused()));
            System.setProperty("io.combatturbo.ai.trippedCount",Integer.toString(io.combatturbo.agent.ai.ParallelAiRuntime.trippedCount()));
            System.setProperty("io.combatturbo.ai.lastTrip","");
            CombatTurboPremain.logStartupSummary(root);
            inst.addTransformer(engine,true);
            System.clearProperty("io.combatturbo.inactiveReason");
            String ver=AgentMain.class.getPackage().getImplementationVersion();
            if(ver!=null&&!ver.isBlank())System.setProperty("io.combatturbo.version",ver);
            System.setProperty("io.combatturbo.active","true");
        } catch(Throwable failure){
            System.setProperty("io.combatturbo.inactiveReason",failure.toString());
            System.err.println("[combat-turbo] Agent inactive, original code retained: "+failure);
            try{TurboRuntime.log(java.util.logging.Level.SEVERE,"Agent inactive, original code retained: "+failure);}catch(Throwable ignored){}
        }
    }
    static List<CombatPatch> patches(boolean workerSafe){
        var patches=new ArrayList<CombatPatch>(List.of(new DemoTimingPatch(),new CollisionGridPatch(),new ListenerRangeFastpathPatch(),new ShipAdvanceEmptyModulesGuardPatch(),new ShipAdvanceCommandsFastpathPatch(),new AiIncomingThreatNoCopyPatch(),new AiThreatEvalFastloopPatch(),new FleetManagerDeployedIndexPatch(workerSafe),new AttackAIFastpathPatch(),new ObjectRepositoryGetListCachePatch(workerSafe),new FogOfWarRevealPatch(),new CombatEngineFogCachePatch(),new DamageColorCachePatch(),new EntitiesANoBoxingPatch(),new TaskManagerReadonlyViewPatch(),new FighterAiTargetWingFastpathPatch(),new FighterAiReturningRaceGuardPatch(),new ThreatShipSnapshotPatch(),new AiFleetStrengthSetPatch(),new FighterMissileSquadCachePatch()));
        patches.addAll(Wave3Tess.patches());
        patches.addAll(io.combatturbo.agent.ai.Wave4Ai.patches());
        patches.addAll(io.combatturbo.agent.campaign.Wave4Campaign.patches());
    patches.addAll(io.combatturbo.agent.render.Breakout4Render.patches());
        patches.add(new GeomScalarFastpathPatch());
        if(io.combatturbo.agent.probe.NextGenProbePatch.isEnabled())patches.add(new io.combatturbo.agent.probe.NextGenProbePatch());
        return List.copyOf(patches);
    }
}
