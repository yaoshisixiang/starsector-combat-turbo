package io.combatturbo.agent.ai;
import io.combatturbo.agent.*;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import static io.combatturbo.agent.ai.DynamicFastPatch.*;
final class FlagSlotsPatch implements CombatPatch,Opcodes {
    static final String C=SharedStatePatches.FLAGS,E=C+"$AIFlags",DATA=C+"$FlagData",T="io/combatturbo/agent/ai/EnumFlagSlots";
    public String id(){return "ai-fast-flag-slots";}
    public String description(){return "Enum-indexed flag storage with allocation-free expiry";}
    public boolean defaultEnabled(){return true;}
    public boolean targetCandidateFilter(String n){return C.equals(n)&&Boolean.parseBoolean(System.getProperty("combatturbo.ai.fastFlags","true"));}
    public MatchPlan inspect(ClassNode n){
        if(VersionProfile.current()==VersionProfile.UNKNOWN||!n.name.equals(C)||n.methods.stream().filter(x->!x.name.startsWith("<")).count()!=8)return MatchPlan.miss("flag inventory");
        var c=ops(method(n,"<init>","()V"));var m=method(n,"advance","(F)V");
        if(c.size()!=8||!(c.get(3) instanceof TypeInsnNode a)||!a.desc.equals("java/util/HashMap")||!(c.get(6) instanceof FieldInsnNode f)||!f.name.equals("flags")||ops(m).stream().noneMatch(x->x instanceof TypeInsnNode y&&y.desc.equals("java/util/ArrayList")))return MatchPlan.miss("flag constructor/expiry shape");
        return MatchPlan.hit(id(),C);
    }
    public MatchPlan inspectDependencies(ClassLoader l,ClassNode n,MatchPlan p){return l==ClassLoader.getSystemClassLoader()?p:MatchPlan.miss("foreign loader");}
    public void apply(ClassNode n,MatchPlan p){
        for(var op:n.methods)if(SharedStatePatches.FLAG_OPS.contains(op.name+op.desc))op.access|=ACC_SYNCHRONIZED;
        var ctor=method(n,"<init>","()V");var o=ops(ctor);((TypeInsnNode)o.get(3)).desc=T;var a=new InsnList();
        a.add(invoke(INVOKESTATIC,E,"values","()[L"+E+";"));a.add(new InsnNode(DUP));a.add(new InsnNode(ARRAYLENGTH));a.add(new TypeInsnNode(ANEWARRAY,DATA));ctor.instructions.insertBefore(o.get(5),a);ctor.instructions.set(o.get(5),invoke(INVOKESPECIAL,T,"<init>","([Ljava/lang/Object;[Ljava/lang/Object;)V"));
        // Splice after any required beforeFlagsWrite prefix. Keep the vanilla path if reflection installs an alternate Map.
        var m=method(n,"advance","(F)V");var start=ops(m).stream().filter(x->x instanceof TypeInsnNode t&&t.getOpcode()==NEW&&t.desc.equals("java/util/ArrayList")).findFirst().orElseThrow();
        int map=m.maxLocals++,idx=m.maxLocals++,data=m.maxLocals++;var g=new InsnList();var orig=new LabelNode();var scan=new LabelNode();var next=new LabelNode();var exit=new LabelNode();var loop=new LabelNode();var pos=new LabelNode();var expired=new LabelNode();
        g.add(var(ALOAD,0));g.add(new FieldInsnNode(GETFIELD,C,"flags",MAP));g.add(new TypeInsnNode(INSTANCEOF,T));g.add(new JumpInsnNode(IFEQ,orig));g.add(var(ALOAD,0));g.add(new FieldInsnNode(GETFIELD,C,"flags",MAP));g.add(new TypeInsnNode(CHECKCAST,T));g.add(var(ASTORE,map));g.add(var(ALOAD,map));g.add(new FieldInsnNode(GETFIELD,T,"activeCount","I"));g.add(new JumpInsnNode(IFEQ,exit));g.add(new InsnNode(ICONST_0));g.add(var(ISTORE,idx));g.add(loop);g.add(var(ALOAD,map));g.add(var(ILOAD,idx));g.add(invoke(INVOKEVIRTUAL,T,"advancing","(I)Ljava/lang/Object;"));g.add(new TypeInsnNode(CHECKCAST,DATA));g.add(var(ASTORE,data));g.add(var(ALOAD,data));g.add(new JumpInsnNode(IFNULL,next));g.add(var(ALOAD,data));g.add(new InsnNode(DUP));g.add(new FieldInsnNode(GETFIELD,DATA,"elapsed","F"));g.add(var(FLOAD,1));g.add(new InsnNode(FADD));g.add(new FieldInsnNode(PUTFIELD,DATA,"elapsed","F"));
        g.add(var(ALOAD,data));g.add(new FieldInsnNode(GETFIELD,DATA,"durationOverride","F"));g.add(new InsnNode(FCONST_0));g.add(new InsnNode(FCMPG));g.add(new JumpInsnNode(IFGT,pos));g.add(var(ALOAD,data));g.add(new FieldInsnNode(GETFIELD,DATA,"elapsed","F"));g.add(new LdcInsnNode(.5f));g.add(new InsnNode(FCMPL));g.add(new JumpInsnNode(IFGT,expired));g.add(pos);g.add(var(ALOAD,data));g.add(new FieldInsnNode(GETFIELD,DATA,"durationOverride","F"));g.add(new InsnNode(FCONST_0));g.add(new InsnNode(FCMPL));g.add(new JumpInsnNode(IFLE,next));g.add(var(ALOAD,data));g.add(new FieldInsnNode(GETFIELD,DATA,"elapsed","F"));g.add(var(ALOAD,data));g.add(new FieldInsnNode(GETFIELD,DATA,"durationOverride","F"));g.add(new InsnNode(FCMPL));g.add(new JumpInsnNode(IFLE,next));g.add(expired);g.add(var(ALOAD,map));g.add(var(ILOAD,idx));g.add(invoke(INVOKEVIRTUAL,T,"drop","(I)Ljava/lang/Object;"));g.add(new InsnNode(POP));g.add(next);g.add(new IincInsnNode(idx,1));g.add(var(ILOAD,idx));g.add(var(ALOAD,map));g.add(new FieldInsnNode(GETFIELD,T,"slots","[Ljava/lang/Object;"));g.add(new InsnNode(ARRAYLENGTH));g.add(new JumpInsnNode(IF_ICMPLE,loop));g.add(exit);g.add(new InsnNode(RETURN));g.add(orig);m.instructions.insertBefore(start,g);
    }
    public boolean postVerify(ClassNode n){return ops(method(n,"<init>","()V")).stream().anyMatch(x->call(x,T,"<init>","([Ljava/lang/Object;[Ljava/lang/Object;)V"))&&ops(method(n,"advance","(F)V")).stream().anyMatch(x->call(x,T,"drop","(I)Ljava/lang/Object;"));}
}
