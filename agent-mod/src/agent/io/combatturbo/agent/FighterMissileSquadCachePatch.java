package io.combatturbo.agent;

import java.util.List;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;

/**
 * Item 3 (Track B): route FighterAI's missile candidate scan through the wing cache.
 *
 * <p>In {@code avoidMissiles()V} only the stock {@code getCheckIterator(location,
 * 400 + 2r, 400 + 2r)} sequence (PC23-48, real ops 11..26) is replaced by
 * {@code MissileCandidateRuntime.iterator(this)}; the local-4 iterator is consumed by the
 * original loop unchanged. Everything else in the method stays byte-for-byte in place.
 *
 * <p>In {@code advance()V} a single no-op-unless-Route-A hook is inserted before the first real
 * instruction. The other advance() patch (returning-race guard) edits different regions; both
 * checks locate their anchors structurally, never by absolute instruction index, so they compose
 * in either order.
 */
public final class FighterMissileSquadCachePatch extends ShapePatch {
    static final String F = "com/fs/starfarer/combat/ai/FighterAI",
            SHIP = "com/fs/starfarer/combat/entities/Ship",
            MISSILE = "com/fs/starfarer/combat/entities/Missile",
            ENGINE = "com/fs/starfarer/combat/CombatEngine",
            GRID = "com/fs/starfarer/combat/E/G",
            RUNTIME = "io/combatturbo/agent/ai/MissileCandidateRuntime",
            WING = "Lcom/fs/starfarer/combat/ai/M;",
            QUERY = "(" + VEC + "FF)" + ITER,
            ITERATOR_CALL = "(" + OBJECT + ")" + ITER,
            PUBLISH_CALL = "(" + OBJECT + ")V";

    public FighterMissileSquadCachePatch() {
        super(F, "fighter-ai-missile-squad-cache",
                "Reuse one expanded missile candidate scan per fighter wing during the read-only AI phase");
    }

    void check(ClassNode n, boolean patched) {
        need(F.equals(n.name), "owner");
        avoidMissiles(n, patched);
        advance(n, patched);
    }

    public void apply(ClassNode n, MatchPlan plan) {
        editAvoidMissiles(n);
        editAdvance(n);
    }
    private static final CommittedLoaders APPLIED_LOADERS=new CommittedLoaders();
    public static boolean isApplied(ClassLoader loader){return APPLIED_LOADERS.contains(loader);}
    @Override public void onCommit(ClassLoader loader,String internalName){APPLIED_LOADERS.add(loader,internalName);}
    @Override public void onReject(ClassLoader loader,String internalName){APPLIED_LOADERS.remove(loader,internalName);}

    // ---------------------------------------------------------------- avoidMissiles()V

    private static void avoidMissiles(ClassNode n, boolean patched) {
        MethodNode m = method(n, "avoidMissiles", "()V");
        hasFlags(m, ACC_PRIVATE);
        need(m.tryCatchBlocks.isEmpty(), "avoidMissiles handlers");
        need(m.maxLocals >= 7 && m.maxStack >= 1, "avoidMissiles locals/stack");
        List<AbstractInsnNode> a = ops(m);
        need(a.size() == (patched ? 37 : 50), "avoidMissiles opcode count");

        // PC0-19 (ops 0..10): owner lookup, grid, collision radius. Never touched.
        need(v(a.get(0), ALOAD, 0) && f(a.get(1), GETFIELD, F, "ship", "L" + SHIP + ";")
                        && call(a.get(2), INVOKEVIRTUAL, SHIP, "getOwner", "()I") && v(a.get(3), ISTORE, 1)
                        && call(a.get(4), INVOKESTATIC, ENGINE, "getInstance", "()L" + ENGINE + ";")
                        && call(a.get(5), INVOKEVIRTUAL, ENGINE, "getAiGridMissiles", "()L" + GRID + ";")
                        && v(a.get(6), ASTORE, 2) && v(a.get(7), ALOAD, 0)
                        && f(a.get(8), GETFIELD, F, "ship", "L" + SHIP + ";")
                        && call(a.get(9), INVOKEVIRTUAL, SHIP, "getCollisionRadius", "()F")
                        && v(a.get(10), FSTORE, 3),
                "avoidMissiles setup");

        if (!patched) {
            // PC23-48: grid.getCheckIterator(ship.getLocation(), 400 + 2r, 400 + 2r) -> local 4.
            int k = 11;
            need(v(a.get(k), ALOAD, 2) && v(a.get(k + 1), ALOAD, 0)
                            && f(a.get(k + 2), GETFIELD, F, "ship", "L" + SHIP + ";")
                            && call(a.get(k + 3), INVOKEVIRTUAL, SHIP, "getLocation", "()" + VEC)
                            && fourHundred(a.get(k + 4)) && v(a.get(k + 5), FLOAD, 3)
                            && a.get(k + 6).getOpcode() == FCONST_2 && a.get(k + 7).getOpcode() == FMUL
                            && a.get(k + 8).getOpcode() == FADD
                            && fourHundred(a.get(k + 9)) && v(a.get(k + 10), FLOAD, 3)
                            && a.get(k + 11).getOpcode() == FCONST_2 && a.get(k + 12).getOpcode() == FMUL
                            && a.get(k + 13).getOpcode() == FADD
                            && call(a.get(k + 14), INVOKEVIRTUAL, GRID, "getCheckIterator", QUERY)
                            && v(a.get(k + 15), ASTORE, 4),
                    "avoidMissiles stock query");
            loop(a, 27, false);
        } else {
            // Replaced PC23-48: aload_0; MissileCandidateRuntime.iterator(this); astore 4.
            need(v(a.get(11), ALOAD, 0)
                            && call(a.get(12), INVOKESTATIC, RUNTIME, "iterator", ITERATOR_CALL)
                            && v(a.get(13), ASTORE, 4),
                    "missile cache dispatch");
            loop(a, 14, true);
        }

        need(count(a, i -> call(i, INVOKEVIRTUAL, GRID, "getCheckIterator", QUERY)) == (patched ? 0 : 1),
                "vanilla query count");
        need(count(a, i -> call(i, INVOKESTATIC, RUNTIME, "iterator", ITERATOR_CALL)) == (patched ? 1 : 0),
                "cache dispatch count");
        need(count(a, i -> type(i, INSTANCEOF, MISSILE)) == 1, "missile instanceof count");
        need(count(a, i -> type(i, CHECKCAST, MISSILE)) == 1, "missile cast count");
    }

    private static void loop(List<AbstractInsnNode> a, int s, boolean patched) {
        need(jumps(a.get(s), GOTO, a.get(s + 19)) && v(a.get(s + 1), ALOAD, 4)
                        && call(a.get(s + 2), INVOKEINTERFACE, "java/util/Iterator", "next", "()Ljava/lang/Object;")
                        && v(a.get(s + 3), ASTORE, 5) && v(a.get(s + 4), ALOAD, 5)
                        && type(a.get(s + 5), INSTANCEOF, MISSILE)
                        && jumps(a.get(s + 6), IFEQ, a.get(s + 19))
                        && v(a.get(s + 7), ALOAD, 5) && type(a.get(s + 8), CHECKCAST, MISSILE)
                        && v(a.get(s + 9), ASTORE, 6) && v(a.get(s + 10), ALOAD, 6)
                        && call(a.get(s + 11), INVOKEVIRTUAL, MISSILE, "getOwner", "()I")
                        && v(a.get(s + 12), ILOAD, 1) && jumps(a.get(s + 13), IF_ICMPNE, a.get(s + 15))
                        && jumps(a.get(s + 14), GOTO, a.get(s + 19))
                        && v(a.get(s + 15), ALOAD, 0)
                        && flocking(a.get(s + 16)) && v(a.get(s + 17), ALOAD, 6)
                        && dispatch(a.get(s + 18), (FieldInsnNode) a.get(s + 16))
                        && v(a.get(s + 19), ALOAD, 4)
                        && call(a.get(s + 20), INVOKEINTERFACE, "java/util/Iterator", "hasNext", "()Z")
                        && jumps(a.get(s + 21), IFNE, a.get(s + 1))
                        && a.get(s + 22).getOpcode() == RETURN,
                "avoidMissiles loop");
        need(patched || s == 27, "loop anchor");
        need(count(a, i -> i instanceof MethodInsnNode x && x.getOpcode() == INVOKEVIRTUAL
                && x.owner.startsWith("com/fs/starfarer/combat/ai/movement/")) == 1, "flocking dispatch count");
    }

    private static boolean flocking(AbstractInsnNode i) {
        return i instanceof FieldInsnNode x && x.getOpcode() == GETFIELD && x.owner.equals(F)
                && x.name.equals("flockingAI") && x.desc.startsWith("L") && x.desc.endsWith(";");
    }

    private static boolean dispatch(AbstractInsnNode i, FieldInsnNode flocking) {
        if (!(i instanceof MethodInsnNode x) || x.getOpcode() != INVOKEVIRTUAL) return false;
        String owner = flocking.desc.substring(1, flocking.desc.length() - 1);
        return x.owner.equals(owner);
    }

    private static void editAvoidMissiles(ClassNode n) {
        MethodNode m = method(n, "avoidMissiles", "()V");
        List<AbstractInsnNode> a = ops(m);
        int k = one(a, i -> call(i, INVOKEVIRTUAL, GRID, "getCheckIterator", QUERY), "avoidMissiles query");
        need(k >= 14, "avoidMissiles query position");
        int start = k - 14, end = k + 1;
        need(start >= 11 && v(a.get(start), ALOAD, 2) && v(a.get(end), ASTORE, 4),
                "avoidMissiles replacement bounds");
        AbstractInsnNode first = a.get(start), last = a.get(end);
        AbstractInsnNode after = last.getNext();
        m.instructions.insertBefore(first, seq(new VarInsnNode(ALOAD, 0),
                new MethodInsnNode(INVOKESTATIC, RUNTIME, "iterator", ITERATOR_CALL, false),
                new VarInsnNode(ASTORE, 4)));
        for (AbstractInsnNode i = first; i != after; ) {
            AbstractInsnNode next = i.getNext();
            m.instructions.remove(i);
            i = next;
        }
        m.localVariables = null;
        m.visibleLocalVariableAnnotations = null;
        m.invisibleLocalVariableAnnotations = null;
    }

    private static boolean fourHundred(AbstractInsnNode i) {
        return i instanceof LdcInsnNode l && l.cst instanceof Float f
                && Float.floatToIntBits(f) == Float.floatToIntBits(400F);
    }

    // ---------------------------------------------------------------- advance(F)V

    private static void advance(ClassNode n, boolean patched) {
        MethodNode m = method(n, "advance", "(F)V");
        hasFlags(m, ACC_PUBLIC);
        need(m.maxLocals >= 2 && m.maxStack >= 1, "advance locals/stack");
        List<AbstractInsnNode> a = ops(m);

        int base = 0;
        if (patched) {
            need(a.size() >= 4 && v(a.get(0), ALOAD, 0)
                            && call(a.get(1), INVOKESTATIC, RUNTIME, "publishIfRouteA", PUBLISH_CALL),
                    "advance entry hook");
            need(count(a, i -> call(i, INVOKESTATIC, RUNTIME, "publishIfRouteA", PUBLISH_CALL)) == 1,
                    "advance hook count");
            base = 2;
        } else {
            need(count(a, i -> call(i, INVOKESTATIC, RUNTIME, "publishIfRouteA", PUBLISH_CALL)) == 0,
                    "advance hook absent");
        }

        // Original entry: refresh wing from ship.getWing(), then return early if still null.
        need(v(a.get(base), ALOAD, 0) && f(a.get(base + 1), GETFIELD, F, "ship", "L" + SHIP + ";")
                        && a.get(base + 2).getOpcode() == IFNULL
                        && v(a.get(base + 3), ALOAD, 0) && v(a.get(base + 4), ALOAD, 0)
                        && f(a.get(base + 5), GETFIELD, F, "ship", "L" + SHIP + ";")
                        && call(a.get(base + 6), INVOKEVIRTUAL, SHIP, "getWing", "()" + WING)
                        && f(a.get(base + 7), PUTFIELD, F, "wing", WING)
                        && v(a.get(base + 8), ALOAD, 0) && f(a.get(base + 9), GETFIELD, F, "wing", WING)
                        && a.get(base + 10).getOpcode() == IFNONNULL,
                "advance entry");
        // The returning-race guard and this hook only insert instructions; the missile scan call
        // that the guard must still reach is expected exactly once in both orders.
        need(count(a, i -> call(i, INVOKEVIRTUAL, F, "avoidMissiles", "()V")) == 1,
                "advance avoidMissiles call");
    }

    private static void editAdvance(ClassNode n) {
        MethodNode m = method(n, "advance", "(F)V");
        AbstractInsnNode first = real(m.instructions.getFirst());
        need(first != null && v(first, ALOAD, 0), "advance first instruction");
        m.instructions.insertBefore(first, seq(new VarInsnNode(ALOAD, 0),
                new MethodInsnNode(INVOKESTATIC, RUNTIME, "publishIfRouteA", PUBLISH_CALL, false)));
    }
}
