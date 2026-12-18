package io.combatturbo.agent.render;

import java.util.Arrays;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

public final class PassProof {
    public static void main(String[] args) throws Exception {
        ClassNode c=new ClassNode();
        try(var in=ClassLoader.getSystemResourceAsStream(CombatRenderPass.ENGINE+".class")){
            new ClassReader(in).accept(c,0);
        }
        if(!CombatRenderPass.vanilla(c))throw new AssertionError("original render proof");
        var m=CombatRenderPass.render(c);var drift=new InsnNode(NOP);m.instructions.insert(drift);
        if(CombatRenderPass.vanilla(c))throw new AssertionError("unaudited render change accepted");m.instructions.remove(drift);
        CombatRenderPass.instrument(c);if(!CombatRenderPass.wrapped(c))throw new AssertionError("wrapped");
        int groups=0,layers=0,systems=0,other=0;
        for(var i:m.instructions)if(i instanceof MethodInsnNode call){
            if(call.owner.startsWith("io/combatturbo/"))continue;
            var after=call.getNext();while(after!=null&&after.getOpcode()<0)after=after.getNext();
            if(call.owner.equals(CombatRenderPass.GROUP)){require(after,CombatRenderPass.P,"revoke");groups++;}
            else if(call.owner.equals(CombatRenderPass.EXP)||call.owner.equals(CombatRenderPass.DEBRIS)){
                if(after.getOpcode()!=ILOAD)throw new AssertionError("guard token");require(after.getNext(),CombatRenderPass.B,"afterCarrier");systems++;
            }else if(call.owner.equals("com/fs/graphics/LayeredRenderer")){require(call.getPrevious(),CombatRenderPass.B,"beforeLayer");require(after,CombatRenderPass.B,"afterLayer");layers++;}
            else {require(call.getPrevious(),CombatRenderPass.B,"barrierBeforeOpaque");require(after,CombatRenderPass.B,"barrierAfterOpaque");other++;}
        }
        if(groups!=13||layers!=4||systems!=2||other<1)throw new AssertionError("dispatch coverage");
        System.out.println("PASS exact CombatEngine.render SHA/drift rejection: 13 direct groups, 2 fixed group systems, all 4 layer dispatches fenced, "+other+" other opaque calls fenced");
    }
    private static void require(AbstractInsnNode i,String owner,String name){
        if(!(i instanceof MethodInsnNode x&&x.owner.equals(owner)&&x.name.equals(name)))throw new AssertionError(name);
    }
}