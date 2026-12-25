package io.combatturbo.agent.ai;
import io.combatturbo.agent.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
final class DynamicFastPatch implements CombatPatch, Opcodes {
    static final String D=CollectionGuardPatch.DYNAMIC,S=SharedStatePatches.SHIP,F="com/fs/starfarer/campaign/fleet/FleetMember", BONUS="com/fs/starfarer/api/combat/StatBonus", STAT="com/fs/starfarer/api/combat/MutableStat",BR="io/combatturbo/agent/ai/Phase2BEffective",DESC="(Ljava/lang/String;F)F",FAST="getModEffectiveOrDefault",MAP="Ljava/util/Map;",GET="(Ljava/lang/Object;)Ljava/lang/Object;";
    final String owner; DynamicFastPatch(String owner){this.owner=owner;}
    public String id(){return "ai-fast-dynamic-"+(owner.equals(D)?"stats":owner.equals(S)?"noncombat":"dp");}
    public String description(){return "Read dynamic stat without inserting an unmodified bonus";}
    public boolean defaultEnabled(){return true;}
    public boolean targetCandidateFilter(String name){return owner.equals(name)&&Boolean.parseBoolean(System.getProperty("combatturbo.ai.fastDynamicStats","true"));}
    static List<AbstractInsnNode> ops(MethodNode m){return EscortSnapshotPatch.ops(m);}
    static MethodNode method(ClassNode n,String name,String desc){return EscortSnapshotPatch.method(n,name,desc);}
    static boolean call(AbstractInsnNode a,String owner,String name,String desc){return a instanceof MethodInsnNode x&&x.owner.equals(owner)&&x.name.equals(name)&&x.desc.equals(desc);}
    List<AbstractInsnNode> site(ClassNode n){
        boolean s=owner.equals(S);var m=method(n,s?"isNonCombat":"getDeploymentPointsCost",s?"(Z)Z":"()F");var o=ops(m);
        for(int i=0;i+3<o.size();i++)if(o.get(i) instanceof LdcInsnNode l&&(s?"act_as_combat_ship":"deployment_points_mod").equals(l.cst)&&call(o.get(i+1),D,"getMod","(Ljava/lang/String;)L"+BONUS+";")&&o.get(i+2).getOpcode()==(s?FCONST_0:FLOAD)&&call(o.get(i+3),BONUS,"computeEffective","(F)F"))
            return o.subList(i,i+4);throw new IllegalStateException("client site");
    }
    public MatchPlan inspect(ClassNode n){try{
        if(!n.name.equals(owner)||VersionProfile.current()==VersionProfile.UNKNOWN)throw new IllegalStateException("profile");
        if(owner.equals(D)){
            if(n.methods.stream().anyMatch(x->x.name.equals(FAST))||n.fields.stream().anyMatch(x->x.name.equals("$ctMissing")))throw new IllegalStateException("collision");
            for(var d:List.of("(Ljava/lang/String;)F",DESC)){
                var o=ops(method(n,"getValue",d));if(o.size()<12||!call(o.get(3),"java/util/Map","containsKey","(Ljava/lang/Object;)Z")||o.stream().filter(x->call(x,"java/util/Map","get",GET)).count()!=1)throw new IllegalStateException("getValue shape");
            }
        }else site(n);return MatchPlan.hit(id(),owner);
    }catch(RuntimeException e){return MatchPlan.miss(id()+": "+e.getMessage());}}
    static VarInsnNode var(int op,int i){return new VarInsnNode(op,i);}
    static MethodInsnNode invoke(int op,String owner,String name,String desc){return new MethodInsnNode(op,owner,name,desc,op==INVOKEINTERFACE);}
    public void apply(ClassNode n,MatchPlan p){
        if(!owner.equals(D)){boolean s=owner.equals(S);var m=method(n,s?"isNonCombat":"getDeploymentPointsCost",s?"(Z)Z":"()F");var site=site(n);
            var a=new InsnList();var orig=new LabelNode();var end=new LabelNode();a.add(new InsnNode(DUP));a.add(new TypeInsnNode(INSTANCEOF,BR));a.add(new JumpInsnNode(IFEQ,orig));a.add(new TypeInsnNode(CHECKCAST,BR));a.add(site.get(0).clone(null));a.add(site.get(2).clone(null));a.add(invoke(INVOKEINTERFACE,BR,FAST,DESC));a.add(new JumpInsnNode(GOTO,end));a.add(orig);m.instructions.insertBefore(site.get(0),a);m.instructions.insert(site.get(3),end);return;}
        n.interfaces.add(BR);
        n.fields.add(new FieldNode(ACC_PRIVATE|ACC_STATIC|ACC_FINAL|ACC_SYNTHETIC,"$ctMissing","Ljava/lang/Object;",null,null));
        var ci=n.methods.stream().filter(m->m.name.equals("<clinit>")).findFirst().orElseGet(()->{var m=new MethodNode(ACC_STATIC,"<clinit>","()V",null,null);m.instructions.add(new InsnNode(RETURN));n.methods.add(m);return m;});
        var ini=new InsnList();ini.add(new TypeInsnNode(NEW,"java/lang/Object"));ini.add(new InsnNode(DUP));ini.add(invoke(INVOKESPECIAL,"java/lang/Object","<init>","()V"));ini.add(new FieldInsnNode(PUTSTATIC,D,"$ctMissing","Ljava/lang/Object;"));ci.instructions.insert(ini);
        for(var desc:List.of("(Ljava/lang/String;)F",DESC)){
            boolean mod=desc.equals(DESC);var m=method(n,"getValue",desc);m.instructions.clear();m.tryCatchBlocks.clear();if(m.localVariables!=null)m.localVariables.clear();var a=m.instructions;var present=new LabelNode();
            a.add(var(ALOAD,0));a.add(new FieldInsnNode(GETFIELD,D,mod?"mods":"stats",MAP));a.add(var(ALOAD,1));a.add(new FieldInsnNode(GETSTATIC,D,"$ctMissing","Ljava/lang/Object;"));a.add(invoke(INVOKEINTERFACE,"java/util/Map","getOrDefault","(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"));a.add(new InsnNode(DUP));a.add(new FieldInsnNode(GETSTATIC,D,"$ctMissing","Ljava/lang/Object;"));a.add(new JumpInsnNode(IF_ACMPNE,present));a.add(new InsnNode(POP));a.add(mod?var(FLOAD,2):new InsnNode(FCONST_1));a.add(new InsnNode(FRETURN));a.add(present);a.add(new TypeInsnNode(CHECKCAST,mod?BONUS:STAT));if(mod)a.add(var(FLOAD,2));a.add(invoke(INVOKEVIRTUAL,mod?BONUS:STAT,mod?"computeEffective":"getModifiedValue",mod?"(F)F":"()F"));a.add(new InsnNode(FRETURN));
        }
        var f=new MethodNode(ACC_PUBLIC|ACC_SYNTHETIC|ACC_SYNCHRONIZED,FAST,DESC,null,null);n.methods.add(f);var a=f.instructions;var stock=new LabelNode();a.add(var(ALOAD,0));a.add(invoke(INVOKEVIRTUAL,"java/lang/Object","getClass","()Ljava/lang/Class;"));a.add(new LdcInsnNode(Type.getObjectType(D)));a.add(new JumpInsnNode(IF_ACMPEQ,stock));
        a.add(var(ALOAD,0));a.add(var(ALOAD,1));a.add(invoke(INVOKEVIRTUAL,D,"getMod","(Ljava/lang/String;)L"+BONUS+";"));a.add(var(FLOAD,2));a.add(invoke(INVOKEVIRTUAL,BONUS,"computeEffective","(F)F"));a.add(new InsnNode(FRETURN));a.add(stock);a.add(var(ALOAD,0));a.add(new FieldInsnNode(GETFIELD,D,"mods",MAP));a.add(var(ALOAD,1));a.add(invoke(INVOKEINTERFACE,"java/util/Map","get",GET));a.add(new TypeInsnNode(CHECKCAST,BONUS));a.add(new InsnNode(DUP));var present=new LabelNode();a.add(new JumpInsnNode(IFNONNULL,present));a.add(new InsnNode(POP));a.add(var(FLOAD,2));a.add(new InsnNode(FRETURN));a.add(present);a.add(var(FLOAD,2));a.add(invoke(INVOKEVIRTUAL,BONUS,"computeEffective","(F)F"));a.add(new InsnNode(FRETURN));
    }
    public MatchPlan inspectDependencies(ClassLoader l,ClassNode n,MatchPlan p){return l==ClassLoader.getSystemClassLoader()?p:MatchPlan.miss("foreign loader");}
    public boolean postVerify(ClassNode n){return owner.equals(D)?n.interfaces.contains(BR)&&n.methods.stream().filter(m->m.name.equals("getValue")).allMatch(m->ops(m).stream().filter(x->x instanceof MethodInsnNode i&&i.owner.equals("java/util/Map")).count()==1):n.methods.stream().anyMatch(m->ops(m).stream().anyMatch(x->call(x,BR,FAST,DESC)));}
}
