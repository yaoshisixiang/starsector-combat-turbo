package io.combatturbo.agent;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
/** Reusable opt-in timing instrumentation; counts normal returns only. */
public abstract class MethodTimingProbe implements SystemBridgePatch {
    protected static final String BRIDGE="io/combatturbo/agent/TurboRuntime";
    @Override public boolean defaultEnabled(){return false;}
    @Override public void apply(ClassNode n,MatchPlan plan){
        var m=n.methods.stream().filter(x->x.name.equals(plan.method())&&x.desc.equals(plan.desc())).findFirst().orElseThrow();
        if(m.name.startsWith("<")||(m.access&(ACC_NATIVE|ACC_ABSTRACT))!=0)throw new IllegalArgumentException("ordinary concrete methods only");
        int slot=m.maxLocals;m.maxLocals+=2;
        for(var x:m.instructions.toArray())if(x.getOpcode()>=IRETURN&&x.getOpcode()<=RETURN){
            var end=new InsnList();end.add(new VarInsnNode(LLOAD,slot));end.add(new MethodInsnNode(INVOKESTATIC,BRIDGE,"sample","(J)V",false));m.instructions.insertBefore(x,end);
        }
        var begin=new InsnList();begin.add(new MethodInsnNode(INVOKESTATIC,"java/lang/System","nanoTime","()J",false));begin.add(new VarInsnNode(LSTORE,slot));m.instructions.insert(begin);
    }
}
