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
                String msg="Combat Turbo agent inactive: "+System.getProperty("io.combatturbo.inactiveReason","not loaded by launcher")+". From the installed mod folder run install.bat --dry-run or ./install.sh --dry-run, then --install and restart. Continuing without patches.";
                log.warning(msg);
                try{Global.getLogger(TurboModPlugin.class).warn(msg);}catch(RuntimeException|LinkageError ignored){}
                return;
            }
            String version=System.getProperty("io.combatturbo.version","");
            String snapshot=System.getProperty("io.combatturbo.snapshot","{}");
            String s="Combat Turbo"+(version.isEmpty()?"":" "+version)+": Patch states at application load: "+snapshot;
            log.info(s);
            try{Global.getLogger(TurboModPlugin.class).info(s);}catch(RuntimeException|LinkageError ignored){}
        } catch(RuntimeException|LinkageError e){
            String msg="Agent status unavailable; continuing: "+e;
            log.warning(msg);
            try{Global.getLogger(TurboModPlugin.class).warn(msg);}catch(RuntimeException|LinkageError ignored){}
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
    }
}
