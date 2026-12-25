package io.combatturbo.agent.ai;

import io.combatturbo.agent.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static io.combatturbo.agent.ai.DynamicFastPatch.*;

/**
 * Caches Ship#isShuttlePod()Z on each Ship instance in a synthetic volatile long field
 * encoding ((gen << 2) | state), where state is 0=unknown, 1=false, 2=true and gen is
 * ShipShuttlePodRuntime.GEN.
 *
 * GEN is atomically bumped before and after every PUTFIELD to:
 *   - Ship.spec (all 5 sites, including non-this splitShip)
 *   - HullVariantSpec.hullVariantId (3 sites) and HullVariantSpec.hullSpec (1 site)
 *   - ShipHullSpec.<hullSize> (RC8 com/fs/starfarer/loading/specs/g, RC10 O00o; 2 sites)
 *
 * This closes both in-place variant/hull-spec mutation bypasses and concurrent read-compute-store
 * races, while defaulting to 0L (unknown) on new and deserialized instances.
 */
public final class ShipShuttlePodFastCachePatch implements CombatPatch, Opcodes {
    public static final String ID = "ai-ship-shuttlepod-cache";
    static final String SHIP = "com/fs/starfarer/combat/entities/Ship";
    static final String SPEC_FIELD = "spec";
    static final String SPEC_OWNER = "com/fs/starfarer/loading/specs/HullVariantSpec";
    static final String SPEC_DESC = "L" + SPEC_OWNER + ";";
    static final String HULL_SPEC_RC8 = "com/fs/starfarer/loading/specs/g";
    static final String HULL_SPEC_RC10 = "com/fs/starfarer/loading/specs/O00o";
    static final String HULL_SIZE_OWNER = "com/fs/starfarer/api/combat/ShipAPI$HullSize";
    static final String HULL_SIZE_DESC = "L" + HULL_SIZE_OWNER + ";";
    static final String RUNTIME = "io/combatturbo/agent/ai/ShipShuttlePodRuntime";
    static final String STATE_FIELD = "io$ct$shuttleState";
    static final String STATE_DESC = "J";
    static final int STATE_FLAGS = ACC_PRIVATE | ACC_TRANSIENT | ACC_SYNTHETIC | ACC_VOLATILE;
    static final String SHUTTLE_VARIANT_ID = "shuttlepod_xfer";

    @Override
    public String id() { return ID; }

    @Override
    public String description() {
        return "Cache Ship#isShuttlePod()Z with monotonic generation guard across Ship, HullVariantSpec, and ShipHullSpec";
    }

    @Override
    public boolean defaultEnabled() { return true; }

    static String hullSpecOwner() {
        VersionProfile p = VersionProfile.current();
        if (p == VersionProfile.UNKNOWN) return null;
        return p.isRc10() ? HULL_SPEC_RC10 : HULL_SPEC_RC8;
    }

    @Override
    public boolean targetCandidateFilter(String name) {
        if (SHIP.equals(name) || SPEC_OWNER.equals(name)) return true;
        String hs = hullSpecOwner();
        return hs != null && hs.equals(name);
    }

    private static boolean hasStateField(ClassNode n) {
        for (FieldNode f : n.fields) {
            if (STATE_FIELD.equals(f.name)) return true;
        }
        return false;
    }

    private static boolean hasBumpCall(ClassNode n) {
        for (MethodNode m : n.methods) {
            for (AbstractInsnNode insn : m.instructions) {
                if (isBumpCall(insn)) return true;
            }
        }
        return false;
    }

    private static boolean isBumpCall(AbstractInsnNode insn) {
        return insn instanceof MethodInsnNode m
            && m.getOpcode() == INVOKESTATIC
            && RUNTIME.equals(m.owner)
            && "bump".equals(m.name)
            && "()V".equals(m.desc);
    }

    private static boolean isSpecPutfield(AbstractInsnNode insn) {
        return insn instanceof FieldInsnNode f
            && f.getOpcode() == PUTFIELD
            && SHIP.equals(f.owner)
            && SPEC_FIELD.equals(f.name)
            && SPEC_DESC.equals(f.desc);
    }

    private static boolean isVariantMutPutfield(AbstractInsnNode insn) {
        return insn instanceof FieldInsnNode f
            && f.getOpcode() == PUTFIELD
            && SPEC_OWNER.equals(f.owner)
            && ("hullVariantId".equals(f.name) || "hullSpec".equals(f.name));
    }

    private static boolean isHullSizePutfield(String owner, AbstractInsnNode insn) {
        return insn instanceof FieldInsnNode f
            && f.getOpcode() == PUTFIELD
            && owner.equals(f.owner)
            && HULL_SIZE_DESC.equals(f.desc);
    }

    private static boolean isStatePutfield(AbstractInsnNode insn) {
        return insn instanceof FieldInsnNode f
            && f.getOpcode() == PUTFIELD
            && SHIP.equals(f.owner)
            && STATE_FIELD.equals(f.name)
            && STATE_DESC.equals(f.desc);
    }

    private static boolean isStateGetfield(AbstractInsnNode insn) {
        return insn instanceof FieldInsnNode f
            && f.getOpcode() == GETFIELD
            && SHIP.equals(f.owner)
            && STATE_FIELD.equals(f.name)
            && STATE_DESC.equals(f.desc);
    }

    private static int countMatchingPutfields(ClassNode n, java.util.function.Predicate<AbstractInsnNode> pred) {
        int count = 0;
        for (MethodNode m : n.methods) {
            for (AbstractInsnNode insn : m.instructions) {
                if (pred.test(insn)) count++;
            }
        }
        return count;
    }

    private static boolean isVanillaIsShuttlePod(MethodNode m) {
        if (m == null || (m.access & (ACC_STATIC | ACC_ABSTRACT | ACC_NATIVE)) != 0) return false;
        if (!m.tryCatchBlocks.isEmpty()) return false;
        List<AbstractInsnNode> o = ops(m);
        if (o.size() != 15) return false;
        return o.get(0) instanceof VarInsnNode v0 && v0.getOpcode() == ALOAD && v0.var == 0
            && o.get(1) instanceof FieldInsnNode f1 && f1.getOpcode() == GETFIELD
                && SHIP.equals(f1.owner) && SPEC_FIELD.equals(f1.name) && SPEC_DESC.equals(f1.desc)
            && call(o.get(2), SPEC_OWNER, "getHullSize", "()" + HULL_SIZE_DESC)
            && o.get(3) instanceof FieldInsnNode f3 && f3.getOpcode() == GETSTATIC
                && HULL_SIZE_OWNER.equals(f3.owner) && "FRIGATE".equals(f3.name) && HULL_SIZE_DESC.equals(f3.desc)
            && o.get(4) instanceof JumpInsnNode j4 && j4.getOpcode() == IF_ACMPNE
            && o.get(5) instanceof VarInsnNode v5 && v5.getOpcode() == ALOAD && v5.var == 0
            && o.get(6) instanceof FieldInsnNode f6 && f6.getOpcode() == GETFIELD
                && SHIP.equals(f6.owner) && SPEC_FIELD.equals(f6.name) && SPEC_DESC.equals(f6.desc)
            && call(o.get(7), SPEC_OWNER, "getHullVariantId", "()Ljava/lang/String;")
            && o.get(8) instanceof LdcInsnNode ldc && SHUTTLE_VARIANT_ID.equals(ldc.cst)
            && call(o.get(9), "java/lang/String", "equals", "(Ljava/lang/Object;)Z")
            && o.get(10) instanceof JumpInsnNode j10 && j10.getOpcode() == IFEQ
            && o.get(11).getOpcode() == ICONST_1
            && o.get(12).getOpcode() == IRETURN
            && o.get(13).getOpcode() == ICONST_0
            && o.get(14).getOpcode() == IRETURN;
    }

    @Override
    public MatchPlan inspect(ClassNode n) {
        try {
            if (!targetCandidateFilter(n.name)) {
                return MatchPlan.miss(ID + ": unexpected class " + n.name);
            }
            if (SHIP.equals(n.name)) {
                if (hasStateField(n)) return MatchPlan.miss(ID + ": already applied on Ship");
                boolean hasSpec = n.fields.stream().anyMatch(f ->
                    SPEC_FIELD.equals(f.name) && SPEC_DESC.equals(f.desc) && (f.access & ACC_STATIC) == 0);
                if (!hasSpec) return MatchPlan.miss(ID + ": missing Ship.spec field");
                MethodNode m = method(n, "isShuttlePod", "()Z");
                if (!isVanillaIsShuttlePod(m)) return MatchPlan.miss(ID + ": isShuttlePod()Z shape drift");
                int putCount = countMatchingPutfields(n, ShipShuttlePodFastCachePatch::isSpecPutfield);
                if (putCount <= 0) return MatchPlan.miss(ID + ": no PUTFIELD Ship.spec sites found");
                return MatchPlan.hit(ID, String.valueOf(putCount));
            }
            if (SPEC_OWNER.equals(n.name)) {
                if (hasBumpCall(n)) return MatchPlan.miss(ID + ": already applied on HullVariantSpec");
                int putCount = countMatchingPutfields(n, ShipShuttlePodFastCachePatch::isVariantMutPutfield);
                if (putCount <= 0) return MatchPlan.miss(ID + ": no HullVariantSpec mutator PUTFIELD sites");
                return MatchPlan.hit(ID, "variant:" + putCount);
            }
            if (hasBumpCall(n)) return MatchPlan.miss(ID + ": already applied on " + n.name);
            int putCount = countMatchingPutfields(n, i -> isHullSizePutfield(n.name, i));
            if (putCount <= 0) return MatchPlan.miss(ID + ": no HullSize PUTFIELD sites on " + n.name);
            return MatchPlan.hit(ID, "hullspec:" + putCount);
        } catch (RuntimeException e) {
            return MatchPlan.miss(ID + ": " + e.getMessage());
        }
    }

    private static void wrapPutfieldsWithBump(ClassNode n, java.util.function.Predicate<AbstractInsnNode> pred) {
        for (MethodNode mn : n.methods) {
            for (AbstractInsnNode insn : mn.instructions.toArray()) {
                if (!pred.test(insn)) continue;
                mn.instructions.insertBefore(insn, new MethodInsnNode(INVOKESTATIC, RUNTIME, "bump", "()V", false));
                mn.instructions.insert(insn, new MethodInsnNode(INVOKESTATIC, RUNTIME, "bump", "()V", false));
            }
        }
    }

    private static InsnList storeIfUnchanged(long stateBits) {
        LabelNode skip = new LabelNode();
        InsnList il = new InsnList();
        // if (ShipShuttlePodRuntime.GEN == g0) this.io$ct$shuttleState = (g0 << 2) | stateBits;
        il.add(new FieldInsnNode(GETSTATIC, RUNTIME, "GEN", "J"));
        il.add(new VarInsnNode(LLOAD, 1));
        il.add(new InsnNode(LCMP));
        il.add(new JumpInsnNode(IFNE, skip));
        il.add(new VarInsnNode(ALOAD, 0));
        il.add(new VarInsnNode(LLOAD, 1));
        il.add(new InsnNode(ICONST_2));
        il.add(new InsnNode(LSHL));
        il.add(new LdcInsnNode(stateBits));
        il.add(new InsnNode(LOR));
        il.add(new FieldInsnNode(PUTFIELD, SHIP, STATE_FIELD, STATE_DESC));
        il.add(skip);
        return il;
    }

    @Override
    public void apply(ClassNode n, MatchPlan plan) {
        if (SPEC_OWNER.equals(n.name)) {
            wrapPutfieldsWithBump(n, ShipShuttlePodFastCachePatch::isVariantMutPutfield);
            return;
        }
        if (!SHIP.equals(n.name)) {
            wrapPutfieldsWithBump(n, i -> isHullSizePutfield(n.name, i));
            return;
        }

        n.fields.add(new FieldNode(STATE_FLAGS, STATE_FIELD, STATE_DESC, null, null));

        // 1. Instrument isShuttlePod()Z with generation-checked fast path and race-safe write-back.
        // Locals: 0=this, 1..2=long g0, 3..4=long s
        MethodNode m = method(n, "isShuttlePod", "()Z");
        List<AbstractInsnNode> o = ops(m);
        AbstractInsnNode firstVanilla = o.get(0);
        AbstractInsnNode trueConst = o.get(11);  // ICONST_1 before IRETURN
        AbstractInsnNode falseConst = o.get(13); // ICONST_0 before IRETURN

        LabelNode slow = new LabelNode();
        LabelNode retFalse = new LabelNode();
        InsnList fast = new InsnList();
        // long g0 = ShipShuttlePodRuntime.GEN;
        fast.add(new FieldInsnNode(GETSTATIC, RUNTIME, "GEN", "J"));
        fast.add(new VarInsnNode(LSTORE, 1));
        // long s = this.io$ct$shuttleState;
        fast.add(new VarInsnNode(ALOAD, 0));
        fast.add(new FieldInsnNode(GETFIELD, SHIP, STATE_FIELD, STATE_DESC));
        fast.add(new VarInsnNode(LSTORE, 3));
        // int low = ((int) s) & 3; if (low == 0) goto slow;
        fast.add(new VarInsnNode(LLOAD, 3));
        fast.add(new InsnNode(L2I));
        fast.add(new InsnNode(ICONST_3));
        fast.add(new InsnNode(IAND));
        fast.add(new JumpInsnNode(IFEQ, slow));
        // if ((s >>> 2) != g0) goto slow;
        fast.add(new VarInsnNode(LLOAD, 3));
        fast.add(new InsnNode(ICONST_2));
        fast.add(new InsnNode(LUSHR));
        fast.add(new VarInsnNode(LLOAD, 1));
        fast.add(new InsnNode(LCMP));
        fast.add(new JumpInsnNode(IFNE, slow));
        // return (((int) s) & 3) == 2;
        fast.add(new VarInsnNode(LLOAD, 3));
        fast.add(new InsnNode(L2I));
        fast.add(new InsnNode(ICONST_3));
        fast.add(new InsnNode(IAND));
        fast.add(new InsnNode(ICONST_2));
        fast.add(new JumpInsnNode(IF_ICMPNE, retFalse));
        if (ShipShuttlePodRuntime.SHADOW) {
            fast.add(new VarInsnNode(ALOAD, 0));
            fast.add(new InsnNode(ICONST_1));
            fast.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "shadowFastCheck", "(Ljava/lang/Object;Z)Z", false));
            fast.add(new InsnNode(IRETURN));
            fast.add(retFalse);
            fast.add(new VarInsnNode(ALOAD, 0));
            fast.add(new InsnNode(ICONST_0));
            fast.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "shadowFastCheck", "(Ljava/lang/Object;Z)Z", false));
            fast.add(new InsnNode(IRETURN));
            fast.add(slow);
            fast.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "shadowSlowCount", "()V", false));
        } else {
            fast.add(new InsnNode(ICONST_1));
            fast.add(new InsnNode(IRETURN));
            fast.add(retFalse);
            fast.add(new InsnNode(ICONST_0));
            fast.add(new InsnNode(IRETURN));
            fast.add(slow);
        }
        m.instructions.insertBefore(firstVanilla, fast);

        m.instructions.insertBefore(trueConst, storeIfUnchanged(2L));
        m.instructions.insertBefore(falseConst, storeIfUnchanged(1L));

        m.maxStack = Math.max(m.maxStack, 6);
        m.maxLocals = Math.max(m.maxLocals, 5);

        // 2. Bump GEN before & after every PUTFIELD Ship.spec and clear target.io$ct$shuttleState = 0L after.
        for (MethodNode mn : n.methods) {
            boolean modified = false;
            for (AbstractInsnNode insn : mn.instructions.toArray()) {
                if (!isSpecPutfield(insn)) continue;
                InsnList pre = new InsnList();
                pre.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "bump", "()V", false));
                pre.add(new InsnNode(SWAP));
                pre.add(new InsnNode(DUP_X1));
                pre.add(new InsnNode(SWAP));
                mn.instructions.insertBefore(insn, pre);
                InsnList post = new InsnList();
                post.add(new InsnNode(LCONST_0));
                post.add(new FieldInsnNode(PUTFIELD, SHIP, STATE_FIELD, STATE_DESC));
                post.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, "bump", "()V", false));
                mn.instructions.insert(insn, post);
                modified = true;
            }
            if (modified) {
                mn.maxStack += 3;
            }
        }
    }

    @Override
    public boolean postVerify(ClassNode n) {
        if (SPEC_OWNER.equals(n.name)) {
            int puts = countMatchingPutfields(n, ShipShuttlePodFastCachePatch::isVariantMutPutfield);
            long bumps = n.methods.stream().flatMap(m -> ops(m).stream()).filter(ShipShuttlePodFastCachePatch::isBumpCall).count();
            return puts > 0 && bumps == puts * 2L;
        }
        if (!SHIP.equals(n.name)) {
            int puts = countMatchingPutfields(n, i -> isHullSizePutfield(n.name, i));
            long bumps = n.methods.stream().flatMap(m -> ops(m).stream()).filter(ShipShuttlePodFastCachePatch::isBumpCall).count();
            return puts > 0 && bumps == puts * 2L;
        }

        long fieldMatches = n.fields.stream().filter(f ->
            STATE_FIELD.equals(f.name) && STATE_DESC.equals(f.desc) && f.access == STATE_FLAGS).count();
        if (fieldMatches != 1) return false;

        MethodNode m = method(n, "isShuttlePod", "()Z");
        if (m == null) return false;
        List<AbstractInsnNode> mo = ops(m);
        boolean readsState = mo.stream().anyMatch(ShipShuttlePodFastCachePatch::isStateGetfield);
        long writesState = mo.stream().filter(ShipShuttlePodFastCachePatch::isStatePutfield).count();
        boolean keepsSize = mo.stream().anyMatch(i -> call(i, SPEC_OWNER, "getHullSize", "()" + HULL_SIZE_DESC));
        boolean keepsId = mo.stream().anyMatch(i -> call(i, SPEC_OWNER, "getHullVariantId", "()Ljava/lang/String;"));
        if (!readsState || writesState != 2 || !keepsSize || !keepsId) return false;

        int putSpecs = 0;
        long totalBumps = 0;
        for (MethodNode mn : n.methods) {
            List<AbstractInsnNode> ops = ops(mn);
            for (int i = 0; i < ops.size(); i++) {
                if (isBumpCall(ops.get(i))) totalBumps++;
                if (!isSpecPutfield(ops.get(i))) continue;
                putSpecs++;
                if (i + 3 >= ops.size()) return false;
                if (ops.get(i + 1).getOpcode() != LCONST_0
                    || !isStatePutfield(ops.get(i + 2))
                    || !isBumpCall(ops.get(i + 3))) {
                    return false;
                }
            }
        }
        return putSpecs > 0 && totalBumps == putSpecs * 2L;
    }
}
