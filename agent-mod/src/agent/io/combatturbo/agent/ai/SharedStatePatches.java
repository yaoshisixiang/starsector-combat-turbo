package io.combatturbo.agent.ai;

import io.combatturbo.agent.CombatPatch;
import io.combatturbo.agent.MatchPlan;
import io.combatturbo.agent.VersionProfile;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

/** Profile-specific guards. No transformed signature or field name is changed. */
public final class SharedStatePatches implements Opcodes {
    private static final String ROOT = "com/fs/starfarer/";
    static String helper(VersionProfile p){return ROOT+"combat/ai/"+(p.isRc10()?"N":"OO0O");}
    static String hulkCache(VersionProfile p){return p.isRc10()?"\u00d200000":"new";}
    private static String attackFlag(VersionProfile p){return p.isRc10()?"\u00f400000":"null";}
    private static String bounds(VersionProfile p){return ROOT+"combat/E/"+(p.isRc10()?"String":"o0OO");}
    private static final String ATTACK = ROOT + "combat/ai/attack/AttackAIModule";
    private static final String ENTITY = ROOT + "combat/entities/BaseEntity";
    private static final String STATS = ROOT + "api/combat/";
    private static final String PROFILER = "com/fs/profiler/Profiler";
    private static final String RT = "io/combatturbo/agent/ai/SharedStateRuntime";
    private static final String W4 = "io/combatturbo/agent/ai/Wave4IsolationRuntime";
    private static final String FROZEN_AI_FLAGS_DESC = "(Ljava/lang/Object;)Ljava/lang/Object;";
    private static final String LIST = "Ljava/util/List;";
    static final String FLAGS=STATS+"ShipwideAIFlags", SHIP=ROOT+"combat/entities/Ship", SD="L"+SHIP+";";
    static final String KEY="L"+FLAGS+"$AIFlags;";
    // Pin overloads. No replacement map, wrapper or serialized field layout change.
    static final java.util.Set<String> FLAG_OPS=java.util.Set.of("unsetFlag("+KEY+")V","setFlag("+KEY+")V","setFlag("+KEY+"F)V",
        "setFlag("+KEY+"FLjava/lang/Object;)V","getCustom("+KEY+")Ljava/lang/Object;","removeFlag("+KEY+")V","advance(F)V","hasFlag("+KEY+")Z");
    private SharedStatePatches() {}

    public static List<CombatPatch> patches() {
        return List.of(new Guard("profiler", PROFILER), new Guard("oo0o", null), new Guard("attack-flag", ATTACK),
                new Guard("bounds", ENTITY), new Guard("mutable-stat", STATS + "MutableStat"),
                new Guard("stat-bonus", STATS + "StatBonus"),new Guard("ai-flags",FLAGS),new Guard("ship-target",SHIP),
                new CollectionGuardPatch("custom-data",CollectionGuardPatch.ENGINE),
                new CollectionGuardPatch("timeout-map",CollectionGuardPatch.TIMEOUT),
                new CollectionGuardPatch("dynamic-stats",CollectionGuardPatch.DYNAMIC),new BehaviorCommitPatch());
    }
    private record HulkAccess(Field cache, Class<?> ship, Method getObjects, Method getList,
                              Method fighter, Method hulk, Method slot, Method targetable) {}
    private static final ClassValue<HulkAccess> HULKS = new ClassValue<>() {
        @Override protected HulkAccess computeValue(Class<?> engine) {
            try {
                ClassLoader loader = engine.getClassLoader();
                VersionProfile profile=VersionProfile.detect(loader);
                if(profile==VersionProfile.UNKNOWN)throw new IllegalStateException("Unknown hulk-cache profile");
                Field cache = java.util.Arrays.stream(Class.forName(helper(profile).replace('/', '.'), true, loader).getDeclaredFields())
                    .filter(f->f.getName().equals(hulkCache(profile)) && f.getType()==List.class
                        && java.lang.reflect.Modifier.isStatic(f.getModifiers())).findFirst().orElseThrow();
                cache.setAccessible(true);
                Class<?> ship = Class.forName((ROOT + "combat/entities/Ship").replace('/', '.'), false, loader);
                Method objects = engine.getMethod("getObjects");
                return new HulkAccess(cache, ship, objects, objects.getReturnType().getMethod("getList", Class.class),
                    ship.getMethod("isFighter"), ship.getMethod("isHulk"), ship.getMethod("getStationSlot"),
                    ship.getMethod("isTargetable"));
            } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
        }
    };
    /** Owner, before batch publication. Preserve existing RC8 cache lifetime and list order.
     * Bounds use private, deep-cloned geometry on first access, not repeated writes to a shared polygon. */
    public static boolean prewarm(Object engine, Object[] orderedEntities, int entityCount) {
        try {
            HulkAccess a = HULKS.get(engine.getClass());
            if (a.cache().get(null) != null) return true;
            List<?> ships = (List<?>) a.getList().invoke(a.getObjects().invoke(engine), a.ship());
            ArrayList<Object> snapshot = new ArrayList<>();
            for (Object ship : ships) {
                if (!(boolean) a.fighter().invoke(ship) &&
                        (((boolean) a.hulk().invoke(ship) && a.slot().invoke(ship) == null) ||
                          !(boolean) a.targetable().invoke(ship))) snapshot.add(ship);
            }
            a.cache().set(null, snapshot);
            return true;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) { return false; }
    }

    private static final String CANONICAL_DESC="(Ljava/util/Map;Ljava/lang/String;Ljava/lang/Class;)Ljava/lang/Object;";
    private static MethodNode flagshipFallback(ClassNode n){
        var hits=n.methods.stream().filter(m->(m.access&ACC_STATIC)!=0&&m.desc.equals("("+SD+")L"+FLAGS+";")
            &&java.util.Arrays.stream(m.instructions.toArray()).filter(i->i instanceof LdcInsnNode l&&"nonAI_SAIF_".equals(l.cst)).count()==1).toList();
        return hits.size()==1?hits.get(0):null;
    }
    // Locate and verify the complete vanilla get/type-check/create/put tail.
    // No wrapper is taken around earlier calls to Basic/Fighter/Drone/Mod AI.
    private static List<AbstractInsnNode> fallbackTail(MethodNode m){
        if(m==null)return List.of();
        var ins=java.util.Arrays.stream(m.instructions.toArray()).filter(i->i.getOpcode()>=0).toList();
        int start=-1;
        for(int i=0;i<ins.size();i++)if(ins.get(i) instanceof LdcInsnNode l&&"nonAI_SAIF_".equals(l.cst))start=i;
        if(start<0||ins.size()-start!=31)return List.of();
        var tail=ins.subList(start+7,ins.size());
        int[] expected={INVOKESTATIC,INVOKEVIRTUAL,ALOAD,INVOKEINTERFACE,ASTORE,ALOAD,INSTANCEOF,IFEQ,
            ALOAD,CHECKCAST,ARETURN,NEW,DUP,INVOKESPECIAL,ASTORE,INVOKESTATIC,INVOKEVIRTUAL,ALOAD,ALOAD,
            INVOKEINTERFACE,POP,ALOAD,CHECKCAST,ARETURN};
        if(tail.size()!=expected.length)return List.of();
        for(int i=0;i<expected.length;i++)if(tail.get(i).getOpcode()!=expected[i])return List.of();
        for(int i:new int[]{0,15})if(!(tail.get(i) instanceof MethodInsnNode x)||!x.owner.equals(CollectionGuardPatch.ENGINE)
            ||!x.name.equals("getInstance")||!x.desc.equals("()L"+CollectionGuardPatch.ENGINE+";"))return List.of();
        for(int i:new int[]{1,16})if(!(tail.get(i) instanceof MethodInsnNode x)||!x.owner.equals(CollectionGuardPatch.ENGINE)
            ||!x.name.equals("getCustomData")||!x.desc.equals(CollectionGuardPatch.CUSTOM_GET))return List.of();
        for(int i:new int[]{6,9,11,22})if(!(tail.get(i) instanceof TypeInsnNode x)||!x.desc.equals(FLAGS))return List.of();
        if(!(tail.get(3) instanceof MethodInsnNode g)||!g.owner.equals("java/util/Map")||!g.name.equals("get")
            ||!(tail.get(19) instanceof MethodInsnNode p)||!p.owner.equals("java/util/Map")||!p.name.equals("put"))return List.of();
        return tail;
    }
    private static void patchFallback(MethodNode m){
        var tail=fallbackTail(m);
        if(tail.isEmpty())throw new IllegalStateException("nonAI_SAIF fallback changed");
        InsnList replacement=new InsnList();
        replacement.add(tail.get(0).clone(null));
        replacement.add(tail.get(1).clone(null));
        replacement.add(tail.get(2).clone(null));
        replacement.add(new LdcInsnNode(org.objectweb.asm.Type.getObjectType(FLAGS)));
        replacement.add(call("canonicalNonAiFlags",CANONICAL_DESC));
        replacement.add(new TypeInsnNode(CHECKCAST,FLAGS));
        replacement.add(new InsnNode(ARETURN));
        m.instructions.insertBefore(tail.get(0),replacement);
        for(var i:tail)m.instructions.remove(i);
    }
    /** The sprite corridor pins the whole incoming Ship class. A registry shared by multiple
     * active engines must meet the strictest claimant; a fresh registry starts unclaimed.
     * Only the Ship operand is affected, not DynamicStats or FleetMember. */
    private static final class GuardMode {volatile boolean pinnedShip;}
    public static void bindSpriteRequest(CombatPatch patch, boolean explicitSprite) {
        if(explicitSprite && patch instanceof Guard g && SHIP.equals(g.owner))g.mode.pinnedShip=true;
    }
    private record Guard(String name, String owner, GuardMode mode) implements CombatPatch {
        Guard(String name,String owner){this(name,owner,new GuardMode());}
        public String id() { return "wave4-ai-guard-" + name; }
        public String description() { return "Wave 4 RC8 shared state: " + name; }
        public boolean defaultEnabled() { return false; }
        private String target(){return owner==null?helper(VersionProfile.current()):owner;}
        private boolean helperGuard(){return owner==null;}
        public boolean targetCandidateFilter(String className) { return target().equals(className); }
        public MatchPlan inspect(ClassNode n) {
            var profile=VersionProfile.current();
            return target().equals(n.name) && (!(helperGuard()||ATTACK.equals(owner)||ENTITY.equals(owner)||SHIP.equals(owner))||profile!=VersionProfile.UNKNOWN)
                && shape(n) && (!SHIP.equals(owner)||rawGetAIFlags(n)) && (!helperGuard()||!fallbackTail(flagshipFallback(n)).isEmpty()) ? MatchPlan.hit(name, target()) : MatchPlan.miss(id() + ": "+profile+" write/read contract changed");
        }
        @Override public MatchPlan inspectDependencies(ClassLoader loader,ClassNode input,MatchPlan plan) {
            if(loader!=ClassLoader.getSystemClassLoader())return MatchPlan.miss(id()+": non-system guard carrier");
            try {
                return Class.forName(RT.replace('/','.'),false,loader)==SharedStateRuntime.class
                    ? plan : MatchPlan.miss(id()+": wrong guard bridge");
            } catch(ClassNotFoundException | LinkageError e){return MatchPlan.miss(id()+": guard bridge not visible");}
        }
        private boolean shape(ClassNode n) {
            var profile=VersionProfile.current();
            String ai=helper(profile), bounds=bounds(profile), boundsGet="()L"+bounds+";";
            String cache=hulkCache(profile), flag=attackFlag(profile);
            if(FLAGS.equals(owner))return fields(n,"flags","Ljava/util/Map;")==1
                &&n.methods.stream().filter(m->!m.name.startsWith("<")).count()==FLAG_OPS.size()
                &&n.methods.stream().filter(m->!m.name.startsWith("<")).allMatch(m->FLAG_OPS.contains(m.name+m.desc)&&(m.access&(ACC_STATIC|ACC_ABSTRACT|ACC_NATIVE))==0);
            if(SHIP.equals(owner))return n.fields.stream().filter(f->f.name.equals("shipTarget")&&f.desc.equals(SD)&&(f.access&(ACC_STATIC|ACC_FINAL))==0).count()==1
                &&total(n,GETFIELD,SHIP,"shipTarget",SD)>0&&total(n,PUTFIELD,SHIP,"shipTarget",SD)>0
                &&aiFlagsMethod(n)!=null&&(rawGetAIFlags(n)||patchedGetAIFlags(n));
            if (PROFILER.equals(owner)) return profileMethods(n).size() == 2;
            if (ENTITY.equals(owner)) {
                MethodNode m = method(n, "getExactBounds", boundsGet);
                return m != null && count(m, GETFIELD, ENTITY, "bounds", "L" + bounds + ";") == 1
                    && opCount(m, ARETURN) == 1;
            }
            if (ATTACK.equals(owner)) return total(n, PUTSTATIC, ai, flag, "Z") == 2
                &&total(n, GETSTATIC, ai, flag, "Z")==0;
            if (helperGuard()) {
                String[] f = scratchFields(n);
                return f != null && fields(n, cache, LIST) == 1
                    && total(n, GETSTATIC, ai, cache, LIST) == 3
                    && total(n, PUTSTATIC, ai, cache, LIST) == 3
                    && fields(n,flag,"Z")==1 && total(n, GETSTATIC, ai, flag, "Z") == 1
                    && total(n, PUTSTATIC, ai, flag, "Z") == 1
                    && n.methods.stream().filter(m->m.name.equals("<clinit>"))
                        .mapToInt(m->count(m,PUTSTATIC,ai,flag,"Z")).sum()==1;
            }
            MethodNode m = method(n, "recompute", "()V");
            if (m == null || (m.access & ACC_PRIVATE) == 0 || fields(n, "needsRecompute", "Z") != 1
                    || count(m, PUTFIELD, owner, "needsRecompute", "Z") != 1) return false;
            long readers = n.methods.stream().filter(m0 -> count(m0, GETFIELD, owner, "needsRecompute", "Z") == 1 &&
                hasCall(m0, owner, "recompute", "()V")).count();
            return readers == 5;
        }
        public void apply(ClassNode n, MatchPlan plan) {
            var profile=VersionProfile.current();
            String ai=helper(profile), bounds=bounds(profile), boundsGet="()L"+bounds+";";
            if (!shape(n) || (SHIP.equals(owner) && !rawGetAIFlags(n))) throw new IllegalStateException(id());
            if(helperGuard())patchFallback(flagshipFallback(n));
            if(FLAGS.equals(owner)){
                for(var m:n.methods){
                    String sig=m.name+m.desc;
                    if(!FLAG_OPS.contains(sig))continue;
                    m.access|=ACC_SYNCHRONIZED;
                    if(sig.equals("hasFlag("+KEY+")Z")){
                        LabelNode orig=new LabelNode();
                        InsnList g=new InsnList();
                        g.add(new VarInsnNode(ALOAD,0));g.add(new VarInsnNode(ALOAD,1));
                        g.add(call("foreignHasFlag","(Ljava/lang/Object;Ljava/lang/Object;)I"));
                        g.add(new InsnNode(DUP));g.add(new JumpInsnNode(IFLT,orig));
                        g.add(new InsnNode(IRETURN));g.add(orig);g.add(new InsnNode(POP));
                        m.instructions.insert(g);
                    }else if(sig.equals("getCustom("+KEY+")Ljava/lang/Object;")){
                        LabelNode orig=new LabelNode();
                        InsnList g=new InsnList();
                        g.add(new VarInsnNode(ALOAD,0));g.add(new VarInsnNode(ALOAD,1));
                        g.add(call("foreignGetCustom","(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"));
                        g.add(new InsnNode(DUP));
                        g.add(new FieldInsnNode(GETSTATIC,RT,"NO_SNAPSHOT","Ljava/lang/Object;"));
                        g.add(new JumpInsnNode(IF_ACMPEQ,orig));
                        g.add(new InsnNode(ARETURN));g.add(orig);g.add(new InsnNode(POP));
                        m.instructions.insert(g);
                    }else if(!sig.equals("setFlag("+KEY+"F)V")){
                        InsnList g=new InsnList();
                        g.add(new VarInsnNode(ALOAD,0));g.add(new VarInsnNode(ALOAD,0));
                        g.add(new FieldInsnNode(GETFIELD,FLAGS,"flags","Ljava/util/Map;"));
                        g.add(call("beforeFlagsWrite","(Ljava/lang/Object;Ljava/util/Map;)V"));
                        m.instructions.insert(g);
                    }
                }
                return;
            }
            if(SHIP.equals(owner)){
                // Same Ship carrier as the required guard. Keep a single legitimate owner; frozen
                // render diagnostics revalidate their independent executable projection on this class.
                var dynamic=new DynamicFastPatch(SHIP);
                if(!mode.pinnedShip && dynamic.targetCandidateFilter(n.name)){
                    var dp=dynamic.inspect(n);
                    if(dp.matched())dynamic.apply(n,dp);
                }
                n.fields.stream().filter(f->f.name.equals("shipTarget")&&f.desc.equals(SD)).findFirst().orElseThrow().access|=ACC_VOLATILE;
                for(MethodNode m:n.methods){
                    if(m.name.equals("<init>")||m.name.equals("<clinit>"))continue;
                    for(AbstractInsnNode insn:m.instructions.toArray()){
                        if(!(insn instanceof FieldInsnNode f)||!SHIP.equals(f.owner)||!"shipTarget".equals(f.name)||!SD.equals(f.desc))continue;
                        if(f.getOpcode()==PUTFIELD){
                            InsnList pre=new InsnList();
                            pre.add(new InsnNode(DUP2));
                            pre.add(new InsnNode(POP));
                            pre.add(new InsnNode(DUP));
                            pre.add(new FieldInsnNode(GETFIELD,SHIP,"shipTarget",SD));
                            pre.add(call("beforeShipTargetWrite","(Ljava/lang/Object;Ljava/lang/Object;)V"));
                            m.instructions.insertBefore(f,pre);
                        }else if(f.getOpcode()==GETFIELD){
                            m.instructions.insertBefore(f,new InsnNode(DUP));
                            InsnList post=new InsnList();
                            post.add(call("afterShipTargetRead","(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;"));
                            post.add(new TypeInsnNode(CHECKCAST,SHIP));
                            m.instructions.insert(f,post);
                        }
                    }
                }
                MethodNode flags=aiFlagsMethod(n);
                if(flags==null||!rawGetAIFlags(n))throw new IllegalStateException(id());
                LabelNode original=new LabelNode(), hit=new LabelNode();
                InsnList gate=new InsnList();
                gate.add(new FieldInsnNode(GETSTATIC,W4,"FROZEN_ACTIVE","Z"));
                gate.add(new JumpInsnNode(IFEQ,original));
                gate.add(new VarInsnNode(ALOAD,0));
                gate.add(new MethodInsnNode(INVOKESTATIC,W4,"lookupFrozenAiFlags",FROZEN_AI_FLAGS_DESC,false));
                gate.add(new InsnNode(DUP));
                gate.add(new FieldInsnNode(GETSTATIC,W4,"NO_FLAGS_SNAPSHOT","Ljava/lang/Object;"));
                gate.add(new JumpInsnNode(IF_ACMPNE,hit));
                gate.add(new InsnNode(POP));
                gate.add(new JumpInsnNode(GOTO,original));
                gate.add(hit);
                gate.add(new TypeInsnNode(CHECKCAST,FLAGS));
                gate.add(new InsnNode(ARETURN));
                gate.add(original);
                flags.instructions.insert(gate);
                flags.maxStack=Math.max(flags.maxStack,4);
                return;
            }
            if (PROFILER.equals(owner)) {
                for (MethodNode m : profileMethods(n)) {
                    LabelNode original = new LabelNode();
                    InsnList gate = new InsnList();
                    gate.add(call("parallelCall", "()Z")); gate.add(new JumpInsnNode(IFEQ, original));
                    gate.add(new InsnNode(RETURN)); gate.add(original);
                    m.instructions.insert(gate);
                }
            } else if (ENTITY.equals(owner)) {
                MethodNode m = method(n, "getExactBounds", boundsGet);
                for (AbstractInsnNode insn : m.instructions.toArray()) if (insn.getOpcode() == ARETURN) {
                    InsnList cast = new InsnList();
                    cast.add(call("boundsView", "(Ljava/lang/Object;)Ljava/lang/Object;"));
                    cast.add(new TypeInsnNode(CHECKCAST, bounds));
                    m.instructions.insertBefore(insn, cast);
                }
            } else if (helperGuard() || ATTACK.equals(owner)) {
                String[] f = helperGuard() ? scratchFields(n) : null;
                for (MethodNode m : n.methods) if (!m.name.equals("<clinit>")) {
                    for (AbstractInsnNode insn : m.instructions.toArray()) if (insn instanceof FieldInsnNode access
                            && access.owner.equals(ai)) {
                        boolean get = access.getOpcode() == GETSTATIC;
                        boolean flag = access.name.equals(attackFlag(profile)) && access.desc.equals("Z");
                        boolean scratch = f != null && access.desc.equals("F") &&
                            (access.name.equals(f[0]) || access.name.equals(f[1]));
                        if (!flag && !scratch) continue;
                        String tag = flag ? "AttackFlag" : access.name.equals(f[0]) ? "First" : "Second";
                        String type = flag ? "Z" : "F";
                        // The original value is already on the operand stack for PUTSTATIC.
                        LabelNode original = new LabelNode(), end = new LabelNode();
                        InsnList gate = new InsnList();
                        gate.add(call("parallelCall", "()Z")); gate.add(new JumpInsnNode(IFEQ, original));
                        gate.add(call((get ? "get" : "set") + tag, get ? "()" + type : "(" + type + ")V"));
                        gate.add(new JumpInsnNode(GOTO, end)); gate.add(original);
                        m.instructions.insertBefore(access, gate); m.instructions.insert(access, end);
                    }
                }
            } else {
                for (FieldNode f : n.fields) if (f.name.equals("needsRecompute") && f.desc.equals("Z"))
                    f.access |= ACC_VOLATILE;
                // Stock modifier entry points update the same receiver's map walked by recompute.
                // No lock is taken over another stat or arbitrary plugin callback. An escaped raw
                // modifier map is not protected; worker admission excludes mod scripts and tempLAS.
                for(MethodNode writer:n.methods)if(localModifier(writer))writer.access|=ACC_SYNCHRONIZED;
                // Keep cached reads lock-free, synchronize the dirty slow path and recheck under lock.
                MethodNode m = method(n, "recompute", "()V");
                m.access |= ACC_SYNCHRONIZED;
                LabelNode dirty = new LabelNode();
                InsnList recheck = new InsnList();
                recheck.add(new VarInsnNode(ALOAD, 0));
                recheck.add(new FieldInsnNode(GETFIELD, owner, "needsRecompute", "Z"));
                recheck.add(new JumpInsnNode(IFNE, dirty)); recheck.add(new InsnNode(RETURN)); recheck.add(dirty);
                m.instructions.insert(recheck);
            }
        }
        public boolean postVerify(ClassNode n) {
            String boundsGet="()L"+bounds(VersionProfile.current())+";";
            if (!shape(n)) return false;
            if(FLAGS.equals(owner))return n.methods.stream().filter(m->FLAG_OPS.contains(m.name+m.desc)).allMatch(m->(m.access&ACC_SYNCHRONIZED)!=0)
                &&calls(n,"beforeFlagsWrite","(Ljava/lang/Object;Ljava/util/Map;)V")==5
                &&calls(n,"foreignHasFlag","(Ljava/lang/Object;Ljava/lang/Object;)I")==1
                &&calls(n,"foreignGetCustom","(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;")==1;
            if(SHIP.equals(owner))return n.fields.stream().anyMatch(f->f.name.equals("shipTarget")&&f.desc.equals(SD)&&(f.access&ACC_VOLATILE)!=0)
                &&calls(n,"beforeShipTargetWrite","(Ljava/lang/Object;Ljava/lang/Object;)V")>0
                &&calls(n,"afterShipTargetRead","(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;")>0
                &&verifyGetAIFlagsPatched(n);
            if (PROFILER.equals(owner)) return profileMethods(n).stream().allMatch(m -> hasCall(m, RT, "parallelCall", "()Z"));
            if (ENTITY.equals(owner)) return hasCall(method(n, "getExactBounds", boundsGet), RT,
                    "boundsView", "(Ljava/lang/Object;)Ljava/lang/Object;");
            if (ATTACK.equals(owner)) return calls(n, "setAttackFlag", "(Z)V") == 2;
            if (helperGuard()) return flagshipFallback(n)!=null
                    && hasCall(flagshipFallback(n),RT,"canonicalNonAiFlags",CANONICAL_DESC)
                    && calls(n,"canonicalNonAiFlags",CANONICAL_DESC)==1
                    && java.util.Arrays.stream(flagshipFallback(n).instructions.toArray()).noneMatch(i->i instanceof MethodInsnNode x&&x.owner.equals("java/util/Map"))
                    && calls(n, "getAttackFlag", "()Z") == 1 && calls(n, "getFirst", "()F") == 2 && calls(n, "getSecond", "()F") == 1
                    && calls(n, "setFirst", "(F)V") == 4 && calls(n, "setSecond", "(F)V") == 2;
            return n.methods.stream().filter(SharedStatePatches::localModifier).allMatch(m->(m.access&ACC_SYNCHRONIZED)!=0)
                &&(method(n, "recompute", "()V").access & ACC_SYNCHRONIZED) != 0 &&
                    n.fields.stream().anyMatch(f -> f.name.equals("needsRecompute") && (f.access & ACC_VOLATILE) != 0);
        }
    }
    private static boolean localModifier(MethodNode m){
        return (m.access&(ACC_STATIC|ACC_NATIVE|ACC_ABSTRACT))==0&&m.desc.endsWith(")V")&&
            (m.name.startsWith("modify")||m.name.startsWith("unmodify")||m.name.equals("setBaseValue"));
    }
    private static List<MethodNode> profileMethods(ClassNode n) {
        return n.methods.stream().filter(m -> (m.access & ACC_STATIC) != 0 &&
            ((m.desc.equals("(Ljava/lang/String;)V") && hasCall(m, "java/util/List", "add", "(Ljava/lang/Object;)Z")) ||
             (m.desc.equals("()V") && hasCall(m, "java/util/List", "remove", "(I)Ljava/lang/Object;")))).toList();
    }
    private static String[] scratchFields(ClassNode n) {
        boolean rc10=VersionProfile.current().isRc10();
        String a=rc10?"void":"\u00d800000", b=rc10?"String":"\u00d400000",
            third=rc10?"\u00d500000":"class";
        return scratch(n,a,2,5)&&scratch(n,b,1,3)&&scratch(n,third,1,1)
            ? new String[]{a,b} : null;
    }
    private static boolean scratch(ClassNode n,String field,int reads,int writes){
        return n.fields.stream().filter(f->f.name.equals(field)&&f.desc.equals("F")
                &&(f.access&(ACC_STATIC|ACC_FINAL))==ACC_STATIC).count()==1
            &&total(n,GETSTATIC,n.name,field,"F")==reads&&total(n,PUTSTATIC,n.name,field,"F")==writes;
    }
    private static int fields(ClassNode n, String name, String d) {
        return (int) n.fields.stream().filter(f -> f.name.equals(name) && f.desc.equals(d)).count();
    }
    private static MethodNode method(ClassNode n, String name, String d) {
        return n.methods.stream().filter(m -> m.name.equals(name) && m.desc.equals(d)).findFirst().orElse(null);
    }
    private static int opCount(MethodNode m, int op) {
        int k = 0;
        for (AbstractInsnNode i : m.instructions) if (i.getOpcode() == op) ++k;
        return k;
    }
    private static int total(ClassNode n, int op, String owner, String field, String d) {
        return n.methods.stream().mapToInt(m -> count(m, op, owner, field, d)).sum();
    }
    private static int count(MethodNode m, int op, String owner, String field, String d) {
        int k = 0;
        for (AbstractInsnNode i : m.instructions) if (i instanceof FieldInsnNode f &&
                f.getOpcode() == op && f.owner.equals(owner) && f.name.equals(field) && f.desc.equals(d)) ++k;
        return k;
    }
    private static int calls(ClassNode n, String name, String desc) {
        int k = 0;
        for (MethodNode m : n.methods) for (AbstractInsnNode a : m.instructions)
            if (a instanceof MethodInsnNode i && RT.equals(i.owner) && i.name.equals(name) && i.desc.equals(desc)) ++k;
        return k;
    }
    private static boolean hasCall(MethodNode m, String owner, String name, String d) {
        for (AbstractInsnNode i : m.instructions) if (i instanceof MethodInsnNode call &&
            call.owner.equals(owner) && call.name.equals(name) && call.desc.equals(d)) return true;
        return false;
    }
    private static MethodNode aiFlagsMethod(ClassNode n) {
        var ms=n.methods.stream().filter(m->m.name.equals("getAIFlags")&&m.desc.equals("()L"+FLAGS+";")).toList();
        return ms.size()==1&&(ms.get(0).access&(ACC_STATIC|ACC_ABSTRACT))==0?ms.get(0):null;
    }
    private static List<AbstractInsnNode> opcodes(MethodNode m) {
        return java.util.Arrays.stream(m.instructions.toArray()).filter(i->i.getOpcode()>=0).toList();
    }
    private static boolean isAiFlagsField(AbstractInsnNode i, String name, String d) {
        return i instanceof FieldInsnNode f&&f.getOpcode()==GETSTATIC&&W4.equals(f.owner)
            &&f.name.equals(name)&&f.desc.equals(d);
    }
    private static boolean isAiFlagsCall(AbstractInsnNode i, String name, String d) {
        return i instanceof MethodInsnNode c&&c.getOpcode()==INVOKESTATIC&&W4.equals(c.owner)
            &&c.name.equals(name)&&c.desc.equals(d)&&!c.itf;
    }
    private static boolean isHelperAiFlagsCall(AbstractInsnNode i, String ai) {
        return i instanceof MethodInsnNode c&&c.getOpcode()==INVOKESTATIC&&c.owner.equals(ai)
            &&c.desc.equals("("+SD+")L"+FLAGS+";")&&!c.itf;
    }
    private static boolean isAloadZero(AbstractInsnNode i) {
        return i instanceof VarInsnNode v&&v.getOpcode()==ALOAD&&v.var==0;
    }
    private static boolean rawGetAIFlags(ClassNode n) {
        MethodNode m=aiFlagsMethod(n);
        if(m==null)return false;
        var ins=opcodes(m);
        return ins.size()==3&&isAloadZero(ins.get(0))
            &&isHelperAiFlagsCall(ins.get(1),helper(VersionProfile.current()))
            &&ins.get(2).getOpcode()==ARETURN;
    }
    private static boolean patchedGetAIFlags(ClassNode n) {
        MethodNode m=aiFlagsMethod(n);
        if(m==null)return false;
        var ins=opcodes(m);
        if(ins.size()!=14)return false;
        int[] expected={GETSTATIC,IFEQ,ALOAD,INVOKESTATIC,DUP,GETSTATIC,IF_ACMPNE,POP,GOTO,CHECKCAST,ARETURN,ALOAD,INVOKESTATIC,ARETURN};
        for(int i=0;i<expected.length;i++)if(ins.get(i).getOpcode()!=expected[i])return false;
        return isAiFlagsField(ins.get(0),"FROZEN_ACTIVE","Z")
            &&isAiFlagsField(ins.get(5),"NO_FLAGS_SNAPSHOT","Ljava/lang/Object;")
            &&isAiFlagsCall(ins.get(3),"lookupFrozenAiFlags",FROZEN_AI_FLAGS_DESC)
            &&ins.get(9) instanceof TypeInsnNode t&&t.desc.equals(FLAGS)
            &&isAloadZero(ins.get(2))&&isAloadZero(ins.get(11))
            &&isHelperAiFlagsCall(ins.get(12),helper(VersionProfile.current()));
    }
    private static boolean verifyGetAIFlagsPatched(ClassNode n) {
        MethodNode m=aiFlagsMethod(n);
        if(m==null)return false;
        String ai=helper(VersionProfile.current());
        int lookups=0,helpers=0,frozen=0,marker=0;
        for(AbstractInsnNode i:opcodes(m)){
            if(isAiFlagsCall(i,"lookupFrozenAiFlags",FROZEN_AI_FLAGS_DESC))lookups++;
            if(isHelperAiFlagsCall(i,ai))helpers++;
            if(isAiFlagsField(i,"FROZEN_ACTIVE","Z"))frozen++;
            if(isAiFlagsField(i,"NO_FLAGS_SNAPSHOT","Ljava/lang/Object;"))marker++;
        }
        return opcodes(m).size()>=14&&lookups==1&&helpers==1&&frozen==1&&marker==1;
    }
    private static MethodInsnNode call(String name, String d) {
        return new MethodInsnNode(INVOKESTATIC, RT, name, d, false);
    }
}



