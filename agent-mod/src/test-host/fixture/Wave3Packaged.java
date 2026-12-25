package fixture;
import java.lang.instrument.*;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
import io.combatturbo.agent.*;
/** Offline public agent entry and transformer registration: do not define/launch the obfuscated game. */
public final class Wave3Packaged {
    static final String[] ids={"ship-advance-empty-modules-guard","ship-advance-commands-fastpath","ai-incoming-threat-nocopy","ai-threat-eval-fastloop","fleet-manager-deployed-index","attack-ai-fastpath"};
    static final String PREFIX="com/fs/starfarer/combat/";
    static final String[] targets={"entities/Ship","entities/Ship","ai/ooOO","ai/D","CombatFleetManager","ai/attack/AttackAIModule"};
    static void ok(boolean b,String note){if(!b)throw new AssertionError(note+" "+TurboRuntime.snapshot());}
    public static void main(String...args)throws Exception{
        // Track B applies to ai/D and ai/ooOO too; this fixture isolates the six Wave 3/0.5.0 switches.
        String savedGroup=System.getProperty("combatturbo.patch.fighter-ai");
        System.setProperty("combatturbo.patch.fighter-ai","false");
        try{
        var loader=ClassLoader.getSystemClassLoader();if(VersionProfile.detect(loader).isRc10())targets[2]="ai/Object";
        var stat=new Object(){ClassFileTransformer transformer;}; var inst=(Instrumentation)Proxy.newProxyInstance(loader,new Class[]{Instrumentation.class},(p,m,a)->{
            String mn=m.getName();
            if(mn.equals("addTransformer")&&Boolean.FALSE.equals(a[1]))return null;
            if(mn.equals("removeTransformer"))return Boolean.TRUE;
            if(!mn.equals("addTransformer")||!Boolean.TRUE.equals(a[1]))throw new AssertionError(m);
            stat.transformer=(ClassFileTransformer)a[0];return null;
        });
        Path cfg=Path.of(args[1],"wave3-packaged.properties");Files.writeString(cfg,"log.path=\nlog.level=OFF\npatch.ai-fleet-strength-sets=false\npatch.ai-ship-shuttlepod-cache=false\npatch.ai-ship-weapon-summary=false\n");
        try(var jar=new JarFile(Path.of(args[0],"starfarer_obf.jar").toFile())){
            for(int mask=0;mask<4;mask++){
                for(int i=0;i<ids.length;i++)System.setProperty("combatturbo.patch."+ids[i],""+(i<2?(mask&(1<<i))!=0:mask==3));
                stat.transformer=null;io.combatturbo.agent.TestSupport.resetForTests();AgentMain.premain(cfg.toString(),inst);ok(stat.transformer!=null,"no transformer");
                var visited=new HashSet<String>();for(int i=0;i<ids.length;i++){
                    var target=PREFIX+targets[i];if(!visited.add(target))continue;
                    byte[] raw;try(var in=jar.getInputStream(jar.getEntry(target+".class"))){raw=in.readAllBytes();}
                    if(mask==3&&(i==0||i==4)){
                        ClassLoader isolated=new ClassLoader(null){};
                        ok(stat.transformer.transform(isolated,target,null,null,raw)==null,"invisible agent classloader");
                        ok(TurboRuntime.entry(ids[i]).state()==TurboRuntime.State.SKIPPED_STRUCTURAL,"invisible agent skipped before APPLIED");
                    }
                    byte[] frozen=raw.clone(),out=stat.transformer.transform(loader,target,null,null,raw);
                    boolean applied=i==0?mask!=0:mask==3;
                    ok(Arrays.equals(frozen,raw)&&((out!=null)==applied),target+" mask="+mask);
                    if(out!=null)ok(stat.transformer.transform(loader,target,null,null,out)==null,"idempotence");
                    for(int j=0;j<ids.length;j++)if(targets[i].equals(targets[j])){
                        var expected=Boolean.getBoolean("combatturbo.patch."+ids[j])?TurboRuntime.State.APPLIED:TurboRuntime.State.DISABLED;
                        ok(TurboRuntime.entry(ids[j]).state()==expected,ids[j]);
                    }
                    System.out.printf("W050PACK mask=%d %s %d->%d %s%n",mask,target,raw.length,out==null?raw.length:out.length,applied?"APPLIED":"byte-identical");
                }
            }
        }
        System.out.println("PASS packaged AgentMain + shaded transformer: all six targets/switches, four Ship A/B configurations, ownership idempotence; host ASM isolated; no game defined");
        }finally{
            if(savedGroup==null)System.clearProperty("combatturbo.patch.fighter-ai");
            else System.setProperty("combatturbo.patch.fighter-ai",savedGroup);
        }
    }
}
