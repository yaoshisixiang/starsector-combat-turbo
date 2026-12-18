package io.combatturbo.agent;

import java.util.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;

abstract class ShipEpochPatch extends ShapePatch implements SystemBridgePatch {
    static final String SHIP="com/fs/starfarer/combat/entities/Ship", EPOCH="io/combatturbo/agent/EpochMembershipSet",
        ED="L"+EPOCH+";", SET_D="Ljava/util/Set;", LIST="java/util/List", LD="Ljava/util/List;",
        ITER="java/util/Iterator", ID="()L"+ITER+";", OBJECT_TEST="(Ljava/lang/Object;)Z";
    static final int FIELD_FLAGS=ACC_PRIVATE|ACC_TRANSIENT|ACC_SYNTHETIC;
    final String field;
    ShipEpochPatch(String id,String description,String field){super(SHIP,id,description);this.field=field;}

    static AbstractInsnNode target(LabelNode l){return real(l);}
    static List<LabelNode> exits(AbstractInsnNode i){
        if(i instanceof JumpInsnNode j)return List.of(j.label);
        if(i instanceof TableSwitchInsnNode s){var l=new ArrayList<>(s.labels);l.add(s.dflt);return l;}
        if(i instanceof LookupSwitchInsnNode s){var l=new ArrayList<>(s.labels);l.add(s.dflt);return l;}
        return List.of();
    }
    void region(ClassNode n,MethodNode m,List<AbstractInsnNode>a,int first,int last,Set<AbstractInsnNode> allowedExits){
        need(n.fields.stream().noneMatch(f->f.name.equals(field)),"scratch name already present");
        for(int k=0;k<a.size();k++){
            boolean in=k>=first&&k<=last;
            int op=a.get(k).getOpcode();
            if(in)need((op<IRETURN||op>RETURN)&&op!=RET&&op!=JSR,"early return/subroutine");
            for(var l:exits(a.get(k))){
                int dest=a.indexOf(target(l));
                need(!(in&&(dest<first||dest>last)&&!allowedExits.contains(a.get(k))),"unexpected scratch exit");
                need(!(!in&&dest>=first&&dest<=last),"jump into scratch lifetime");
            }
        }
        for(var tc:m.tryCatchBlocks){
            int s=a.indexOf(target(tc.start)), e=a.indexOf(target(tc.end)), h=a.indexOf(target(tc.handler));
            if(e<0)e=a.size();
            need(h<first||h>last,"handler enters scratch lifetime");
            need(e<=first||s>last||s<=first&&e>last,"partial overlap with existing exception handler");
        }
    }

    static void noReadAfter(MethodNode m,AbstractInsnNode store,AbstractInsnNode end,int slot){
        try{
            var analyzer=new Analyzer<SourceValue>(new SourceInterpreter());
            var frames=analyzer.analyze(SHIP,m);
            for(int k=m.instructions.indexOf(end)+1;k<frames.length;k++){
                var frame=frames[k];
                if(frame!=null&&v(m.instructions.get(k),ALOAD,slot))
                    need(!frame.getLocal(slot).insns.contains(store),"scratch set observed after release");
            }
        }catch(AnalyzerException x){throw new Drift("scratch local provenance: "+x.getMessage());}
    }
    void replaceAllocation(ClassNode n,MethodNode m,List<AbstractInsnNode>a,int alloc,int slot,
            String source,LabelNode emptySkip,LabelNode start){
        n.fields.add(new FieldNode(FIELD_FLAGS,field,ED,null,null));
        var full=new LabelNode();var ready=new LabelNode();var i=m.instructions;
        AbstractInsnNode ctor=a.get(alloc+2);
        InsnList empty=emptySkip==null?
            seq(new InsnNode(ACONST_NULL),new JumpInsnNode(GOTO,ready)):
            seq(new MethodInsnNode(INVOKESTATIC,"java/util/Collections","emptySet","()"+SET_D,false),new VarInsnNode(ASTORE,slot),new JumpInsnNode(GOTO,emptySkip));
        i.insertBefore(a.get(alloc),seq(ld(0),fld(GETFIELD,SHIP,source,LD),iface(LIST,"isEmpty","()Z"),new JumpInsnNode(IFEQ,full)));
        i.insertBefore(a.get(alloc),empty);
        i.insertBefore(a.get(alloc),seq(full,ld(0),fld(GETFIELD,SHIP,field,ED),new InsnNode(DUP),new JumpInsnNode(IFNONNULL,readyEpoch(ctor,i)),
            new InsnNode(POP),new TypeInsnNode(NEW,EPOCH),new InsnNode(DUP),new MethodInsnNode(INVOKESPECIAL,EPOCH,"<init>","()V",false),
            new InsnNode(DUP),ld(0),new InsnNode(SWAP),fld(PUTFIELD,SHIP,field,ED)));
        AbstractInsnNode loaded=ctor.getNext();
        i.insert(loaded,seq(new MethodInsnNode(INVOKEVIRTUAL,EPOCH,"acquire","()"+SET_D,false),ready));
        i.insert(a.get(alloc+3),start);
        for(int k=0;k<3;k++)i.remove(a.get(alloc+k));
    }
    private LabelNode readyEpoch(AbstractInsnNode ctor,InsnList ins){var l=new LabelNode();ins.insert(ctor,l);return l;}
    static MethodInsnNode release(){return new MethodInsnNode(INVOKESTATIC,EPOCH,"release","("+SET_D+")V",false);}
    static void cleanup(MethodNode m,AbstractInsnNode anchor,LabelNode start,int slot,List<JumpInsnNode> taken){
        var end=new LabelNode();var handler=new LabelNode();var cont=new LabelNode();
        var exit=new LabelNode();
        InsnList block=seq(end,ld(slot),release(),new JumpInsnNode(GOTO,cont),handler,ld(slot),release(),new InsnNode(ATHROW));
        if(!taken.isEmpty()){
            var dest=taken.get(0).label;
            for(var b:taken)b.label=exit;
            block.add(seq(exit,ld(slot),release(),new JumpInsnNode(GOTO,dest)));
        }
        block.add(cont);
        m.tryCatchBlocks.add(0,new TryCatchBlockNode(start,end,handler,null));
        m.instructions.insert(anchor,block);
    }
    void checkPatched(ClassNode n,int releaseCount){
        need(n.fields.stream().filter(f->f.name.equals(field)&&f.desc.equals(ED)&&f.access==FIELD_FLAGS).count()==1,"scratch field shape");
        var m=method(n,"advance","(F)V");var a=ops(m);
        int acq=one(a,i->call(i,INVOKEVIRTUAL,EPOCH,"acquire","()"+SET_D)
            && i.getPrevious()!=null && ownedAcquire(i,field),"owned acquire");
        int local=slot(a.get(acq+1),ASTORE);
        var catchBlock=m.tryCatchBlocks.get(0);
        var h=target(catchBlock.handler);var end=target(catchBlock.end);
        need(catchBlock.type==null&&target(catchBlock.start)==a.get(acq+2)
            && v(h,ALOAD,local)&& call(real(h.getNext()),INVOKESTATIC,EPOCH,"release","("+SET_D+")V")
            && real(real(h.getNext()).getNext()).getOpcode()==ATHROW
            && v(end,ALOAD,local)&&call(real(end.getNext()),INVOKESTATIC,EPOCH,"release","("+SET_D+")V"),"scratch finally structure");
        // Local slots are reused later; only release sites introduced by this field's handler and exits are counted.
        need(releaseCount==2||releaseCount==3,"release contract");
        if(releaseCount==3){
            var third=real(real(real(h.getNext()).getNext()).getNext());
            need(v(third,ALOAD,local)&&call(real(third.getNext()),INVOKESTATIC,EPOCH,"release","("+SET_D+")V"),"early taken release");
        }
    }
    private static boolean ownedAcquire(AbstractInsnNode i,String name){
        for(var p=i.getPrevious();p!=null;p=p.getPrevious()){
            if(p.getOpcode()<0)continue;
            return f(p,PUTFIELD,SHIP,name,ED);
        }return false;
    }
    @Override int addedFields(){return 1;}
    @Override int addedHandlers(MethodNode m){return m.name.equals("advance")&&m.desc.equals("(F)V")?1:0;}
}
