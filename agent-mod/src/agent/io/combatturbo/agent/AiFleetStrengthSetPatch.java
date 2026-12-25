package io.combatturbo.agent;
import org.objectweb.asm.tree.*;
import java.util.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;
/** Do not wrap D in a synthetic method: its only changed surface is this method body. */
public final class AiFleetStrengthSetPatch extends ShapePatch implements SystemBridgePatch {
    static final String ID="ai-fleet-strength-sets", HELP="io/combatturbo/agent/AiFleetStrengthScratch", FRAME=HELP+"$Frame", FD="L"+FRAME+";",
        SET="java/util/Set", HS="java/util/HashSet", SD="Ljava/util/Set;", OD="(Ljava/lang/Object;)Z", DESC=ThreatShipSnapshotPatch.D_STATIC_DESC;
    public AiFleetStrengthSetPatch(){super(ThreatShipSnapshotPatch.D,ID,"Reuse the two fleet-strength scan sets");}
    static MethodNode target(ClassNode n){
        var l=n.methods.stream().filter(m->m.desc.equals(DESC)&&(m.access&ACC_STATIC)!=0).toList();
        need(l.size()==1,"one static strength method");var m=l.get(0);hasFlags(m,ACC_PUBLIC|ACC_STATIC);return m;
    }
    int addedHandlers(MethodNode m){return m.desc.equals(DESC)&&(m.access&ACC_STATIC)!=0?1:0;}
    static boolean release(AbstractInsnNode i){return call(i,INVOKESTATIC,HELP,"release","("+FD+")V");}
    static void scoped(MethodNode m){
        var a=ops(m);int j=one(a,i->call(i,INVOKESTATIC,HELP,"acquire","()"+FD),"acquire"),r=one(a,i->i.getOpcode()==FRETURN,"return");
        int local=slot(a.get(j+1),ASTORE);
        need(v(a.get(j+2),ALOAD,local)&&f(a.get(j+3),GETFIELD,FRAME,"wings",SD)&&v(a.get(j+4),ASTORE,12)
          &&v(a.get(j+5),ALOAD,local)&&f(a.get(j+6),GETFIELD,FRAME,"deployed",SD)&&v(a.get(j+7),ASTORE,13),"frame set bindings");
        need(m.tryCatchBlocks.size()==1,"one cleanup handler");var h=m.tryCatchBlocks.get(0);
        need(h.type==null&&real(h.start)==a.get(j+2)&&real(h.end)==a.get(r-2)&&real(h.handler)==a.get(r+1)&&
          v(a.get(r-2),ALOAD,local)&&release(a.get(r-1))&&v(a.get(r+1),ALOAD,local)&&release(a.get(r+2))
          &&a.get(r+3).getOpcode()==ATHROW&&a.size()==r+4,"exclusive finally interval");
    }
    static void uses(List<AbstractInsnNode> a){
        for(int slot:new int[]{12,13}){
            int loads=0,adds=0,has=0;
            for(int i=0;i<a.size();i++)if(v(a.get(i),ALOAD,slot)){
                loads++;int k=i+2;
                need(v(a.get(i+1),ALOAD,slot==13?18:(a.get(k) instanceof MethodInsnNode x&&x.name.equals("getWing")?14:19)),"set argument local");
                if(slot==12&&call(a.get(k),INVOKEVIRTUAL,ThreatShipSnapshotPatch.SHIP,"getWing","()Lcom/fs/starfarer/combat/ai/M;"))k++;
                if(call(a.get(k),INVOKEINTERFACE,SET,"contains",OD))has++;
                else if(call(a.get(k),INVOKEINTERFACE,SET,"add",OD))adds++;
                else throw new Drift("unproven set use");
            }
            need(loads==2&&adds==1&&has==1&&count(a,i->v(i,ASTORE,slot))==1,"set not confined");
        }
    }
    void check(ClassNode n,boolean patched){var m=target(n);var a=ops(m);uses(a);
        need(count(a,i->type(i,NEW,HS))==(patched?0:2),"allocation count");
        if(patched){scoped(m);return;}
        need(m.tryCatchBlocks.isEmpty(),"unknown strength handler");
        int k=0;while(!type(a.get(k),NEW,HS))k++;
        for(int i=0;i<2;i++,k+=4)need(type(a.get(k),NEW,HS)&&a.get(k+1).getOpcode()==DUP
          &&call(a.get(k+2),INVOKESPECIAL,HS,"<init>","()V")&&v(a.get(k+3),ASTORE,12+i),"set construction");
        need(one(a,i->i.getOpcode()==FRETURN,"single cleanup exit")==a.size()-1,"terminal return");
    }
    public void apply(ClassNode n,MatchPlan p){
        check(n,false);var m=target(n);var a=ops(m);int k=0;while(!type(a.get(k),NEW,HS))k++;
        int slot=m.maxLocals++;var start=new LabelNode();var end=new LabelNode();var handler=new LabelNode();
        var bind=seq(new MethodInsnNode(INVOKESTATIC,HELP,"acquire","()"+FD,false),new VarInsnNode(ASTORE,slot),start,
            ld(slot),fld(GETFIELD,FRAME,"wings",SD),new VarInsnNode(ASTORE,12),ld(slot),fld(GETFIELD,FRAME,"deployed",SD),new VarInsnNode(ASTORE,13));
        m.instructions.insertBefore(a.get(k),bind);for(int i=0;i<8;i++)m.instructions.remove(a.get(k+i));
        m.instructions.insertBefore(a.get(a.size()-1),seq(end,ld(slot),exit()));
        m.instructions.add(seq(handler,ld(slot),exit(),new InsnNode(ATHROW)));m.tryCatchBlocks.add(new TryCatchBlockNode(start,end,handler,null));
    }
    static MethodInsnNode exit(){return new MethodInsnNode(INVOKESTATIC,HELP,"release","("+FD+")V",false);}
}
