package io.combatturbo.agent;
import java.io.*;
import java.util.*;
import java.net.*;
import java.nio.file.*;
import java.util.zip.*;
import java.lang.invoke.*;
import java.lang.reflect.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.TurboRuntime.State.*;
public final class WaveTests {
    static final ClassLoader SYS=WaveTests.class.getClassLoader();
    static void ok(boolean b,String why){if(!b)throw new AssertionError(why);}
    static byte[] jar(Path path,String name)throws Exception{
        try(var z=new ZipFile(path.toFile());var in=z.getInputStream(z.getEntry(name+".class"))){return in.readAllBytes();}
    }
    static byte[] bytes(ClassNode n){var w=new ClassWriter(0);n.accept(w);return w.toByteArray();}
    static record Pair(byte[] original,byte[] edited){}
    static Pair patch(Path jar,ShapePatch p)throws Exception{
        byte[] in=jar(jar,p.owner);var n=BytecodeChecks.read(in);var plan=p.inspect(n);ok(plan.matched(),plan.reason());
        var original=BytecodeChecks.read(in);var engine=new PatchEngine(new Config(new Properties()),List.of(p));
        // Descriptor-preserving structural drift before applying a valid input.
        if(p instanceof ObjectRepositoryGetListCachePatch){var m=CollisionGridPatch.method(n,"getList",ObjectRepositoryGetListCachePatch.GD);
            for(var i:m.instructions)if(i instanceof MethodInsnNode x&&x.name.equals("put"))x.name="putIfAbsent";}
        else if(p instanceof ShipAdvanceEmptyModulesGuardPatch){var m=CollisionGridPatch.method(n,"advance","(F)V");
            for(var i:m.instructions)if(i instanceof MethodInsnNode x&&x.owner.equals("java/util/Set")&&x.name.equals("addAll"))x.name="removeAll";}
        else{var m=CollisionGridPatch.method(n,"getWeaponRangeMultMod",ListenerRangeFastpathPatch.DESC);
            for(var i:m.instructions)if(i.getOpcode()==FCONST_1){m.instructions.set(i,new InsnNode(FCONST_0));break;}}
        ok(engine.transform(SYS,p.owner,null,null,bytes(n))==null&&TurboRuntime.entry(p.id()).state()==SKIPPED_STRUCTURAL,"drift "+p.id());
        var out=engine.transform(SYS,p.owner,null,null,in);
        ok(out!=null&&TurboRuntime.entry(p.id()).state()==APPLIED,TurboRuntime.snapshot());
        ok(engine.transform(SYS,p.owner,null,null,out)==null&&TurboRuntime.entry(p.id()).reason().contains("ownership"),"idempotence");
        var after=BytecodeChecks.read(out);
        ok(after.fields.size()==original.fields.size()+p.addedFields(),"field table");
        ok(original.methods.size()==after.methods.size(),"method table");
        for(var m:original.methods){var other=CollisionGridPatch.method(after,m.name,m.desc);
            ok(m.tryCatchBlocks.size()+p.addedHandlers(m)==other.tryCatchBlocks.size(),"handler table");}
        System.out.printf("PASS real %s %d -> %d APPLIED; CheckClassAdapter + BasicVerifier + header SimpleVerifier (all methods); drift SKIPPED_STRUCTURAL, idempotent%n",p.owner,in.length,out.length);
        return new Pair(in,out);
    }
    public static void main(String...args)throws Throwable{
        var core=Path.of(args[0]);TurboRuntime.configure(null,"OFF",false);
        var p1=patch(core.resolve("starfarer.api.jar"),new ListenerRangeFastpathPatch());

        var p3=patch(core.resolve("fs.common_obf.jar"),new ObjectRepositoryGetListCachePatch());
        WaveBehavior.listeners(p1); WaveBehavior.repositories(p3); WaveBehavior.shipFixture();
        WaveBehavior.concurrentRepositoryReads(patch(core.resolve("fs.common_obf.jar"),new ObjectRepositoryGetListCachePatch(true)));
        if(WaveShipAudit.blocked(core))System.exit(42);
    }
}
