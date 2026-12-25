package io.combatturbo.agent;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;
public final class ListenerRangeFastpathPatch extends ShapePatch {
    static final String C="com/fs/starfarer/api/combat/", L=C+"listeners/", TARGET=L+"CombatListenerUtil", SHIP=C+"ShipAPI";
    static final String DESC="(L"+SHIP+";L"+C+"WeaponAPI;)F", HAS="(Ljava/lang/Class;)Z", GET="(Ljava/lang/Class;)Ljava/util/List;";
    static final String RT="io/combatturbo/agent/ai/Wave4IsolationRuntime", BITS="(Ljava/lang/Object;Ljava/lang/Object;I)J";
    static final int HOOK_INSNS=14, GUARD_INSNS=44;
    private static final CommittedLoaders APPLIED=new CommittedLoaders();
    public ListenerRangeFastpathPatch(){super(TARGET,"listener-range-fastpath","Skip empty listener snapshots for six range queries");}
    void check(ClassNode n,boolean patched){visit(n,patched,false);}
    public void apply(ClassNode n,MatchPlan p){visit(n,false,true);}
    @Override public void onCommit(ClassLoader loader,String internalName){
        if(TARGET.equals(internalName))for(String name:io.combatturbo.agent.ai.Wave4IsolationRuntime.HELPER_NAMES)APPLIED.add(loader,name);
    }
    @Override public void onReject(ClassLoader loader,String internalName){
        if(TARGET.equals(internalName))for(String name:io.combatturbo.agent.ai.Wave4IsolationRuntime.HELPER_NAMES)APPLIED.remove(loader,name);
    }
    /** True only when all six helper entries are committed for this live loader. */
    public static boolean isApplied(ClassLoader loader){
        if(loader==null)return false;
        for(String name:io.combatturbo.agent.ai.Wave4IsolationRuntime.HELPER_NAMES)if(!APPLIED.contains(loader,name))return false;
        return true;
    }
    public static boolean isHelperApplied(ClassLoader loader,String helperName){
        return loader!=null&&APPLIED.contains(loader,helperName);
    }
    void visit(ClassNode n,boolean patched,boolean edit){
        for(String stem:new String[]{"WeaponRange","WeaponBaseRange"})for(String kind:new String[]{"Percent","Mult","Flat"}){
            String name="get"+stem+kind+"Mod", it=L+stem+"Modifier";
            int helperIndex=(stem.equals("WeaponBaseRange")?0:3)+(kind.equals("Percent")?0:kind.equals("Mult")?1:2);
            var m=method(n,name,DESC);hasFlags(m,ACC_PUBLIC|ACC_STATIC);need(m.tryCatchBlocks.isEmpty(),"range handlers");
            var a=ops(m);int ret=a.size()-2, prefix=4, base=patched?HOOK_INSNS:0;
            need(a.get(base+0).getOpcode()==(kind.equals("Mult")?FCONST_1:FCONST_0)&&v(a.get(base+1),FSTORE,2)&&v(a.get(base+2),ALOAD,0)
                &&v(a.get(ret),FLOAD,2)&&a.get(ret+1).getOpcode()==FRETURN&&jumps(a.get(base+3),IFNULL,a.get(ret)),"identity/null return");
            if(a.size()>base+6 && call(a.get(base+5),INVOKEINTERFACE,SHIP,"getListenerManager","()L"+L+"CombatListenerManagerAPI;")){
                need(v(a.get(base+4),ALOAD,0)&&jumps(a.get(base+6),IFNULL,a.get(ret)),"manager guard");prefix=7;
            }
            int k=base+prefix+(patched?GUARD_INSNS:0);
            need(type(a.get(k),NEW,AL)&&a.get(k+1).getOpcode()==DUP&&v(a.get(k+2),ALOAD,0)&&literal(a.get(k+3),it)
                &&call(a.get(k+4),INVOKEINTERFACE,SHIP,"getListeners",GET)&&call(a.get(k+5),INVOKESPECIAL,AL,"<init>","(Ljava/util/Collection;)V")
                &&call(a.get(k+6),INVOKEVIRTUAL,AL,"iterator","()Ljava/util/Iterator;"),"vanilla snapshot chain");
            int arith=kind.equals("Mult")?FMUL:FADD;
            var callbacks=a.stream().filter(i->call(i,INVOKEINTERFACE,it,name,DESC)).toList();
            need(callbacks.size()==(patched?2:1),"callback count");
            int f=a.indexOf(callbacks.get(callbacks.size()-1));
            need(f==k+17&&ret==k+23&&v(a.get(k+7),ASTORE,4)&&jumps(a.get(k+8),GOTO,a.get(k+20))
                &&v(a.get(k+9),ALOAD,4)&&call(a.get(k+10),INVOKEINTERFACE,"java/util/Iterator","next","()Ljava/lang/Object;")
                &&type(a.get(k+11),CHECKCAST,it)&&v(a.get(k+12),ASTORE,3)&&v(a.get(k+13),FLOAD,2)&&v(a.get(k+14),ALOAD,3)
                &&v(a.get(k+15),ALOAD,0)&&v(a.get(k+16),ALOAD,1)&&a.get(f+1).getOpcode()==arith&&v(a.get(f+2),FSTORE,2)
                &&v(a.get(k+20),ALOAD,4)&&call(a.get(k+21),INVOKEINTERFACE,"java/util/Iterator","hasNext","()Z")
                &&jumps(a.get(k+22),IFNE,a.get(k+9)),"original snapshot loop, arguments and fold");
            need(count(a,i->call(i,INVOKEINTERFACE,SHIP,"hasListenerOfClass",HAS))==(patched?1:0),"presence count");
            LabelNode retL=((JumpInsnNode)a.get(base+3)).label,raw=new LabelNode(),loop=new LabelNode(),many=new LabelNode();
            int slot=patched?slot(a.get(base+prefix+19),ASTORE):m.maxLocals+1;
            var guard=seq(ld(0),virt("java/lang/Object","getClass","()Ljava/lang/Class;"),virt("java/lang/Class","getName","()Ljava/lang/String;"),
                new LdcInsnNode("com.fs.starfarer.combat.entities.Ship"),virt("java/lang/String","equals","(Ljava/lang/Object;)Z"),new JumpInsnNode(IFEQ,raw),
                ld(0),virt("java/lang/Object","getClass","()Ljava/lang/Class;"),virt("java/lang/Class","getClassLoader","()Ljava/lang/ClassLoader;"),
                new LdcInsnNode(Type.getObjectType(TARGET)),virt("java/lang/Class","getClassLoader","()Ljava/lang/ClassLoader;"),new JumpInsnNode(IF_ACMPNE,raw),
                ld(0),new LdcInsnNode(Type.getObjectType(it)),iface(SHIP,"hasListenerOfClass",HAS),new JumpInsnNode(IFEQ,retL),
                ld(0),new LdcInsnNode(Type.getObjectType(it)),iface(SHIP,"getListeners",GET),new VarInsnNode(ASTORE,slot),
                ld(slot),iface("java/util/List","size","()I"),new VarInsnNode(ISTORE,slot+1),new VarInsnNode(ILOAD,slot+1),new JumpInsnNode(IFEQ,retL),
                new VarInsnNode(ILOAD,slot+1),new InsnNode(ICONST_1),new JumpInsnNode(IF_ICMPNE,many),
                new VarInsnNode(FLOAD,2),ld(slot),new InsnNode(ICONST_0),iface("java/util/List","get","(I)Ljava/lang/Object;"),
                new TypeInsnNode(CHECKCAST,it),ld(0),ld(1),iface(it,name,DESC),new InsnNode(arith),new VarInsnNode(FSTORE,2),new JumpInsnNode(GOTO,retL),
                many,new TypeInsnNode(NEW,AL),new InsnNode(DUP),ld(slot),new MethodInsnNode(INVOKESPECIAL,AL,"<init>","(Ljava/util/Collection;)V",false),new JumpInsnNode(GOTO,loop));
            if(patched){
                need(f(a.get(0),GETSTATIC,RT,"FROZEN_ACTIVE","Z")&&jumps(a.get(1),IFEQ,a.get(base))
                    &&v(a.get(2),ALOAD,0)&&v(a.get(3),ALOAD,1)&&a.get(4).getOpcode()==ICONST_0+helperIndex
                    &&call(a.get(5),INVOKESTATIC,RT,"lookupFrozenRangeBits",BITS)
                    &&a.get(6).getOpcode()==DUP2&&a.get(7).getOpcode()==LCONST_0&&a.get(8).getOpcode()==LCMP
                    &&jumps(a.get(9),IFLT,a.get(13))&&a.get(10).getOpcode()==L2I
                    &&call(a.get(11),INVOKESTATIC,"java/lang/Float","intBitsToFloat","(I)F")
                    &&a.get(12).getOpcode()==FRETURN&&a.get(13).getOpcode()==POP2,"wave4 range hook");
                int ix=base+prefix;for(var op:guard.toArray()){
                    if(op.getOpcode()<0)continue;
                    var got=a.get(ix++);
                    need(equivalent(op,got),"fast instruction "+ix);
                    if(op instanceof JumpInsnNode j)need(jumps(got,j.getOpcode(),j.label==raw?a.get(k):j.label==loop?a.get(k+6):j.label==many?a.get(k-5):a.get(ret)),"fast edge "+ix);
                }
                need(ix==k,"guard length");
            }else if(edit){
                m.maxLocals+=3;m.maxStack=Math.max(m.maxStack,6);m.instructions.insertBefore(a.get(k+6),loop);
                m.instructions.insertBefore(a.get(k),raw);m.instructions.insertBefore(raw,guard);
                var vanilla=new LabelNode();var discard=new LabelNode();
                m.instructions.insert(seq(fld(GETSTATIC,RT,"FROZEN_ACTIVE","Z"),new JumpInsnNode(IFEQ,vanilla),
                    ld(0),ld(1),new InsnNode(ICONST_0+helperIndex),
                    new MethodInsnNode(INVOKESTATIC,RT,"lookupFrozenRangeBits",BITS,false),
                    new InsnNode(DUP2),new InsnNode(LCONST_0),new InsnNode(LCMP),new JumpInsnNode(IFLT,discard),
                    new InsnNode(L2I),new MethodInsnNode(INVOKESTATIC,"java/lang/Float","intBitsToFloat","(I)F",false),
                    new InsnNode(FRETURN),discard,new InsnNode(POP2),vanilla));
            }
        }
    }
    static boolean equivalent(AbstractInsnNode x,AbstractInsnNode y){
        if(x.getOpcode()!=y.getOpcode())return false;
        if(x instanceof VarInsnNode v)return y instanceof VarInsnNode w&&v.var==w.var;
        if(x instanceof LdcInsnNode v)return y instanceof LdcInsnNode w&&v.cst.equals(w.cst);
        if(x instanceof TypeInsnNode v)return y instanceof TypeInsnNode w&&v.desc.equals(w.desc);
        if(x instanceof MethodInsnNode v)return y instanceof MethodInsnNode w&&v.itf==w.itf&&v.owner.equals(w.owner)&&v.name.equals(w.name)&&v.desc.equals(w.desc);
        return true;
    }
    static MethodInsnNode virt(String o,String n,String d){return new MethodInsnNode(INVOKEVIRTUAL,o,n,d,false);}
    static boolean literal(AbstractInsnNode i,String it){return i instanceof LdcInsnNode x&&Type.getObjectType(it).equals(x.cst);}
}
