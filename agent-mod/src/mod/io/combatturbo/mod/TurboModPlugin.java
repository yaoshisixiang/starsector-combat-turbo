package io.combatturbo.mod;
import com.fs.starfarer.api.BaseModPlugin;
import com.fs.starfarer.api.Global;
import java.util.logging.*;
/** Do not hard-link or reflect on agent classes from the sandboxed mod classloader. */
public final class TurboModPlugin extends BaseModPlugin {
    @Override public void onApplicationLoad(){
        Logger log=Logger.getLogger("starsector_combat_turbo");
        try{
            if(!Boolean.getBoolean("io.combatturbo.active")){
                String reason=System.getProperty("io.combatturbo.inactiveReason","not loaded by launcher");
                String lower=reason.toLowerCase(java.util.Locale.ROOT);
                String msg;
                if(reason.startsWith("CONFLICT_") || lower.startsWith("duplicate")){
                    msg="Combat Turbo disabled by a startup conflict: "+reason+". No patches were applied. Remove or fix the conflicting agent/launcher (StarCore/Galaxy Kernel, SSOptimizer or a duplicate Combat Turbo agent), then restart Starsector.";
                }else{
                    msg="Combat Turbo agent inactive: "+reason+". From the installed mod folder run install.bat --dry-run or ./install.sh --dry-run, then --install and restart. Continuing without patches.";
                }
                log.warning(msg);
                try{Global.getLogger(TurboModPlugin.class).warn(msg);}catch(RuntimeException|LinkageError ignored){}
                runSafeSelfTest(log);
                return;
            }
            String version=System.getProperty("io.combatturbo.version","");
            String snapshot=System.getProperty("io.combatturbo.snapshot","{}");
            String s="Combat Turbo"+(version.isEmpty()?"":" "+version)+": Patch states at application load: "+snapshot;
            log.info(s);
            try{Global.getLogger(TurboModPlugin.class).info(s);}catch(RuntimeException|LinkageError ignored){}
            String summary=System.getProperty("io.combatturbo.patchSummary",
                "Patch summary: applied=0 disabled=0 skipped_structural=0 failed_verify=0 required_ok=0/17");
            log.info(summary);
            try{Global.getLogger(TurboModPlugin.class).info(summary);}catch(RuntimeException|LinkageError ignored){}
            runSafeSelfTest(log);
        } catch(RuntimeException|LinkageError e){
            String msg="Agent status unavailable; continuing: "+e;
            log.warning(msg);
            try{Global.getLogger(TurboModPlugin.class).warn(msg);}catch(RuntimeException|LinkageError ignored){}
        }
    }

    private static void runSafeSelfTest(Logger log){
        try{
            long t0=System.nanoTime();
            TurboHullSuppressor.ScanSummary scan=TurboHullSuppressor.runStartupSelfTest();
            long ms=(System.nanoTime()-t0)/1_000_000L;
            String msg="Combat Turbo startup hull self-test ("+ms+" ms): green="+scan.greenCount
                +" yellow="+scan.yellowCount+" red="+scan.redCount;
            log.info(msg);
            try{Global.getLogger(TurboModPlugin.class).info(msg);}catch(RuntimeException|LinkageError ignored){}
        }catch(Throwable e){
            try{Global.getLogger(TurboModPlugin.class).warn("Combat Turbo startup hull self-test skipped: "+e);}catch(RuntimeException|LinkageError ignored){}
        }
    }

    @Override public void onGameLoad(boolean newGame){
        try{
            if(Global.getSector()!=null&&!Global.getSector().hasTransientScript(TurboCampaignHotkeyScript.class)){
                Global.getSector().addTransientScript(new TurboCampaignHotkeyScript());
            }
        }catch(RuntimeException|LinkageError e){
            try{Global.getLogger(TurboModPlugin.class).warn("Combat Turbo hotkey listener unavailable: "+e);}catch(RuntimeException|LinkageError ignored){}
        }
        try{
            TurboStateBridge.DiagPrefs dp=TurboStateBridge.loadDiagPrefs();
            TurboHullSuppressor.ScanSummary scan=TurboHullSuppressor.scanAllHulls(
                TurboStateBridge.readErrorHulls(), TurboStateBridge.isCjk());
            int suppressed=TurboHullSuppressor.applySuppressionToSector(dp.suppressedHulls, scan.entries);
            if(suppressed>0){
                try{Global.getLogger(TurboModPlugin.class).info(
                    "Combat Turbo in-memory spawn suppression active: "+suppressed+" hull(s) hidden from faction pools");}catch(RuntimeException|LinkageError ignored){}
            }
        }catch(Throwable e){
            try{Global.getLogger(TurboModPlugin.class).warn("Combat Turbo suppression apply skipped: "+e);}catch(RuntimeException|LinkageError ignored){}
        }
    }
}
