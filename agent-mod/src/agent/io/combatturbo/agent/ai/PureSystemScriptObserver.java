package io.combatturbo.agent.ai;

import java.lang.ref.WeakReference;
import java.security.ProtectionDomain;
import java.util.*;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/** Dedicated read-only Janino witness. No loader resources, transformation or class initialization. */
public final class PureSystemScriptObserver {
    private PureSystemScriptObserver(){}
    public static final boolean ENABLED=PureSystemScriptMode.ENABLED;
    private static final String PREFIX="data/shipsystems/scripts/", API="com/fs/starfarer/api/",
        BASE=API+"impl/combat/BaseShipSystemScript", STATS=API+"combat/MutableShipStatsAPI",
        ENTITY=API+"combat/CombatEntityAPI", SHIP=API+"combat/ShipAPI", MUT=API+"combat/MutableStat", BONUS=API+"combat/StatBonus", STATE=API+"plugins/ShipSystemStatsScript$State",
        STATUS=API+"plugins/ShipSystemStatsScript$StatusData", STR="Ljava/lang/String;",
        APPLY="(L"+STATS+";"+STR+"L"+STATE+";F)V", UNAPPLY="(L"+STATS+";"+STR+")V";
    private static final Set<String> GETTERS=Set.of("getBallisticRoFMult","getBallisticWeaponFluxCostMod","getMaxSpeed",
        "getAcceleration","getDeceleration","getTurnAcceleration","getMaxTurnRate","getEnergyWeaponDamageMult",
        "getShieldDamageTakenMult","getShieldArcBonus","getShieldTurnRateMult","getShieldUnfoldRateMult","getShieldUpkeepMult");
    private static final Set<String> LOADERS=Set.of("org.codehaus.janino.JavaSourceClassLoader","org.codehaus.janino.CachingJavaSourceClassLoader",
        "org.fossic.starsector.optimization.CachingIndexedDeduplicatingJavaSourceClassLoader",
        "com.genir.renderer.overrides.loading.MultiThreadedJaninoClassLoader");
    private static final StackWalker WALK=StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
    private static final class Proof {
        volatile boolean valid;final WeakReference<ProtectionDomain> domain;
        Proof(ProtectionDomain pd){domain=new WeakReference<>(pd);}
    }
    // Only exact shipped loader classes with Object's equals/hashCode enter this weak map.
    // Neither its keys nor class mirrors are reachable through the map values.
    private static final Map<ClassLoader,Map<String,Proof>> observed=new WeakHashMap<>();
    private static final Proof NO=new Proof(null);
    private static boolean janino(ClassLoader loader){
        return loader!=null&&loader.getClass().getClassLoader()==ClassLoader.getSystemClassLoader()
            &&LOADERS.contains(loader.getClass().getName());
    }
    // Do not let programmatic PatchEngine.transform calls manufacture a definition witness.
    // The default six-argument transformer bridge may appear between PatchEngine and TransformerManager.
    private static boolean fromVM(){
        return WALK.walk(stream->{
            var it=stream.iterator();boolean engine=false;
            while(it.hasNext()){
                var f=it.next();Class<?> c=f.getDeclaringClass();
                if(c==PureSystemScriptObserver.class)continue;
                if(!engine){if(c!=io.combatturbo.agent.PatchEngine.class||!f.getMethodName().equals("transform"))return false;engine=true;continue;}
                if(c==java.lang.instrument.ClassFileTransformer.class)continue;
                return "java.instrument".equals(c.getModule().getName())&&c.getName().equals("sun.instrument.TransformerManager")
                    &&f.getMethodName().equals("transform");
            }return false;
        });
    }
    public static void observe(ClassLoader loader,String name,Class<?> redefined,ProtectionDomain pd,byte[] bytes){
        if(!ENABLED||!name.startsWith(PREFIX)||!janino(loader)||!fromVM())return;
        synchronized(observed){
            var defs=observed.computeIfAbsent(loader,k->new HashMap<>());
            Proof old=defs.get(name);
            if(old!=null){old.valid=false;return;} // redefinition / duplicate / previously failed definition
            var proof=new Proof(pd);defs.put(name,proof);
            if(redefined==null&&pd!=null)proof.valid=accepts(bytes,name);
        }
    }
    private static final ClassValue<Proof> BOUND=new ClassValue<>(){
        protected Proof computeValue(Class<?> c){
            try{
                ClassLoader l=c.getClassLoader();if(!janino(l))return NO;
                Proof p;synchronized(observed){var m=observed.get(l);p=m==null?null:m.get(c.getName().replace('.','/'));}
                if(p==null||!p.valid||p.domain.get()!=c.getProtectionDomain())return NO;
                ClassLoader sys=ClassLoader.getSystemClassLoader();
                if(c.getSuperclass()!=Class.forName(BASE.replace('/','.'),false,sys)||c.getInterfaces().length!=0)return NO;
                for(String n:new String[]{STATS,ENTITY,SHIP,MUT,BONUS,STATE,STATUS}){
                    String dotted=n.replace('/','.');if(Class.forName(dotted,false,l)!=Class.forName(dotted,false,sys))return NO;
                }
                return p;
            }catch(ReflectiveOperationException|LinkageError|RuntimeException unavailable){return NO;}
        }
    };
    public static boolean isProvenPure(Class<?> type){return ENABLED&&type!=null&&BOUND.get(type).valid;}

    static boolean accepts(byte[] bytes,String name){
        try{
            if(bytes==null||!name.startsWith(PREFIX))return false;
            ClassNode c=new ClassNode();new ClassReader(bytes).accept(c,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
            if(!name.equals(c.name)||!BASE.equals(c.superName)||!c.interfaces.isEmpty()
                ||(c.access&(ACC_INTERFACE|ACC_ABSTRACT|ACC_ENUM|ACC_ANNOTATION))!=0)return false;
            Set<String> constants=new HashSet<>();
            for(FieldNode f:c.fields){
                if((f.access&(ACC_STATIC|ACC_FINAL))!=(ACC_STATIC|ACC_FINAL)||f.value==null
                    ||!("ZBCSIJFD".contains(f.desc)&&f.desc.length()==1||STR.equals(f.desc)))return false;
                constants.add(f.name+":"+f.desc);
            }
            boolean ctor=false,apply=false,unapply=false;
            for(MethodNode m:c.methods){
                if((m.access&(ACC_NATIVE|ACC_ABSTRACT|ACC_SYNCHRONIZED|ACC_STATIC))!=0)return false;
                if(m.name.equals("<init>")&&m.desc.equals("()V")){
                    List<AbstractInsnNode> code=new ArrayList<>();for(var i:m.instructions)if(i.getOpcode()>=0)code.add(i);
                    if(!m.tryCatchBlocks.isEmpty()||code.size()!=3||!(code.get(0) instanceof VarInsnNode a)||a.getOpcode()!=ALOAD||a.var!=0
                        ||!(code.get(1) instanceof MethodInsnNode s)||s.getOpcode()!=INVOKESPECIAL||!s.owner.equals(BASE)
                        ||!s.name.equals("<init>")||!s.desc.equals("()V")||code.get(2).getOpcode()!=RETURN)return false;
                    ctor=true;
                }else if(m.name.equals("apply")&&m.desc.equals(APPLY)){if(!safeBody(c,m,constants))return false;apply=true;}
                else if(m.name.equals("unapply")&&m.desc.equals(UNAPPLY)){if(!safeBody(c,m,constants))return false;unapply=true;}
                else if(!m.name.equals("getStatusData")||!m.desc.equals("(IL"+STATE+";F)L"+STATUS+";")
                    ||!safeStatusDataBody(c,m,constants))return false;
            }
            return ctor&&apply&&unapply;
        }catch(RuntimeException|LinkageError bad){return false;}
    }
    private static final String BUILDER="java/lang/StringBuilder",BUFFER="java/lang/StringBuffer",STRING="java/lang/String";
    private static final String CONCAT_ARGS="(Ljava/lang/invoke/MethodHandles$Lookup;"+STR+"Ljava/lang/invoke/MethodType;";
    private static final String CALL_SITE=")Ljava/lang/invoke/CallSite;";
    private static boolean builder(String type){return BUILDER.equals(type)||BUFFER.equals(type);}
    private static boolean plainConcatType(org.objectweb.asm.Type t){
        return t.getSort()>=org.objectweb.asm.Type.BOOLEAN&&t.getSort()<=org.objectweb.asm.Type.DOUBLE||STR.equals(t.getDescriptor());
    }
    private static boolean safeConcat(InvokeDynamicInsnNode d){
        var h=d.bsm;
        if(h==null||h.getTag()!=H_INVOKESTATIC||h.isInterface()||!"java/lang/invoke/StringConcatFactory".equals(h.getOwner())
            ||!h.getName().equals(d.name)||!STR.equals(org.objectweb.asm.Type.getReturnType(d.desc).getDescriptor()))return false;
        var args=org.objectweb.asm.Type.getArgumentTypes(d.desc);
        for(var t:args)if(!plainConcatType(t))return false;
        if(h.getName().equals("makeConcat"))return h.getDesc().equals(CONCAT_ARGS+CALL_SITE)&&d.bsmArgs.length==0;
        if(!h.getName().equals("makeConcatWithConstants")||!h.getDesc().equals(CONCAT_ARGS+STR+"[Ljava/lang/Object;"+CALL_SITE)
            ||d.bsmArgs.length==0||!(d.bsmArgs[0] instanceof String recipe))return false;
        int dynamic=0,fixed=0;
        for(int i=0;i<recipe.length();i++){char ch=recipe.charAt(i);if(ch==1)dynamic++;else if(ch==2)fixed++;}
        if(dynamic!=args.length||fixed!=d.bsmArgs.length-1)return false;
        // Never resolve a Class, MethodHandle or ConstantDynamic bootstrap argument.
        for(int i=1;i<d.bsmArgs.length;i++)if(!(d.bsmArgs[i] instanceof String||d.bsmArgs[i] instanceof Number))return false;
        return true;
    }
    private static boolean safeStatusCall(MethodInsnNode m){
        if(m.itf)return false;
        String d=m.desc,n=m.name;
        return switch(m.getOpcode()){
            case INVOKESPECIAL -> n.equals("<init>")&&(builder(m.owner)&&(d.equals("()V")||d.equals("(I)V")||d.equals("("+STR+")V"))
                ||m.owner.equals(STATUS)&&d.equals("("+STR+"Z)V"));
            // The shipped Janino uses final String.concat(String) rather than builder/indy.
            case INVOKEVIRTUAL -> m.owner.equals(STRING)&&n.equals("concat")&&d.equals("("+STR+")"+STR)
                ||builder(m.owner)&&(n.equals("toString")&&d.equals("()"+STR)
                ||n.equals("append")&&Set.of("(Z)","(C)","(I)","(J)","(F)","(D)","("+STR+")").stream()
                    .anyMatch(p->d.equals(p+"L"+m.owner+";")));
            case INVOKESTATIC -> m.owner.equals(STRING)&&n.equals("valueOf")
                    &&Set.of("(Z)","(C)","(I)","(J)","(F)","(D)").stream().anyMatch(p->d.equals(p+STR))
                ||m.owner.equals("java/lang/Math")&&switch(n){
                    case "round" -> d.equals("(F)I")||d.equals("(D)J");
                    case "floor","ceil" -> d.equals("(D)D");
                    case "abs" -> Set.of("(I)I","(J)J","(F)F","(D)D").contains(d);
                    case "min","max" -> Set.of("(II)I","(JJ)J","(FF)F","(DD)D").contains(d);
                    default -> false;
                };
            default -> false;
        };
    }
    /** Status formatting is a closed instruction language; scan even unreachable instructions. */
    private static boolean safeStatusDataBody(ClassNode c,MethodNode m,Set<String> constants){
        int len=m.instructions.size();if(len==0||!m.tryCatchBlocks.isEmpty())return false;
        boolean returned=false;int last=-1;
        for(int pc=len-1;pc>=0;pc--)if(m.instructions.get(pc).getOpcode()>=0){last=pc;break;}
        if(last<0)return false;
        int end=m.instructions.get(last).getOpcode();if(end!=ARETURN&&end!=GOTO)return false;
        for(var i:m.instructions){
            int op=i.getOpcode();
            if(i instanceof JumpInsnNode j){
                if(!(op==GOTO||op>=IFEQ&&op<=IF_ACMPNE||op==IFNULL||op==IFNONNULL))return false;
                if(j.label==null)return false;
                int branch=m.instructions.indexOf(j.label);
                if(branch<0||branch>last||m.instructions.get(branch)!=j.label)return false;
            }else if(i instanceof MethodInsnNode call){if(!safeStatusCall(call))return false;}
            else if(i instanceof InvokeDynamicInsnNode indy){if(!safeConcat(indy))return false;}
            else if(i instanceof FieldInsnNode f){
                if(op!=GETSTATIC||!(f.owner.equals(c.name)&&constants.contains(f.name+":"+f.desc)
                    ||f.owner.equals(STATE)&&f.desc.equals("L"+STATE+";")&&Set.of("IN","OUT","ACTIVE","IDLE","COOLDOWN").contains(f.name)))return false;
            }else if(i instanceof TypeInsnNode t){if(op!=NEW||!(builder(t.desc)||STATUS.equals(t.desc)))return false;}
            else if(i instanceof LdcInsnNode ldc){if(!(ldc.cst instanceof Number||ldc.cst instanceof String))return false;}
            else if(op==ARETURN)returned=true;
            else if(!(op<0||op>=NOP&&op<=SIPUSH||op>=ILOAD&&op<=ALOAD||op>=ISTORE&&op<=ASTORE
                ||op>=POP&&op<=SWAP||op>=IADD&&op<=DCMPG))return false;
        }
        return returned;
    }
    private static boolean safeBody(ClassNode c,MethodNode m,Set<String> constants){
        if(!m.tryCatchBlocks.isEmpty()||m.instructions.size()==0)return false;
        // Visit both facts at merges. A jump onto IFEQ does NOT inherit the preceding textual ICONST_0.
        int len=m.instructions.size();boolean[] seen=new boolean[len*2];int[] todo=new int[2*len];int top=0;
        seen[0]=true;todo[top++]=0;while(top>0){
            int state=todo[--top],pc=state>>>1;boolean zero=(state&1)!=0;
            var i=m.instructions.get(pc);int op=i.getOpcode();if(op==RETURN)continue;
            int next=pc+1,branch=-1;boolean nextZero=op<0?zero:op==ICONST_0;
            if(i instanceof JumpInsnNode j){
                if(!(op==GOTO||op>=IFEQ&&op<=IF_ACMPNE||op==IFNULL||op==IFNONNULL))return false;
                if(j.label==null)return false;
                branch=m.instructions.indexOf(j.label);
                if(branch<0||branch>=len||m.instructions.get(branch)!=j.label)return false;
                if(op==GOTO||op==IFEQ&&zero)next=-1;else if(op==IFNE&&zero)branch=-1;
            }else if(i instanceof MethodInsnNode call){
                if(op==INVOKEINTERFACE&&call.itf&&call.owner.equals(STATS)){
                    if(call.name.equals("getEntity")&&call.desc.equals("()L"+ENTITY+";")){
                        // Consume the exact pair as one flow edge. A jump directly onto the type
                        // instruction does not gain this proof. Debug nodes have no JVM effects.
                        while(next<len&&m.instructions.get(next).getOpcode()<0)next++;
                        if(next>=len||!(m.instructions.get(next) instanceof TypeInsnNode t)
                            ||t.getOpcode()!=INSTANCEOF||!t.desc.equals(SHIP))return false;
                        next++;
                    }else if(!GETTERS.contains(call.name)||!(call.desc.equals("()L"+MUT+";")||call.desc.equals("()L"+BONUS+";")))return false;
                }else if(op==INVOKEVIRTUAL&&!call.itf&&(call.owner.equals(MUT)||call.owner.equals(BONUS))){
                    if(!(call.name.equals("unmodify")&&call.desc.equals("("+STR+")V")
                        ||(call.name.equals("modifyFlat")||call.name.equals("modifyMult")||call.name.equals("modifyPercent"))
                            &&call.desc.equals("("+STR+"F)V")))return false;
                }else return false;
            }else if(i instanceof FieldInsnNode f){
                if(op!=GETSTATIC||!(f.owner.equals(c.name)&&constants.contains(f.name+":"+f.desc)
                    ||f.owner.equals(STATE)&&f.desc.equals("L"+STATE+";")&&Set.of("IN","OUT","ACTIVE","IDLE","COOLDOWN").contains(f.name)))return false;
            }else if(i instanceof LdcInsnNode ldc){if(!(ldc.cst instanceof Number||ldc.cst instanceof String))return false;}
            else if(!(op<0||op>=NOP&&op<=SIPUSH||op>=ILOAD&&op<=ALOAD||op>=ISTORE&&op<=ASTORE||
                op>=POP&&op<=SWAP||op>=IADD&&op<=DCMPG))return false;
            if(branch>=0){int s=branch*2;if(!seen[s]){seen[s]=true;todo[top++]=s;}}
            if(next>=0){if(next>=len)return false;int s=next*2+(nextZero?1:0);if(!seen[s]){seen[s]=true;todo[top++]=s;}}
        }
        return true;
    }
}
