package io.combatturbo.agent;

import static io.combatturbo.agent.TrackBTestSupport.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import io.combatturbo.agent.ai.DualLaneGate;
import io.combatturbo.agent.ai.WaveContext;

/**
 * Item 2 offline verification: FighterAiReturningRaceGuardPatch bytecode on FighterAI.advance for the current
 * slot, exhaustive DualLaneGate.fighterLane truth table, and a synthetic ParallelAiRuntime.Batch dispatch run.
 * args[0] = starsector-core directory, args[1] = expected profile (RC8|RC10).
 */
public final class Item2FighterAdvanceBytecodeTest {
    private static final String MOVE_A = "com/fs/starfarer/combat/ai/movement/A";
    private static final String MOVE_OO = "com/fs/starfarer/combat/ai/movement/oOOO";

    public static void main(String[] args) throws Throwable {
        ok(args.length >= 2, "usage: Item2FighterAdvanceBytecodeTest <coreDir> <RC8|RC10>");
        ClassLoader loader = ClassLoader.getSystemClassLoader();
        String profile = VersionProfile.detect(loader).name();
        eq(profile, args[1], "VersionProfile.detect(system loader) must match expected slot");
        boolean rc8 = profile.equals("RC8");

        Config config = new Config(new Properties());
        FighterAiReturningRaceGuardPatch patch = new FighterAiReturningRaceGuardPatch();
        ok(patch.defaultEnabled(), "fighter-ai-returning-race-guard must be default ON");
        eq(patch.id(), "fighter-ai-returning-race-guard", "patch id");
        PatchEngine engine = new PatchEngine(config, List.of(patch), false);

        byte[] raw = resource(FIGHTER);
        byte[] out = engine.transform(loader, FIGHTER, null, null, raw);
        ok(out != null, "FighterAI must be transformed by " + patch.id());
        ok(engine.transform(loader, FIGHTER, null, null, out) == null, "second transform must be a no-op");
        ok(!patch.inspect(read(out)).matched(), "inspect() on patched FighterAI must miss");
        ok(patch.inspect(read(raw)).matched(), "inspect() on stock FighterAI must hit (control)");

        ClassNode before = read(raw), after = read(out);
        eq(after.methods.size(), before.methods.size(), "FighterAI method count unchanged");
        eq(after.fields.size(), before.fields.size(), "FighterAI field count unchanged");
        eq(tryCatchTotal(after), tryCatchTotal(before), "FighterAI try/catch count unchanged");

        MethodNode beforeAdv = method(before, "advance", "(F)V");
        MethodNode afterAdv = method(after, "advance", "(F)V");
        List<AbstractInsnNode> b = real(beforeAdv), a = real(afterAdv);
        List<String> bSigs = signatures(beforeAdv), aSigs = signatures(afterAdv);

        int i1b = indexOfInvoke(b, M, "setLeaderThreatEval", 0);
        int i2b = indexOfInvoke(b, M, "setLeaderFlockingAI", 0);
        int i1a = indexOfInvoke(a, M, "setLeaderThreatEval", 0);
        int i2a = indexOfInvoke(a, M, "setLeaderFlockingAI", 0);
        eq(countInvoke(afterAdv, M, "setLeaderThreatEval"), 1, "setLeaderThreatEval exactly once in advance");
        eq(countInvoke(afterAdv, M, "setLeaderFlockingAI"), 1, "setLeaderFlockingAI exactly once in advance");

        // Original two-setter block starts four instructions before the first setter invoke.
        int setterStartB = i1b - 4;
        ok(sig(b.get(setterStartB)).equals(Opcodes.ALOAD + ":0")
                && b.get(setterStartB + 1) instanceof FieldInsnNode fw && fw.owner.equals(FIGHTER) && fw.name.equals("wing")
                && b.get(setterStartB + 2).getOpcode() == Opcodes.ALOAD
                && b.get(setterStartB + 3) instanceof FieldInsnNode ft && ft.owner.equals(FIGHTER) && ft.name.equals("threatEvalAI"),
                "located original two-setter block start (aload_0; getfield wing; aload_0; getfield threatEvalAI)");

        // Outer branch in the original: iload_2; ifne setterStart ; iload_3; ifeq target.
        int outerIfneB = -1, outerIfeqB = -1, outerIfeqTargetB = -1;
        MapHolder outer = findOuterBranch(b, beforeAdv);
        outerIfneB = outer.ifneIndex;
        outerIfeqB = outer.ifeqIndex;
        outerIfeqTargetB = outer.ifeqTarget;
        eq(outerIfneB + 2, outerIfeqB, "outer iload_3; ifeq follows iload_2; ifne immediately");
        eq(outer.ifneTarget, setterStartB, "outer ifne must target the original PC302 setter block start");
        ok(outerIfeqTargetB > i2b, "outer ifeq must jump past the setters");

        // Locate the systemAI block start in the original: aload_0; getfield systemAI; fload_1.
        int systemStartB = -1;
        for (int i = 0; i + 2 < b.size(); i++) {
            if (b.get(i).getOpcode() == Opcodes.ALOAD
                    && b.get(i + 1) instanceof FieldInsnNode fs && fs.owner.equals(FIGHTER) && fs.name.equals("systemAI")
                    && b.get(i + 2).getOpcode() == Opcodes.FLOAD) {
                systemStartB = i;
                break;
            }
        }
        ok(systemStartB > i2b, "located RC8/R? systemAI block (aload_0; getfield systemAI; fload_1) after setters");

        // Build the expected after-signature list: original sequence with exactly the documented insertions.
        List<String> expected = new ArrayList<>(bSigs);
        List<String> guardPair = List.of(Opcodes.ILOAD + ":2", Opcodes.IFEQ + ":jump");
        expected.addAll(setterStartB, guardPair);
        if (rc8) {
            List<String> nullGuard = List.of(Opcodes.ALOAD + ":0",
                    Opcodes.GETFIELD + ":" + FIGHTER + ".wing:L" + M + ";",
                    Opcodes.INVOKEVIRTUAL + ":" + M + ".getLeaderFlockingAI()Lcom/fs/starfarer/combat/ai/movement/",
                    Opcodes.IFNULL + ":jump");
            // Match only the prefix for the invoke (descriptor differs per slot) by replacing the last element below.
            nullGuard = new ArrayList<>(nullGuard.subList(0, 2));
            nullGuard.add(Opcodes.INVOKEVIRTUAL + ":" + M + ".getLeaderFlockingAI" + flockingDesc(rc8));
            nullGuard.add(Opcodes.IFNULL + ":jump");
            expected.addAll(systemStartB + guardPair.size(), nullGuard);
        }
        eq(aSigs.size(), expected.size(), "advance instruction count equals original plus documented insertions");
        int diffAt = firstDiff(aSigs, expected);
        ok(diffAt < 0, "advance signature must equal original plus exactly the inserted guard(s); first diff at index "
                + diffAt + " actual=" + slice(aSigs, diffAt - 3, diffAt + 5) + " expected=" + slice(expected, diffAt - 3, diffAt + 5));
        eq(aSigs, expected, "advance signature must equal original plus exactly the inserted guard(s); BOMBER region and all else unchanged");

        // Inserted guard: iload_2; ifeq targeting the instruction right after the second setter.
        int guardK = -1, guardTarget = -1;
        for (int i = 0; i + 1 < a.size(); i++) {
            if (a.get(i).getOpcode() == Opcodes.ILOAD && ((VarInsnNode) a.get(i)).var == 2
                    && a.get(i + 1) instanceof JumpInsnNode j && j.getOpcode() == Opcodes.IFEQ) {
                int t = labelIndex(afterAdv).get(j.label);
                if (t == i2a + 1) {
                    ok(guardK < 0, "only one inserted iload_2; ifeq guard targeting post-setter node");
                    guardK = i;
                    guardTarget = t;
                }
            }
        }
        ok(guardK >= 0, "inserted guard iload_2; ifeq before the setters must exist");
        eq(guardK, setterStartB, "inserted guard sits at the original PC302 setter block start");
        eq(guardTarget, i2a + 1, "inserted guard target is the node right after the second setter");

        // Outer branch after patch: ifne targets the inserted guard; ifeq target is mapped to the same original instruction.
        MapHolder outBranch = findOuterBranch(a, afterAdv);
        eq(outBranch.ifneIndex, guardK - 4, "outer iload_2; ifne stays four instructions before the inserted guard (iload_2, ifne, iload_3, ifeq, guard)");
        eq(outBranch.ifneTarget, guardK, "outer ifne must target the inserted guard");
        // Only the leader guard pair sits before the outer ifeq target (the BOMBER / systemAI blocks come later).
        int shiftAtOuterIfeq = guardPair.size();
        eq(outBranch.ifeqTarget, outerIfeqTargetB + shiftAtOuterIfeq, "outer ifeq target maps to the same original PC441 instruction");

        // RC8-only null guard around getLeaderFlockingAI() -> systemAI. Count full guard triples
        // (aload_0; getfield wing; invokevirtual M.getLeaderFlockingAI; ifnull): RC8 1 -> 2, RC10 stays 3.
        int flockingGuardsBefore = guardTripleCount(beforeAdv, M, "getLeaderFlockingAI");
        int flockingGuardsAfter = guardTripleCount(afterAdv, M, "getLeaderFlockingAI");
        String fDesc = flockingDesc(rc8);
        eq(countInvoke(beforeAdv, M, "getLeaderFlockingAI", fDesc), rc8 ? 3 : 5,
                "stock advance calls M.getLeaderFlockingAI the expected number of times");
        eq(countInvoke(afterAdv, M, "getLeaderFlockingAI", fDesc), rc8 ? 4 : 5,
                "patched advance calls M.getLeaderFlockingAI the expected number of times");
        if (rc8) {
            eq(flockingGuardsBefore, 1, "RC8 stock has 1 getLeaderFlockingAI guard triple");
            eq(flockingGuardsAfter, 2, "RC8 patch inserts exactly one new getLeaderFlockingAI guard triple");
            // Locate the inserted ifnull: an IFNULL preceded (in real order) by aload_0; getfield wing; invokevirtual getLeaderFlockingAI.
            int guardInvoke = -1, guardIfnull = -1;
            for (int i = 2; i + 1 < a.size(); i++) {
                if (a.get(i - 2).getOpcode() == Opcodes.ALOAD
                        && a.get(i - 1) instanceof FieldInsnNode fw && fw.owner.equals(FIGHTER) && fw.name.equals("wing")
                        && a.get(i) instanceof MethodInsnNode mi && mi.owner.equals(M) && mi.name.equals("getLeaderFlockingAI")
                        && a.get(i + 1) instanceof JumpInsnNode j && j.getOpcode() == Opcodes.IFNULL) {
                    if (i - 2 == systemStartB + guardPair.size()) {
                        ok(guardInvoke < 0, "single RC8 null guard");
                        guardInvoke = i - 2;
                        guardIfnull = i + 1;
                    }
                }
            }
            ok(guardInvoke >= 0, "RC8 inserted null guard aload_0; getfield wing; getLeaderFlockingAI; ifnull must exist before the systemAI block");
            eq(guardInvoke, systemStartB + guardPair.size(), "RC8 null guard precedes the original systemAI block");
            // Target must be the original PC865 anchor: the first aload_0; getfield shieldAI after the systemAI block.
            int shieldB = -1;
            for (int i = systemStartB + 1; i + 1 < b.size(); i++) {
                if (b.get(i).getOpcode() == Opcodes.ALOAD
                        && b.get(i + 1) instanceof FieldInsnNode fs && fs.owner.equals(FIGHTER) && fs.name.equals("shieldAI")) {
                    shieldB = i;
                    break;
                }
            }
            ok(shieldB > 0, "located original shieldAI anchor after systemAI block");
            int shieldAfter = shieldB + guardPair.size() + 4;
            eq(labelIndex(afterAdv).get(((JumpInsnNode) a.get(guardIfnull)).label), shieldAfter,
                    "RC8 null guard jumps to the original PC865 shieldAI anchor");
        } else {
            eq(flockingGuardsBefore, 3, "RC10 stock already has 3 getLeaderFlockingAI guard triples");
            eq(flockingGuardsAfter, 3, "RC10 patch must not add any null guard");
            eq(aSigs.size(), bSigs.size() + 2, "RC10 advance gains exactly the iload_2; ifeq pair");
        }

        // BOMBER region: verify the explicit anchors inside original PC324-365 (distinct from the full-sequence equality above).
        int afterSetter = i2a + 1;
        int aload4Ifnull = -1;
        for (int i = afterSetter; i + 1 < a.size(); i++) {
            if (a.get(i) instanceof VarInsnNode v && v.getOpcode() == Opcodes.ALOAD && v.var == 4
                    && a.get(i + 1) instanceof JumpInsnNode j && j.getOpcode() == Opcodes.IFNULL) {
                aload4Ifnull = i;
                break;
            }
        }
        ok(aload4Ifnull > afterSetter, "located BOMBER region end anchor (aload 4; ifnull)");
        int bomberThreatCalls = 0, bomberChecks = 0, bomberNullStores = 0;
        for (int i = afterSetter; i < aload4Ifnull; i++) {
            if (a.get(i) instanceof MethodInsnNode mi) {
                if (mi.owner.equals("com/fs/starfarer/combat/ai/D")
                        && mi.desc.equals("(F)Lcom/fs/starfarer/combat/ai/D$o;")) bomberThreatCalls++;
                if (mi.name.equals("isBomber")) bomberChecks++;
            }
            if (a.get(i).getOpcode() == Opcodes.ACONST_NULL && a.get(i + 1).getOpcode() == Opcodes.ASTORE) bomberNullStores++;
        }
        eq(bomberThreatCalls, 2, "BOMBER region keeps both D.(F) threat-eval invocations");
        eq(bomberChecks, 1, "BOMBER region keeps exactly one spec.isBomber() check");
        eq(bomberNullStores, 1, "BOMBER region keeps aconst_null; astore 4");
        System.out.println("PASS Item2 " + profile + " advance bytecode: outer iload_2;ifne/iload_3;ifeq kept; inserted iload_2;ifeq at PC302 "
                + "targeting post-setter node; setLeaderThreatEval=1 setLeaderFlockingAI=1; BOMBER region unchanged "
                + "(2 D.(F) calls, 1 isBomber, aconst_null;astore); "
                + (rc8 ? "RC8 null guard inserted (IFNULL->PC865 anchor), guard triples 1->2, getter calls 3->4"
                        : "RC10 no additional null guard, guard triples 3->3, getter calls 5->5")
                + "; idempotent");

        laneTruthTable(profile);
        standaloneGate();
        wingFieldShape(profile, rc8);
        System.out.println("PASS Item2 " + profile + " standalone gate: (a) standalone live leader WAVE1/WAVE2; "
                + "(b) non-empty returning SAFE; (c) dead bay carrier SAFE; (d) dead sourceShip SAFE; "
                + "real M fields + bay getShip + Ship.isAlive verified by ASM");
        System.out.println("PASS Item2 " + profile + " lane fixture: "
                + io.combatturbo.agent.ai.FighterLaneFixture.run());
    }

    private static String flockingDesc(boolean rc8) {
        return "()L" + (rc8 ? MOVE_A : MOVE_OO) + ";";
    }

    private static int firstDiff(List<String> a, List<String> b) {
        int n = Math.min(a.size(), b.size());
        for (int i = 0; i < n; i++) if (!a.get(i).equals(b.get(i))) return i;
        return a.size() == b.size() ? -1 : n;
    }

    private static String slice(List<String> xs, int from, int to) {
        int f = Math.max(0, from), t = Math.min(xs.size(), to);
        StringBuilder sb = new StringBuilder("[");
        for (int i = f; i < t; i++) { if (i > f) sb.append(", "); sb.append(i).append("=").append(xs.get(i)); }
        return sb.append("]").toString();
    }

    /** Count aload_0; getfield wing; invokevirtual M.<getter>; ifnull guard triples in real instruction order. */
    private static int guardTripleCount(MethodNode m, String owner, String getterName) {
        List<AbstractInsnNode> r = real(m);
        int n = 0;
        for (int i = 0; i + 3 < r.size(); i++) {
            if (r.get(i) instanceof VarInsnNode v && v.getOpcode() == Opcodes.ALOAD && v.var == 0
                    && r.get(i + 1) instanceof FieldInsnNode f && f.owner.equals(FIGHTER) && f.name.equals("wing")
                    && r.get(i + 2) instanceof MethodInsnNode mi && mi.owner.equals(owner) && mi.name.equals(getterName)
                    && r.get(i + 3) instanceof JumpInsnNode j && j.getOpcode() == Opcodes.IFNULL) n++;
        }
        return n;
    }

    private static final class MapHolder {
        int ifneIndex = -1, ifneTarget = -1, ifeqIndex = -1, ifeqTarget = -1;
    }

    private static MapHolder findOuterBranch(List<AbstractInsnNode> r, MethodNode m) {
        MapHolder h = new MapHolder();
        var labels = labelIndex(m);
        for (int i = 0; i + 1 < r.size(); i++) {
            if (!(r.get(i) instanceof VarInsnNode v) || !(r.get(i + 1) instanceof JumpInsnNode j)) continue;
            if (v.getOpcode() == Opcodes.ILOAD && v.var == 2 && j.getOpcode() == Opcodes.IFNE && h.ifneIndex < 0) {
                h.ifneIndex = i;
                h.ifneTarget = labels.get(j.label);
            } else if (v.getOpcode() == Opcodes.ILOAD && v.var == 3 && j.getOpcode() == Opcodes.IFEQ && h.ifeqIndex < 0
                    && h.ifneIndex >= 0 && i == h.ifneIndex + 2) {
                h.ifeqIndex = i;
                h.ifeqTarget = labels.get(j.label);
            }
        }
        ok(h.ifneIndex >= 0 && h.ifeqIndex >= 0, "outer branch iload_2; ifne ... iload_3; ifeq not found");
        ok(h.ifneTarget >= 0 && h.ifeqTarget >= 0, "outer branch jump targets must be labels (not swallowed)");
        return h;
    }

    private static int indexOfInvoke(List<AbstractInsnNode> r, String owner, String name, int nth) {
        int seen = 0;
        for (int i = 0; i < r.size(); i++) {
            if (r.get(i) instanceof MethodInsnNode mi && mi.owner.equals(owner) && mi.name.equals(name)) {
                if (seen == nth) return i;
                seen++;
            }
        }
        throw new AssertionError("invoke not found: " + owner + "." + name + " #" + nth);
    }

    /** Exhaustive truth table for the lane policy and the named acceptance rows. */
    private static void laneTruthTable(String profile) {
        int checked = 0;
        for (int mask = 0; mask < 128; mask++) {
            boolean carrierAlive = (mask & 1) != 0;
            boolean shapeOk = (mask & 2) != 0;
            boolean leaderMatches = (mask & 4) != 0;
            boolean rawLeaderReturning = (mask & 8) != 0;
            boolean isLeader = (mask & 16) != 0;
            boolean inMembers = (mask & 32) != 0;
            boolean returning = (mask & 64) != 0;
            int actual = DualLaneGate.fighterLane(carrierAlive, shapeOk, leaderMatches, rawLeaderReturning, isLeader, inMembers, returning);
            int expected;
            if (!carrierAlive || !shapeOk || !leaderMatches || rawLeaderReturning) expected = WaveContext.NONE;
            // For a leader the raw leader-returning scan is authoritative (rawLeaderReturning is false here);
            // callers pass the same identity scan as `returning`, so (leader, returning=true, rawRet=false) is unreachable.
            else if (isLeader) expected = WaveContext.WAVE1;
            else expected = (inMembers && !returning) ? WaveContext.WAVE2 : WaveContext.NONE;
            eq(expected, actual, "fighterLane truth row mask=" + mask + " (alive=" + carrierAlive + " shape=" + shapeOk
                    + " match=" + leaderMatches + " rawRet=" + rawLeaderReturning + " leader=" + isLeader
                    + " inMembers=" + inMembers + " returning=" + returning + ")");
            checked++;
        }
        // Named acceptance rows.
        eq(WaveContext.WAVE1, DualLaneGate.fighterLane(true, true, true, false, true, true, false), "healthy leader -> WAVE1");
        eq(WaveContext.WAVE2, DualLaneGate.fighterLane(true, true, true, false, false, true, false), "healthy wingman -> WAVE2");
        eq(WaveContext.NONE, DualLaneGate.fighterLane(true, true, true, false, false, true, true), "returning wingman -> NONE");
        eq(WaveContext.NONE, DualLaneGate.fighterLane(true, true, true, true, true, true, false), "returning leader -> whole wing NONE");
        eq(WaveContext.NONE, DualLaneGate.fighterLane(false, true, true, false, true, true, false), "dead carrier -> NONE");
        eq(WaveContext.NONE, DualLaneGate.fighterLane(true, false, true, false, true, true, false), "bad shape -> NONE");
        eq(WaveContext.NONE, DualLaneGate.fighterLane(true, true, false, false, true, true, false), "leader mismatch -> NONE");
        eq(WaveContext.NONE, DualLaneGate.fighterLane(true, true, true, false, false, false, false), "non-leader not in members -> NONE");
        eq(WaveContext.WAVE1, DualLaneGate.fighterLane(true, true, true, false, true, true, true),
                "leader row uses rawLeaderReturning (unreachable caller-inconsistent combination: returning=true, rawRet=false)");
        System.out.println("PASS " + profile + " DualLaneGate.fighterLane truth table: " + checked + "/128 rows exact, 8 named cases exact");
    }

    /** (a)-(d) through the pure gate helpers because exact() requires the system loader for real game classes. */
    private static void standaloneGate() throws Exception {
        // (a) bay==null, sourceShip==null, returning empty, leader alive -> parallel WAVE1/WAVE2.
        boolean a = standaloneOk(true, carrierSourceOk(false, false, false, false), true, true);
        ok(a, "(a) standalone live leader must pass the carrier gate");
        eq(WaveContext.WAVE1, DualLaneGate.fighterLane(a, true, true, false, true, true, false),
                "(a) standalone leader -> WAVE1");
        eq(WaveContext.WAVE2, DualLaneGate.fighterLane(a, true, true, false, false, true, false),
                "(a) standalone wingman -> WAVE2");
        // (b) bay==null, returning non-empty -> SAFE.
        boolean b = standaloneOk(true, carrierSourceOk(false, false, false, false), false, true);
        ok(!b, "(b) non-empty returning list must fail the standalone gate");
        eq(WaveContext.NONE, DualLaneGate.fighterLane(b, true, true, false, true, true, true),
                "(b) returning leader -> NONE");
        eq(WaveContext.NONE, DualLaneGate.fighterLane(b, true, true, false, false, true, true),
                "(b) returning wingman -> NONE");
        // (c) bay!=null with a dead carrier -> SAFE (bay path passes carrierSourceOk(true, alive, false, false)).
        boolean c = standaloneOk(true, carrierSourceOk(true, false, false, false), true, true);
        ok(!c, "(c) dead bay carrier must fail the carrier gate");
        eq(WaveContext.NONE, DualLaneGate.fighterLane(c, true, true, false, true, true, false),
                "(c) dead carrier leader -> NONE");
        eq(WaveContext.NONE, DualLaneGate.fighterLane(c, true, true, false, false, true, false),
                "(c) dead carrier wingman -> NONE");
        ok(standaloneOk(true, carrierSourceOk(true, true, false, false), true, true),
                "(c) control: live bay carrier passes");
        // (d) bay==null, sourceShip!=null and dead -> SAFE.
        boolean d = standaloneOk(true, carrierSourceOk(false, false, true, false), true, true);
        ok(!d, "(d) dead sourceShip must fail the standalone gate");
        eq(WaveContext.NONE, DualLaneGate.fighterLane(d, true, true, false, true, true, false),
                "(d) dead sourceShip leader -> NONE");
        eq(WaveContext.NONE, DualLaneGate.fighterLane(d, true, true, false, false, true, false),
                "(d) dead sourceShip wingman -> NONE");
        ok(!standaloneOk(true, carrierSourceOk(false, false, true, true), true, true),
                "(d) live sourceShip also fails without an attached bay");
        // Remaining clauses and fail-closed controls.
        ok(!standaloneOk(false, true, true, true), "malformed shape must fail the gate");
        ok(!standaloneOk(true, true, true, false), "null/dead raw leader must fail the gate");
        ok(standaloneOk(true, true, true, true), "all clauses true must pass the gate");
    }

    private static boolean standaloneOk(boolean shapeOk, boolean sourceOk, boolean returningEmpty, boolean leaderAlive)
            throws Exception {
        java.lang.reflect.Method m = DualLaneGate.class.getDeclaredMethod("standaloneOk",
                boolean.class, boolean.class, boolean.class, boolean.class);
        m.setAccessible(true);
        return (Boolean) m.invoke(null, shapeOk, sourceOk, returningEmpty, leaderAlive);
    }

    private static boolean carrierSourceOk(boolean bayPresent, boolean bayCarrierAlive, boolean sourceShipPresent,
                                           boolean sourceShipAlive) throws Exception {
        java.lang.reflect.Method m = DualLaneGate.class.getDeclaredMethod("carrierSourceOk",
                boolean.class, boolean.class, boolean.class, boolean.class);
        m.setAccessible(true);
        return (Boolean) m.invoke(null, bayPresent, bayCarrierAlive, sourceShipPresent, sourceShipAlive);
    }

    /** Real wing shape and the field/method names used by the gate, read from the slot's game classes. */
    private static void wingFieldShape(String profile, boolean rc8) throws Exception {
        String ship = "Lcom/fs/starfarer/combat/entities/Ship;";
        ClassNode m = read(resource("com/fs/starfarer/combat/ai/M"));
        fieldDesc(m, rc8 ? "class" : "\u00d500000",
                "Lcom/fs/starfarer/combat/entities/ship/" + (rc8 ? "A/C" : "oOOO/C") + ";");
        fieldDesc(m, rc8 ? "o00000" : "super", ship);
        fieldDesc(m, "\u00d3O0000", "Ljava/util/List;");
        fieldDesc(m, rc8 ? "new.super" : "\u00f4O0000", "Ljava/util/List;");
        fieldDesc(m, rc8 ? "\u00d800000" : "void", ship);
        ClassNode bay = read(resource("com/fs/starfarer/combat/entities/ship/" + (rc8 ? "A/C" : "oOOO/C")));
        publicVirtual(bay, "getShip", "()" + ship);
        ClassNode shipClass = read(resource("com/fs/starfarer/combat/entities/Ship"));
        publicVirtual(shipClass, "isAlive", "()Z");
    }

    private static void fieldDesc(ClassNode n, String name, String desc) {
        org.objectweb.asm.tree.FieldNode found = null;
        for (org.objectweb.asm.tree.FieldNode f : n.fields)
            if (f.name.equals(name)) {
                ok(found == null, "duplicate " + n.name + " field " + name);
                found = f;
            }
        ok(found != null, "real " + n.name + " field " + name + " must exist");
        eq(desc, found.desc, "real " + n.name + " field " + name + " descriptor");
    }

    private static void publicVirtual(ClassNode n, String name, String desc) {
        MethodNode found = null;
        for (MethodNode m : n.methods)
            if (m.name.equals(name) && m.desc.equals(desc)) {
                found = m;
                break;
            }
        ok(found != null, "real " + n.name + " method " + name + desc + " must exist");
        ok((found.access & Opcodes.ACC_PUBLIC) != 0 && (found.access & Opcodes.ACC_STATIC) == 0,
                "real " + n.name + "." + name + " must be public virtual");
    }
}
