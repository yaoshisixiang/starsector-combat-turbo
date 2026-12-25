package io.combatturbo.agent.ai;

import io.combatturbo.agent.CombatPatch;
import io.combatturbo.agent.MatchPlan;
import io.combatturbo.agent.VersionProfile;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Opt-in Wave 4 patch: keeps BasicShipAI.advance(float)'s original systemAI.advance(...)
 * invokeinterface in place and inserts a guard before it. On a Wave 4 worker slot of a
 * ship marked for deferral, Wave4IsolationRuntime.tryDeferSystemAi records the call
 * (sys, dt, vec1, vec2, target) and returns true, so the worker skips the invokeinterface;
 * the owner replays it later in entities[] order. Otherwise the original invokeinterface
 * runs unchanged (no reflective dispatch). Both RC8 (o00000) and RC10 (super) targets are
 * matched by descriptor and the current version profile.
 */
public final class DeferredSystemAiPatch implements CombatPatch, Opcodes {
    public static final String ID = Wave4IsolationRuntime.DEFERRED_PATCH_ID;
    static final String TARGET = "com/fs/starfarer/combat/ai/BasicShipAI";
    static final String IFACE = "com/fs/starfarer/combat/ai/system/M";
    static final String ADV_DESC = "(FLorg/lwjgl/util/vector/Vector2f;Lorg/lwjgl/util/vector/Vector2f;Lcom/fs/starfarer/combat/entities/Ship;)V";
    static final String RUNTIME = "io/combatturbo/agent/ai/Wave4IsolationRuntime";
    static final String RUNTIME_NAME = "tryDeferSystemAi";
    static final String RUNTIME_DESC = "(Ljava/lang/Object;FLjava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Z";

    @Override public String id() { return ID; }
    @Override public String description() {
        return "Defer foreign ShipSystemAIScript.advance from Wave 4 workers to owner-thread replay in entities[] order";
    }
    @Override public boolean defaultEnabled() { return false; }
    @Override public boolean targetCandidateFilter(String internalName) { return TARGET.equals(internalName); }

    static boolean isOriginalCall(AbstractInsnNode insn) {
        if (!(insn instanceof MethodInsnNode m)) return false;
        if (m.getOpcode() != INVOKEINTERFACE || !IFACE.equals(m.owner) || !ADV_DESC.equals(m.desc)) return false;
        VersionProfile profile = VersionProfile.current();
        String profileName = profile == VersionProfile.RC10 ? "super" : profile == VersionProfile.RC8 ? "o00000" : null;
        return profileName == null ? ("o00000".equals(m.name) || "super".equals(m.name)) : profileName.equals(m.name);
    }
    static boolean isRuntimeCall(AbstractInsnNode insn) {
        return insn instanceof MethodInsnNode m && m.getOpcode() == INVOKESTATIC && !m.itf
                && RUNTIME.equals(m.owner) && RUNTIME_NAME.equals(m.name) && RUNTIME_DESC.equals(m.desc);
    }
    static MethodNode advance(ClassNode n) {
        MethodNode found = null;
        for (MethodNode m : n.methods) {
            if ("advance".equals(m.name) && "(F)V".equals(m.desc)) {
                if (found != null) return null;
                found = m;
            }
        }
        return found;
    }
    static int countOriginal(MethodNode m) {
        int n = 0;
        if (m == null) return -1;
        for (AbstractInsnNode i : m.instructions) if (isOriginalCall(i)) n++;
        return n;
    }
    static int countRuntime(MethodNode m) {
        int n = 0;
        if (m == null) return -1;
        for (AbstractInsnNode i : m.instructions) if (isRuntimeCall(i)) n++;
        return n;
    }

    @Override public MatchPlan inspect(ClassNode input) {
        if (!targetCandidateFilter(input.name)) return MatchPlan.miss(ID + ": unexpected class " + input.name);
        MethodNode m = advance(input);
        if (m == null) return MatchPlan.miss(ID + ": BasicShipAI.advance(F)V shape drift");
        int orig = countOriginal(m);
        int deferred = countRuntime(m);
        if (deferred > 0) return MatchPlan.miss(ID + ": already applied");
        if (orig != 1)
            return MatchPlan.miss(ID + ": systemAI.advance call count " + orig + "/" + deferred);
        return MatchPlan.hit(ID, VersionProfile.current().name());
    }

    @Override public MatchPlan inspectDependencies(ClassLoader loader, ClassNode input, MatchPlan plan) {
        VersionProfile profile = VersionProfile.detect(loader);
        if (profile == VersionProfile.UNKNOWN || profile != VersionProfile.current())
            return MatchPlan.miss(ID + ": unknown version profile");
        if (loader != ClassLoader.getSystemClassLoader())
            return MatchPlan.miss(ID + ": unexpected class loader");
        try {
            if (Class.forName("io.combatturbo.agent.ai.Wave4IsolationRuntime", false, loader) != Wave4IsolationRuntime.class)
                return MatchPlan.miss(ID + ": Wave4IsolationRuntime loader mismatch");
            // The interface is an obfuscated com.fs.starfarer game class. Loading it here
            // fails under strict offline verification (-Xverify:all) due to pre-existing
            // dotted member names; bind it lazily in ensureSystemAiConfigured at battle
            // runtime. The exact interface owner/name/descriptor is proven by inspect(input).
            return plan;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException failure) {
            return MatchPlan.miss(ID + ": system AI dependency check failed: " + failure);
        }
    }

    @Override public void apply(ClassNode n, MatchPlan plan) {
        MethodNode m = advance(n);
        if (m == null) return;
        AbstractInsnNode target = null;
        for (AbstractInsnNode insn : m.instructions.toArray()) {
            if (isOriginalCall(insn)) { target = insn; break; }
        }
        if (target == null) return;
        int b = m.maxLocals;
        m.maxLocals += 5;
        LabelNode reload = new LabelNode();
        LabelNode after = new LabelNode();
        InsnList before = new InsnList();
        before.add(new VarInsnNode(ASTORE, b + 4));
        before.add(new VarInsnNode(ASTORE, b + 3));
        before.add(new VarInsnNode(ASTORE, b + 2));
        before.add(new VarInsnNode(FSTORE, b + 1));
        before.add(new VarInsnNode(ASTORE, b));
        before.add(new VarInsnNode(ALOAD, b));
        before.add(new VarInsnNode(FLOAD, b + 1));
        before.add(new VarInsnNode(ALOAD, b + 2));
        before.add(new VarInsnNode(ALOAD, b + 3));
        before.add(new VarInsnNode(ALOAD, b + 4));
        before.add(new MethodInsnNode(INVOKESTATIC, RUNTIME, RUNTIME_NAME, RUNTIME_DESC, false));
        before.add(new JumpInsnNode(IFEQ, reload));
        before.add(new JumpInsnNode(GOTO, after));
        before.add(reload);
        before.add(new VarInsnNode(ALOAD, b));
        before.add(new VarInsnNode(FLOAD, b + 1));
        before.add(new VarInsnNode(ALOAD, b + 2));
        before.add(new VarInsnNode(ALOAD, b + 3));
        before.add(new VarInsnNode(ALOAD, b + 4));
        m.instructions.insertBefore(target, before);
        m.instructions.insert(target, after);
        m.maxStack = Math.max(m.maxStack, 5);
    }

    @Override public boolean postVerify(ClassNode output) {
        MethodNode m = advance(output);
        if (m == null || countOriginal(m) != 1 || countRuntime(m) != 1) return false;
        int runtime = -1, original = -1, index = 0;
        for (AbstractInsnNode insn : m.instructions) {
            if (insn.getOpcode() < 0) continue;
            if (isRuntimeCall(insn)) runtime = index;
            if (isOriginalCall(insn)) original = index;
            index++;
        }
        return runtime >= 0 && original >= 0 && runtime < original;
    }

    @Override public boolean postVerify(ClassNode original, ClassNode output) {
        if (!postVerify(output)) return false;
        if (original.fields.size() != output.fields.size() || original.methods.size() != output.methods.size())
            return false;
        for (int k = 0; k < original.methods.size(); k++) {
            MethodNode a = original.methods.get(k), b = output.methods.get(k);
            if (!a.name.equals(b.name) || !a.desc.equals(b.desc) || a.access != b.access) return false;
            if (a.tryCatchBlocks.size() != b.tryCatchBlocks.size()) return false;
            boolean isAdvance = "advance".equals(a.name) && "(F)V".equals(a.desc);
            if (!verifyOps(a, b, isAdvance)) return false;
        }
        return true;
    }

    private static boolean verifyOps(MethodNode original, MethodNode output, boolean isAdvance) {
        List<AbstractInsnNode> ai = ops(original), bi = ops(output);
        if (!isAdvance) {
            if (ai.size() != bi.size()) return false;
            for (int i = 0; i < ai.size(); i++) if (!same(ai.get(i), bi.get(i))) return false;
            return true;
        }
        return verifyAssembled(original, output, ai, bi);
    }

    private static boolean verifyAssembled(MethodNode originalMethod, MethodNode output,
            List<AbstractInsnNode> originalOps, List<AbstractInsnNode> outputOps) {
        if (outputOps.size() != originalOps.size() + 18) return false;
        // Only the guard inserts new instructions; all original ops must remain in order.
        List<AbstractInsnNode> extras = new ArrayList<>(18);
        int j = 0;
        for (AbstractInsnNode y : outputOps) {
            if (j < originalOps.size() && same(originalOps.get(j), y)) {
                j++;
            } else {
                extras.add(y);
            }
        }
        if (j != originalOps.size() || extras.size() != 18) return false;
        // The guard's new locals are allocated at the method's original maxLocals.
        int b = originalMethod.maxLocals;
        if (b < 0 || output.maxLocals != b + 5 || output.maxStack < 5) return false;
        if (!isVar(extras.get(0), ASTORE, b + 4)) return false;
        if (!isVar(extras.get(1), ASTORE, b + 3)) return false;
        if (!isVar(extras.get(2), ASTORE, b + 2)) return false;
        if (!isVar(extras.get(3), FSTORE, b + 1)) return false;
        if (!isVar(extras.get(4), ASTORE, b)) return false;
        if (!isVar(extras.get(5), ALOAD, b)) return false;
        if (!isVar(extras.get(6), FLOAD, b + 1)) return false;
        if (!isVar(extras.get(7), ALOAD, b + 2)) return false;
        if (!isVar(extras.get(8), ALOAD, b + 3)) return false;
        if (!isVar(extras.get(9), ALOAD, b + 4)) return false;
        if (!(extras.get(10) instanceof MethodInsnNode call) || call.getOpcode() != INVOKESTATIC || call.itf
                || !RUNTIME.equals(call.owner) || !RUNTIME_NAME.equals(call.name) || !RUNTIME_DESC.equals(call.desc))
            return false;
        if (!(extras.get(11) instanceof JumpInsnNode ifeq) || ifeq.getOpcode() != IFEQ) return false;
        if (!(extras.get(12) instanceof JumpInsnNode jump) || jump.getOpcode() != GOTO) return false;
        if (!isVar(extras.get(13), ALOAD, b)) return false;
        if (!isVar(extras.get(14), FLOAD, b + 1)) return false;
        if (!isVar(extras.get(15), ALOAD, b + 2)) return false;
        if (!isVar(extras.get(16), ALOAD, b + 3)) return false;
        if (!isVar(extras.get(17), ALOAD, b + 4)) return false;

        AbstractInsnNode callNode = null;
        for (AbstractInsnNode node = output.instructions.getFirst(); node != null; node = node.getNext()) {
            if (isOriginalCall(node)) {
                if (callNode != null) return false;
                callNode = node;
            }
        }
        if (callNode == null || previousOpcode(callNode) != extras.get(17)) return false;
        // IFEQ must target the reload label located between GOTO and its five reload loads.
        boolean reloadSeen = false;
        AbstractInsnNode node = jump.getNext();
        while (node != null && node.getOpcode() < 0) {
            if (node instanceof LabelNode label && label == ifeq.label) reloadSeen = true;
            node = node.getNext();
        }
        if (!reloadSeen || node != extras.get(13)) return false;
        // GOTO must target the after label placed immediately after the original invokeinterface.
        boolean afterSeen = false;
        node = callNode.getNext();
        while (node != null && node.getOpcode() < 0) {
            if (node instanceof LabelNode label && label == jump.label) afterSeen = true;
            node = node.getNext();
        }
        return afterSeen;
    }

    private static boolean isVar(AbstractInsnNode insn, int opcode, int var) {
        return insn instanceof VarInsnNode v && v.getOpcode() == opcode && v.var == var;
    }

    private static AbstractInsnNode previousOpcode(AbstractInsnNode node) {
        AbstractInsnNode p = node.getPrevious();
        while (p != null && p.getOpcode() < 0) p = p.getPrevious();
        return p;
    }

    private static boolean same(AbstractInsnNode x, AbstractInsnNode y) {
        if (x.getOpcode() != y.getOpcode()) return false;
        if (x instanceof VarInsnNode v) return y instanceof VarInsnNode w && v.var == w.var;
        if (x instanceof MethodInsnNode v) return y instanceof MethodInsnNode w && v.itf == w.itf
                && v.owner.equals(w.owner) && v.name.equals(w.name) && v.desc.equals(w.desc);
        if (x instanceof FieldInsnNode v) return y instanceof FieldInsnNode w
                && v.owner.equals(w.owner) && v.name.equals(w.name) && v.desc.equals(w.desc);
        if (x instanceof TypeInsnNode v) return y instanceof TypeInsnNode w && v.desc.equals(w.desc);
        if (x instanceof LdcInsnNode v) return y instanceof LdcInsnNode w && v.cst.equals(w.cst);
        if (x instanceof JumpInsnNode v) return y instanceof JumpInsnNode w && v.getOpcode() == w.getOpcode();
        return true;
    }

    private static List<AbstractInsnNode> ops(MethodNode m) {
        return java.util.Arrays.stream(m.instructions.toArray()).filter(i -> i.getOpcode() >= 0).toList();
    }

    @Override public void onCommit(ClassLoader loader, String internalName) {
        if (TARGET.equals(internalName)) Wave4IsolationRuntime.markDeferredPatchApplied(true);
    }
}
