package io.combatturbo.agent.ai;
import io.combatturbo.agent.*;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import static io.combatturbo.agent.ai.DynamicFastPatch.*;
final class WeaponTagPatch implements CombatPatch, Opcodes{
    static final String W="com/fs/starfarer/loading/specs/BaseWeaponSpec",T="io/combatturbo/agent/ai/TrackedTagSet",ST="Ljava/util/Set;",CACHE="$fixedRangeCache";
    private static final String RC10_TAG="\u00d8\u00d20000";
    // Resolve separately on each tree; patch instances are shared across transformations.
    private static String tag(ClassNode n){
        var profile=VersionProfile.current();
        if(profile==VersionProfile.UNKNOWN||!W.equals(n.name))throw new IllegalStateException("tag profile");
        String found=null;
        for(var f:n.fields){
            if(!ST.equals(f.desc)||!(profile.isRc10()?RC10_TAG.equals(f.name):("void.new".equals(f.name)||"void_new".equals(f.name))))continue;
            if(found!=null||(f.access&ACC_STATIC)!=0)throw new IllegalStateException("ambiguous/static tag field");
            found=f.name;
        }
        if(found==null)throw new IllegalStateException("missing tag field");
        return found;
    }
    public String id(){return "ai-fast-weapon-tag";}public String description(){return "Cache fixed_range preserving shared LinkedHashSet mutation order";}
    public boolean defaultEnabled(){return true;}public boolean targetCandidateFilter(String n){return W.equals(n)&&Boolean.parseBoolean(System.getProperty("combatturbo.ai.fastWeaponTag","true"));}
    public MatchPlan inspectDependencies(ClassLoader l,ClassNode n,MatchPlan p){return l==ClassLoader.getSystemClassLoader()?p:MatchPlan.miss("foreign loader");}
    public MatchPlan inspect(ClassNode n){try{
        if(VersionProfile.current()==VersionProfile.UNKNOWN||!n.name.equals(W)||n.fields.stream().anyMatch(f->f.name.equals(CACHE)))throw new IllegalStateException("profile");
        String tag=tag(n);
        int count=0;for(var m:n.methods){var o=ops(m);for(int i=0;i<o.size();i++)if(o.get(i) instanceof FieldInsnNode f&&f.getOpcode()==PUTFIELD&&f.owner.equals(W)&&f.name.equals(tag)&&f.desc.equals(ST)){
            if(!m.name.equals("<init>")||i<3||!(o.get(i-3) instanceof TypeInsnNode t)||t.getOpcode()!=NEW||!t.desc.equals("java/util/LinkedHashSet")||o.get(i-2).getOpcode()!=DUP||!call(o.get(i-1),t.desc,"<init>","()V"))throw new IllegalStateException("tag origin");count++;}}
        if(count!=1||ops(method(n,"hasTag","(Ljava/lang/String;)Z")).stream().noneMatch(x->call(x,"java/util/Set","contains","(Ljava/lang/Object;)Z")))throw new IllegalStateException("tag methods");
        if(ops(method(n,"clone","()Ljava/lang/Object;")).stream().filter(x->x.getOpcode()==ARETURN).count()!=2)throw new IllegalStateException("clone exits");return MatchPlan.hit(id(),W);
    }catch(RuntimeException ex){return MatchPlan.miss(id()+": "+ex.getMessage());}}
    static InsnList bind(int local,String tag){var x=new InsnList();x.add(var(ALOAD,local));x.add(new FieldInsnNode(GETFIELD,W,tag,ST));x.add(var(ALOAD,local));x.add(invoke(INVOKESTATIC,T,"bind","("+ST+"Ljava/lang/Object;)V"));return x;}
    public void apply(ClassNode n,MatchPlan p){String tag=tag(n);n.fields.add(new FieldNode(ACC_PRIVATE|ACC_VOLATILE|ACC_TRANSIENT|ACC_SYNTHETIC,CACHE,"B",null,null));
        for(var m:n.methods){var o=ops(m);for(int i=0;i<o.size();i++)if(o.get(i) instanceof FieldInsnNode f&&f.getOpcode()==PUTFIELD&&f.name.equals(tag)&&f.owner.equals(W)&&f.desc.equals(ST)){
            m.instructions.set(o.get(i-3),invoke(INVOKESTATIC,T,"create","()"+ST));m.instructions.remove(o.get(i-2));m.instructions.remove(o.get(i-1));m.instructions.insert(f,bind(0,tag));}}
        var c=method(n,"clone","()Ljava/lang/Object;");var oc=ops(c);for(int i=1;i<oc.size();i++)if(oc.get(i).getOpcode()==ARETURN&&oc.get(i-1) instanceof VarInsnNode v&&v.getOpcode()==ALOAD)c.instructions.insertBefore(v,bind(v.var,tag));
        var h=method(n,"hasTag","(Ljava/lang/String;)Z");var g=new InsnList();var orig=new LabelNode();var slow=new LabelNode();g.add(new LdcInsnNode("fixed_range"));g.add(var(ALOAD,1));g.add(invoke(INVOKEVIRTUAL,"java/lang/String","equals","(Ljava/lang/Object;)Z"));g.add(new JumpInsnNode(IFEQ,orig));g.add(var(ALOAD,0));g.add(new FieldInsnNode(GETFIELD,W,tag,ST));g.add(new TypeInsnNode(INSTANCEOF,T));g.add(new JumpInsnNode(IFEQ,orig));g.add(var(ALOAD,0));g.add(new FieldInsnNode(GETFIELD,W,CACHE,"B"));g.add(new InsnNode(DUP));g.add(new JumpInsnNode(IFLT,slow));g.add(new InsnNode(IRETURN));g.add(slow);g.add(new InsnNode(POP));g.add(var(ALOAD,0));g.add(new FieldInsnNode(GETFIELD,W,tag,ST));g.add(new TypeInsnNode(CHECKCAST,T));g.add(var(ALOAD,0));g.add(invoke(INVOKEVIRTUAL,T,"cold","(Ljava/lang/Object;)Z"));g.add(new InsnNode(IRETURN));g.add(orig);h.instructions.insert(g);
    }
    public boolean postVerify(ClassNode n){try{
        String actual=tag(n);int writes=0;
        for(var m:n.methods)for(var op:m.instructions)if(op instanceof FieldInsnNode f&&W.equals(f.owner)&&ST.equals(f.desc)
                &&("void.new".equals(f.name)||"void_new".equals(f.name)||RC10_TAG.equals(f.name))){
            if(!actual.equals(f.name))return false;
            if(f.getOpcode()==PUTFIELD){if(!m.name.equals("<init>"))return false;writes++;}
        }
        return writes==1&&n.fields.stream().anyMatch(f->f.name.equals(CACHE)&&(f.access&ACC_VOLATILE)!=0)
            &&ops(method(n,"clone","()Ljava/lang/Object;")).stream().filter(x->call(x,T,"bind","("+ST+"Ljava/lang/Object;)V")).count()==1;
    }catch(RuntimeException ex){return false;}}
    public boolean postVerify(ClassNode original,ClassNode output){try{
        return tag(original).equals(tag(output))&&postVerify(output);
    }catch(RuntimeException ex){return false;}}
}
