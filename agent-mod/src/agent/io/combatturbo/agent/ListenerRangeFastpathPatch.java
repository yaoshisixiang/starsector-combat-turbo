package io.combatturbo.agent;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;
public final class ListenerRangeFastpathPatch extends ShapePatch {
    static final String C="com/fs/starfarer/api/combat/", L=C+"listeners/", TARGET=L+"CombatListenerUtil", SHIP=C+"ShipAPI";
    static final String DESC="(L"+SHIP+";L"+C+"WeaponAPI;)F", HAS="(Ljava/lang/Class;)Z", GET="(Ljava/lang/Class;)Ljava/util/List;";
    public ListenerRangeFastpathPatch(){super(TARGET,"listener-range-fastpath","Skip empty listener snapshots for six range queries");}
    void check(ClassNode n,boolean patched){visit(n,patched,false);}
    public void apply(ClassNode n,MatchPlan p){visit(n,false,true);}
    void visit(ClassNode n,boolean patched,boolean edit){
        for(String stem:new String[]{"WeaponRange","WeaponBaseRange"})for(String kind:new String[]{"Percent","Mult","Flat"}){
            String name="get"+stem+kind+"Mod", it=L+stem+"Modifier";
            var m=method(n,name,DESC);hasFlags(m,ACC_PUBLIC|ACC_STATIC);need(m.tryCatchBlocks.isEmpty(),"range handlers");
            var a=ops(m);int k=one(a,i->type(i,NEW,AL),"snapshot"),ret=a.size()-2;
            need(a.get(0).getOpcode()==(kind.equals("Mult")?FCONST_1:FCONST_0)&&v(a.get(1),FSTORE,2)&&v(a.get(2),ALOAD,0)
                &&v(a.get(ret),FLOAD,2)&&a.get(ret+1).getOpcode()==FRETURN&&jumps(a.get(3),IFNULL,a.get(ret)),"identity/null return");
            int prefix=k-(patched?16:0);
            need(prefix==4||prefix==7&&v(a.get(4),ALOAD,0)&&call(a.get(5),INVOKEINTERFACE,SHIP,"getListenerManager","()L"+L+"CombatListenerManagerAPI;")&&jumps(a.get(6),IFNULL,a.get(ret)),"manager guard");
            need(a.get(k+1).getOpcode()==DUP&&v(a.get(k+2),ALOAD,0)&&literal(a.get(k+3),it)
                &&call(a.get(k+4),INVOKEINTERFACE,SHIP,"getListeners",GET)&&call(a.get(k+5),INVOKESPECIAL,AL,"<init>","(Ljava/util/Collection;)V")
                &&call(a.get(k+6),INVOKEVIRTUAL,AL,"iterator","()Ljava/util/Iterator;"),"snapshot chain");
            one(a,i->call(i,INVOKEINTERFACE,SHIP,"getListeners",GET),"single getListeners");
            one(a,i->type(i,CHECKCAST,it),"cast");one(a,i->call(i,INVOKEINTERFACE,it,name,DESC),"listener callback");
            need(count(a,i->call(i,INVOKEINTERFACE,SHIP,"hasListenerOfClass",HAS))==(patched?1:0),"presence count");
            if(patched)need(v(a.get(k-4),ALOAD,0)&&literal(a.get(k-3),it)&&call(a.get(k-2),INVOKEINTERFACE,SHIP,"hasListenerOfClass",HAS)&&jumps(a.get(k-1),IFEQ,a.get(ret)),"presence guard");
            if(edit){
                // Name + defining loader identifies the exact class without resolving the game Ship in API-only hosts.
                var snapshot=new LabelNode();m.instructions.insertBefore(a.get(k),snapshot);
                var guard=seq(ld(0),virt("java/lang/Object","getClass","()Ljava/lang/Class;"),virt("java/lang/Class","getName","()Ljava/lang/String;"),
                    new LdcInsnNode("com.fs.starfarer.combat.entities.Ship"),virt("java/lang/String","equals","(Ljava/lang/Object;)Z"),new JumpInsnNode(IFEQ,snapshot),
                    ld(0),virt("java/lang/Object","getClass","()Ljava/lang/Class;"),virt("java/lang/Class","getClassLoader","()Ljava/lang/ClassLoader;"),
                    new LdcInsnNode(Type.getObjectType(TARGET)),virt("java/lang/Class","getClassLoader","()Ljava/lang/ClassLoader;"),new JumpInsnNode(IF_ACMPNE,snapshot),
                    ld(0),new LdcInsnNode(Type.getObjectType(it)),iface(SHIP,"hasListenerOfClass",HAS),new JumpInsnNode(IFEQ,((JumpInsnNode)a.get(3)).label));m.instructions.insertBefore(snapshot,guard);
            }
        }
    }
    static MethodInsnNode virt(String o,String n,String d){return new MethodInsnNode(INVOKEVIRTUAL,o,n,d,false);}
    static boolean literal(AbstractInsnNode i,String it){return i instanceof LdcInsnNode x&&Type.getObjectType(it).equals(x.cst);}
}
