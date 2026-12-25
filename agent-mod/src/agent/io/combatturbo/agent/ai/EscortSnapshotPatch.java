package io.combatturbo.agent.ai;

import io.combatturbo.agent.*;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import java.util.*;

/** Snapshot a checked receiver at its first read. No monitor around AI/plugin code. */
final class EscortSnapshotPatch implements CombatPatch, Opcodes {
    static final String A="com/fs/starfarer/combat/ai/", M=A+"movement/maneuvers/", SEQ=M+"oooO", ENTRY="L"+SEQ+"$o;", ESC=M+"EscortTargetManeuverV3", SHIP=SharedStatePatches.SHIP;
    final boolean seq; EscortSnapshotPatch(boolean seq){this.seq=seq;}
    public String id(){return "ai-escort-single-read"+(seq?"-sequence":"");}
    public String description(){return "Coherent current maneuver / AI reference";}
    public boolean defaultEnabled(){return true;}
    public boolean targetCandidateFilter(String name){return Boolean.parseBoolean(System.getProperty("combatturbo.ai.escortSnapshot","true"))&&(seq?SEQ:SharedStatePatches.helper(VersionProfile.current())).equals(name);}
    static List<AbstractInsnNode> ops(MethodNode m){return Arrays.stream(m.instructions.toArray()).filter(i->i.getOpcode()>=0).toList();}
    static MethodNode method(ClassNode n,String name,String desc){return n.methods.stream().filter(m->m.name.equals(name)&&m.desc.equals(desc)).findFirst().orElseThrow();}
    static boolean rc(){return VersionProfile.current().isRc10();}
    static String maneuver(){return "L"+M+(rc()?"N":"M")+";";}
    record Plan(MethodNode m,List<MethodInsnNode> calls){}
    static int kind(MethodInsnNode x){
        if(x.getOpcode()!=INVOKEVIRTUAL)return 0;
        if(x.owner.equals(SHIP)&&x.name.equals("getAI")&&x.desc.equals("()L"+A+"AI;"))return 1;
        if((x.owner.equals(A+"BasicShipAI")||x.owner.equals(A+"FighterAI"))&&x.name.equals("getCurrentManeuver")&&x.desc.equals("()"+maneuver()))return 2;
        if(x.owner.equals(ESC)&&(rc()?(x.name.equals("super.super")||x.name.equals("super_super")):x.name.equals("\u00d8O0000"))&&x.desc.equals("()Lcom/fs/starfarer/combat/E/"+(rc()?"OoOO":"B")+";"))return 3;
        return 0;
    }
    static List<Plan> plans(ClassNode n){
        var out=new ArrayList<Plan>();int ai=0,am=0,man=0,tar=0;
        for(var m:n.methods){
            var ins=ops(m);var allAi=new ArrayList<MethodInsnNode>();
            for(int i=1;i<ins.size();i++)if(ins.get(i) instanceof MethodInsnNode x&&kind(x)!=0){
                int k=kind(x);
                if(k==1)allAi.add(x);
                if(i+4>=ins.size()||!(ins.get(i+4) instanceof MethodInsnNode y)||!x.owner.equals(y.owner)||!x.name.equals(y.name)||!x.desc.equals(y.desc))continue;
                if(!(ins.get(i-1) instanceof VarInsnNode a)||a.getOpcode()!=ALOAD||!(ins.get(i+3) instanceof VarInsnNode b)||b.getOpcode()!=ALOAD||a.var!=b.var)throw new IllegalStateException("receiver changed");
                boolean type=ins.get(i+1) instanceof TypeInsnNode t&&t.getOpcode()==INSTANCEOF&&ins.get(i+2).getOpcode()==IFEQ&&ins.get(i+5) instanceof TypeInsnNode c&&c.getOpcode()==CHECKCAST&&t.desc.equals(c.desc);
                boolean eq=k==3&&ins.get(i+1) instanceof VarInsnNode q&&q.getOpcode()==ALOAD&&q.var==1&&ins.get(i+2).getOpcode()==IF_ACMPEQ&&ins.get(i+5) instanceof TypeInsnNode c&&c.getOpcode()==CHECKCAST&&c.desc.equals(SHIP);
                if(!(type||eq))throw new IllegalStateException("guard shape");
                if(k==1){ai++;}else{out.add(new Plan(m,List.of(x,y)));if(k==2)man++;else tar++;}
            }
            if(allAi.size()>1){
                if((allAi.size()&1)!=0)throw new IllegalStateException("AI read count");
                int local=-1;for(var x:allAi){int at=ins.indexOf(x);if(!(ins.get(at-1) instanceof VarInsnNode a)||a.getOpcode()!=ALOAD||(local!=-1&&a.var!=local))throw new IllegalStateException("AI receiver");local=a.var;}
                am++;out.add(new Plan(m,allAi));
            }
        }
        if(ai!=18||am!=11||man!=5||tar!=4)throw new IllegalStateException("read inventory "+ai+"/"+am+"/"+man+"/"+tar);
        return out;
    }
    static MethodNode sequence(ClassNode n){return method(n,rc()?"return":"\u00d600000","()"+maneuver());}
    static boolean seqShape(ClassNode n){
        var o=ops(sequence(n));int[] code={ALOAD,GETFIELD,IFNONNULL,ACONST_NULL,GOTO,ALOAD,GETFIELD,INVOKEVIRTUAL,ARETURN};if(o.size()!=code.length)return false;
        for(int i=0;i<code.length;i++)if(o.get(i).getOpcode()!=code[i])return false;
        for(int i:new int[]{1,6}){var f=(FieldInsnNode)o.get(i);if(!f.owner.equals(SEQ)||!f.name.equals("\u00d200000")||!f.desc.equals(ENTRY))return false;}
        return n.fields.stream().anyMatch(f->f.name.equals("\u00d200000")&&f.desc.equals(ENTRY)&&(f.access&(ACC_STATIC|ACC_FINAL))==0);
    }
    public MatchPlan inspect(ClassNode n){try{
        if(VersionProfile.current()==VersionProfile.UNKNOWN||!targetCandidateFilter(n.name)||(seq?!seqShape(n):plans(n).isEmpty()))throw new IllegalStateException("shape");
        return MatchPlan.hit(id(),n.name);
    }catch(RuntimeException e){return MatchPlan.miss(id()+": "+e.getMessage());}}
    static void store(MethodNode m,AbstractInsnNode first,int slot){InsnList add=new InsnList();add.add(new InsnNode(DUP));add.add(new VarInsnNode(ASTORE,slot));m.instructions.insert(first,add);}
    static void reuse(MethodNode m,AbstractInsnNode getter,int slot){var x=getter.getPrevious();while(x.getOpcode()<0)x=x.getPrevious();m.instructions.set(x,new VarInsnNode(ALOAD,slot));m.instructions.remove(getter);}
    public void apply(ClassNode n,MatchPlan p){
        if(seq){var m=sequence(n);var o=ops(m);int slot=m.maxLocals++;store(m,o.get(1),slot);reuse(m,o.get(6),slot);
            n.fields.stream().filter(f->f.name.equals("\u00d200000")&&f.desc.equals(ENTRY)).findFirst().orElseThrow().access|=ACC_VOLATILE;
        }else for(var plan:plans(n)){var m=plan.m();int slot=m.maxLocals++;var calls=plan.calls();store(m,calls.get(0),slot);for(int i=1;i<calls.size();i++)reuse(m,calls.get(i),slot);}
    }
    public boolean postVerify(ClassNode n){
        if(seq)return ops(sequence(n)).stream().filter(x->x.getOpcode()==GETFIELD).count()==1&&n.fields.stream().anyMatch(f->f.name.equals("\u00d200000")&&f.desc.equals(ENTRY)&&(f.access&ACC_VOLATILE)!=0);
        int[] count=new int[4];for(var m:n.methods){int ai=0;for(var op:m.instructions)if(op instanceof MethodInsnNode x){int k=kind(x);count[k]++;if(k==1)ai++;}if(ai>1)return false;}
        return count[1]==13&&count[2]==7&&count[3]==4;
    }
}
