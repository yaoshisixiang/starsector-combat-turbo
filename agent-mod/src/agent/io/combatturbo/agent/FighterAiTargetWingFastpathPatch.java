package io.combatturbo.agent;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;
import static io.combatturbo.agent.ShapePatch.*;

/**
 * Item 4: FighterAI.isValidTarget looks up wing membership through
 * FighterTargetLookup (stock ObjectRepository fast path with vanilla fallback),
 * and M.fighterNeedsRefit reads the live members list instead of the defensive
 * copy returned by M.getWingMembers. The public getWingMembers copy stays.
 */
public final class FighterAiTargetWingFastpathPatch implements CombatPatch {
    static final String ID = "fighter-ai-target-wing-fastpath";
    static final String FIGHTER_AI = "com/fs/starfarer/combat/ai/FighterAI";
    static final String M = "com/fs/starfarer/combat/ai/M";
    static final String SHIP = "com/fs/starfarer/combat/entities/Ship";
    static final String ENGINE = "com/fs/starfarer/combat/CombatEngine";
    static final String REPO = "com/fs/util/container/repo/ObjectRepository";
    static final String LIST = "java/util/List";
    static final String LOOKUP = "io/combatturbo/agent/FighterTargetLookup";
    static final String LIST_GET = "()Ljava/util/List;";
    static final String GET_LIST_DESC = "(Ljava/lang/Class;)Ljava/util/List;";
    static final String CONTAINS_DESC = "(Ljava/lang/Object;)Z";
    static final String IS_HULK = "()Z";
    static final String IS_EXPIRED = "()Z";
    static final String LOOKUP_DESC = "(Ljava/lang/Object;Ljava/lang/Object;)Z";
    static final String VALID_RC8 = "(Lcom/fs/starfarer/combat/E/B;)Z";
    static final String VALID_RC10 = "(Lcom/fs/starfarer/combat/E/OoOO;)Z";
    static final String REFIT = "(L" + SHIP + ";)Z";

    public String id() { return ID; }

    public String description() {
        return "Use stock repository membership and live wing members for fighter target checks";
    }

    public boolean defaultEnabled() { return true; }

    public boolean targetCandidateFilter(String name) {
        return FIGHTER_AI.equals(name) || M.equals(name);
    }

    public MatchPlan inspect(ClassNode n) {
        try {
            check(n, false);
            return MatchPlan.hit(ID, VersionProfile.current().name());
        } catch (Drift | IndexOutOfBoundsException e) {
            return MatchPlan.miss(ID + ": " + e.getMessage());
        }
    }

    public void apply(ClassNode n, MatchPlan plan) {
        check(n, false);
        if (FIGHTER_AI.equals(n.name)) editFighter(n);
        else if (M.equals(n.name)) editM(n);
        else throw new Drift("unexpected class " + n.name);
    }

    public boolean postVerify(ClassNode output) {
        try {
            check(output, true);
            return true;
        } catch (Drift | IndexOutOfBoundsException e) {
            return false;
        }
    }

    public boolean postVerify(ClassNode before, ClassNode after) {
        if (before == null || after == null || !before.name.equals(after.name)) return false;
        if (!postVerify(after)) return false;
        if (before.fields.size() != after.fields.size() || before.methods.size() != after.methods.size()) return false;
        for (int i = 0; i < before.fields.size(); i++) {
            var a = before.fields.get(i);
            var b = after.fields.get(i);
            if (a.access != b.access || !a.name.equals(b.name) || !a.desc.equals(b.desc)
                || !Objects.equals(a.signature, b.signature) || !Objects.equals(a.value, b.value)) return false;
        }
        for (int i = 0; i < before.methods.size(); i++) {
            var a = before.methods.get(i);
            var b = after.methods.get(i);
            if (a.access != b.access || !a.name.equals(b.name) || !a.desc.equals(b.desc)
                || !Objects.equals(a.signature, b.signature) || !Objects.equals(a.exceptions, b.exceptions)
                || a.tryCatchBlocks.size() != b.tryCatchBlocks.size()) return false;
            for (int j = 0; j < a.tryCatchBlocks.size(); j++) {
                if (!Objects.equals(a.tryCatchBlocks.get(j).type, b.tryCatchBlocks.get(j).type)) return false;
            }
            if (editedMethod(before.name, a)) continue;
            if (!codeShape(a).equals(codeShape(b))) return false;
        }
        return true;
    }

    static boolean editedMethod(String owner, MethodNode m) {
        if (FIGHTER_AI.equals(owner)) {
            return m.name.equals("isValidTarget") && (m.desc.equals(VALID_RC8) || m.desc.equals(VALID_RC10));
        }
        if (M.equals(owner)) return m.name.equals("fighterNeedsRefit") && m.desc.equals(REFIT);
        return false;
    }

    // Opcodes, operands and resolved branch targets of an untouched method. Constant-pool
    // indexes and stack-map encodings may differ between the two reads.
    static List<String> codeShape(MethodNode m) {
        var a = ops(m);
        var out = new ArrayList<String>();
        for (var i : a) {
            var s = new StringBuilder().append(i.getOpcode());
            if (i instanceof VarInsnNode x) s.append(':').append(x.var);
            else if (i instanceof FieldInsnNode x) s.append(':').append(x.owner).append(':').append(x.name).append(':').append(x.desc);
            else if (i instanceof MethodInsnNode x) s.append(':').append(x.owner).append(':').append(x.name).append(':').append(x.desc).append(':').append(x.itf);
            else if (i instanceof TypeInsnNode x) s.append(':').append(x.desc);
            else if (i instanceof LdcInsnNode x) s.append(':').append(String.valueOf(x.cst));
            else if (i instanceof JumpInsnNode x) s.append(':').append(a.indexOf(real(x.label)));
            else if (i instanceof IincInsnNode x) s.append(':').append(x.var).append(':').append(x.incr);
            else if (i instanceof IntInsnNode x) s.append(':').append(x.operand);
            else if (i instanceof TableSwitchInsnNode x) {
                s.append(':').append(a.indexOf(real(x.dflt)));
                for (var t : x.labels) s.append(':').append(a.indexOf(real(t)));
            } else if (i instanceof LookupSwitchInsnNode x) {
                s.append(':').append(a.indexOf(real(x.dflt)));
                for (var t : x.labels) s.append(':').append(a.indexOf(real(t)));
            } else if (!(i instanceof InsnNode)) {
                s.append(':').append(i.getClass().getName());
            }
            out.add(s.toString());
        }
        return out;
    }

    static void check(ClassNode n, boolean patched) {
        if (FIGHTER_AI.equals(n.name)) checkFighterAi(n, patched);
        else if (M.equals(n.name)) checkM(n, patched);
        else throw new Drift("unexpected class " + n.name);
    }

    static MethodNode validTarget(ClassNode n) {
        var rc8 = n.methods.stream().filter(x -> x.name.equals("isValidTarget") && x.desc.equals(VALID_RC8)).toList();
        var rc10 = n.methods.stream().filter(x -> x.name.equals("isValidTarget") && x.desc.equals(VALID_RC10)).toList();
        need(rc8.size() + rc10.size() == 1, "unique isValidTarget");
        return rc8.size() == 1 ? rc8.get(0) : rc10.get(0);
    }

    static boolean ldcClass(AbstractInsnNode i, String internalName) {
        return i instanceof LdcInsnNode x && x.cst instanceof Type t
            && t.getSort() == Type.OBJECT && t.getInternalName().equals(internalName);
    }

    static void checkFighterAi(ClassNode n, boolean patched) {
        need(FIGHTER_AI.equals(n.name), "FighterAI owner");
        var m = validTarget(n);
        need((m.access & (ACC_PUBLIC | ACC_PRIVATE | ACC_PROTECTED | ACC_STATIC)) == ACC_PRIVATE, "private isValidTarget");
        var a = ops(m);
        need(a.size() == (patched ? 31 : 33), "isValidTarget shape");
        int i = one(a, x -> call(x, INVOKESTATIC, ENGINE, "getInstance", "()L" + ENGINE + ";"), "CombatEngine.getInstance");
        need(i == 6, "isValidTarget head");
        need(v(a.get(0), ALOAD, 1) && type(a.get(1), INSTANCEOF, SHIP) && a.get(2) instanceof JumpInsnNode
            && v(a.get(3), ALOAD, 1) && type(a.get(4), CHECKCAST, SHIP) && v(a.get(5), ASTORE, 2), "Ship test head");
        need(call(a.get(i + 1), INVOKEVIRTUAL, ENGINE, "getObjects", "()L" + REPO + ";"), "getObjects");
        String filter = Type.getArgumentTypes(m.desc)[0].getInternalName();
        int nonShip = i + (patched ? 16 : 18);
        need(jumps(a.get(2), IFEQ, a.get(nonShip)), "non-Ship branch target");
        need(v(a.get(nonShip), ALOAD, 1) && jumps(a.get(nonShip + 1), IFNULL, a.get(nonShip + 7))
            && v(a.get(nonShip + 2), ALOAD, 1)
            && call(a.get(nonShip + 3), INVOKEINTERFACE, filter, "isExpired", IS_EXPIRED)
            && jumps(a.get(nonShip + 4), IFNE, a.get(nonShip + 7))
            && a.get(nonShip + 5).getOpcode() == ICONST_1 && a.get(nonShip + 6).getOpcode() == IRETURN
            && a.get(nonShip + 7).getOpcode() == ICONST_0 && a.get(nonShip + 8).getOpcode() == IRETURN,
            "non-Ship branch");
        if (!patched) {
            need(ldcClass(a.get(i + 2), SHIP) && call(a.get(i + 3), INVOKEVIRTUAL, REPO, "getList", GET_LIST_DESC),
                "getList(Ship.class) anchor");
            need(v(a.get(i + 4), ASTORE, 3) && v(a.get(i + 5), ALOAD, 2)
                && jumps(a.get(i + 6), IFNULL, a.get(i + 16))
                && v(a.get(i + 7), ALOAD, 2) && call(a.get(i + 8), INVOKEVIRTUAL, SHIP, "isHulk", IS_HULK)
                && jumps(a.get(i + 9), IFNE, a.get(i + 16))
                && v(a.get(i + 10), ALOAD, 3) && v(a.get(i + 11), ALOAD, 2)
                && call(a.get(i + 12), INVOKEINTERFACE, LIST, "contains", CONTAINS_DESC)
                && jumps(a.get(i + 13), IFEQ, a.get(i + 16))
                && a.get(i + 14).getOpcode() == ICONST_1 && a.get(i + 15).getOpcode() == IRETURN
                && a.get(i + 16).getOpcode() == ICONST_0 && a.get(i + 17).getOpcode() == IRETURN,
                "Ship branch anchor");
            need(count(a, x -> call(x, INVOKEVIRTUAL, REPO, "getList", GET_LIST_DESC)) == 1
                && count(a, x -> call(x, INVOKEINTERFACE, LIST, "contains", CONTAINS_DESC)) == 1
                && count(a, x -> call(x, INVOKESTATIC, LOOKUP, "contains", LOOKUP_DESC)) == 0
                && count(a, x -> call(x, INVOKEVIRTUAL, SHIP, "isHulk", IS_HULK)) == 1,
                "unpatched member lookup counts");
        } else {
            need(v(a.get(i + 2), ASTORE, 3) && v(a.get(i + 3), ALOAD, 2)
                && jumps(a.get(i + 4), IFNULL, a.get(i + 14))
                && v(a.get(i + 5), ALOAD, 2) && call(a.get(i + 6), INVOKEVIRTUAL, SHIP, "isHulk", IS_HULK)
                && jumps(a.get(i + 7), IFNE, a.get(i + 14))
                && v(a.get(i + 8), ALOAD, 3) && v(a.get(i + 9), ALOAD, 2)
                && call(a.get(i + 10), INVOKESTATIC, LOOKUP, "contains", LOOKUP_DESC)
                && jumps(a.get(i + 11), IFEQ, a.get(i + 14))
                && a.get(i + 12).getOpcode() == ICONST_1 && a.get(i + 13).getOpcode() == IRETURN
                && a.get(i + 14).getOpcode() == ICONST_0 && a.get(i + 15).getOpcode() == IRETURN,
                "patched Ship branch anchor");
            need(count(a, x -> call(x, INVOKEVIRTUAL, REPO, "getList", GET_LIST_DESC)) == 0
                && count(a, x -> call(x, INVOKEINTERFACE, LIST, "contains", CONTAINS_DESC)) == 0
                && count(a, x -> call(x, INVOKESTATIC, LOOKUP, "contains", LOOKUP_DESC)) == 1
                && count(a, x -> call(x, INVOKEVIRTUAL, SHIP, "isHulk", IS_HULK)) == 1,
                "patched member lookup counts");
        }
    }

    static void checkM(ClassNode n, boolean patched) {
        need(M.equals(n.name), "M owner");
        var refit = method(n, "fighterNeedsRefit", REFIT);
        var a = ops(refit);
        var wing = method(n, "getWingMembers", LIST_GET);
        var w = ops(wing);
        need(w.size() == 6 && type(w.get(0), NEW, "java/util/ArrayList") && w.get(1).getOpcode() == DUP
            && v(w.get(2), ALOAD, 0) && call(w.get(3), INVOKEVIRTUAL, M, "getMembers", LIST_GET)
            && call(w.get(4), INVOKESPECIAL, "java/util/ArrayList", "<init>", "(Ljava/util/Collection;)V")
            && w.get(5).getOpcode() == ARETURN, "getWingMembers defensive copy");
        long wingCalls = count(a, x -> call(x, INVOKEVIRTUAL, M, "getWingMembers", LIST_GET));
        long memberCalls = count(a, x -> call(x, INVOKEVIRTUAL, M, "getMembers", LIST_GET));
        long classWingCalls = n.methods.stream().flatMap(x -> ops(x).stream())
            .filter(x -> call(x, INVOKEVIRTUAL, M, "getWingMembers", LIST_GET)).count();
        if (!patched) {
            need(wingCalls == 1 && memberCalls == 0 && classWingCalls == 1, "original wing scan");
            int k = one(a, x -> call(x, INVOKEVIRTUAL, M, "getWingMembers", LIST_GET), "getWingMembers scan");
            need(call(a.get(k + 1), INVOKEINTERFACE, LIST, "size", "()I"), "wing size read");
        } else {
            need(wingCalls == 0 && memberCalls == 1 && classWingCalls == 0, "patched wing scan");
            int k = one(a, x -> call(x, INVOKEVIRTUAL, M, "getMembers", LIST_GET), "getMembers scan");
            need(call(a.get(k + 1), INVOKEINTERFACE, LIST, "size", "()I"), "wing size read");
        }
    }

    static void editFighter(ClassNode n) {
        var m = validTarget(n);
        var a = ops(m);
        int i = one(a, x -> call(x, INVOKESTATIC, ENGINE, "getInstance", "()L" + ENGINE + ";"), "CombatEngine.getInstance");
        var ins = m.instructions;
        ins.remove(a.get(i + 2));
        ins.remove(a.get(i + 3));
        ins.set(a.get(i + 12), new MethodInsnNode(INVOKESTATIC, LOOKUP, "contains", LOOKUP_DESC, false));
    }

    static void editM(ClassNode n) {
        var m = method(n, "fighterNeedsRefit", REFIT);
        var a = ops(m);
        int k = one(a, x -> call(x, INVOKEVIRTUAL, M, "getWingMembers", LIST_GET), "getWingMembers scan");
        m.instructions.set(a.get(k), new MethodInsnNode(INVOKEVIRTUAL, M, "getMembers", LIST_GET, false));
    }
}
