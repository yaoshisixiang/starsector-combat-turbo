package io.combatturbo.agent;

import java.util.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;

public final class ShipAdvanceCommandsFastpathPatch extends ShipEpochPatch {
    static final String HS="java/util/HashSet", AL="java/util/ArrayList", SET="java/util/Set";
    public ShipAdvanceCommandsFastpathPatch(){
        super("ship-advance-commands-fastpath","Reuse command deduplication and skip an empty command snapshot","io$ct$cmdSet");
    }
    record Sites(MethodNode m,List<AbstractInsnNode>a,int alloc,int loop,int post,int slot,String field,
                 List<JumpInsnNode> taken,int snapshot,LabelNode snapshotExit){}
    @Override void check(ClassNode n,boolean patched){if(patched)checkPatched(n,3);else sites(n);}
    private Sites sites(ClassNode n){
        var m=method(n,"advance","(F)V");var a=ops(m);
        int alloc=-1;
        for(int k=0;k+7<a.size();k++){
            if(type(a.get(k),NEW,HS)&&a.get(k+1).getOpcode()==DUP
                &&call(a.get(k+2),INVOKESPECIAL,HS,"<init>","()V")&&a.get(k+3).getOpcode()==ASTORE
                &&v(a.get(k+4),ALOAD,0)&&f(a.get(k+5),GETFIELD,SHIP,null,LD)
                &&call(a.get(k+6),INVOKEINTERFACE,LIST,"iterator",ID)&&a.get(k+7).getOpcode()==ASTORE){
                var f=(FieldInsnNode)a.get(k+5);
                boolean copy=false;
                for(int j=k+8;j+4<a.size();j++)if(type(a.get(j),NEW,AL)&&a.get(j+1).getOpcode()==DUP&&v(a.get(j+2),ALOAD,0)
                    &&f(a.get(j+3),GETFIELD,SHIP,f.name,LD)&&call(a.get(j+4),INVOKESPECIAL,AL,"<init>","(Ljava/util/Collection;)V")){copy=true;break;}
                if(copy){need(alloc<0,"ambiguous command set allocation");alloc=k;}
            }
        }
        need(alloc>=0,"command set allocation");
        int local=slot(a.get(alloc+3),ASTORE);
        String commands=((FieldInsnNode)a.get(alloc+5)).name;
        need(n.fields.stream().filter(f->f.desc.equals(LD)&&f.name.equals(commands)&&(f.access&ACC_STATIC)==0).count()==1,"commands field");
        int it=slot(a.get(alloc+7),ASTORE), loopEnd=-1;
        for(int k=alloc+8;k+2<a.size();k++)if(v(a.get(k),ALOAD,it)&&call(a.get(k+1),INVOKEINTERFACE,ITER,"hasNext","()Z")&&a.get(k+2) instanceof JumpInsnNode j){
            int dest=a.indexOf(target(j.label));
            if(j.getOpcode()==IFNE && dest>=alloc+8&&dest<k)loopEnd=k+2;
            if(j.getOpcode()==IFEQ && dest>k+2)loopEnd=dest-1;
            break;
        }
        need(loopEnd>alloc+8,"command iterator bounds");
        int post=-1, firstPost=-1; var taken=new ArrayList<JumpInsnNode>();
        for(int k=loopEnd+1;k+3<a.size();k++){
            if(v(a.get(k),ALOAD,local)&&a.get(k+1) instanceof FieldInsnNode x&&x.getOpcode()==GETSTATIC
                &&call(a.get(k+2),INVOKEINTERFACE,SET,"contains",OBJECT_TEST)&&a.get(k+3) instanceof JumpInsnNode j&&j.getOpcode()==IFNE){
                if(post>=0)need(k==post+1&&target(j.label)==target(taken.get(0).label),"post-loop membership chain");
                else firstPost=k;
                taken.add(j);post=k+3;
                if(taken.size()==5)break;
            }
        }
        need(post>=0 && taken.size()==5&&a.indexOf(target(taken.get(0).label))>post+1,"five post-loop contains checks");
        int adds=0;
        for(int k=alloc+4;k<=post;k++)if(a.get(k) instanceof VarInsnNode x&&x.var==local){
            need(x.getOpcode()==ALOAD,"set slot overwritten");
            if(k>=firstPost)need((k-firstPost)%4==0,"set slot escapes");
            else {
                int j=k+1;
                if(a.get(j) instanceof FieldInsnNode q&&q.getOpcode()==GETSTATIC)j++;
                else if(a.get(j).getOpcode()==ALOAD&&a.get(j+1) instanceof FieldInsnNode q&&q.getOpcode()==GETFIELD)j+=2;
                else throw new Drift("unexpected command set argument");
                if(call(a.get(j),INVOKEINTERFACE,SET,"add",OBJECT_TEST))adds++;
                else need(call(a.get(j),INVOKEINTERFACE,SET,"contains",OBJECT_TEST),"command set escapes");
            }
        }
        need(adds==1,"unique command add");
        int snapshot=-1;
        for(int k=post+1;k+6<a.size();k++)if(type(a.get(k),NEW,AL)&&a.get(k+1).getOpcode()==DUP
            &&v(a.get(k+2),ALOAD,0)&&f(a.get(k+3),GETFIELD,SHIP,commands,LD)
            &&call(a.get(k+4),INVOKESPECIAL,AL,"<init>","(Ljava/util/Collection;)V")
            &&call(a.get(k+5),INVOKEVIRTUAL,AL,"iterator",ID)&&a.get(k+6).getOpcode()==ASTORE){
            need(snapshot<0,"ambiguous snapshot");snapshot=k;
        }
        need(snapshot>=0,"command snapshot");
        int sit=slot(a.get(snapshot+6),ASTORE);LabelNode exit=null;
        for(int k=snapshot+7;k+2<a.size();k++)if(v(a.get(k),ALOAD,sit)&&call(a.get(k+1),INVOKEINTERFACE,ITER,"hasNext","()Z")&&a.get(k+2) instanceof JumpInsnNode j){
            int dest=a.indexOf(target(j.label));
            if(j.getOpcode()==IFEQ&&dest>k+2)exit=j.label;
            if(j.getOpcode()==IFNE&&dest>=snapshot+7&&dest<k){
                // Preserve other branches to the original successor and the existing try boundaries.
                exit=new LabelNode();
                need(real(a.get(k+2).getNext())==a.get(k+3),"snapshot loop fallthrough");
            }
            break;
        }
        need(exit!=null,"command snapshot loop exit");
        region(n,m,a,alloc+4,post,new HashSet<>(taken));
        noReadAfter(m,a.get(alloc+3),a.get(post),local);
        return new Sites(m,a,alloc,loopEnd,post,local,commands,List.copyOf(taken),snapshot,exit);
    }
    // This rewrite applies only to entity Ship.advance, not the schedulable
    // ShipAIPlugin.advance. The owner-thread entity phase still owns all list
    // consumption. Scratch lives on that Ship, never in a static shared field.
    @Override public void apply(ClassNode n,MatchPlan plan){
        var p=sites(n);var a=p.a();var ins=p.m().instructions;
        var start=new LabelNode();int s=p.slot();
        replaceAllocation(n,p.m(),a,p.alloc(),s,p.field(),markAfter(ins,a.get(p.loop())),start);
        cleanup(p.m(),a.get(p.post()),start,s,p.taken());
        var exit=p.snapshotExit();
        if(exit.getPrevious()==null&&exit.getNext()==null){
            int slot=slot(a.get(p.snapshot()+6),ASTORE);
            for(int k=p.snapshot()+7;k+2<a.size();k++)if(v(a.get(k),ALOAD,slot)&&call(a.get(k+1),INVOKEINTERFACE,ITER,"hasNext","()Z")){
                ins.insert(a.get(k+2),exit);break;
            }
        }
        ins.insertBefore(a.get(p.snapshot()),seq(ld(0),fld(GETFIELD,SHIP,p.field(),LD),iface(LIST,"isEmpty","()Z"),new JumpInsnNode(IFNE,exit)));
    }
    private static LabelNode markAfter(InsnList i,AbstractInsnNode anchor){var l=new LabelNode();i.insert(anchor,l);return l;}
}
