package io.combatturbo.agent.render;

import org.objectweb.asm.tree.*;
import org.objectweb.asm.Type;
import static org.objectweb.asm.Opcodes.*;

/** Authenticate the actual RC8 engine.render implementation (not a class-name allowlist).
 * Only the concrete group's calls and the two exact, fingerprinted group-dispatch systems can
 * retain a baseline. The general layered dispatcher and all other calls are fenced wholesale. */
final class CombatRenderPass {
    static final String ENGINE="com/fs/starfarer/combat/CombatEngine";
    static final String B="io/combatturbo/agent/render/RenderBatch", P="io/combatturbo/agent/render/ParticleHooks";
    static final String GROUP="com/fs/graphics/particle/DynamicParticleGroup",
        EXP="com/fs/starfarer/renderers/damage/ExplosionParticleSystem",
        DEBRIS="com/fs/starfarer/renderers/damage/DebrisParticleSystem";
    static MethodNode render(ClassNode n){for(var m:n.methods)if(m.name.equals("render")&&m.desc.equals("(Z)V"))return m;return null;}
    static boolean vanilla(ClassNode n){try{return "c75abc50104624ddef2c7e584fed650c4a0f56c823d50b8600695c7aa4ef9498".equals(EngineFlameBatchPatch.proof(render(n)));}catch(Exception e){return false;}}
    static boolean wrapped(ClassNode n){MethodNode m=render(n);if(m==null)return false;int enters=0,exits=0,permits=0,guards=0;
        for(var i:m.instructions)if(i instanceof MethodInsnNode x){
            if(x.owner.equals(B)&&x.name.equals("enterPass"))enters++;
            if(x.owner.equals(B)&&x.name.equals("exitPass"))exits++;
            if(x.owner.equals(P)&&x.name.equals("authorize"))permits++;
            if(x.owner.equals(B)&&x.name.equals("beforeCarrier"))guards++;
        }
        return enters==1&&exits==2&&permits==13&&guards==15;
    }
    static MethodInsnNode call(String who,String what,String desc){return new MethodInsnNode(INVOKESTATIC,who,what,desc,false);}
    static void instrument(ClassNode n){
        var m=render(n);var original=m.instructions.toArray();int tmp=m.maxLocals;m.maxLocals+=3;
        var start=new LabelNode();var end=new LabelNode();var done=new LabelNode();var handler=new LabelNode();
        var enter=new InsnList();enter.add(call(B,"enterPass","()V"));enter.add(start);m.instructions.insert(enter);
        for(var i:original){
            if(i.getOpcode()==RETURN){m.instructions.set(i,new JumpInsnNode(GOTO,done));continue;}
            if(!(i instanceof MethodInsnNode x))continue;
            if((x.owner.equals(GROUP)||x.owner.equals(EXP)||x.owner.equals(DEBRIS))&&x.name.equals("render")&&x.desc.equals("(FF)V")){
                var pre=new InsnList();pre.add(new VarInsnNode(FSTORE,tmp+1));pre.add(new VarInsnNode(FSTORE,tmp));
                pre.add(new InsnNode(DUP));pre.add(new LdcInsnNode(Type.getObjectType(x.owner)));
                pre.add(call(B,"beforeCarrier","(Ljava/lang/Object;Ljava/lang/Class;)Z"));pre.add(new VarInsnNode(ISTORE,tmp+2));
                if(x.owner.equals(GROUP)){pre.add(new InsnNode(DUP));pre.add(call(P,"authorize","(Ljava/lang/Object;)V"));}
                pre.add(new VarInsnNode(FLOAD,tmp));pre.add(new VarInsnNode(FLOAD,tmp+1));m.instructions.insertBefore(i,pre);
                var post=new InsnList();if(x.owner.equals(GROUP))post.add(call(P,"revoke","()V"));
                post.add(new VarInsnNode(ILOAD,tmp+2));post.add(call(B,"afterCarrier","(Z)V"));m.instructions.insert(i,post);
            }else{
                boolean layer=x.owner.equals("com/fs/graphics/LayeredRenderer");m.instructions.insertBefore(i,call(B,layer?"beforeLayer":"barrierBeforeOpaque","()V"));m.instructions.insert(i,call(B,layer?"afterLayer":"barrierAfterOpaque","()V"));
            }
        }
        m.instructions.add(end);m.instructions.add(done);m.instructions.add(call(B,"exitPass","()V"));m.instructions.add(new InsnNode(RETURN));
        m.instructions.add(handler);m.instructions.add(call(P,"revoke","()V"));m.instructions.add(call(B,"exitPass","()V"));m.instructions.add(new InsnNode(ATHROW));
        m.tryCatchBlocks.add(new TryCatchBlockNode(start,end,handler,null));
    }
}