package io.combatturbo.agent;

import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;

public final class AiIncomingThreatNoCopyPatch extends ShapePatch {
    static final String OWNER="com/fs/starfarer/combat/ai/ooOO",
        OWNER10="com/fs/starfarer/combat/ai/Object",
        SHIP="com/fs/starfarer/combat/entities/Ship",
        GROUP="com/fs/starfarer/combat/systems/WeaponGroup",
        LIST="java/util/List", ARRAY="java/util/ArrayList",
        LIST_GET="()Ljava/util/List;", COLL_CTOR="(Ljava/util/Collection;)V";

    public AiIncomingThreatNoCopyPatch(){super(OWNER,OWNER10,"ai-incoming-threat-nocopy","Defer incoming threat group snapshots and optimize group/weapon traversal");}
    void check(ClassNode n, boolean patched){visit(n,patched,false);}
    public void apply(ClassNode n, MatchPlan p){visit(n,false,true);}

    static MethodNode target(ClassNode n){
        var matches=n.methods.stream().filter(m->{
            var args=Type.getArgumentTypes(m.desc);
            return (m.access&ACC_STATIC)==0 && Type.getReturnType(m.desc).equals(Type.VOID_TYPE)
                && args.length==4 && args[0].equals(Type.FLOAT_TYPE)&&args[1].equals(Type.FLOAT_TYPE)
                && args[2].equals(Type.FLOAT_TYPE)&&args[3].getSort()==Type.OBJECT
                && args[3].getInternalName().startsWith(n.name+"$")
                && count(ops(m),i->call(i,INVOKEVIRTUAL,SHIP,"getGroups",LIST_GET))==1;
        }).toList();
        need(matches.size()==1,"unique incoming threat method descriptor and getGroups anchor");
        return matches.get(0);
    }

    private static String objectGetterOwner(AbstractInsnNode i,String owner,String getter){
        need(i instanceof MethodInsnNode x&&x.getOpcode()==INVOKEVIRTUAL&&x.owner.equals(owner)
            &&x.name.equals(getter)&&Type.getArgumentTypes(x.desc).length==0
            &&Type.getReturnType(x.desc).getSort()==Type.OBJECT,"object getter "+getter);
        return Type.getReturnType(((MethodInsnNode)i).desc).getInternalName();
    }

    private void visit(ClassNode n,boolean patched,boolean edit){
        var m=target(n);
        var a=ops(m);
        need(m.tryCatchBlocks.isEmpty(),"incoming threat handlers");
        int g=one(a,i->call(i,INVOKEVIRTUAL,SHIP,"getGroups",LIST_GET),"getGroups");
        int w=one(a,i->call(i,INVOKEVIRTUAL,GROUP,"getWeapons",LIST_GET),"group weapons");
        int s=one(a,i->i instanceof MethodInsnNode x&&x.getOpcode()==INVOKEVIRTUAL&&x.name.equals("getThreatAmount")&&x.desc.equals("()F"),"getThreatAmount");
        if(patched){
            need(count(a,i->type(i,INSTANCEOF,RandomAccessLoop.RA))==2
                &&count(a,i->call(i,INVOKEINTERFACE,LIST,"get","(I)Ljava/lang/Object;"))==2
                &&count(a,i->call(i,INVOKESPECIAL,ARRAY,"<init>",COLL_CTOR))==2,"snapshot and indexed arms");
            return;
        }
        int k=g-6;
        int ship=slot(a.get(g-1),ALOAD), groups=slot(a.get(k+3),ASTORE);
        need(type(a.get(k),NEW,ARRAY)&&a.get(k+1).getOpcode()==DUP
            &&call(a.get(k+2),INVOKESPECIAL,ARRAY,"<init>","()V")&&v(a.get(k+4),ALOAD,groups)
            &&call(a.get(g+1),INVOKEINTERFACE,LIST,"addAll","(Ljava/util/Collection;)Z")
            &&a.get(g+2).getOpcode()==POP,"original group snapshot");
        String system=objectGetterOwner(a.get(g+4),SHIP,"getSystem");
        String spec=objectGetterOwner(a.get(g+10),system,"getSpec");
        need(s==g+11&&call(a.get(s),INVOKEVIRTUAL,spec,"getThreatAmount","()F")&&v(a.get(g+3),ALOAD,ship)
            &&call(a.get(g+4),INVOKEVIRTUAL,SHIP,"getSystem","()L"+system+";")
            &&v(a.get(g+6),ALOAD,ship)&&call(a.get(g+7),INVOKEVIRTUAL,SHIP,"getSystem","()L"+system+";")
            &&v(a.get(g+9),ALOAD,slot(a.get(g+8),ASTORE))
            &&call(a.get(g+10),INVOKEVIRTUAL,system,"getSpec","()L"+spec+";")
            &&a.get(s+1).getOpcode()==FCONST_0&&a.get(s+2).getOpcode()==FCMPL
            &&a.get(g+5) instanceof JumpInsnNode,"system filter");
        int end=a.indexOf(real(((JumpInsnNode)a.get(g+5)).label));
        need(end>s+3&&w>end&&v(a.get(end),ALOAD,groups)
            &&jumps(a.get(g+5),IFNULL,a.get(end))&&jumps(a.get(s+3),IFLE,a.get(end)),"system skip join");
        int active=-1;
        for(int i=s+4;i<end;i++)if(jumps(a.get(i),IFEQ,a.get(end))){need(active<0,"unique system activation");active=i+1;}
        need(active>s+4&&a.get(active+1) instanceof TypeInsnNode&&a.get(active+1).getOpcode()==INSTANCEOF
            &&v(a.get(active),ALOAD,slot(a.get(g+8),ASTORE))&&a.get(active+2) instanceof JumpInsnNode
            &&a.get(active+2).getOpcode()==IFEQ&&v(a.get(active+3),ALOAD,slot(a.get(g+8),ASTORE))
            &&type(a.get(active+4),CHECKCAST,((TypeInsnNode)a.get(active+1)).desc),"system active arm");
        int adds=0;
        for(int i=g+3;i<end;i++){
            if(a.get(i) instanceof VarInsnNode v&&v.var==groups){
                need(i>active&&v.getOpcode()==ALOAD&&a.get(i+1).getOpcode()==ALOAD
                    &&call(a.get(i+2),INVOKEINTERFACE,LIST,"add","(Ljava/lang/Object;)Z")
                    &&a.get(i+3).getOpcode()==POP,"only synthetic groups appended");
                adds++;
            }
        }
        need(adds==2,"two synthetic append arms");
        var outer=RandomAccessLoop.inspect(m,a.get(end+1),GROUP);
        // Derive the obfuscated weapon interface from the synthetic append
        // signature, then require the same type in the original loop CHECKCAST.
        final int start=active;
        int app=one(a,i->i instanceof MethodInsnNode x&&x.getOpcode()==INVOKEVIRTUAL
            &&x.owner.equals(GROUP)&&x.name.equals("addWeapon")&&Type.getArgumentTypes(x.desc).length==1
            &&Type.getArgumentTypes(x.desc)[0].getSort()==Type.OBJECT
            &&Type.getReturnType(x.desc).equals(Type.VOID_TYPE)&&a.indexOf(x)>start&&a.indexOf(x)<end
            &&a.get(a.indexOf(x)-1) instanceof MethodInsnNode y&&y.getOpcode()==INVOKESPECIAL&&y.name.equals("<init>"),"synthetic weapon type");
        var inner=RandomAccessLoop.inspect(m,a.get(w+1),Type.getArgumentTypes(((MethodInsnNode)a.get(app)).desc)[0].getInternalName());
        if(edit){
            int original=m.maxLocals++, useLive=m.maxLocals++;
            var fallback=new LabelNode(); var groupReady=new LabelNode(); var copyReady=new LabelNode();
            var ins=m.instructions;
            ins.insertBefore(a.get(k),seq(ld(ship),copyCall((MethodInsnNode)a.get(g)),new VarInsnNode(ASTORE,original),
                ld(original),new JumpInsnNode(IFNULL,fallback),
                ld(original),new MethodInsnNode(INVOKEVIRTUAL,"java/lang/Object","getClass","()Ljava/lang/Class;",false),
                new LdcInsnNode(Type.getObjectType(ARRAY)),new JumpInsnNode(IF_ACMPNE,fallback),
                new InsnNode(ICONST_1),new VarInsnNode(ISTORE,useLive),ld(original),new JumpInsnNode(GOTO,groupReady),
                fallback,new InsnNode(ICONST_0),new VarInsnNode(ISTORE,useLive),new TypeInsnNode(NEW,ARRAY),
                new InsnNode(DUP),ld(original),new MethodInsnNode(INVOKESPECIAL,ARRAY,"<init>",COLL_CTOR,false),
                groupReady,new VarInsnNode(ASTORE,groups)));
            for(int i=k;i<=g+2;i++)ins.remove(a.get(i));
            // Reuse the fallback list without a second copy. Snapshot normal groups
            // before either original synthetic-group arm modifies the working list.
            ins.insertBefore(a.get(active),seq(new VarInsnNode(ILOAD,useLive),new JumpInsnNode(IFEQ,copyReady),
                new TypeInsnNode(NEW,ARRAY),new InsnNode(DUP),ld(groups),
                new MethodInsnNode(INVOKESPECIAL,ARRAY,"<init>",COLL_CTOR,false),new VarInsnNode(ASTORE,groups),copyReady));
            outer.apply();
            inner.apply();
        }
    }
    private static MethodInsnNode copyCall(MethodInsnNode x){return new MethodInsnNode(x.getOpcode(),x.owner,x.name,x.desc,x.itf);}
}


