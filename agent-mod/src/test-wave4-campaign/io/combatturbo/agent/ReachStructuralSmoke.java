package io.combatturbo.agent;

import io.combatturbo.agent.campaign.ReachCachePatch;
import java.util.List;
import java.util.Properties;

/** Offline only; game JARs are resources on the system classpath, never loaded or initialized. */
public final class ReachStructuralSmoke {
    public static void main(String[] args)throws Exception {
        var p=new ReachCachePatch();
        var properties=new Properties();
        properties.setProperty("patch."+p.id()+".enabled","true");
        var engine=new PatchEngine(new Config(properties),List.of(p));
        var loader=ClassLoader.getSystemClassLoader();
        for(String n:List.of("econ/Economy","econ/reach/ReachEconomy","econ/Market")){
            String name="com/fs/starfarer/campaign/"+n;
            try(var input=loader.getResourceAsStream(name+".class")){
                byte[] trial=engine.transform(loader,name,null,null,input.readAllBytes());
                var e=TurboRuntime.entry(p.id());
                if(trial==null||e.state()!=TurboRuntime.State.APPLIED||!name.equals(e.target()))
                    throw new AssertionError(name+": "+e);
            }
        }
        System.out.println("PASS Reach real RC8 structural verification: 3/3 APPLIED");
    }
}
