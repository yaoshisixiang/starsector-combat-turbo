package io.combatturbo.agent;

import java.util.*;

import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;

/** Fast weapon traversal; the weapon evaluation itself is deliberately not reordered. */
public final class AiThreatEvalFastloopPatch extends ShapePatch {
    static String weapon(){return VersionProfile.current().isRc10()?"com/fs/starfarer/combat/systems/Q":WEAPON;}
    static final String TARGET="com/fs/starfarer/combat/ai/D",
        SHIP="com/fs/starfarer/combat/entities/Ship", SD="L"+SHIP+";",
        DESC="("+SD+"L"+TARGET+"$Oo;)V", GROUP="com/fs/starfarer/combat/systems/WeaponGroup",
        WEAPON="com/fs/starfarer/combat/systems/o00O", LIST="java/util/List",
        VEC="org/lwjgl/util/vector/Vector2f", VD="L"+VEC+";", UTILS="com/fs/starfarer/prototype/Utils";

    public AiThreatEvalFastloopPatch(){super(TARGET,"ai-threat-eval-fastloop","Index the random-access weapon list in threat evaluation");}

    record Sites(MethodNode method, AbstractInsnNode iterator, List<FieldInsnNode> reads, AbstractInsnNode vectorStart, AbstractInsnNode vectorEnd){}
    static MethodNode target(ClassNode n){
        var candidates=n.methods.stream().filter(x->x.desc.equals(DESC)&&
            (x.access&(ACC_PRIVATE|ACC_STATIC|ACC_ABSTRACT|ACC_NATIVE))==ACC_PRIVATE).filter(x->{var code=ops(x);return !code.isEmpty()&&code.get(0) instanceof LdcInsnNode l&&"Computing ship threat".equals(l.cst);}).toList();
        need(candidates.size()==1,"unique private threat evaluator");
        return candidates.get(0);
    }
    private Sites sites(ClassNode n,boolean patched){
        var m=target(n);
        var a=ops(m);
        need(v(a.get(2),ALOAD,0)&&f(a.get(3),GETFIELD,TARGET,null,SD),"owner ship in method prologue");
        String own=((FieldInsnNode)a.get(3)).name;
        need(n.fields.stream().filter(x->x.name.equals(own)&&x.desc.equals(SD)
            &&(x.access&(ACC_PRIVATE|ACC_STATIC|ACC_VOLATILE))==ACC_PRIVATE).count()==1,"private owner ship field");
                int writes=0;
        for(var other:n.methods)for(var i:other.instructions)if(f(i,PUTFIELD,TARGET,own,SD)){
            need(other.name.equals("<init>"),"owner ship reassignment outside constructor");
            writes++;
        }
        need(writes==1,"unique owner ship constructor write");
        int source=one(a,i->call(i,INVOKEVIRTUAL,GROUP,"getWeapons","()Ljava/util/List;"),"weapon list source");
        var it=a.get(source+1);
        List<FieldInsnNode> reads=new ArrayList<>();
        for(int j=0;j<a.size();j++)if(f(a.get(j),GETFIELD,TARGET,own,SD)){
            need(j>0&&v(a.get(j-1),ALOAD,0),"owner ship receiver");
            reads.add((FieldInsnNode)a.get(j));
        }
        need(reads.size()==(patched?1:32),"owner ship read count");
        var r=reads.get(0);
        int k=a.indexOf(r);
        if(patched){
            need(a.get(k+1).getOpcode()==DUP&&a.get(k+2).getOpcode()==ASTORE,"owner ship cache store");
            int local=slot(a.get(k+2),ASTORE);
            need(count(a,i->v(i,ALOAD,local))==31&&count(a,i->v(i,ASTORE,local))==1,"owner ship cache use count");
            need(count(a,i->type(i,INSTANCEOF,"java/util/RandomAccess"))==1&&
                count(a,i->call(i,INVOKEINTERFACE,LIST,"get","(I)Ljava/lang/Object;"))==1&&
                count(a,i->call(i,INVOKEINTERFACE,LIST,"iterator","()Ljava/util/Iterator;"))==1,"indexed and iterator paths");
        }else{
            need(call(it,INVOKEINTERFACE,LIST,"iterator","()Ljava/util/Iterator;"),"weapon iterator source");
            need(call(a.get(k+1),INVOKEVIRTUAL,SHIP,"getLocation","()L"+VEC+";"),"first owner ship use");
            // No control-flow entry between method entry and the initialization of the cached ship.
            for(int j=0;j<=k;j++)need(!(a.get(j) instanceof JumpInsnNode),"owner cache initialization prologue");
            for(var i:m.instructions){
                if(i instanceof JumpInsnNode b)after(a,k,b.label);
                if(i instanceof TableSwitchInsnNode t){after(a,k,t.dflt);for(var l:t.labels)after(a,k,l);}
                if(i instanceof LookupSwitchInsnNode t){after(a,k,t.dflt);for(var l:t.labels)after(a,k,l);}
            }
            for(var h:m.tryCatchBlocks)need(a.indexOf(real(h.handler))>k,"handler into owner cache initialization");
            RandomAccessLoop.inspect(m,it,weapon());
        }
        int v=one(a,i->type(i,NEW,VEC),"dead vector allocation");
        need(a.get(v+1).getOpcode()==DUP&&call(a.get(v+2),INVOKESPECIAL,VEC,"<init>","()V")
            &&call(a.get(v+3),INVOKESTATIC,VEC,"sub","("+VD+VD+VD+")"+VD),"dead vector producer");
        int vec=slot(a.get(v+4),ASTORE);
        need(v(a.get(v+5),ALOAD,vec)&&normalizer(a.get(v+6))
            &&a.get(v+7).getOpcode()==POP,"dead normalization");
        need(count(a,i->i instanceof VarInsnNode x&&x.var==vec)==2,"dead vector has no other uses");
        if(patched){
            int rhs=slot(a.get(v-8),ASTORE),lhs=slot(a.get(v-7),ASTORE);
            need(v(a.get(v-6),ALOAD,lhs)&&jumps(a.get(v-5),IFNULL,a.get(v-2))&&
                v(a.get(v-4),ALOAD,rhs)&&jumps(a.get(v-3),IFNONNULL,a.get(v+8))&&
                v(a.get(v-2),ALOAD,lhs)&&v(a.get(v-1),ALOAD,rhs)&&f(a.get(v+8),GETSTATIC,UTILS,null,"F")&&a.get(v+9).getOpcode()==POP,"dead vector null guard and link initialization");
        }else{
            need(v(a.get(v-2),ALOAD,1)&&call(a.get(v-1),INVOKEVIRTUAL,SHIP,"getLocation","()"+VD)
                &&call(a.get(v-3),INVOKEVIRTUAL,SHIP,"getLocation","()"+VD),"dead vector inputs");
            for(var ins:a){
                if(ins instanceof JumpInsnNode b)outside(a,v,b.label);
                if(ins instanceof TableSwitchInsnNode t){outside(a,v,t.dflt);for(var l:t.labels)outside(a,v,l);}
                if(ins instanceof LookupSwitchInsnNode t){outside(a,v,t.dflt);for(var l:t.labels)outside(a,v,l);}
            }
            for(var h:m.tryCatchBlocks)outside(a,v,h.handler);
        }
        return new Sites(m,it,reads,a.get(v),a.get(v+7));
    }
    private static boolean normalizer(AbstractInsnNode i){
        return i instanceof MethodInsnNode mi&&mi.getOpcode()==INVOKESTATIC&&!mi.itf&&mi.owner.equals(UTILS)
            &&mi.desc.equals("("+VD+")"+VD);
    }

    @Override public MatchPlan inspectDependencies(ClassLoader loader,ClassNode input,MatchPlan plan){
        try{
            need(loader!=null,"missing loader for threat helper resources");
            var p=sites(input,false);
            var a=ops(p.method);
            var normal=(MethodInsnNode)a.get(a.indexOf(p.vectorEnd)-1);
            var u=dependency(loader,UTILS);
            need((method(u,normal.name,normal.desc).access&(ACC_PUBLIC|ACC_STATIC))==(ACC_PUBLIC|ACC_STATIC),
                "normalization callable static helper");
            var body=shape(u,normal.name,normal.desc,ALOAD,INVOKEVIRTUAL,LDC,FCMPL,IFLE,ALOAD,
                INVOKEVIRTUAL,CHECKCAST,ARETURN,ALOAD,ARETURN);
            need(v(body.get(0),ALOAD,0)&&v(body.get(5),ALOAD,0)&&v(body.get(9),ALOAD,0)&&
                jumps(body.get(4),IFLE,body.get(9))&&body.get(2) instanceof LdcInsnNode x&&Objects.equals(x.cst,Float.MIN_VALUE)&&
                call(body.get(1),INVOKEVIRTUAL,VEC,"lengthSquared","()F")&&
                call(body.get(6),INVOKEVIRTUAL,VEC,"normalise","()Lorg/lwjgl/util/vector/Vector;")&&
                type(body.get(7),CHECKCAST,VEC),"audited normalization operands");
            checkVectorHelpers(loader);
            // Preserve Utils initialization even when the pure call is removed.
            var field=u.fields.stream().filter(x->x.desc.equals("F")&&x.name.indexOf('.')<0&&
                (x.access&(ACC_PUBLIC|ACC_STATIC|ACC_VOLATILE))==(ACC_PUBLIC|ACC_STATIC)).findFirst();
            need(field.isPresent(),"normalization class initialization anchor");
            return new MatchPlan(true,field.get().name,"F","Threat helper structures verified");
        }catch(Exception e){return MatchPlan.miss(id+": "+e.getMessage());}
    }

    static ClassNode dependency(ClassLoader loader,String owner)throws Exception{
        try(var in=loader.getResourceAsStream(owner+".class")){
            need(in!=null,"dependency missing: "+owner);
            var result=BytecodeChecks.read(in.readAllBytes());
            need(result.name.equals(owner),"dependency name: "+owner);
            return result;
        }
    }
    static List<AbstractInsnNode> shape(ClassNode n,String name,String desc,int... expected){
        var m=method(n,name,desc);
        var b=ops(m);
        need((m.access&(ACC_SYNCHRONIZED|ACC_NATIVE|ACC_ABSTRACT))==0&&m.tryCatchBlocks.isEmpty(),"pure helper flags/handlers: "+n.name+"."+name);
        need(Arrays.equals(b.stream().mapToInt(AbstractInsnNode::getOpcode).toArray(),expected),"pure helper opcode drift: "+n.name+"."+name);
        return b;
    }
    static void checkVectorHelpers(ClassLoader loader)throws Exception{
        String base="org/lwjgl/util/vector/Vector", bd="L"+base+";";
        var vec=dependency(loader,VEC);var parent=dependency(loader,base);
        need(vec.superName.equals(base)&&parent.superName.equals("java/lang/Object"),"vector hierarchy");
        need((method(vec,"sub","("+VD+VD+VD+")"+VD).access&(ACC_PUBLIC|ACC_STATIC))==(ACC_PUBLIC|ACC_STATIC),
            "vector subtraction callable static helper");
        need(vec.methods.stream().noneMatch(x->x.name.equals("finalize")&&x.desc.equals("()V"))&&
            parent.methods.stream().noneMatch(x->x.name.equals("finalize")&&x.desc.equals("()V")),"vector finalization");
        for(var name:List.of("x","y"))need(vec.fields.stream().filter(x->x.name.equals(name)&&x.desc.equals("F")&&
            (x.access&(ACC_PUBLIC|ACC_STATIC|ACC_VOLATILE))==ACC_PUBLIC).count()==1,"plain vector coordinates");
        var c=shape(vec,"<init>","()V",ALOAD,INVOKESPECIAL,RETURN);
        var d=shape(parent,"<init>","()V",ALOAD,INVOKESPECIAL,RETURN);
        need(v(c.get(0),ALOAD,0)&&call(c.get(1),INVOKESPECIAL,base,"<init>","()V")&&
            v(d.get(0),ALOAD,0)&&call(d.get(1),INVOKESPECIAL,"java/lang/Object","<init>","()V"),"vector construction");
        need(vec.methods.stream().noneMatch(x->x.name.equals("<clinit>"))&&parent.methods.stream().noneMatch(x->x.name.equals("<clinit>")),"vector initialization");
        var sub=shape(vec,"sub","("+VD+VD+VD+")"+VD,ALOAD,IFNONNULL,NEW,DUP,ALOAD,GETFIELD,ALOAD,GETFIELD,FSUB,
            ALOAD,GETFIELD,ALOAD,GETFIELD,FSUB,INVOKESPECIAL,ARETURN,ALOAD,ALOAD,GETFIELD,ALOAD,GETFIELD,FSUB,ALOAD,GETFIELD,ALOAD,GETFIELD,FSUB,INVOKEVIRTUAL,ALOAD,ARETURN);
        need(v(sub.get(0),ALOAD,2)&&jumps(sub.get(1),IFNONNULL,sub.get(16))&&v(sub.get(16),ALOAD,2)&&v(sub.get(28),ALOAD,2)&&
            call(sub.get(27),INVOKEVIRTUAL,VEC,"set","(FF)V"),"vector subtraction nonnull destination");
        for(int k=0;k<4;k++){
            int at=17+k*2+k/2;
            need(v(sub.get(at),ALOAD,k%2)&&f(sub.get(at+1),GETFIELD,VEC,k<2?"x":"y","F"),"vector subtraction input");
        }
        var set=shape(vec,"set","(FF)V",ALOAD,FLOAD,PUTFIELD,ALOAD,FLOAD,PUTFIELD,RETURN);
        need(v(set.get(0),ALOAD,0)&&v(set.get(1),FLOAD,1)&&f(set.get(2),PUTFIELD,VEC,"x","F")&&
            v(set.get(3),ALOAD,0)&&v(set.get(4),FLOAD,2)&&f(set.get(5),PUTFIELD,VEC,"y","F"),"vector destination stores");
        var len2=shape(vec,"lengthSquared","()F",ALOAD,GETFIELD,ALOAD,GETFIELD,FMUL,ALOAD,GETFIELD,ALOAD,GETFIELD,FMUL,FADD,FRETURN);
        for(int k=0;k<4;k++){
            int at=k*2+k/2;
            need(v(len2.get(at),ALOAD,0)&&f(len2.get(at+1),GETFIELD,VEC,k<2?"x":"y","F"),"vector squared length fields");
        }
        var len=shape(parent,"length","()F",ALOAD,INVOKEVIRTUAL,F2D,INVOKESTATIC,D2F,FRETURN);
        need(v(len.get(0),ALOAD,0)&&call(len.get(1),INVOKEVIRTUAL,base,"lengthSquared","()F")&&
            call(len.get(3),INVOKESTATIC,"java/lang/Math","sqrt","(D)D"),"vector length sqrt");
        need(vec.methods.stream().noneMatch(x->(x.name.equals("length")||x.name.equals("normalise"))&&
            (x.desc.equals("()F")||x.desc.equals("()"+bd))),"vector length/helper dispatch");
        var normal=shape(parent,"normalise","()"+bd,ALOAD,INVOKEVIRTUAL,FSTORE,FLOAD,FCONST_0,FCMPL,IFEQ,
            FCONST_1,FLOAD,FDIV,FSTORE,ALOAD,FLOAD,INVOKEVIRTUAL,ARETURN,NEW,DUP,LDC,INVOKESPECIAL,ATHROW);
        need(v(normal.get(0),ALOAD,0)&&call(normal.get(1),INVOKEVIRTUAL,base,"length","()F")&&
            v(normal.get(2),FSTORE,1)&&v(normal.get(3),FLOAD,1)&&jumps(normal.get(6),IFEQ,normal.get(15))&&
            v(normal.get(8),FLOAD,1)&&v(normal.get(10),FSTORE,2)&&v(normal.get(11),ALOAD,0)&&v(normal.get(12),FLOAD,2)&&
            call(normal.get(13),INVOKEVIRTUAL,base,"scale","(F)"+bd),"vector divide and scale");
        var scale=shape(vec,"scale","(F)"+bd,ALOAD,DUP,GETFIELD,FLOAD,FMUL,PUTFIELD,ALOAD,DUP,GETFIELD,FLOAD,FMUL,PUTFIELD,ALOAD,ARETURN);
        for(int k=0;k<2;k++){
            int at=k*6;String field=k==0?"x":"y";
            need(v(scale.get(at),ALOAD,0)&&f(scale.get(at+2),GETFIELD,VEC,field,"F")&&
                v(scale.get(at+3),FLOAD,1)&&f(scale.get(at+5),PUTFIELD,VEC,field,"F"),"vector scales fresh destination");
        }
        need(v(scale.get(12),ALOAD,0),"vector scale returns destination");
    }
    private static void after(List<AbstractInsnNode> a,int at,LabelNode l){
        need(a.indexOf(real(l))>at,"branch into owner cache initialization");
    }

    private static void outside(List<AbstractInsnNode> a,int at,LabelNode l){
        int k=a.indexOf(real(l));need(k<at||k>at+7,"branch into dead vector expression");
    }

    @Override void check(ClassNode n,boolean patched){sites(n,patched);}
    @Override public void apply(ClassNode n,MatchPlan plan){
        var p=sites(n,false);
        int local=p.method.maxLocals++;
        var ins=p.method.instructions;
        for(int j=1;j<p.reads.size();j++){
            var r=p.reads.get(j);
            // Start at the opcode rather than deleting any frame or line metadata before it.
            var prev=r.getPrevious();
            while(prev.getOpcode()<0)prev=prev.getPrevious();
            ins.set(prev,ld(local));
            ins.remove(r);
        }
        ins.insert(p.reads.get(0),seq(new InsnNode(DUP),new VarInsnNode(ASTORE,local)));
        RandomAccessLoop.inspect(p.method,p.iterator,weapon()).apply();
        // On RC8 both helpers only write the fresh, non-escaping temporary.
        // Positive lengthSquared is at least Float.MIN_VALUE, so sqrt cannot
        // produce zero; zero and NaN skip normalization. Preserve calls to both
        // getLocation methods and the original null/error path.
        int left=p.method.maxLocals++, right=p.method.maxLocals++;
        var fallback=new LabelNode(); var done=new LabelNode();
        ins.insertBefore(p.vectorStart,seq(new VarInsnNode(ASTORE,right),new VarInsnNode(ASTORE,left),
            ld(left),new JumpInsnNode(IFNULL,fallback),ld(right),new JumpInsnNode(IFNONNULL,done),
            fallback,ld(left),ld(right)));
        ins.insert(p.vectorEnd,seq(done,fld(GETSTATIC,UTILS,plan.method(),plan.desc()),new InsnNode(POP)));
    }
}




