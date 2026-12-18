package io.combatturbo.agent.ai;

import io.combatturbo.agent.CombatPatch;
import io.combatturbo.agent.MatchPlan;
import io.combatturbo.agent.VersionProfile;
import java.util.*;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Narrow monitors for stock collection operations, not a lock around an entire AI tick. */
final class CollectionGuardPatch implements CombatPatch, Opcodes {
    static final String ENGINE="com/fs/starfarer/combat/CombatEngine";
    static final String TIMEOUT="com/fs/starfarer/api/util/TimeoutTrackerMap";
    static final String DYNAMIC="com/fs/starfarer/util/DynamicStats";
    static final String CUSTOM_GET="()Ljava/util/Map;";
    private static final String MAP="Ljava/util/Map;";
    private static final String OBJ="Ljava/lang/Object;";
    private static final String KEY="Ljava/lang/String;";
    private static final Set<String> TIMEOUT_METHODS=Set.of("add("+OBJ+OBJ+"F)V","add("+OBJ+OBJ+"FF)V",
        "set("+OBJ+OBJ+"F)V","getRemaining("+OBJ+")F","getItem("+OBJ+")"+OBJ,
        "remove("+OBJ+")V","clear()V","getData("+OBJ+OBJ+")L"+TIMEOUT+"$ItemData;",
        "advance(F)V","contains("+OBJ+")Z");
    private static final Set<String> DYNAMIC_METHODS=Set.of("getStat("+KEY+")Lcom/fs/starfarer/api/combat/MutableStat;",
        "getMod("+KEY+")Lcom/fs/starfarer/api/combat/StatBonus;","getValue("+KEY+")F","getValue("+KEY+"F)F",
        "removeUmodified()V","isEmpty()Z","getStats()"+MAP,"getMods()"+MAP);
    private final String name, target;
    CollectionGuardPatch(String name,String target){this.name=name;this.target=target;}
    public String id(){return "wave4-ai-guard-"+name;}
    public String description(){return "Wave 4 stock shared collections: "+name;}
    public boolean defaultEnabled(){return false;}
    public boolean targetCandidateFilter(String owner){return target.equals(owner);}

    private Set<String> methods(){return TIMEOUT.equals(target)?TIMEOUT_METHODS:DYNAMIC_METHODS;}
    private boolean methodShape(ClassNode n,boolean patched){
        var remaining=new HashSet<>(methods());
        for(var m:n.methods)if(!m.name.startsWith("<")){
            if(!remaining.remove(m.name+m.desc)||(m.access & (ACC_STATIC|ACC_NATIVE|ACC_ABSTRACT))!=0
                || ((m.access & ACC_SYNCHRONIZED)!=0)!=patched)return false;
        }
        var fields=TIMEOUT.equals(target)?Set.of("items"):Set.of("stats","mods");
        for(var f:fields)if(n.fields.stream().filter(x->x.name.equals(f)&&x.desc.equals(MAP)&&(x.access&ACC_STATIC)==0).count()!=1)return false;
        return remaining.isEmpty();
    }
    private static AbstractInsnNode skip(AbstractInsnNode n,boolean backwards){
        if(n!=null)do{n=backwards?n.getPrevious():n.getNext();}while(n!=null&&n.getOpcode()<0);
        return n;
    }
    private static boolean call(AbstractInsnNode n,String owner,String name,String desc){
        return n instanceof MethodInsnNode m&&m.owner.equals(owner)&&m.name.equals(name)&&m.desc.equals(desc);
    }
    private static List<FieldInsnNode> engineStores(ClassNode n,boolean patched){
        String field=null;
        for(var m:n.methods)if(m.name.equals("getCustomData")&&m.desc.equals(CUSTOM_GET)){
            var first=m.instructions.getFirst();
            while(first!=null&&first.getOpcode()<0)first=first.getNext();
            if(!(first instanceof VarInsnNode v)||v.getOpcode()!=ALOAD||v.var!=0
                ||!(skip(first,false) instanceof FieldInsnNode f)||f.getOpcode()!=GETFIELD||!f.owner.equals(ENGINE)||!f.desc.equals(MAP)
                ||skip(f,false)==null||skip(f,false).getOpcode()!=ARETURN||skip(skip(f,false),false)!=null)return List.of();
            field=f.name;
        }
        if(field==null)return List.of();
        var out=new ArrayList<FieldInsnNode>();
        for(var m:n.methods)for(var i:m.instructions)if(i instanceof FieldInsnNode f&&f.getOpcode()==PUTFIELD&&f.owner.equals(ENGINE)&&f.name.equals(field)&&f.desc.equals(MAP)){
            var before=skip(f,true);
            if(patched){
                if(!call(before,"java/util/Collections","synchronizedMap","("+MAP+")"+MAP))return List.of();
                before=skip(before,true);
            }
            var dup=skip(before,true);
            var alloc=skip(dup,true);
            var receiver=skip(alloc,true);
            boolean ctor=m.name.equals("<init>")&&m.desc.equals("()V")&&receiver instanceof VarInsnNode a&&a.getOpcode()==ALOAD&&a.var==0;
            boolean destroy=m.name.equals("destroyInstance")&&m.desc.equals("()V")&&(m.access&ACC_STATIC)!=0
                &&receiver instanceof FieldInsnNode singleton&&singleton.getOpcode()==GETSTATIC&&singleton.owner.equals(ENGINE)&&singleton.desc.equals("L"+ENGINE+";");
            if(!(ctor||destroy)||!call(before,"java/util/HashMap","<init>","()V")||dup==null||dup.getOpcode()!=DUP
                ||!(alloc instanceof TypeInsnNode t)||t.getOpcode()!=NEW||!t.desc.equals("java/util/HashMap")
                )return List.of();
            out.add(f);
        }
        return out.size()==2?out:List.of();
    }
    public MatchPlan inspect(ClassNode n){
        return target.equals(n.name)&&VersionProfile.current()!=VersionProfile.UNKNOWN
            &&(ENGINE.equals(target)?!engineStores(n,false).isEmpty():methodShape(n,false))
            ? MatchPlan.hit(name,target) : MatchPlan.miss(id()+": collection contract changed");
    }
    public void apply(ClassNode n,MatchPlan p){
        if(ENGINE.equals(target)){
            for(var f:engineStores(n,false))for(var m:n.methods)if(m.instructions.contains(f)){
                m.instructions.insertBefore(f,new MethodInsnNode(INVOKESTATIC,"java/util/Collections","synchronizedMap","("+MAP+")"+MAP,false));
                break;
            }
        }else for(var m:n.methods)if(methods().contains(m.name+m.desc))m.access|=ACC_SYNCHRONIZED;
    }
    public boolean postVerify(ClassNode n){
        return target.equals(n.name)&&(ENGINE.equals(target)?engineStores(n,true).size()==2:methodShape(n,true));
    }
}

