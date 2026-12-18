package io.combatturbo.agent;
import java.io.*;
import java.util.*;
import java.nio.file.*;
import java.util.zip.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.util.CheckClassAdapter;
import static io.combatturbo.agent.WaveTests.*;
// Diagnostics are not a substitute for any release gate. Never initialize a game class.
final class WaveShipAudit {
    static boolean blocked(Path core)throws Exception{
        var patch=new ShipAdvanceEmptyModulesGuardPatch();String s=patch.owner;
        byte[] b=jar(core.resolve("starfarer_obf.jar"),s);var n=BytecodeChecks.read(b);var plan=patch.inspect(n);ok(plan.matched(),plan.reason());
        for(String j:List.of("starfarer_obf.jar","starfarer.api.jar","fs.common_obf.jar")){
            try(var z=new ZipFile(core.resolve(j).toFile())){var names=z.stream().map(ZipEntry::getName).filter(x->x.equals(s+".class")||x.startsWith("META-INF/versions/")&&x.endsWith("/"+s+".class")).toList();
                System.out.println("INPUT "+j+" target entries: "+names);}
        }
        var m=CollisionGridPatch.method(n,"advance","(F)V");var before=List.of(m.instructions.toArray());
        var fields=List.copyOf(n.fields);var handlers=List.copyOf(m.tryCatchBlocks);
        var sites=patch.sites(n,false);int index=m.instructions.indexOf(sites.a().get(sites.alloc()));var beforeFirst=before.subList(0,index);
        patch.apply(n,plan);
        var now=List.of(m.instructions.toArray());ok(fields.equals(n.fields.subList(0,fields.size()))&&handlers.equals(m.tryCatchBlocks.subList(1,m.tryCatchBlocks.size()))&&beforeFirst.equals(now.subList(0,index)),"original command region untouched");
        var origNodes=Collections.newSetFromMap(new IdentityHashMap<AbstractInsnNode,Boolean>());origNodes.addAll(before);
        var removed=Set.of(sites.a().get(sites.alloc()),sites.a().get(sites.alloc()+1),sites.a().get(sites.alloc()+2));
        ok(now.stream().filter(origNodes::contains).toList().equals(before.stream().filter(i->!removed.contains(i)).toList())&&patch.postVerify(n),"only target NEW/DUP/INIT removed");
        System.out.println("PASS P2 original Ship tree: unique getWeapons -> Set.addAll; all original instructions outside the removed allocation retained in order; command set and command snapshots before target unchanged");
        var child=new WaveBehavior.Isolated(Map.of(s,b));
        try{var c=Class.forName(s.replace('/','.'),false,child);c.getDeclaredMethods();System.out.println("JVM raw Ship: defined and reflected without initialization");}
        catch(LinkageError e){System.out.println("JVM raw Ship, no initialization: "+e.getClass().getName()+": "+e.getMessage());}
        boolean rc10;
        try(var z=new ZipFile(core.resolve("starfarer_obf.jar").toFile())){
            rc10=z.getEntry("com/fs/starfarer/combat/while.class")!=null
                 && z.getEntry("com/fs/starfarer/combat/ai/N.class")!=null
                 && z.getEntry("com/fs/starfarer/combat/new/S.class")!=null;
        }
        String error=null;try{new ClassReader(b).accept(new CheckClassAdapter(new ClassNode(),false),ClassReader.EXPAND_FRAMES);}
        catch(IllegalArgumentException e){error=e.getMessage();System.out.println("NOTE unmodified Ship pre-existing dotted obfuscation name (Starsector runs -noverify): "+error);}
        if(error!=null){
            String dotted=rc10?"String.super":"this.super";
            String expected=rc10?"Invalid name (must be a valid unqualified name): ":
                                 "Invalid name (must not contain . ; [ or /): ";
            ok(error.equals(expected+dotted),"unexpected raw validation failure "+error);
            ok(BytecodeChecks.dottedNames(b).contains(dotted),"pre-existing dotted name allowlist");
            // Prove that a NEW illegal dotted name introduced by a buggy patch is STILL rejected!
            var badDotted=BytecodeChecks.read(b);
            badDotted.fields.add(new FieldNode(Opcodes.ACC_PRIVATE,"bad.injected","I",null,null));
            boolean rejectedNew=false;
            try{BytecodeChecks.verify(b,bytes(badDotted),new Hierarchy(SYS,badDotted));}
            catch(IllegalArgumentException ex){rejectedNew=ex.getMessage()!=null&&ex.getMessage().contains("bad.injected");}
            ok(rejectedNew,"must still reject newly introduced illegal dotted field name");
            System.out.println("PASS BytecodeChecks pre-existing dotted allowlist permits vanilla "+dotted+" while rejecting newly injected bad.injected");
        }
        patch(core.resolve("starfarer_obf.jar"),patch);
        return false;
    }
}
