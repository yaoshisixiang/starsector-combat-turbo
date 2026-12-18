package io.combatturbo.agent;

import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;
import static io.combatturbo.agent.ShapePatch.*;

// Edits only the iteration protocol. The body, CHECKCAST, local element store,
// continue/break targets and existing exception regions are shared by both paths.
// Callers must establish the traversed list is not structurally modified by the loop.
final class RandomAccessLoop {
    static final String LIST="java/util/List", ITER="java/util/Iterator", RA="java/util/RandomAccess";
    final MethodNode method;
    final AbstractInsnNode iterator, entryGoto, nextLoad, cast, testLoad, testBranch;
    final int iteratorSlot;

    private RandomAccessLoop(MethodNode method, AbstractInsnNode iterator,
            AbstractInsnNode entryGoto, AbstractInsnNode nextLoad, AbstractInsnNode cast,
            AbstractInsnNode testLoad, AbstractInsnNode testBranch, int iteratorSlot) {
        this.method=method; this.iterator=iterator; this.entryGoto=entryGoto;
        this.nextLoad=nextLoad; this.cast=cast; this.testLoad=testLoad;
        this.testBranch=testBranch; this.iteratorSlot=iteratorSlot;
    }

    static RandomAccessLoop inspect(MethodNode m, AbstractInsnNode callsite, String element) {
        var a=ops(m);
        int k=a.indexOf(callsite);
        need(k>=0&&k+6<a.size()&&call(callsite,INVOKEINTERFACE,LIST,"iterator","()Ljava/util/Iterator;"),"List.iterator anchor");
        int s=slot(a.get(k+1),ASTORE);
        var go=a.get(k+2);
        need(go instanceof JumpInsnNode&&go.getOpcode()==GOTO,"tail-checked iterator entry");
        int t=a.indexOf(real(((JumpInsnNode)go).label));
        need(t>k+6&&t+3<a.size()
            &&v(a.get(k+3),ALOAD,s)&&call(a.get(k+4),INVOKEINTERFACE,ITER,"next","()Ljava/lang/Object;")
            &&type(a.get(k+5),CHECKCAST,element)&&a.get(k+6).getOpcode()==ASTORE
            &&v(a.get(t),ALOAD,s)&&call(a.get(t+1),INVOKEINTERFACE,ITER,"hasNext","()Z")
            &&jumps(a.get(t+2),IFNE,a.get(k+3)),"tail-checked iterator protocol");
        for(int i=k+2;i<t+3;i++)
            need(i==k+3||i==t|| !(a.get(i) instanceof VarInsnNode x)||x.var!=s,"iterator slot use");
        // No jump/table/exception entry may bypass initialization through the
        // middle of either protocol fragment.
        for(var i:a){
            if(i instanceof JumpInsnNode j)checkTarget(a,k,t,j.label);
            else if(i instanceof TableSwitchInsnNode x){checkTarget(a,k,t,x.dflt);for(var l:x.labels)checkTarget(a,k,t,l);}
            else if(i instanceof LookupSwitchInsnNode x){checkTarget(a,k,t,x.dflt);for(var l:x.labels)checkTarget(a,k,t,l);}
        }
        for(var h:m.tryCatchBlocks)checkTarget(a,k,t,h.handler);
        checkLiveUses(m,a,k,t,s);
        return new RandomAccessLoop(m,callsite,go,a.get(k+3),a.get(k+5),a.get(t),a.get(t+2),s);
    }
    // Follow branches, break exits and handlers until a dominating overwrite.
    // A textual scan stopping at the first ASTORE would miss bypassing edges.
    private static void checkLiveUses(MethodNode m,java.util.List<AbstractInsnNode> a,int k,int t,int s){
        var work=new java.util.ArrayDeque<Integer>();
        var seen=new java.util.BitSet(a.size());
        work.add(k+2);
        while(!work.isEmpty()){
            int i=work.removeFirst();
            need(i>=0 && i<a.size(),"invalid iterator live edge");
            if(seen.get(i))continue;
            seen.set(i);
            var n=a.get(i);int op=n.getOpcode();
            if(n instanceof VarInsnNode x&&x.var==s){
                if(op>=ISTORE&&op<=ASTORE)continue;
                need(i==k+3||i==t,"iterator slot live outside protocol");
            }
            need(!(n instanceof IincInsnNode x)||x.var!=s,"iterator slot increment");
            need(op!=JSR&&op!=RET,"legacy iterator subroutine");
            for(var l:FogOfWarRevealPatch.targets(n))work.add(a.indexOf(real(l)));
            for(var h:m.tryCatchBlocks){
                int pos=m.instructions.indexOf(n);
                if(pos>=m.instructions.indexOf(h.start)&&pos<m.instructions.indexOf(h.end))
                    work.add(a.indexOf(real(h.handler)));
            }
            if(op!=ATHROW&&op!=GOTO&&op!=TABLESWITCH&&op!=LOOKUPSWITCH&&(op<IRETURN||op>RETURN))
                work.add(i+1);
        }
    }
    private static void checkTarget(java.util.List<AbstractInsnNode> a,int k,int t,LabelNode label){
        int x=a.indexOf(real(label));
        need(!(x>=k+1&&x<=k+2)&&!(x>=k+4&&x<=k+5)&&!(x>=t+1&&x<=t+2),"branch into iterator protocol");
    }

    void apply(){
        var ins=method.instructions;
        int list=method.maxLocals++, index=method.maxLocals++, length=method.maxLocals++;
        var fallbackInit=new LabelNode(); var fallbackNext=new LabelNode(); var fallbackTest=new LabelNode();
        var toCast=new LabelNode(); var toTestBranch=new LabelNode();
        var test=((JumpInsnNode)entryGoto).label;
        ins.insertBefore(iterator,seq(new VarInsnNode(ASTORE,list),ld(list),new TypeInsnNode(INSTANCEOF,RA),
            new JumpInsnNode(IFEQ,fallbackInit),
            // CopyOnWriteArrayList defines snapshot iteration even for same-thread mutations.
            ld(list),new TypeInsnNode(INSTANCEOF,"java/util/concurrent/CopyOnWriteArrayList"),new JumpInsnNode(IFNE,fallbackInit),
            new InsnNode(ACONST_NULL),new VarInsnNode(ASTORE,iteratorSlot),
            new InsnNode(ICONST_0),new VarInsnNode(ISTORE,index),
            ld(list),iface(LIST,"size","()I"),new VarInsnNode(ISTORE,length),new JumpInsnNode(GOTO,test),
            fallbackInit,new InsnNode(ICONST_M1),new VarInsnNode(ISTORE,index),
            new InsnNode(ICONST_0),new VarInsnNode(ISTORE,length),ld(list)));
        ins.insertBefore(nextLoad,seq(new VarInsnNode(ILOAD,index),new JumpInsnNode(IFLT,fallbackNext),
            ld(list),new VarInsnNode(ILOAD,index),iface(LIST,"get","(I)Ljava/lang/Object;"),
            new IincInsnNode(index,1),new JumpInsnNode(GOTO,toCast),fallbackNext));
        ins.insertBefore(cast,toCast);
        var done=new LabelNode();
        ins.insert(testBranch,done);
        ins.insertBefore(testLoad,seq(new VarInsnNode(ILOAD,index),new JumpInsnNode(IFLT,fallbackTest),
            new VarInsnNode(ILOAD,index),new VarInsnNode(ILOAD,length),new JumpInsnNode(IF_ICMPGE,done),
            new InsnNode(ICONST_1),new JumpInsnNode(GOTO,toTestBranch),fallbackTest));
        ins.insertBefore(testBranch,toTestBranch);
    }
}
