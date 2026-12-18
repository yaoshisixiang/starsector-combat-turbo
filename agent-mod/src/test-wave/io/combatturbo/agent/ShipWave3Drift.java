package io.combatturbo.agent;
import java.util.*;
import java.nio.file.Path;
import org.objectweb.asm.tree.*;
import static io.combatturbo.agent.WaveTests.*;
import static io.combatturbo.agent.TurboRuntime.State.*;

/** Drift one site at a time; with both enabled the unaffected patch remains live. */
public final class ShipWave3Drift {
    public static void main(String... args)throws Exception{
        ShapePatch a=new ShipAdvanceEmptyModulesGuardPatch(), b=new ShipAdvanceCommandsFastpathPatch();
        byte[] in=jar(Path.of(args[0],"starfarer_obf.jar"),a.owner);
        var n=BytecodeChecks.read(in);
        BytecodeChecks.verify(in,in,new Hierarchy(SYS,n)); // even off/off input is checked in this audit.
        for(boolean breakA:new boolean[]{false,true}){
            var lost=breakA?a:b; var keep=breakA?b:a;
            var tree=BytecodeChecks.read(in);
            var advance=CollisionGridPatch.method(tree,"advance","(F)V");
            boolean changed=false;
            for(var i:advance.instructions)if(i instanceof MethodInsnNode c&&c.owner.equals("java/util/Set")
                &&c.name.equals(breakA?"addAll":"contains")){
                c.name=breakA?"removeAll":"remove";changed=true;break;
            }
            ok(changed&&keep.inspect(tree).matched()&&!lost.inspect(tree).matched(),"distinct drift anchor "+lost.id());
            byte[] drift=bytes(tree),copy=drift.clone();
            var engine=new PatchEngine(new Config(new Properties()),List.of(lost));
            ok(engine.transform(SYS,a.owner,null,null,drift)==null&&Arrays.equals(drift,copy)
                 &&TurboRuntime.entry(lost.id()).state()==SKIPPED_STRUCTURAL,"no drift change");
            engine=new PatchEngine(new Config(new Properties()),List.of(a,b));
            byte[] out=engine.transform(SYS,a.owner,null,null,drift);
            ok(out!=null&&Arrays.equals(drift,copy)&&TurboRuntime.entry(lost.id()).state()==SKIPPED_STRUCTURAL
                &&TurboRuntime.entry(keep.id()).state()==APPLIED,"drift isolation");
        }
        System.out.println("PASS real raw Ship 3-level ASM audit + independent A/B descriptor-preserving drift, byte-identical alone and unaffected sibling still APPLIED");
    }
}
