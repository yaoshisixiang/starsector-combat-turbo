package io.combatturbo.agent;

import io.combatturbo.agent.render.EngineFlameBatchPatch;
import java.util.*;
import java.util.zip.ZipFile;
import org.objectweb.asm.tree.*;

public final class FlamePatchTest {
    public static void main(String[] args) throws Exception {
        var p=new EngineFlameBatchPatch();
        var props=new Properties();
        props.setProperty("patch."+p.id(),"true");
        var engine=new PatchEngine(new Config(props),List.of(p));
        String name="com/fs/starfarer/combat/entities/G";
        byte[] baseline;
        try(var z=new ZipFile(args[0])) {
            try(var in=z.getInputStream(z.getEntry(name+".class"))) {baseline=in.readAllBytes();}
        }
        ClassLoader loader=ClassLoader.getSystemClassLoader();
        var input=BytecodeChecks.read(baseline);
        var plan=p.inspect(input);
        if(!plan.matched()) throw new AssertionError(plan);
        var changed=engine.transform(loader,name,null,null,baseline);
        if(changed==null) throw new AssertionError("Real RC8 G not APPLIED");
        if(engine.transform(loader,name,null,null,changed)!=null) throw new AssertionError("ownership failed");
        var output=BytecodeChecks.read(changed);
        if(!p.postVerify(output)||output.methods.stream().filter(m->(m.name.equals("class")||m.name.equals("o00000"))&&m.desc.equals("(F)V")&&m.tryCatchBlocks.size()==1).count()!=2)
            throw new AssertionError("incomplete three-loop patch");
        int testedStrips=0;
        for(var m:output.methods)if(m.desc.equals("(F)V")&&(m.name.equals("class")||m.name.equals("o00000"))) {
            var ops=Arrays.stream(m.instructions.toArray()).filter(i->i.getOpcode()>=0).toList();
            int admitted=-1, prologue=-1, prepares=0;
            for(int i=0;i<ops.size();i++)if(ops.get(i) instanceof MethodInsnNode c) {
                if(c.name.equals("enterFlameScope")) {
                    if(!(ops.get(i+1) instanceof VarInsnNode v)||v.getOpcode()!=org.objectweb.asm.Opcodes.ISTORE)
                        throw new AssertionError("entry result not stored");
                    if(prologue!=-1)throw new AssertionError("duplicate scope admission in "+m.name);
                    prologue=i;admitted=v.var;
                    if(!(ops.get(i-1) instanceof VarInsnNode prior)||prior.var!=admitted
                        ||prior.getOpcode()!=org.objectweb.asm.Opcodes.ILOAD || !c.desc.equals("(I)I"))
                        throw new AssertionError("admission did not receive the invocation-local permit");
                }
                if(c.name.equals("prepare")&&c.owner.endsWith("/FlameHooks")) {
                    if(!(ops.get(i-4) instanceof VarInsnNode v)||v.var!=admitted||v.getOpcode()!=org.objectweb.asm.Opcodes.ILOAD
                            ||ops.get(i-3).getOpcode()!=org.objectweb.asm.Opcodes.ICONST_2
                            ||!(ops.get(i-2) instanceof JumpInsnNode off)||off.getOpcode()!=org.objectweb.asm.Opcodes.IF_ICMPNE
                            ||!(ops.get(i+3) instanceof JumpInsnNode nil)||nil.label!=off.label)
                        throw new AssertionError("missing disabled / denied original branch");
                    var nativeStart=off.label.getNext();while(nativeStart.getOpcode()<0)nativeStart=nativeStart.getNext();
                    if(!(nativeStart instanceof MethodInsnNode push)||!push.name.equals("glPushMatrix"))
                        throw new AssertionError("fallback not connected to original immediate strip");
                    testedStrips++;prepares++;
                }
            }
            if(prologue<0||prepares!=(m.name.equals("o00000")?2:1))
                throw new AssertionError("unexpected transformed scope topology "+m.name);
            if(ops.get(0).getOpcode()!=org.objectweb.asm.Opcodes.ICONST_M1
                    ||!(ops.get(1) instanceof VarInsnNode init)||init.var!=admitted
                    ||init.getOpcode()!=org.objectweb.asm.Opcodes.ISTORE)
                throw new AssertionError("permit must initialize at real method entry");
            int writes=0;
            for(var op:ops)if(op instanceof VarInsnNode v&&v.var==admitted&&v.getOpcode()==org.objectweb.asm.Opcodes.ISTORE)writes++;
            if(writes!=2)throw new AssertionError("volatile loop permit initialization "+m.name);
            boolean repeats=false;
            for(int i=prologue+1;i<ops.size();i++)if(ops.get(i) instanceof JumpInsnNode jump) {
                AbstractInsnNode dst=jump.label;
                while(dst!=null&&dst.getOpcode()<0)dst=dst.getNext();
                int target=ops.indexOf(dst);
                if(target<=1)throw new AssertionError("outer loop resets the permit");
                if(target<prologue)repeats=true;
            }
            if(!repeats)throw new AssertionError("expected real outer engine slot backedge");
        }
        if(testedStrips!=3)throw new AssertionError("transformed strip branch coverage "+testedStrips);
        // Angle/alpha/loop control drift must not silently accept an unproven body.
        MethodNode drift=input.methods.stream().filter(m->m.name.equals("class")&&m.desc.equals("(F)V")).findFirst().orElseThrow();
        for(var x:drift.instructions) if(x instanceof LdcInsnNode k && k.cst.equals(5f)){k.cst=6f;break;}
        if(p.inspect(input).matched()) throw new AssertionError("drift accepted");
        System.out.println("FlamePatchTest: RC8 G "+baseline.length+" -> "+changed.length+" APPLIED; 3-level ASM, idempotency, drift guard");
    }
}




