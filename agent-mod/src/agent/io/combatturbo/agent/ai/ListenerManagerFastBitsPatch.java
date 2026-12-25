package io.combatturbo.agent.ai;

import io.combatturbo.agent.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static io.combatturbo.agent.ai.DynamicFastPatch.*;

/**
 * Caches direct live List bucket references for WeaponRangeModifier and WeaponBaseRangeModifier
 * directly on CombatListenerManager (RC8 com/fs/starfarer/combat/O, RC10 com/fs/starfarer/combat/while),
 * bypassing synchronized ObjectRepository.getList() and HashMap lookups in both
 * hasListenerOfClass(Class) and getListeners(Class).
 *
 * Soundness by identity: ObjectRepository.lists binds each Class key to a single mutable ArrayList
 * for the lifetime of a CombatListenerManager (which never exposes ObjectRepository.clear()).
 * Caching the live List reference guarantees zero staleness under:
 *   - normal addListener / removeListener / removeListenerOfClass
 *   - external mutations to live lists returned by getListeners(Class) (add / iterator.remove / clear)
 *   - concurrent mutators / exceptions (no cached boolean bits to go stale)
 *   - deserialization (transient volatile List fields default to null and re-fetch live buckets)
 */
public final class ListenerManagerFastBitsPatch implements CombatPatch, Opcodes {
    public static final String ID = "ai-listener-manager-fastbits";
    static final String RC8 = "com/fs/starfarer/combat/O";
    static final String RC10 = "com/fs/starfarer/combat/while";
    static final String API = "com/fs/starfarer/api/combat/listeners/CombatListenerManagerAPI";
    static final String REPO = "com/fs/util/container/repo/ObjectRepository";
    static final String REPO_DESC = "L" + REPO + ";";
    static final String LIST_DESC = "Ljava/util/List;";
    static final String W_RANGE = "com/fs/starfarer/api/combat/listeners/WeaponRangeModifier";
    static final String W_BASE = "com/fs/starfarer/api/combat/listeners/WeaponBaseRangeModifier";
    static final String RUNTIME = "io/combatturbo/agent/ai/ListenerFastBitsRuntime";
    static final String RANGE_FIELD = "io$ct$rangeList";
    static final String BASE_FIELD = "io$ct$baseList";
    static final int FIELD_FLAGS = ACC_PRIVATE | ACC_TRANSIENT | ACC_SYNTHETIC | ACC_VOLATILE;
    static final Set<String> EXPECTED_METHODS = Set.of(
        "<init>()V",
        "addListener(Ljava/lang/Object;)V",
        "hasListener(Ljava/lang/Object;)Z",
        "removeListener(Ljava/lang/Object;)V",
        "removeListenerOfClass(Ljava/lang/Class;)V",
        "hasListenerOfClass(Ljava/lang/Class;)Z",
        "getListeners(Ljava/lang/Class;)Ljava/util/List;",
        "isEmpty()Z"
    );

    public String id() { return ID; }
    public String description() { return "Cache live weapon-range bucket List references on CombatListenerManager (zero-staleness)"; }
    public boolean defaultEnabled() { return true; }

    public boolean targetCandidateFilter(String name) {
        VersionProfile p = VersionProfile.current();
        if (p == VersionProfile.UNKNOWN) return false;
        return (p.isRc10() ? RC10 : RC8).equals(name);
    }

    public MatchPlan inspect(ClassNode n) {
        try {
            if (!targetCandidateFilter(n.name)) return MatchPlan.miss(ID + ": unexpected class " + n.name);
            if (!"java/lang/Object".equals(n.superName) || !List.of(API).equals(n.interfaces))
                return MatchPlan.miss(ID + ": header drift");
            if (n.fields.size() != 1) return MatchPlan.miss(ID + ": field count " + n.fields.size());
            FieldNode rf = n.fields.get(0);
            if ((rf.access & (ACC_PRIVATE | ACC_STATIC | ACC_FINAL)) != ACC_PRIVATE || !REPO_DESC.equals(rf.desc))
                return MatchPlan.miss(ID + ": repo field drift");
            Set<String> seen = new HashSet<>();
            for (MethodNode m : n.methods) {
                if (!m.tryCatchBlocks.isEmpty()) return MatchPlan.miss(ID + ": unexpected tryCatch in " + m.name);
                seen.add(m.name + m.desc);
            }
            if (!EXPECTED_METHODS.equals(seen)) return MatchPlan.miss(ID + ": method inventory drift");

            // Verify hasListenerOfClass exact vanilla shape.
            MethodNode has = method(n, "hasListenerOfClass", "(Ljava/lang/Class;)Z");
            List<AbstractInsnNode> ho = ops(has);
            if (ho.size() != 10
                || !(ho.get(0) instanceof VarInsnNode v0 && v0.getOpcode() == ALOAD && v0.var == 0)
                || !(ho.get(1) instanceof FieldInsnNode f1 && f1.getOpcode() == GETFIELD && f1.owner.equals(n.name) && f1.name.equals(rf.name) && f1.desc.equals(REPO_DESC))
                || !(ho.get(2) instanceof VarInsnNode v2 && v2.getOpcode() == ALOAD && v2.var == 1)
                || !call(ho.get(3), REPO, "getList", "(Ljava/lang/Class;)Ljava/util/List;")
                || !call(ho.get(4), "java/util/List", "isEmpty", "()Z")
                || ho.get(5).getOpcode() != IFEQ
                || ho.get(6).getOpcode() != ICONST_0
                || ho.get(7).getOpcode() != GOTO
                || ho.get(8).getOpcode() != ICONST_1
                || ho.get(9).getOpcode() != IRETURN) {
                return MatchPlan.miss(ID + ": hasListenerOfClass shape drift");
            }

            // Verify getListeners exact vanilla shape.
            MethodNode get = method(n, "getListeners", "(Ljava/lang/Class;)Ljava/util/List;");
            List<AbstractInsnNode> go = ops(get);
            if (go.size() != 5
                || !(go.get(0) instanceof VarInsnNode gv0 && gv0.getOpcode() == ALOAD && gv0.var == 0)
                || !(go.get(1) instanceof FieldInsnNode gf1 && gf1.getOpcode() == GETFIELD && gf1.owner.equals(n.name) && gf1.name.equals(rf.name) && gf1.desc.equals(REPO_DESC))
                || !(go.get(2) instanceof VarInsnNode gv2 && gv2.getOpcode() == ALOAD && gv2.var == 1)
                || !call(go.get(3), REPO, "getList", "(Ljava/lang/Class;)Ljava/util/List;")
                || go.get(4).getOpcode() != ARETURN) {
                return MatchPlan.miss(ID + ": getListeners shape drift");
            }

            return MatchPlan.hit(ID, rf.name);
        } catch (RuntimeException e) {
            return MatchPlan.miss(ID + ": " + e.getMessage());
        }
    }

    private static void emitHasBranch(InsnList il, String owner, String repoField,
                                      String iface, String cacheField, int shadowKind, LabelNode nextCheck) {
        LabelNode hit = new LabelNode();
        LabelNode retTrue = new LabelNode();
        LabelNode retDone = new LabelNode();
        // if (c != <iface>.class) goto nextCheck;
        il.add(new VarInsnNode(ALOAD, 1));
        il.add(new LdcInsnNode(Type.getObjectType(iface)));
        il.add(new JumpInsnNode(IF_ACMPNE, nextCheck));
        // List l = this.<cacheField>;
        il.add(new VarInsnNode(ALOAD, 0));
        il.add(new FieldInsnNode(GETFIELD, owner, cacheField, LIST_DESC));
        il.add(new InsnNode(DUP));
        il.add(new VarInsnNode(ASTORE, 2));
        il.add(new JumpInsnNode(IFNONNULL, hit));
        // l = this.<repo>.getList(c); this.<cacheField> = l;
        il.add(new VarInsnNode(ALOAD, 0));
        il.add(new FieldInsnNode(GETFIELD, owner, repoField, REPO_DESC));
        il.add(new VarInsnNode(ALOAD, 1));
        il.add(new MethodInsnNode(INVOKEVIRTUAL, REPO, "getList", "(Ljava/lang/Class;)Ljava/util/List;", false));
        il.add(new InsnNode(DUP));
        il.add(new VarInsnNode(ASTORE, 2));
        il.add(new VarInsnNode(ALOAD, 0));
        il.add(new InsnNode(SWAP));
        il.add(new FieldInsnNode(PUTFIELD, owner, cacheField, LIST_DESC));
        // return !l.isEmpty();
        il.add(hit);
        il.add(new VarInsnNode(ALOAD, 2));
        il.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/List", "isEmpty", "()Z", true));
        il.add(new JumpInsnNode(IFEQ, retTrue));
        il.add(new InsnNode(ICONST_0));
        il.add(new JumpInsnNode(GOTO, retDone));
        il.add(retTrue);
        il.add(new InsnNode(ICONST_1));
        il.add(retDone);
        if (ListenerFastBitsRuntime.SHADOW) {
            il.add(new VarInsnNode(ISTORE, 3));
            il.add(new VarInsnNode(ALOAD, 0));
            il.add(new FieldInsnNode(GETFIELD, owner, repoField, REPO_DESC));
            il.add(new VarInsnNode(ALOAD, 1));
            il.add(new VarInsnNode(ILOAD, 3));
            il.add(new IntInsnNode(BIPUSH, shadowKind));
            il.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "shadowHas", "(Ljava/lang/Object;Ljava/lang/Class;ZI)Z", false));
        }
        il.add(new InsnNode(IRETURN));
    }

    private static void emitGetBranch(InsnList il, String owner, String repoField,
                                      String iface, String cacheField, int shadowKind, LabelNode nextCheck) {
        LabelNode hit = new LabelNode();
        // if (c != <iface>.class) goto nextCheck;
        il.add(new VarInsnNode(ALOAD, 1));
        il.add(new LdcInsnNode(Type.getObjectType(iface)));
        il.add(new JumpInsnNode(IF_ACMPNE, nextCheck));
        // List l = this.<cacheField>;
        il.add(new VarInsnNode(ALOAD, 0));
        il.add(new FieldInsnNode(GETFIELD, owner, cacheField, LIST_DESC));
        il.add(new InsnNode(DUP));
        il.add(new VarInsnNode(ASTORE, 2));
        il.add(new JumpInsnNode(IFNONNULL, hit));
        // l = this.<repo>.getList(c); this.<cacheField> = l;
        il.add(new VarInsnNode(ALOAD, 0));
        il.add(new FieldInsnNode(GETFIELD, owner, repoField, REPO_DESC));
        il.add(new VarInsnNode(ALOAD, 1));
        il.add(new MethodInsnNode(INVOKEVIRTUAL, REPO, "getList", "(Ljava/lang/Class;)Ljava/util/List;", false));
        il.add(new InsnNode(DUP));
        il.add(new VarInsnNode(ASTORE, 2));
        il.add(new VarInsnNode(ALOAD, 0));
        il.add(new InsnNode(SWAP));
        il.add(new FieldInsnNode(PUTFIELD, owner, cacheField, LIST_DESC));
        // return l;
        il.add(hit);
        if (ListenerFastBitsRuntime.SHADOW) {
            il.add(new VarInsnNode(ALOAD, 0));
            il.add(new FieldInsnNode(GETFIELD, owner, repoField, REPO_DESC));
            il.add(new VarInsnNode(ALOAD, 1));
            il.add(new VarInsnNode(ALOAD, 2));
            il.add(new IntInsnNode(BIPUSH, shadowKind));
            il.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "shadowGet", "(Ljava/lang/Object;Ljava/lang/Class;Ljava/util/List;I)Ljava/util/List;", false));
            il.add(new InsnNode(ARETURN));
        } else {
            il.add(new VarInsnNode(ALOAD, 2));
            il.add(new InsnNode(ARETURN));
        }
    }

    public void apply(ClassNode n, MatchPlan plan) {
        String repoField = n.fields.get(0).name;
        n.fields.add(new FieldNode(FIELD_FLAGS, RANGE_FIELD, LIST_DESC, null, null));
        n.fields.add(new FieldNode(FIELD_FLAGS, BASE_FIELD, LIST_DESC, null, null));

        // 1. Live-list fast path in hasListenerOfClass(Class)
        MethodNode has = method(n, "hasListenerOfClass", "(Ljava/lang/Class;)Z");
        AbstractInsnNode hasFirst = ops(has).get(0);
        LabelNode hasCheckBase = new LabelNode(), hasSlow = new LabelNode();
        InsnList hasFast = new InsnList();
        emitHasBranch(hasFast, n.name, repoField, W_RANGE, RANGE_FIELD, ListenerFastBitsRuntime.KIND_HAS_RANGE, hasCheckBase);
        hasFast.add(hasCheckBase);
        emitHasBranch(hasFast, n.name, repoField, W_BASE, BASE_FIELD, ListenerFastBitsRuntime.KIND_HAS_BASE, hasSlow);
        hasFast.add(hasSlow);
        if (ListenerFastBitsRuntime.SHADOW) {
            hasFast.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "shadowHasOther", "()V", false));
        }
        has.instructions.insertBefore(hasFirst, hasFast);
        has.maxStack = Math.max(has.maxStack, 5);
        has.maxLocals = Math.max(has.maxLocals, 4);

        // 2. Live-list fast path in getListeners(Class)
        MethodNode get = method(n, "getListeners", "(Ljava/lang/Class;)Ljava/util/List;");
        AbstractInsnNode getFirst = ops(get).get(0);
        LabelNode getCheckBase = new LabelNode(), getSlow = new LabelNode();
        InsnList getFast = new InsnList();
        emitGetBranch(getFast, n.name, repoField, W_RANGE, RANGE_FIELD, ListenerFastBitsRuntime.KIND_GET_RANGE, getCheckBase);
        getFast.add(getCheckBase);
        emitGetBranch(getFast, n.name, repoField, W_BASE, BASE_FIELD, ListenerFastBitsRuntime.KIND_GET_BASE, getSlow);
        getFast.add(getSlow);
        if (ListenerFastBitsRuntime.SHADOW) {
            getFast.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "shadowGetOther", "()V", false));
        }
        get.instructions.insertBefore(getFirst, getFast);
        get.maxStack = Math.max(get.maxStack, 5);
        get.maxLocals = Math.max(get.maxLocals, 3);
    }

    public boolean postVerify(ClassNode n) {
        boolean hasRangeField = n.fields.stream().filter(f -> RANGE_FIELD.equals(f.name) && LIST_DESC.equals(f.desc) && f.access == FIELD_FLAGS).count() == 1;
        boolean hasBaseField = n.fields.stream().filter(f -> BASE_FIELD.equals(f.name) && LIST_DESC.equals(f.desc) && f.access == FIELD_FLAGS).count() == 1;
        if (!hasRangeField || !hasBaseField) return false;

        MethodNode has = method(n, "hasListenerOfClass", "(Ljava/lang/Class;)Z");
        MethodNode get = method(n, "getListeners", "(Ljava/lang/Class;)Ljava/util/List;");
        if (has == null || get == null) return false;

        List<AbstractInsnNode> ho = ops(has);
        List<AbstractInsnNode> go = ops(get);
        boolean hasCaches = ho.stream().anyMatch(i -> i instanceof FieldInsnNode f && f.getOpcode() == GETFIELD && RANGE_FIELD.equals(f.name))
            && ho.stream().anyMatch(i -> i instanceof FieldInsnNode f && f.getOpcode() == GETFIELD && BASE_FIELD.equals(f.name))
            && ho.stream().filter(i -> call(i, REPO, "getList", "(Ljava/lang/Class;)Ljava/util/List;")).count() == 3;
        boolean getCaches = go.stream().anyMatch(i -> i instanceof FieldInsnNode f && f.getOpcode() == GETFIELD && RANGE_FIELD.equals(f.name))
            && go.stream().anyMatch(i -> i instanceof FieldInsnNode f && f.getOpcode() == GETFIELD && BASE_FIELD.equals(f.name))
            && go.stream().filter(i -> call(i, REPO, "getList", "(Ljava/lang/Class;)Ljava/util/List;")).count() == 3;
        return hasCaches && getCaches;
    }
}
