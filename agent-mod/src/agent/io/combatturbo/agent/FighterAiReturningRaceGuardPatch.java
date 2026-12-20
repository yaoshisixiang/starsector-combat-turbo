package io.combatturbo.agent;

import java.util.List;
import java.util.TreeSet;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;
import static io.combatturbo.agent.ShapePatch.*;

/**
 * Item 2: FighterAI.advance only lets leaders write setLeaderThreatEval /
 * setLeaderFlockingAI; non-leader returning fighters skip both setters and
 * continue at the original PC324. RC8 additionally guards the original
 * wing.getLeaderFlockingAI() call in the systemAI block, because RC8 has no
 * null check there while RC10 already does. Everything from PC324 on (including
 * the BOMBER branch and RC10's own guards) stays untouched.
 */
public final class FighterAiReturningRaceGuardPatch extends ShapePatch {
    private static final CommittedLoaders APPLIED_LOADERS=new CommittedLoaders();
    public static boolean isApplied(ClassLoader loader){return APPLIED_LOADERS.contains(loader);}
    /** Diagnostic only: true when any still-live loader has committed this patch. */
    public static boolean isApplied(){return APPLIED_LOADERS.any();}
    @Override public void onCommit(ClassLoader loader,String internalName){APPLIED_LOADERS.add(loader,internalName);}
    @Override public void onReject(ClassLoader loader,String internalName){APPLIED_LOADERS.remove(loader,internalName);}
    static final String ID = "fighter-ai-returning-race-guard";
    static final String OWNER = "com/fs/starfarer/combat/ai/FighterAI";
    static final String M = "com/fs/starfarer/combat/ai/M";
    static final String D = "com/fs/starfarer/combat/ai/D";
    static final String F = "com/fs/starfarer/combat/ai/F";
    static final String SYSTEM = "com/fs/starfarer/combat/ai/system/M";
    static final String FLA = "com/fs/starfarer/combat/ai/movement/A";
    static final String FLO = "com/fs/starfarer/combat/ai/movement/oOOO";
    static final String SHIP = "com/fs/starfarer/combat/entities/Ship";
    static final String SPEC = "com/fs/starfarer/loading/specs/FighterWingSpec";
    static final String VEC = "Lorg/lwjgl/util/vector/Vector2f;";
    static final String WING = "wing";
    static final String WING_DESC = "L" + M + ";";
    static final String THREAT = "threatEvalAI";
    static final String FLOCKING = "flockingAI";
    static final String SYSTEM_AI = "systemAI";
    static final String TARGET = "target";
    static final String GETTER = "getLeaderFlockingAI";
    static final String SET_TER = "setLeaderThreatEval";
    static final String SET_FLO = "setLeaderFlockingAI";
    static final String ADVANCE = "(F)V";
    static final String THREAT_DESC = "(L" + D + ";)V";
    static final String VEC_GET = "()" + VEC;
    static final String SYSTEM_CALL = "(F" + VEC + VEC + "L" + SHIP + ";)V";
    static final String SPEC_GET = "()L" + SPEC + ";";
    static final String IS_BOMBER = "()Z";
    static final String D_MANEUVER = "(F)L" + D + "$o;";

    public FighterAiReturningRaceGuardPatch() {
        super(OWNER, OWNER, ID,
            "Skip leader setters for non-leader returning fighters and guard the RC8 leader flocking read");
    }

    static String getterDesc(List<AbstractInsnNode> a) {
        var descs = new TreeSet<String>();
        for (var x : a) {
            if (x instanceof MethodInsnNode m && m.getOpcode() == INVOKEVIRTUAL && M.equals(m.owner)
                && GETTER.equals(m.name) && Type.getArgumentTypes(m.desc).length == 0) descs.add(m.desc);
        }
        need(descs.size() == 1, "unique " + GETTER + " signature");
        String desc = descs.first();
        String type = Type.getReturnType(desc).getInternalName();
        need(FLA.equals(type) || FLO.equals(type), "known flocking type " + type);
        return desc;
    }

    // Original PC294-299: iload_2 (is leader); ifne setter block; iload_3 (is returning); ifeq exit.
    static int outerBranch(List<AbstractInsnNode> a) {
        int found = -1;
        for (int j = 0; j + 3 < a.size(); j++) {
            if (v(a.get(j), ILOAD, 2) && a.get(j + 1) instanceof JumpInsnNode f1 && f1.getOpcode() == IFNE
                && v(a.get(j + 2), ILOAD, 3) && a.get(j + 3) instanceof JumpInsnNode f2 && f2.getOpcode() == IFEQ) {
                need(found < 0, "multiple leader-setter entry branches");
                found = j;
            }
        }
        need(found >= 0, "leader-setter entry branch");
        return found;
    }

    // aload_0; getfield wing; invokevirtual M.getLeaderFlockingAI(); ifnull
    static long guardCount(List<AbstractInsnNode> a, String getter) {
        long n = 0;
        for (int j = 0; j + 3 < a.size(); j++) {
            if (v(a.get(j), ALOAD, 0) && f(a.get(j + 1), GETFIELD, OWNER, WING, WING_DESC)
                && call(a.get(j + 2), INVOKEVIRTUAL, M, GETTER, getter) && a.get(j + 3).getOpcode() == IFNULL) n++;
        }
        return n;
    }

    static boolean vectorCall(AbstractInsnNode i, String owner) {
        return i instanceof MethodInsnNode m && m.getOpcode() == INVOKEVIRTUAL && m.owner.equals(owner)
            && m.desc.equals(VEC_GET);
    }

    static int systemCall(List<AbstractInsnNode> a) {
        return one(a, x -> call(x, INVOKEINTERFACE, SYSTEM, null, SYSTEM_CALL), "systemAI call");
    }

    static boolean maneuverCall(AbstractInsnNode i) {
        return i instanceof MethodInsnNode x && x.getOpcode() == INVOKEVIRTUAL && x.owner.equals(D)
            && x.desc.equals(D_MANEUVER);
    }

    // PC324 onward up to the original PC368 ifnull; returns the index of the PC441 exit (fconst_0; fstore 4).
    static int checkBomber(List<AbstractInsnNode> a, int k) {
        need(a.get(k).getOpcode() == ACONST_NULL && v(a.get(k + 1), ASTORE, 4), "PC324 maneuver null");
        need(v(a.get(k + 2), ALOAD, 0) && f(a.get(k + 3), GETFIELD, OWNER, WING, WING_DESC)
            && call(a.get(k + 4), INVOKEVIRTUAL, M, "getSpec", SPEC_GET)
            && call(a.get(k + 5), INVOKEVIRTUAL, SPEC, "isBomber", IS_BOMBER)
            && jumps(a.get(k + 6), IFEQ, a.get(k + 9))
            && v(a.get(k + 7), ILOAD, 3) && jumps(a.get(k + 8), IFEQ, a.get(k + 15)), "BOMBER test");
        need(v(a.get(k + 9), ALOAD, 0) && f(a.get(k + 10), GETFIELD, OWNER, THREAT, "L" + D + ";")
            && v(a.get(k + 11), FLOAD, 1) && maneuverCall(a.get(k + 12))
            && v(a.get(k + 13), ASTORE, 4) && jumps(a.get(k + 14), GOTO, a.get(k + 20)), "returning BOMBER maneuver");
        need(v(a.get(k + 15), ALOAD, 0) && f(a.get(k + 16), GETFIELD, OWNER, THREAT, "L" + D + ";")
            && v(a.get(k + 17), FLOAD, 1) && maneuverCall(a.get(k + 18))
            && ((MethodInsnNode) a.get(k + 18)).name.equals(((MethodInsnNode) a.get(k + 12)).name)
            && a.get(k + 19).getOpcode() == POP
            && v(a.get(k + 20), ALOAD, 4) && a.get(k + 21) instanceof JumpInsnNode j && j.getOpcode() == IFNULL,
            "non-returning BOMBER maneuver");
        int exit = a.indexOf(real(((JumpInsnNode) a.get(k + 21)).label));
        need(exit > k + 21 && a.get(exit).getOpcode() == FCONST_0 && v(a.get(exit + 1), FSTORE, 4), "returning exit join");
        return exit;
    }

    void check(ClassNode n, boolean patched) {
        need(OWNER.equals(n.name), "FighterAI owner");
        var m = method(n, "advance", ADVANCE);
        var a = ops(m);
        String getter = getterDesc(a);
        String flocking = Type.getReturnType(getter).getInternalName();
        boolean rc8 = FLA.equals(flocking);
        String setter = "(L" + flocking + ";)V";

        int i = outerBranch(a);
        int off = patched ? 2 : 0;
        int base = i + 4 + off;
        int k24 = base + 10;

        need(jumps(a.get(i + 1), IFNE, a.get(i + 4)), "leader branch target");
        if (patched) {
            need(v(a.get(i + 4), ILOAD, 2) && jumps(a.get(i + 5), IFEQ, a.get(k24)), "leader-only guard");
        }
        need(v(a.get(base), ALOAD, 0) && f(a.get(base + 1), GETFIELD, OWNER, WING, WING_DESC)
            && v(a.get(base + 2), ALOAD, 0) && f(a.get(base + 3), GETFIELD, OWNER, THREAT, "L" + D + ";")
            && call(a.get(base + 4), INVOKEVIRTUAL, M, SET_TER, THREAT_DESC)
            && v(a.get(base + 5), ALOAD, 0) && f(a.get(base + 6), GETFIELD, OWNER, WING, WING_DESC)
            && v(a.get(base + 7), ALOAD, 0) && f(a.get(base + 8), GETFIELD, OWNER, FLOCKING, "L" + flocking + ";")
            && call(a.get(base + 9), INVOKEVIRTUAL, M, SET_FLO, setter), "leader setter block");
        int exit = checkBomber(a, k24);
        need(jumps(a.get(i + 3), IFEQ, a.get(exit)), "returning skip target");
        need(count(a, x -> call(x, INVOKEVIRTUAL, M, SET_TER, THREAT_DESC)) == 1
            && count(a, x -> call(x, INVOKEVIRTUAL, M, SET_FLO, setter)) == 1, "setter counts");

        int inv = systemCall(a);
        need(inv >= 21 && inv + 1 < a.size() && v(a.get(inv + 1), ALOAD, 0), "systemAI join PC865");
        need(v(a.get(inv - 16), ALOAD, 0) && f(a.get(inv - 15), GETFIELD, OWNER, SYSTEM_AI, "L" + SYSTEM + ";")
            && v(a.get(inv - 14), FLOAD, 1)
            && v(a.get(inv - 13), ALOAD, 0) && f(a.get(inv - 12), GETFIELD, OWNER, WING, WING_DESC)
            && call(a.get(inv - 11), INVOKEVIRTUAL, M, GETTER, getter)
            && vectorCall(a.get(inv - 10), flocking)
            && v(a.get(inv - 9), ALOAD, 0) && f(a.get(inv - 8), GETFIELD, OWNER, FLOCKING, "L" + flocking + ";")
            && vectorCall(a.get(inv - 7), flocking)
            && v(a.get(inv - 6), ILOAD, 6) && jumps(a.get(inv - 5), IFEQ, a.get(inv - 2))
            && a.get(inv - 4).getOpcode() == ACONST_NULL && jumps(a.get(inv - 3), GOTO, a.get(inv))
            && v(a.get(inv - 2), ALOAD, 0) && f(a.get(inv - 1), GETFIELD, OWNER, TARGET, "L" + SHIP + ";"),
            "systemAI call block");

        long guards = guardCount(a, getter);
        boolean systemGuard = v(a.get(inv - 20), ALOAD, 0)
            && f(a.get(inv - 19), GETFIELD, OWNER, WING, WING_DESC)
            && call(a.get(inv - 18), INVOKEVIRTUAL, M, GETTER, getter)
            && jumps(a.get(inv - 17), IFNULL, a.get(inv + 1));
        long getters = count(a, x -> call(x, INVOKEVIRTUAL, M, GETTER, getter));
        if (rc8) {
            need(guards == (patched ? 2 : 1), "RC8 leader flocking guards");
            need(getters == (patched ? 4 : 3), "RC8 flocking reads");
            need(systemGuard == patched, "RC8 systemAI leader guard");
        } else {
            need(guards == 3, "RC10 leader flocking guards");
            need(getters == 5, "RC10 flocking reads");
            need(systemGuard, "RC10 original systemAI guard");
        }
    }

    public void apply(ClassNode n, MatchPlan plan) {
        check(n, false);
        var m = method(n, "advance", ADVANCE);
        var a = ops(m);
        String getter = getterDesc(a);
        boolean rc8 = FLA.equals(Type.getReturnType(getter).getInternalName());
        int i = outerBranch(a);
        var ins = m.instructions;
        var guard = new LabelNode();
        var skip = new LabelNode();
        ins.insertBefore(a.get(i + 4), seq(guard, new VarInsnNode(ILOAD, 2), new JumpInsnNode(IFEQ, skip)));
        ins.insertBefore(a.get(i + 14), skip);
        if (rc8) {
            int inv = systemCall(a);
            var after = new LabelNode();
            ins.insertBefore(a.get(inv - 16), seq(ld(0), fld(GETFIELD, OWNER, WING, WING_DESC),
                new MethodInsnNode(INVOKEVIRTUAL, M, GETTER, getter, false), new JumpInsnNode(IFNULL, after)));
            ins.insertBefore(a.get(inv + 1), after);
        }
    }
}
