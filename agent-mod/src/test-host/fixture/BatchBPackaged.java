package fixture;
import io.combatturbo.agent.AgentMain;
import io.combatturbo.agent.TurboRuntime;
import java.lang.instrument.*;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import java.util.jar.*;
/** Exercise the published, shaded transformer using real class resources. No game main, GL context or installation. */
public final class BatchBPackaged {
    static final String[] ids={"tesselator-bounds-cache","damage-color-cache","entities-a-no-boxing","task-manager-readonly-view"};
    static final String[][] groups={
        {"combat/E/o0OO","util/oo0O","util/Tesselator"},
        {"renderers/damage/OOoO","renderers/damage/E","combat/entities/ContrailEmitter"},
        {"combat/entities/A"},
        {"combat/tasks/CombatTaskManager","combat/tasks/A/o0OO"}
    };
    static void check(boolean b,String msg){if(!b)throw new AssertionError(msg+" "+TurboRuntime.snapshot());}
    public static void main(String...args)throws Exception {
        var loader=ClassLoader.getSystemClassLoader();
        if(io.combatturbo.agent.VersionProfile.detect(loader).isRc10()){
            groups[0]=new String[]{"combat/E/String","util/P","util/Tesselator"};
            groups[1][1]="renderers/damage/class";groups[2][0]="combat/entities/oOOO";groups[3][1]="combat/tasks/A/class";
        }
        var capture=new Object(){ClassFileTransformer transformer;};
        var inst=(Instrumentation)Proxy.newProxyInstance(loader,new Class[]{Instrumentation.class},(p,m,a)->{
            String mn=m.getName();
            if(mn.equals("addTransformer")&&Boolean.FALSE.equals(a[1]))return null;
            if(mn.equals("removeTransformer"))return Boolean.TRUE;
            check(mn.equals("addTransformer")&&Boolean.TRUE.equals(a[1]),"unexpected instrumentation operation");
            capture.transformer=(ClassFileTransformer)a[0];return null;
        });
        Path config=Path.of(args[1],"wave3-060-packaged.properties");
        try(var jar=new JarFile(Path.of(args[0],"starfarer_obf.jar").toFile())){
            // default, all disabled in properties file, then one disabled via system override.
            for(int mask:new int[]{15,0,14,13,11,7}){
                StringBuilder cfg=new StringBuilder("log.path=\nlog.level=OFF\n");
                for(int i=0;i<ids.length;i++){
                    var k="patch."+ids[i];System.clearProperty("combatturbo."+k);
                    if(mask==0)cfg.append(k+"=false\n");
                    else if(mask!=15){cfg.append(k+"=true\n");if((mask&(1<<i))==0)System.setProperty("combatturbo."+k,"false");}
                }
                Files.writeString(config,cfg);capture.transformer=null;io.combatturbo.agent.TestSupport.resetForTests();AgentMain.premain(config.toString(),inst);check(capture.transformer!=null,"no transformer");
                for(int i=0;i<ids.length;i++)for(var shortName:groups[i]){
                    var target="com/fs/starfarer/"+shortName;byte[] raw;
                    try(var in=jar.getInputStream(jar.getJarEntry(target+".class"))){raw=in.readAllBytes();}
                    var before=raw.clone();var out=capture.transformer.transform(loader,target,null,null,raw);boolean on=(mask&(1<<i))!=0;
                    check(Arrays.equals(before,raw)&&((out!=null)==on),"unexpected bytes for "+target+" mask "+mask);
                    check(TurboRuntime.entry(ids[i]).state()==(on?TurboRuntime.State.APPLIED:TurboRuntime.State.DISABLED),ids[i]);
                    if(on){check(capture.transformer.transform(loader,target,null,null,out)==null,"idempotence: "+target);}
                    if(mask==15)System.out.printf("W060PACK %s %d->%d APPLIED%n",target,raw.length,out.length);
                }
            }
        }finally{for(var id:ids)System.clearProperty("combatturbo.patch."+id);}
        System.out.println("PASS shaded Batch B: 9 real classes, 6 switch combinations, original inputs untouched, repeat transforms idempotent");
    }
}
