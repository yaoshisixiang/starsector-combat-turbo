package io.combatturbo.agent;

import java.util.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;

public final class AttackAIFastpathPatch extends ShapePatch {
    static final String TARGET = "com/fs/starfarer/combat/ai/attack/AttackAIModule",
        SHIP = "com/fs/starfarer/combat/entities/Ship", SD = "L"+SHIP+";",
        DESC = "(I"+SD+")Lcom/fs/starfarer/combat/ai/attack/A;",
        WG = "com/fs/starfarer/combat/systems/WeaponGroup",
        V = "org/lwjgl/util/vector/Vector2f", VD = "L"+V+";",
        RV = "Lorg/lwjgl/util/vector/ReadableVector2f;",
        UT = "com/fs/starfarer/prototype/Utils", LIST = "java/util/List",
        SCRATCH = "io/combatturbo/agent/AttackVectorScratch", ARRAY = "[Ljava/lang/Object;";
    public AttackAIFastpathPatch(){super(TARGET,"attack-ai-fastpath","Reuse attack vector scratch and bypass weapon iterators");}
    record Plan(MethodNode m, MethodNode ctor, AbstractInsnNode ctorEnd, List<AbstractInsnNode> a,
                int start, int finish, int first, int second, int third, int copySlot,
                List<FieldInsnNode> ownReads, RandomAccessLoop loop) {}
    static boolean invoke(AbstractInsnNode i,int op,String owner,String name,String desc){
        return i instanceof MethodInsnNode c && c.getOpcode()==op&&c.owner.equals(owner)
            && (name==null||c.name.equals(name))&&c.desc.equals(desc);
    }
    static boolean isLocal(AbstractInsnNode i,int s){return i instanceof VarInsnNode v&&v.var==s;}
    static Plan scan(ClassNode n){
        var m=attackMethod(n);
        need(m.access==ACC_PRIVATE&&m.tryCatchBlocks.isEmpty(),"private attack shape");
        var a=ops(m);
        int group=one(a,i->invoke(i,INVOKEVIRTUAL,SHIP,"getWeaponGroup","(I)L"+WG+";"),"group getter");
        need(v(a.get(group-3),ALOAD,0)&&a.get(group-2) instanceof FieldInsnNode o&&f(o,GETFIELD,TARGET,null,SD)
            &&v(a.get(group-1),ILOAD,1),"own ship origin");
        String own=((FieldInsnNode)a.get(group-2)).name;
        int g=slot(a.get(group+1),ASTORE);
        var ctors=n.methods.stream().filter(x->x.name.equals("<init>")).toList();
        need(ctors.size()==1,"one constructor");
        var ctor=ctors.get(0); var ca=ops(ctor);
        int ctorExit=one(ca,i->i.getOpcode()==RETURN,"constructor exit");
        need(ctorExit==ca.size()-1&&count(ca,i->f(i,PUTFIELD,TARGET,own,SD))==1,"constructor ownership");
        need(n.fields.stream().filter(x->x.name.equals(own)&&x.desc.equals(SD)
            &&(x.access&(ACC_STATIC|ACC_VOLATILE))==0&&(x.access&ACC_PRIVATE)!=0).count()==1,"private own field");
        for(var mm:n.methods)if(mm!=ctor)need(count(ops(mm),i->f(i,PUTFIELD,TARGET,own,SD))==0,"mutable own field");
        var allocations=new ArrayList<Integer>();
        for(int i=0;i<a.size();i++)if(type(a.get(i),NEW,V))allocations.add(i);
        // The method has unrelated allocations later. Match the closed, nonescaping vector region.
        int start=-1,first=-1,second=-1,third=-1,finish=-1,copySlot=-1;
        for(int i:allocations){
            if(i<5||i+41>=a.size()||!getterPair(a,i-5,own,"getLocation")
                ||!defaultNew(a,i)||!sub(a.get(i+3)))continue;
            int x=slot(a.get(i+4),ASTORE), j=i+13, k=j+5;
            need(v(a.get(i+5),ALOAD,x)&&normalise(a.get(i+6))&&a.get(i+7).getOpcode()==POP
                &&getterPair(a,i+8,own,"getVelocity")&&defaultNew(a,j)&&sub(a.get(j+3)),"location/velocity sequence");
            int y=slot(a.get(j+4),ASTORE);
            need(type(a.get(k),NEW,V)&&a.get(k+1).getOpcode()==DUP&&v(a.get(k+2),ALOAD,y)
                &&invoke(a.get(k+3),INVOKESPECIAL,V,"<init>","("+RV+")V")&&normalise(a.get(k+4))&&((MethodInsnNode)a.get(i+6)).name.equals(((MethodInsnNode)a.get(k+4)).name),"normalization copy");
            int z=slot(a.get(k+5),ASTORE);
            need(x!=y&&x!=z&&y!=z&&x>g&&y>g&&z>g&&
                v(a.get(k+6),ALOAD,x)&&v(a.get(k+7),ALOAD,z)
                &&invoke(a.get(k+8),INVOKESTATIC,V,"dot","("+VD+VD+")F"),"vector dot");
            int dot=slot(a.get(k+9),FSTORE), speed=slot(a.get(k+13),FSTORE);
            need(v(a.get(k+10),ALOAD,2)&&invoke(a.get(k+11),INVOKEVIRTUAL,SHIP,"getVelocity","()"+VD)
                &&invoke(a.get(k+12),INVOKEVIRTUAL,V,"length","()F")
                &&a.get(k+14).getOpcode()==FCONST_1&&v(a.get(k+15),FLOAD,dot)
                &&invoke(a.get(k+16),INVOKESTATIC,"java/lang/Math","abs","(F)F")&&a.get(k+17).getOpcode()==FSUB
                &&v(a.get(k+18),FLOAD,speed)&&a.get(k+19).getOpcode()==FMUL
                &&a.get(k+20).getOpcode()==FSTORE&&v(a.get(k+21),ALOAD,x)
                &&invoke(a.get(k+22),INVOKESTATIC,UT,null,"("+VD+")F")&&a.get(k+23).getOpcode()==FSTORE,"vector scalar tail");
            for(int p=0;p<a.size();p++){
                var ins=a.get(p);
                if(ins.getOpcode()==ALOAD && (isLocal(ins,x)||isLocal(ins,y)||isLocal(ins,z)))
                    need(p==i+5||p==k+2||p==k+6||p==k+7||p==k+21,"scratch escape");
                if(ins instanceof JumpInsnNode b) need(!inside(a,b.label,i-5,k+23),"branch entering vector region");
                if(ins instanceof TableSwitchInsnNode s){need(!inside(a,s.dflt,i-5,k+23),"switch default entering vector region");for(var l:s.labels)need(!inside(a,l,i-5,k+23),"switch entering vector region");}
                if(ins instanceof LookupSwitchInsnNode s){need(!inside(a,s.dflt,i-5,k+23),"switch default entering vector region");for(var l:s.labels)need(!inside(a,l,i-5,k+23),"switch entering vector region");}
            }
            need(start<0,"multiple vector sequences"); start=i-5;first=i;second=j;third=k;finish=k+23;copySlot=y;
        }
        need(start>=0,"vector scratch sequence");
        RandomAccessLoop eligible=null;
        String weapon=AiThreatEvalFastloopPatch.weapon();
        String eligibility=VersionProfile.current().isRc10()?"super":"o00000";
        // Match the loop protocol and its element dataflow from getWeapons to
        // the eligibility predicate. Unrelated loops (including RC10 additions) stay intact.
        for(int i=group+1;i+1<a.size();i++)if(v(a.get(i-1),ALOAD,g)
            &&invoke(a.get(i),INVOKEVIRTUAL,WG,"getWeapons","()Ljava/util/List;")
            &&invoke(a.get(i+1),INVOKEINTERFACE,LIST,"iterator","()Ljava/util/Iterator;")){
            RandomAccessLoop loop;
            try{loop=RandomAccessLoop.inspect(m,a.get(i+1),weapon);}catch(Drift e){continue;}
            var store=real(loop.cast.getNext());
            int element=slot(store,ASTORE);
            var receiver=real(store.getNext());
            var arg=real(receiver.getNext());
            var predicate=real(arg.getNext());
            var guard=real(predicate.getNext());
            var reject=real(guard.getNext());
            var exit=real(reject.getNext());
            var accept=real(exit.getNext());
            if(v(receiver,ALOAD,0)&&v(arg,ALOAD,element)
                &&invoke(predicate,INVOKEVIRTUAL,TARGET,eligibility,"(L"+weapon+";)Z")
                &&jumps(guard,IFNE,accept)&&reject.getOpcode()==ACONST_NULL&&exit.getOpcode()==ARETURN
                &&v(accept,ALOAD,element)){
                need(eligible==null&&i>finish,"ambiguous or premature eligible-weapon loop");eligible=loop;
            }
        }
        need(eligible!=null,"eligible-weapon loop anchor");
        var reads=new ArrayList<FieldInsnNode>();
        for(int i=0;i<a.size();i++)if(f(a.get(i),GETFIELD,TARGET,own,SD)){
            need(i>0&&v(a.get(i-1),ALOAD,0),"own receiver");
            reads.add((FieldInsnNode)a.get(i));
        }
        need(a.get(0)==a.get(group-3),"own cache dominates");
        return new Plan(m,ctor,ca.get(ctorExit),a,start,finish,first,second,third,copySlot,reads,eligible);
    }
    static boolean inside(List<AbstractInsnNode> a,LabelNode l,int from,int through){
        int k=a.indexOf(real(l));return k>=from&&k<=through;
    }
    static boolean getterPair(List<AbstractInsnNode> a,int i,String own,String getter){
        return v(a.get(i),ALOAD,2)&&invoke(a.get(i+1),INVOKEVIRTUAL,SHIP,getter,"()"+VD)
            &&v(a.get(i+2),ALOAD,0)&&f(a.get(i+3),GETFIELD,TARGET,own,SD)
            &&invoke(a.get(i+4),INVOKEVIRTUAL,SHIP,getter,"()"+VD);
    }
    static boolean defaultNew(List<AbstractInsnNode>a,int i){
        return type(a.get(i),NEW,V)&&a.get(i+1).getOpcode()==DUP
            &&invoke(a.get(i+2),INVOKESPECIAL,V,"<init>","()V");
    }
    static boolean sub(AbstractInsnNode i){return invoke(i,INVOKESTATIC,V,"sub","("+VD+VD+VD+")"+VD);}
    @Override public MatchPlan inspectDependencies(ClassLoader loader,ClassNode probe,MatchPlan plan){
        try {
            need(loader!=null && Class.forName(SCRATCH.replace('/','.'),false,loader)==AttackVectorScratch.class,
                "attack scratch helper not visible to game loader");
            var p=scan(probe);
            var norm=(MethodInsnNode)p.a.get(p.first+6);
            var angle=(MethodInsnNode)p.a.get(p.finish-1);
            try(var input=loader==null?ClassLoader.getSystemResourceAsStream(UT+".class"):loader.getResourceAsStream(UT+".class")){
                need(input!=null,"missing Utils class resource");
                var u=BytecodeChecks.read(input.readAllBytes());
                need(u.name.equals(UT),"Utils resource owner");
                var nm=method(u,norm.name,norm.desc);var na=ops(nm);
                need((nm.access&(ACC_PUBLIC|ACC_STATIC))==(ACC_PUBLIC|ACC_STATIC)
                    &&na.size()==11&&nm.tryCatchBlocks.isEmpty()
                    &&v(na.get(0),ALOAD,0)&&invoke(na.get(1),INVOKEVIRTUAL,V,"lengthSquared","()F")
                    &&na.get(2) instanceof LdcInsnNode c&&Float.valueOf(Float.MIN_VALUE).equals(c.cst)
                    &&na.get(3).getOpcode()==FCMPL&&jumps(na.get(4),IFLE,na.get(9))
                    &&v(na.get(5),ALOAD,0)&&invoke(na.get(6),INVOKEVIRTUAL,V,"normalise","()Lorg/lwjgl/util/vector/Vector;")
                    &&type(na.get(7),CHECKCAST,V)&&na.get(8).getOpcode()==ARETURN
                    &&v(na.get(9),ALOAD,0)&&na.get(10).getOpcode()==ARETURN,"Utils normalization retains or substitutes vector");
                var am=method(u,angle.name,angle.desc);var aa=ops(am);
                need((am.access&(ACC_PUBLIC|ACC_STATIC))==(ACC_PUBLIC|ACC_STATIC)
                    &&aa.size()==8&&am.tryCatchBlocks.isEmpty()
                    &&v(aa.get(0),ALOAD,0)&&f(aa.get(1),GETFIELD,V,"y","F")
                    &&v(aa.get(2),ALOAD,0)&&f(aa.get(3),GETFIELD,V,"x","F")
                    &&invoke(aa.get(4),INVOKESTATIC,UT,null,"(FF)F")&&f(aa.get(5),GETSTATIC,UT,null,"F")
                    &&aa.get(6).getOpcode()==FMUL&&aa.get(7).getOpcode()==FRETURN,"Utils angle no longer consumes only scalars");
            }
            return plan;
        }catch(RuntimeException|java.io.IOException|ClassNotFoundException e){
            return MatchPlan.miss(id+": "+e.getMessage());
        }
    }

    static MethodNode attackMethod(ClassNode n){
        var methods=n.methods.stream().filter(m->m.access==ACC_PRIVATE&&m.desc.equals(DESC)).toList();
        need(methods.size()==1,"unique private attack descriptor");
        return methods.get(0);
    }
    static boolean normalise(AbstractInsnNode i){return invoke(i,INVOKESTATIC,UT,null,"("+VD+")"+VD);}
    static MethodInsnNode mi(int op,String o,String n,String d){return new MethodInsnNode(op,o,n,d,false);}
    @Override void check(ClassNode n,boolean edited){
        if(!edited){scan(n);return;}
        var m=attackMethod(n);var a=ops(m);
        need(m.tryCatchBlocks.size()==1&&m.tryCatchBlocks.get(0).type==null
            &&count(a,i->invoke(i,INVOKESTATIC,SCRATCH,"acquire","(Ljava/lang/Class;)"+ARRAY))==1
            &&count(a,i->invoke(i,INVOKESTATIC,SCRATCH,"release","("+ARRAY+")V"))==2
            &&count(a,i->i.getOpcode()==AASTORE)==3,"scratch acquisition and cleanup");
        need(count(a,i->type(i,INSTANCEOF,"java/util/RandomAccess"))==1
            &&count(a,i->invoke(i,INVOKEINTERFACE,LIST,"get","(I)Ljava/lang/Object;"))>=1,"indexed loop");
    }
    @Override public boolean postVerify(ClassNode before,ClassNode after){
        return postVerify(after)&&before.fields.size()==after.fields.size()&&before.methods.size()==after.methods.size();
    }
    @Override public void apply(ClassNode n,MatchPlan match){
        var p=scan(n);var m=p.m;var a=p.a;var ins=m.instructions;
        p.loop.apply();
        int ownSlot=m.maxLocals++, scratch=m.maxLocals++, thrown=m.maxLocals++;
        var firstInsn=a.get(0);
        var start=a.get(p.start);
        var firstAlloc=a.get(p.first);var secondAlloc=a.get(p.second);var thirdAlloc=a.get(p.third);
        var regionEnd=new LabelNode();var regionStart=new LabelNode();var handler=new LabelNode();var done=new LabelNode();
        var ownField=p.ownReads.get(0);
        ins.insertBefore(firstInsn,seq(ld(0),fld(GETFIELD,TARGET,ownField.name,SD),new VarInsnNode(ASTORE,ownSlot)));
        for(var f:p.ownReads){var load=f.getPrevious();while(load.getOpcode()<0)load=load.getPrevious();ins.set(load,ld(ownSlot));ins.remove(f);}
        ins.insertBefore(start,seq(new LdcInsnNode(org.objectweb.asm.Type.getObjectType(V)),
            mi(INVOKESTATIC,SCRATCH,"acquire","(Ljava/lang/Class;)"+ARRAY),
            new VarInsnNode(ASTORE,scratch),regionStart));
        injectVector(ins,firstAlloc,a.get(p.first+2),0,scratch,-1);
        injectVector(ins,secondAlloc,a.get(p.second+2),1,scratch,-1);
        injectVector(ins,thirdAlloc,a.get(p.third+3),2,scratch,p.copySlot);
        ins.insert(a.get(p.finish),seq(regionEnd,ld(scratch),mi(INVOKESTATIC,SCRATCH,"release","("+ARRAY+")V"),new JumpInsnNode(GOTO,done),
            handler,new VarInsnNode(ASTORE,thrown),ld(scratch),mi(INVOKESTATIC,SCRATCH,"release","("+ARRAY+")V"),
            ld(thrown),new InsnNode(ATHROW),done));
        m.tryCatchBlocks.add(new TryCatchBlockNode(regionStart,regionEnd,handler,null));
    }
    static void injectVector(InsnList ins,AbstractInsnNode original,AbstractInsnNode ctor,int field,int scratch,int copy){
        var allocated=new LabelNode();var use=new LabelNode();var ready=new LabelNode();
        var s=seq(ld(scratch),new JumpInsnNode(IFNULL,allocated),
            ld(scratch),new InsnNode(ICONST_0+field),new InsnNode(AALOAD),new TypeInsnNode(CHECKCAST,V),
            new InsnNode(DUP),new JumpInsnNode(IFNONNULL,use),new InsnNode(POP),
            ld(scratch),new InsnNode(ICONST_0+field),new TypeInsnNode(NEW,V),new InsnNode(DUP),
            mi(INVOKESPECIAL,V,"<init>","()V"),new InsnNode(DUP_X2),new InsnNode(AASTORE),use);
        if(copy>=0)s.add(seq(ld(copy),mi(INVOKEVIRTUAL,V,"set","("+RV+")"+VD)));
        s.add(new JumpInsnNode(GOTO,ready));s.add(allocated);
        ins.insertBefore(original,s);ins.insert(ctor,ready);
    }
}




