package io.combatturbo.agent;

import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/**
 * Opt-in pure-scalar geometry fastpath for hot combat line/segment/polygon-ray queries:
 *  1) com/fs/util/oOOO.(Vector2f,Vector2f,Vector2f)F (RC8 o00000, RC10 super):
 *     eliminates 3 temp Vector2f allocations and 1 redundant sqrt->square per call.
 *  2) com/fs/util/oOOO.(Vector2f,Vector2f,Vector2f,Vector2f)Vector2f (RC8 o00000, RC10 super):
 *     loads coordinates once, rejects non-intersecting pairs without fdiv (~90% of calls),
 *     and eliminates the unused ub fdiv while preserving exact collinear/IEEE-754 semantics.
 *  3) com/fs/starfarer/combat/ai/OO0O.super / N.o00000 (Vector2f,Vector2f,Bounds)Vector2f:
 *     indexed RandomAccess scan (Iterator fallback), hoists ray coordinates out of the segment
 *     loop, tracks closest hit in scalar float registers, and allocates at most one Vector2f
 *     after the loop (instead of one per intersecting segment + ArrayList$Itr).
 *
 * Strictly zero runtime helper imports (W060AUDIT clean) and live-Bounds safe (never caches or
 * mutates Bounds; reads bounds.segments and seg.p1/p2 identically to vanilla).
 */
public final class GeomScalarFastpathPatch implements CombatPatch {
    public static final String ID = "geom-scalar-fastpath";
    static final String O_UTIL = "com/fs/util/oOOO";
    static final String OO0O_RC8 = "com/fs/starfarer/combat/ai/OO0O";
    static final String OO0O_RC10 = "com/fs/starfarer/combat/ai/N";
    static final String BOUNDS_RC8 = "com/fs/starfarer/combat/E/o0OO";
    static final String BOUNDS_RC10 = "com/fs/starfarer/combat/E/String";
    static final String VEC = "org/lwjgl/util/vector/Vector2f";
    static final String RVEC = "org/lwjgl/util/vector/ReadableVector2f";
    static final String VD = "L" + VEC + ";";
    static final String DIST_DESC = "(" + VD + VD + VD + ")F";
    static final String INTER_DESC = "(" + VD + VD + VD + VD + ")" + VD;
    static final String POLY_DESC_RC8 = "(" + VD + VD + "L" + BOUNDS_RC8 + ";)" + VD;
    static final String POLY_DESC_RC10 = "(" + VD + VD + "L" + BOUNDS_RC10 + ";)" + VD;

    @Override
    public String id() { return ID; }

    @Override
    public String description() {
        return "Pure-scalar point-to-line, segment-intersect, and Bounds ray-segment fastpath";
    }

    @Override
    public boolean defaultEnabled() { return true; }

    @Override
    public boolean targetCandidateFilter(String name) {
        if (O_UTIL.equals(name)) return true;
        VersionProfile p = VersionProfile.current();
        if (p == VersionProfile.UNKNOWN) return false;
        return (p.isRc10() ? OO0O_RC10 : OO0O_RC8).equals(name);
    }

    private static List<MethodNode> findStaticPublic(ClassNode n, String desc) {
        List<MethodNode> out = new ArrayList<>();
        for (MethodNode m : n.methods) {
            if ((m.access & (ACC_PUBLIC | ACC_STATIC)) == (ACC_PUBLIC | ACC_STATIC) && desc.equals(m.desc)) {
                out.add(m);
            }
        }
        return out;
    }

    private static int countNew(MethodNode m, String type) {
        int c = 0;
        for (AbstractInsnNode i : m.instructions) {
            if (i.getOpcode() == NEW && i instanceof TypeInsnNode t && type.equals(t.desc)) c++;
        }
        return c;
    }

    private static int countOp(MethodNode m, int opcode) {
        int c = 0;
        for (AbstractInsnNode i : m.instructions) if (i.getOpcode() == opcode) c++;
        return c;
    }

    private static int countCall(MethodNode m, int opcode, String owner, String name, String desc) {
        int c = 0;
        for (AbstractInsnNode i : m.instructions) {
            if (i.getOpcode() == opcode && i instanceof MethodInsnNode mi
                && owner.equals(mi.owner)
                && (name == null || name.equals(mi.name))
                && (desc == null || desc.equals(mi.desc))) c++;
        }
        return c;
    }

    private static int countField(MethodNode m, int opcode, String owner, String name, String desc) {
        int c = 0;
        for (AbstractInsnNode i : m.instructions) {
            if (i.getOpcode() == opcode && i instanceof FieldInsnNode fi
                && owner.equals(fi.owner)
                && name.equals(fi.name)
                && desc.equals(fi.desc)) c++;
        }
        return c;
    }

    @Override
    public MatchPlan inspect(ClassNode input) {
        if (O_UTIL.equals(input.name)) {
            List<MethodNode> dists = findStaticPublic(input, DIST_DESC);
            List<MethodNode> inters = findStaticPublic(input, INTER_DESC);
            if (dists.size() != 1 || inters.size() != 1) {
                return MatchPlan.miss(ID + ": expected unique dist/inter methods in " + input.name);
            }
            MethodNode dist = dists.get(0);
            MethodNode inter = inters.get(0);
            if (!dist.tryCatchBlocks.isEmpty() || !inter.tryCatchBlocks.isEmpty()) {
                return MatchPlan.miss(ID + ": unexpected try-catch in oOOO");
            }
            if (countNew(dist, VEC) != 3
                || countCall(dist, INVOKESTATIC, VEC, "sub", "(" + VD + VD + VD + ")" + VD) != 2
                || countCall(dist, INVOKEVIRTUAL, VEC, "length", "()F") != 2) {
                return MatchPlan.miss(ID + ": oOOO dist shape drift");
            }
            if (countNew(inter, VEC) != 3
                || countOp(inter, FDIV) != 2
                || countCall(inter, INVOKESPECIAL, VEC, "<init>", "(L" + RVEC + ";)V") != 2
                || countCall(inter, INVOKESPECIAL, VEC, "<init>", "()V") != 1) {
                return MatchPlan.miss(ID + ": oOOO inter shape drift");
            }
            return new MatchPlan(true, dist.name, inter.name, "unique oOOO scalar dist+inter contract");
        }
        if (OO0O_RC8.equals(input.name) || OO0O_RC10.equals(input.name)) {
            String boundsOwner = OO0O_RC8.equals(input.name) ? BOUNDS_RC8 : BOUNDS_RC10;
            String polyDesc = OO0O_RC8.equals(input.name) ? POLY_DESC_RC8 : POLY_DESC_RC10;
            List<MethodNode> polys = findStaticPublic(input, polyDesc);
            if (polys.size() != 1) {
                return MatchPlan.miss(ID + ": expected unique bounds-ray method in " + input.name);
            }
            MethodNode poly = polys.get(0);
            if (!poly.tryCatchBlocks.isEmpty()) {
                return MatchPlan.miss(ID + ": unexpected try-catch in bounds-ray");
            }
            String segOwner = boundsOwner + "$o";
            if (countField(poly, GETFIELD, boundsOwner, "segments", "Ljava/util/List;") != 1
                || countField(poly, GETFIELD, segOwner, "p1", VD) != 1
                || countField(poly, GETFIELD, segOwner, "p2", VD) != 1
                || countCall(poly, INVOKESTATIC, O_UTIL, null, INTER_DESC) != 1
                || countCall(poly, INVOKESTATIC, "com/fs/starfarer/prototype/Utils", null, "(" + VD + VD + ")F") != 1) {
                return MatchPlan.miss(ID + ": bounds-ray shape drift in " + input.name);
            }
            String interName = null;
            for (AbstractInsnNode i : poly.instructions) {
                if (i.getOpcode() == INVOKESTATIC && i instanceof MethodInsnNode mi
                    && O_UTIL.equals(mi.owner) && INTER_DESC.equals(mi.desc)) {
                    interName = mi.name;
                    break;
                }
            }
            if (interName == null) return MatchPlan.miss(ID + ": missing oOOO intersect call");
            return new MatchPlan(true, poly.name, boundsOwner + "|" + interName, "unique bounds-ray scalar contract");
        }
        return MatchPlan.miss(ID + ": unsupported target " + input.name);
    }

    @Override
    public void apply(ClassNode working, MatchPlan plan) {
        if (O_UTIL.equals(working.name)) {
            MethodNode dist = findStaticPublic(working, DIST_DESC).get(0);
            MethodNode inter = findStaticPublic(working, INTER_DESC).get(0);
            rewritePointLineDist(dist);
            rewriteSegIntersect(inter);
            return;
        }
        if (OO0O_RC8.equals(working.name) || OO0O_RC10.equals(working.name)) {
            String[] parts = plan.desc().split("\\|", 2);
            String boundsOwner = parts[0];
            String interMethod = parts[1];
            String polyDesc = OO0O_RC8.equals(working.name) ? POLY_DESC_RC8 : POLY_DESC_RC10;
            MethodNode poly = findStaticPublic(working, polyDesc).get(0);
            rewritePolyRay(poly, boundsOwner, interMethod);
        }
    }

    private static void resetMethodBody(MethodNode m, InsnList code) {
        m.instructions.clear();
        m.instructions.add(code);
        m.tryCatchBlocks.clear();
        if (m.localVariables != null) m.localVariables.clear();
        m.maxStack = 0;
        m.maxLocals = 0;
    }

    /**
     * Pure scalar rewrite of com/fs/util/oOOO.(Vector2f a, Vector2f b, Vector2f p)F.
     * Zero allocations, 1 Math.sqrt (instead of 3 Vector2f + 2 Math.sqrt).
     */
    private static void rewritePointLineDist(MethodNode m) {
        InsnList ins = new InsnList();
        // 0=a, 1=b, 2=p; 3=px, 4=py, 5=ax, 6=ay, 7=dx, 8=dy, 9=t, 10=rx, 11=ry
        // Read p, a, b in vanilla dereference order for exact NPE equivalence.
        ins.add(new VarInsnNode(ALOAD, 2));
        ins.add(new FieldInsnNode(GETFIELD, VEC, "x", "F"));
        ins.add(new VarInsnNode(FSTORE, 3));
        ins.add(new VarInsnNode(ALOAD, 2));
        ins.add(new FieldInsnNode(GETFIELD, VEC, "y", "F"));
        ins.add(new VarInsnNode(FSTORE, 4));

        ins.add(new VarInsnNode(ALOAD, 0));
        ins.add(new FieldInsnNode(GETFIELD, VEC, "x", "F"));
        ins.add(new VarInsnNode(FSTORE, 5));
        ins.add(new VarInsnNode(ALOAD, 0));
        ins.add(new FieldInsnNode(GETFIELD, VEC, "y", "F"));
        ins.add(new VarInsnNode(FSTORE, 6));

        ins.add(new VarInsnNode(ALOAD, 1));
        ins.add(new FieldInsnNode(GETFIELD, VEC, "x", "F"));
        ins.add(new VarInsnNode(FLOAD, 5));
        ins.add(new InsnNode(FSUB));
        ins.add(new VarInsnNode(FSTORE, 7));

        ins.add(new VarInsnNode(ALOAD, 1));
        ins.add(new FieldInsnNode(GETFIELD, VEC, "y", "F"));
        ins.add(new VarInsnNode(FLOAD, 6));
        ins.add(new InsnNode(FSUB));
        ins.add(new VarInsnNode(FSTORE, 8));

        // t = ((px - ax) * dx + (py - ay) * dy) / (dx * dx + dy * dy)
        ins.add(new VarInsnNode(FLOAD, 3));
        ins.add(new VarInsnNode(FLOAD, 5));
        ins.add(new InsnNode(FSUB));
        ins.add(new VarInsnNode(FLOAD, 7));
        ins.add(new InsnNode(FMUL));
        ins.add(new VarInsnNode(FLOAD, 4));
        ins.add(new VarInsnNode(FLOAD, 6));
        ins.add(new InsnNode(FSUB));
        ins.add(new VarInsnNode(FLOAD, 8));
        ins.add(new InsnNode(FMUL));
        ins.add(new InsnNode(FADD));

        ins.add(new VarInsnNode(FLOAD, 7));
        ins.add(new VarInsnNode(FLOAD, 7));
        ins.add(new InsnNode(FMUL));
        ins.add(new VarInsnNode(FLOAD, 8));
        ins.add(new VarInsnNode(FLOAD, 8));
        ins.add(new InsnNode(FMUL));
        ins.add(new InsnNode(FADD));
        ins.add(new InsnNode(FDIV));
        ins.add(new VarInsnNode(FSTORE, 9));

        // rx = (ax + t * dx) - px; ry = (ay + t * dy) - py
        ins.add(new VarInsnNode(FLOAD, 5));
        ins.add(new VarInsnNode(FLOAD, 9));
        ins.add(new VarInsnNode(FLOAD, 7));
        ins.add(new InsnNode(FMUL));
        ins.add(new InsnNode(FADD));
        ins.add(new VarInsnNode(FLOAD, 3));
        ins.add(new InsnNode(FSUB));
        ins.add(new VarInsnNode(FSTORE, 10));

        ins.add(new VarInsnNode(FLOAD, 6));
        ins.add(new VarInsnNode(FLOAD, 9));
        ins.add(new VarInsnNode(FLOAD, 8));
        ins.add(new InsnNode(FMUL));
        ins.add(new InsnNode(FADD));
        ins.add(new VarInsnNode(FLOAD, 4));
        ins.add(new InsnNode(FSUB));
        ins.add(new VarInsnNode(FSTORE, 11));

        // return (float) Math.sqrt((double)(rx * rx + ry * ry))
        ins.add(new VarInsnNode(FLOAD, 10));
        ins.add(new VarInsnNode(FLOAD, 10));
        ins.add(new InsnNode(FMUL));
        ins.add(new VarInsnNode(FLOAD, 11));
        ins.add(new VarInsnNode(FLOAD, 11));
        ins.add(new InsnNode(FMUL));
        ins.add(new InsnNode(FADD));
        ins.add(new InsnNode(F2D));
        ins.add(new MethodInsnNode(INVOKESTATIC, "java/lang/Math", "sqrt", "(D)D", false));
        ins.add(new InsnNode(D2F));
        ins.add(new InsnNode(FRETURN));

        resetMethodBody(m, ins);
    }

    /**
     * Fast no-fdiv early-reject rewrite of com/fs/util/oOOO.(Vector2f a, Vector2f b, Vector2f c, Vector2f d)Vector2f.
     */
    private static void rewriteSegIntersect(MethodNode m) {
        InsnList ins = new InsnList();
        // 0=a, 1=b, 2=c, 3=d
        // 4=ax, 5=ay, 6=bx, 7=by, 8=abx, 9=aby
        // 10=cx, 11=cy, 12=dx, 13=dy, 14=cdx, 15=cdy
        // 16=acx, 17=acy, 18=denom, 19=uaNum, 20=ubNum, 21=ua
        // 22=minX, 23=maxX, 24=minY, 25=maxY
        // 26=out (Object slot, never mixed with float)
        LabelNode checkNeg = new LabelNode();
        LabelNode doHit = new LabelNode();
        LabelNode checkZero = new LabelNode();
        LabelNode retNull = new LabelNode();
        LabelNode aGeBx = new LabelNode();
        LabelNode doneX = new LabelNode();
        LabelNode aGeBy = new LabelNode();
        LabelNode doneY = new LabelNode();
        LabelNode checkD = new LabelNode();

        // Read d, c, b, a unconditionally (preserves NPE on any null arg)
        ins.add(new VarInsnNode(ALOAD, 3));
        ins.add(new FieldInsnNode(GETFIELD, VEC, "y", "F"));
        ins.add(new VarInsnNode(FSTORE, 13));
        ins.add(new VarInsnNode(ALOAD, 3));
        ins.add(new FieldInsnNode(GETFIELD, VEC, "x", "F"));
        ins.add(new VarInsnNode(FSTORE, 12));

        ins.add(new VarInsnNode(ALOAD, 2));
        ins.add(new FieldInsnNode(GETFIELD, VEC, "y", "F"));
        ins.add(new VarInsnNode(FSTORE, 11));
        ins.add(new VarInsnNode(ALOAD, 2));
        ins.add(new FieldInsnNode(GETFIELD, VEC, "x", "F"));
        ins.add(new VarInsnNode(FSTORE, 10));

        ins.add(new VarInsnNode(ALOAD, 1));
        ins.add(new FieldInsnNode(GETFIELD, VEC, "x", "F"));
        ins.add(new VarInsnNode(FSTORE, 6));
        ins.add(new VarInsnNode(ALOAD, 1));
        ins.add(new FieldInsnNode(GETFIELD, VEC, "y", "F"));
        ins.add(new VarInsnNode(FSTORE, 7));

        ins.add(new VarInsnNode(ALOAD, 0));
        ins.add(new FieldInsnNode(GETFIELD, VEC, "x", "F"));
        ins.add(new VarInsnNode(FSTORE, 4));
        ins.add(new VarInsnNode(ALOAD, 0));
        ins.add(new FieldInsnNode(GETFIELD, VEC, "y", "F"));
        ins.add(new VarInsnNode(FSTORE, 5));

        // abx = bx - ax; aby = by - ay; cdx = dx - cx; cdy = dy - cy; acx = ax - cx; acy = ay - cy
        ins.add(new VarInsnNode(FLOAD, 6)); ins.add(new VarInsnNode(FLOAD, 4)); ins.add(new InsnNode(FSUB)); ins.add(new VarInsnNode(FSTORE, 8));
        ins.add(new VarInsnNode(FLOAD, 7)); ins.add(new VarInsnNode(FLOAD, 5)); ins.add(new InsnNode(FSUB)); ins.add(new VarInsnNode(FSTORE, 9));
        ins.add(new VarInsnNode(FLOAD, 12)); ins.add(new VarInsnNode(FLOAD, 10)); ins.add(new InsnNode(FSUB)); ins.add(new VarInsnNode(FSTORE, 14));
        ins.add(new VarInsnNode(FLOAD, 13)); ins.add(new VarInsnNode(FLOAD, 11)); ins.add(new InsnNode(FSUB)); ins.add(new VarInsnNode(FSTORE, 15));
        ins.add(new VarInsnNode(FLOAD, 4)); ins.add(new VarInsnNode(FLOAD, 10)); ins.add(new InsnNode(FSUB)); ins.add(new VarInsnNode(FSTORE, 16));
        ins.add(new VarInsnNode(FLOAD, 5)); ins.add(new VarInsnNode(FLOAD, 11)); ins.add(new InsnNode(FSUB)); ins.add(new VarInsnNode(FSTORE, 17));

        // denom = cdy * abx - cdx * aby
        ins.add(new VarInsnNode(FLOAD, 15)); ins.add(new VarInsnNode(FLOAD, 8)); ins.add(new InsnNode(FMUL));
        ins.add(new VarInsnNode(FLOAD, 14)); ins.add(new VarInsnNode(FLOAD, 9)); ins.add(new InsnNode(FMUL));
        ins.add(new InsnNode(FSUB)); ins.add(new VarInsnNode(FSTORE, 18));
        // uaNum = cdx * acy - cdy * acx
        ins.add(new VarInsnNode(FLOAD, 14)); ins.add(new VarInsnNode(FLOAD, 17)); ins.add(new InsnNode(FMUL));
        ins.add(new VarInsnNode(FLOAD, 15)); ins.add(new VarInsnNode(FLOAD, 16)); ins.add(new InsnNode(FMUL));
        ins.add(new InsnNode(FSUB)); ins.add(new VarInsnNode(FSTORE, 19));
        // ubNum = abx * acy - aby * acx
        ins.add(new VarInsnNode(FLOAD, 8)); ins.add(new VarInsnNode(FLOAD, 17)); ins.add(new InsnNode(FMUL));
        ins.add(new VarInsnNode(FLOAD, 9)); ins.add(new VarInsnNode(FLOAD, 16)); ins.add(new InsnNode(FMUL));
        ins.add(new InsnNode(FSUB)); ins.add(new VarInsnNode(FSTORE, 20));

        // if (denom > 0f)
        ins.add(new VarInsnNode(FLOAD, 18)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPL));
        ins.add(new JumpInsnNode(IFLE, checkNeg));
        ins.add(new VarInsnNode(FLOAD, 19)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFLT, retNull));
        ins.add(new VarInsnNode(FLOAD, 19)); ins.add(new VarInsnNode(FLOAD, 18)); ins.add(new InsnNode(FCMPG)); ins.add(new JumpInsnNode(IFGT, retNull));
        ins.add(new VarInsnNode(FLOAD, 20)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFLT, retNull));
        ins.add(new VarInsnNode(FLOAD, 20)); ins.add(new VarInsnNode(FLOAD, 18)); ins.add(new InsnNode(FCMPG)); ins.add(new JumpInsnNode(IFGT, retNull));
        ins.add(new JumpInsnNode(GOTO, doHit));

        // else if (denom < 0f)
        ins.add(checkNeg);
        ins.add(new VarInsnNode(FLOAD, 18)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPG));
        ins.add(new JumpInsnNode(IFGE, checkZero));
        ins.add(new VarInsnNode(FLOAD, 19)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPG)); ins.add(new JumpInsnNode(IFGT, retNull));
        ins.add(new VarInsnNode(FLOAD, 19)); ins.add(new VarInsnNode(FLOAD, 18)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFLT, retNull));
        ins.add(new VarInsnNode(FLOAD, 20)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPG)); ins.add(new JumpInsnNode(IFGT, retNull));
        ins.add(new VarInsnNode(FLOAD, 20)); ins.add(new VarInsnNode(FLOAD, 18)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFLT, retNull));

        // doHit: ua = uaNum / denom; verify 0 <= ua <= 1 (guards Inf/Inf=NaN) and guard Inf/Inf on ubNum
        LabelNode ubInfOk = new LabelNode();
        ins.add(doHit);
        ins.add(new VarInsnNode(FLOAD, 18));
        ins.add(new MethodInsnNode(INVOKESTATIC, "java/lang/Float", "isInfinite", "(F)Z", false));
        ins.add(new JumpInsnNode(IFEQ, ubInfOk));
        ins.add(new VarInsnNode(FLOAD, 20));
        ins.add(new MethodInsnNode(INVOKESTATIC, "java/lang/Float", "isInfinite", "(F)Z", false));
        ins.add(new JumpInsnNode(IFNE, retNull));
        ins.add(ubInfOk);
        ins.add(new VarInsnNode(FLOAD, 19)); ins.add(new VarInsnNode(FLOAD, 18)); ins.add(new InsnNode(FDIV)); ins.add(new VarInsnNode(FSTORE, 21));
        ins.add(new VarInsnNode(FLOAD, 21)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFLT, retNull));
        ins.add(new VarInsnNode(FLOAD, 21)); ins.add(new InsnNode(FCONST_1)); ins.add(new InsnNode(FCMPG)); ins.add(new JumpInsnNode(IFGT, retNull));

        ins.add(new TypeInsnNode(NEW, VEC));
        ins.add(new InsnNode(DUP));
        ins.add(new MethodInsnNode(INVOKESPECIAL, VEC, "<init>", "()V", false));
        ins.add(new VarInsnNode(ASTORE, 26));
        ins.add(new VarInsnNode(ALOAD, 26));
        ins.add(new VarInsnNode(FLOAD, 4)); ins.add(new VarInsnNode(FLOAD, 21)); ins.add(new VarInsnNode(FLOAD, 8)); ins.add(new InsnNode(FMUL)); ins.add(new InsnNode(FADD));
        ins.add(new FieldInsnNode(PUTFIELD, VEC, "x", "F"));
        ins.add(new VarInsnNode(ALOAD, 26));
        ins.add(new VarInsnNode(FLOAD, 5)); ins.add(new VarInsnNode(FLOAD, 21)); ins.add(new VarInsnNode(FLOAD, 9)); ins.add(new InsnNode(FMUL)); ins.add(new InsnNode(FADD));
        ins.add(new FieldInsnNode(PUTFIELD, VEC, "y", "F"));
        ins.add(new VarInsnNode(ALOAD, 26));
        ins.add(new InsnNode(ARETURN));

        // checkZero: exact collinear check when denom==0 && uaNum==0 && ubNum==0
        ins.add(checkZero);
        ins.add(new VarInsnNode(FLOAD, 18)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFNE, retNull));
        ins.add(new VarInsnNode(FLOAD, 19)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFNE, retNull));
        ins.add(new VarInsnNode(FLOAD, 20)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFNE, retNull));

        ins.add(new VarInsnNode(FLOAD, 4)); ins.add(new VarInsnNode(FLOAD, 6)); ins.add(new InsnNode(FCMPG)); ins.add(new JumpInsnNode(IFGE, aGeBx));
        ins.add(new VarInsnNode(FLOAD, 4)); ins.add(new VarInsnNode(FSTORE, 22));
        ins.add(new VarInsnNode(FLOAD, 6)); ins.add(new VarInsnNode(FSTORE, 23));
        ins.add(new JumpInsnNode(GOTO, doneX));
        ins.add(aGeBx);
        ins.add(new VarInsnNode(FLOAD, 6)); ins.add(new VarInsnNode(FSTORE, 22));
        ins.add(new VarInsnNode(FLOAD, 4)); ins.add(new VarInsnNode(FSTORE, 23));
        ins.add(doneX);

        ins.add(new VarInsnNode(FLOAD, 5)); ins.add(new VarInsnNode(FLOAD, 7)); ins.add(new InsnNode(FCMPG)); ins.add(new JumpInsnNode(IFGE, aGeBy));
        ins.add(new VarInsnNode(FLOAD, 5)); ins.add(new VarInsnNode(FSTORE, 24));
        ins.add(new VarInsnNode(FLOAD, 7)); ins.add(new VarInsnNode(FSTORE, 25));
        ins.add(new JumpInsnNode(GOTO, doneY));
        ins.add(aGeBy);
        ins.add(new VarInsnNode(FLOAD, 7)); ins.add(new VarInsnNode(FSTORE, 24));
        ins.add(new VarInsnNode(FLOAD, 5)); ins.add(new VarInsnNode(FSTORE, 25));
        ins.add(doneY);

        // if (cx >= minX && cx <= maxX && cy >= minY && cy <= maxY) return new Vector2f(c);
        ins.add(new VarInsnNode(FLOAD, 10)); ins.add(new VarInsnNode(FLOAD, 22)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFLT, checkD));
        ins.add(new VarInsnNode(FLOAD, 10)); ins.add(new VarInsnNode(FLOAD, 23)); ins.add(new InsnNode(FCMPG)); ins.add(new JumpInsnNode(IFGT, checkD));
        ins.add(new VarInsnNode(FLOAD, 11)); ins.add(new VarInsnNode(FLOAD, 24)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFLT, checkD));
        ins.add(new VarInsnNode(FLOAD, 11)); ins.add(new VarInsnNode(FLOAD, 25)); ins.add(new InsnNode(FCMPG)); ins.add(new JumpInsnNode(IFGT, checkD));
        ins.add(new TypeInsnNode(NEW, VEC)); ins.add(new InsnNode(DUP)); ins.add(new VarInsnNode(ALOAD, 2));
        ins.add(new MethodInsnNode(INVOKESPECIAL, VEC, "<init>", "(L" + RVEC + ";)V", false));
        ins.add(new InsnNode(ARETURN));

        // if (dx >= minX && dx <= maxX && dy >= minY && dy <= maxY) return new Vector2f(d);
        ins.add(checkD);
        ins.add(new VarInsnNode(FLOAD, 12)); ins.add(new VarInsnNode(FLOAD, 22)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFLT, retNull));
        ins.add(new VarInsnNode(FLOAD, 12)); ins.add(new VarInsnNode(FLOAD, 23)); ins.add(new InsnNode(FCMPG)); ins.add(new JumpInsnNode(IFGT, retNull));
        ins.add(new VarInsnNode(FLOAD, 13)); ins.add(new VarInsnNode(FLOAD, 24)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFLT, retNull));
        ins.add(new VarInsnNode(FLOAD, 13)); ins.add(new VarInsnNode(FLOAD, 25)); ins.add(new InsnNode(FCMPG)); ins.add(new JumpInsnNode(IFGT, retNull));
        ins.add(new TypeInsnNode(NEW, VEC)); ins.add(new InsnNode(DUP)); ins.add(new VarInsnNode(ALOAD, 3));
        ins.add(new MethodInsnNode(INVOKESPECIAL, VEC, "<init>", "(L" + RVEC + ";)V", false));
        ins.add(new InsnNode(ARETURN));

        ins.add(retNull);
        ins.add(new InsnNode(ACONST_NULL));
        ins.add(new InsnNode(ARETURN));

        resetMethodBody(m, ins);
    }

    /**
     * Scalar closest-hit rewrite of OO0O.super / N.o00000 (Vector2f a, Vector2f b, Bounds bounds)Vector2f.
     * Eliminates ArrayList$Itr allocation, hoists ray coordinates, avoids per-hit Vector2f allocation,
     * and delegates ultra-rare collinear cases (denom==0 && uaNum==0 && ubNum==0) to com/fs/util/oOOO.
     */
    private static void rewritePolyRay(MethodNode m, String boundsOwner, String interMethod) {
        String segOwner = boundsOwner + "$o";
        InsnList ins = new InsnList();
        // 0=a, 1=b, 2=bounds
        // Objects: 3=segs(List), 4=it(Iterator), 5=seg(segOwner), 6=p1(Vec), 7=p2(Vec), 8=ch(Vec)
        // Ints: 9=isRA, 10=idx, 11=n, 12=hasHit
        // Floats: 13=ax, 14=ay, 15=abx, 16=aby, 17=bestDistSq, 18=bestX, 19=bestY,
        //         20=cx, 21=cy, 22=cdx, 23=cdy, 24=acx, 25=acy,
        //         26=denom, 27=uaNum, 28=ubNum, 29=ua, 30=hx, 31=hy, 32=distSq
        LabelNode nonEmpty = new LabelNode();
        LabelNode initIter = new LabelNode();
        LabelNode loopHead = new LabelNode();
        LabelNode nextIter = new LabelNode();
        LabelNode haveSeg = new LabelNode();
        LabelNode checkNeg = new LabelNode();
        LabelNode segHit = new LabelNode();
        LabelNode checkCollinear = new LabelNode();
        LabelNode checkDist = new LabelNode();
        LabelNode loopEnd = new LabelNode();
        LabelNode retNull = new LabelNode();

        ins.add(new VarInsnNode(ALOAD, 2));
        ins.add(new FieldInsnNode(GETFIELD, boundsOwner, "segments", "Ljava/util/List;"));
        ins.add(new VarInsnNode(ASTORE, 3));
        ins.add(new VarInsnNode(ALOAD, 3));
        ins.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/List", "size", "()I", true));
        ins.add(new VarInsnNode(ISTORE, 11));
        ins.add(new VarInsnNode(ILOAD, 11));
        ins.add(new JumpInsnNode(IFNE, nonEmpty));
        ins.add(new InsnNode(ACONST_NULL));
        ins.add(new InsnNode(ARETURN));

        ins.add(nonEmpty);
        ins.add(new VarInsnNode(ALOAD, 0)); ins.add(new FieldInsnNode(GETFIELD, VEC, "x", "F")); ins.add(new VarInsnNode(FSTORE, 13));
        ins.add(new VarInsnNode(ALOAD, 0)); ins.add(new FieldInsnNode(GETFIELD, VEC, "y", "F")); ins.add(new VarInsnNode(FSTORE, 14));
        ins.add(new VarInsnNode(ALOAD, 1)); ins.add(new FieldInsnNode(GETFIELD, VEC, "x", "F")); ins.add(new VarInsnNode(FLOAD, 13)); ins.add(new InsnNode(FSUB)); ins.add(new VarInsnNode(FSTORE, 15));
        ins.add(new VarInsnNode(ALOAD, 1)); ins.add(new FieldInsnNode(GETFIELD, VEC, "y", "F")); ins.add(new VarInsnNode(FLOAD, 14)); ins.add(new InsnNode(FSUB)); ins.add(new VarInsnNode(FSTORE, 16));

        ins.add(new LdcInsnNode(Float.MAX_VALUE)); ins.add(new VarInsnNode(FSTORE, 17));
        ins.add(new InsnNode(FCONST_0)); ins.add(new VarInsnNode(FSTORE, 18));
        ins.add(new InsnNode(FCONST_0)); ins.add(new VarInsnNode(FSTORE, 19));
        ins.add(new InsnNode(ICONST_0)); ins.add(new VarInsnNode(ISTORE, 12));
        ins.add(new InsnNode(ICONST_0)); ins.add(new VarInsnNode(ISTORE, 10));

        ins.add(new VarInsnNode(ALOAD, 3));
        ins.add(new TypeInsnNode(INSTANCEOF, "java/util/RandomAccess"));
        ins.add(new VarInsnNode(ISTORE, 9));
        ins.add(new VarInsnNode(ILOAD, 9));
        ins.add(new JumpInsnNode(IFEQ, initIter));
        ins.add(new InsnNode(ACONST_NULL));
        ins.add(new VarInsnNode(ASTORE, 4));
        ins.add(new JumpInsnNode(GOTO, loopHead));

        ins.add(initIter);
        ins.add(new VarInsnNode(ALOAD, 3));
        ins.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/List", "iterator", "()Ljava/util/Iterator;", true));
        ins.add(new VarInsnNode(ASTORE, 4));

        ins.add(loopHead);
        ins.add(new VarInsnNode(ILOAD, 9));
        ins.add(new JumpInsnNode(IFEQ, nextIter));
        ins.add(new VarInsnNode(ILOAD, 10));
        ins.add(new VarInsnNode(ILOAD, 11));
        ins.add(new JumpInsnNode(IF_ICMPGE, loopEnd));
        ins.add(new VarInsnNode(ALOAD, 3));
        ins.add(new VarInsnNode(ILOAD, 10));
        ins.add(new IincInsnNode(10, 1));
        ins.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/List", "get", "(I)Ljava/lang/Object;", true));
        ins.add(new TypeInsnNode(CHECKCAST, segOwner));
        ins.add(new VarInsnNode(ASTORE, 5));
        ins.add(new JumpInsnNode(GOTO, haveSeg));

        ins.add(nextIter);
        ins.add(new VarInsnNode(ALOAD, 4));
        ins.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/Iterator", "hasNext", "()Z", true));
        ins.add(new JumpInsnNode(IFEQ, loopEnd));
        ins.add(new VarInsnNode(ALOAD, 4));
        ins.add(new MethodInsnNode(INVOKEINTERFACE, "java/util/Iterator", "next", "()Ljava/lang/Object;", true));
        ins.add(new TypeInsnNode(CHECKCAST, segOwner));
        ins.add(new VarInsnNode(ASTORE, 5));

        ins.add(haveSeg);
        ins.add(new VarInsnNode(ALOAD, 5)); ins.add(new FieldInsnNode(GETFIELD, segOwner, "p1", VD)); ins.add(new VarInsnNode(ASTORE, 6));
        ins.add(new VarInsnNode(ALOAD, 5)); ins.add(new FieldInsnNode(GETFIELD, segOwner, "p2", VD)); ins.add(new VarInsnNode(ASTORE, 7));

        ins.add(new VarInsnNode(ALOAD, 6)); ins.add(new FieldInsnNode(GETFIELD, VEC, "x", "F")); ins.add(new VarInsnNode(FSTORE, 20));
        ins.add(new VarInsnNode(ALOAD, 6)); ins.add(new FieldInsnNode(GETFIELD, VEC, "y", "F")); ins.add(new VarInsnNode(FSTORE, 21));
        ins.add(new VarInsnNode(ALOAD, 7)); ins.add(new FieldInsnNode(GETFIELD, VEC, "x", "F")); ins.add(new VarInsnNode(FLOAD, 20)); ins.add(new InsnNode(FSUB)); ins.add(new VarInsnNode(FSTORE, 22));
        ins.add(new VarInsnNode(ALOAD, 7)); ins.add(new FieldInsnNode(GETFIELD, VEC, "y", "F")); ins.add(new VarInsnNode(FLOAD, 21)); ins.add(new InsnNode(FSUB)); ins.add(new VarInsnNode(FSTORE, 23));

        ins.add(new VarInsnNode(FLOAD, 13)); ins.add(new VarInsnNode(FLOAD, 20)); ins.add(new InsnNode(FSUB)); ins.add(new VarInsnNode(FSTORE, 24));
        ins.add(new VarInsnNode(FLOAD, 14)); ins.add(new VarInsnNode(FLOAD, 21)); ins.add(new InsnNode(FSUB)); ins.add(new VarInsnNode(FSTORE, 25));

        // denom = cdy * abx - cdx * aby
        ins.add(new VarInsnNode(FLOAD, 23)); ins.add(new VarInsnNode(FLOAD, 15)); ins.add(new InsnNode(FMUL));
        ins.add(new VarInsnNode(FLOAD, 22)); ins.add(new VarInsnNode(FLOAD, 16)); ins.add(new InsnNode(FMUL));
        ins.add(new InsnNode(FSUB)); ins.add(new VarInsnNode(FSTORE, 26));
        // uaNum = cdx * acy - cdy * acx
        ins.add(new VarInsnNode(FLOAD, 22)); ins.add(new VarInsnNode(FLOAD, 25)); ins.add(new InsnNode(FMUL));
        ins.add(new VarInsnNode(FLOAD, 23)); ins.add(new VarInsnNode(FLOAD, 24)); ins.add(new InsnNode(FMUL));
        ins.add(new InsnNode(FSUB)); ins.add(new VarInsnNode(FSTORE, 27));
        // ubNum = abx * acy - aby * acx
        ins.add(new VarInsnNode(FLOAD, 15)); ins.add(new VarInsnNode(FLOAD, 25)); ins.add(new InsnNode(FMUL));
        ins.add(new VarInsnNode(FLOAD, 16)); ins.add(new VarInsnNode(FLOAD, 24)); ins.add(new InsnNode(FMUL));
        ins.add(new InsnNode(FSUB)); ins.add(new VarInsnNode(FSTORE, 28));

        // denom > 0f
        ins.add(new VarInsnNode(FLOAD, 26)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPL));
        ins.add(new JumpInsnNode(IFLE, checkNeg));
        ins.add(new VarInsnNode(FLOAD, 27)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFLT, loopHead));
        ins.add(new VarInsnNode(FLOAD, 27)); ins.add(new VarInsnNode(FLOAD, 26)); ins.add(new InsnNode(FCMPG)); ins.add(new JumpInsnNode(IFGT, loopHead));
        ins.add(new VarInsnNode(FLOAD, 28)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFLT, loopHead));
        ins.add(new VarInsnNode(FLOAD, 28)); ins.add(new VarInsnNode(FLOAD, 26)); ins.add(new InsnNode(FCMPG)); ins.add(new JumpInsnNode(IFGT, loopHead));
        ins.add(new JumpInsnNode(GOTO, segHit));

        // denom < 0f
        ins.add(checkNeg);
        ins.add(new VarInsnNode(FLOAD, 26)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPG));
        ins.add(new JumpInsnNode(IFGE, checkCollinear));
        ins.add(new VarInsnNode(FLOAD, 27)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPG)); ins.add(new JumpInsnNode(IFGT, loopHead));
        ins.add(new VarInsnNode(FLOAD, 27)); ins.add(new VarInsnNode(FLOAD, 26)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFLT, loopHead));
        ins.add(new VarInsnNode(FLOAD, 28)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPG)); ins.add(new JumpInsnNode(IFGT, loopHead));
        ins.add(new VarInsnNode(FLOAD, 28)); ins.add(new VarInsnNode(FLOAD, 26)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFLT, loopHead));

        LabelNode polyUbInfOk = new LabelNode();
        ins.add(segHit);
        ins.add(new VarInsnNode(FLOAD, 26));
        ins.add(new MethodInsnNode(INVOKESTATIC, "java/lang/Float", "isInfinite", "(F)Z", false));
        ins.add(new JumpInsnNode(IFEQ, polyUbInfOk));
        ins.add(new VarInsnNode(FLOAD, 28));
        ins.add(new MethodInsnNode(INVOKESTATIC, "java/lang/Float", "isInfinite", "(F)Z", false));
        ins.add(new JumpInsnNode(IFNE, loopHead));
        ins.add(polyUbInfOk);
        ins.add(new VarInsnNode(FLOAD, 27)); ins.add(new VarInsnNode(FLOAD, 26)); ins.add(new InsnNode(FDIV)); ins.add(new VarInsnNode(FSTORE, 29));
        ins.add(new VarInsnNode(FLOAD, 29)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFLT, loopHead));
        ins.add(new VarInsnNode(FLOAD, 29)); ins.add(new InsnNode(FCONST_1)); ins.add(new InsnNode(FCMPG)); ins.add(new JumpInsnNode(IFGT, loopHead));
        ins.add(new VarInsnNode(FLOAD, 13)); ins.add(new VarInsnNode(FLOAD, 29)); ins.add(new VarInsnNode(FLOAD, 15)); ins.add(new InsnNode(FMUL)); ins.add(new InsnNode(FADD)); ins.add(new VarInsnNode(FSTORE, 30));
        ins.add(new VarInsnNode(FLOAD, 14)); ins.add(new VarInsnNode(FLOAD, 29)); ins.add(new VarInsnNode(FLOAD, 16)); ins.add(new InsnNode(FMUL)); ins.add(new InsnNode(FADD)); ins.add(new VarInsnNode(FSTORE, 31));
        ins.add(new JumpInsnNode(GOTO, checkDist));

        ins.add(checkCollinear);
        ins.add(new VarInsnNode(FLOAD, 26)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFNE, loopHead));
        ins.add(new VarInsnNode(FLOAD, 27)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFNE, loopHead));
        ins.add(new VarInsnNode(FLOAD, 28)); ins.add(new InsnNode(FCONST_0)); ins.add(new InsnNode(FCMPL)); ins.add(new JumpInsnNode(IFNE, loopHead));
        ins.add(new VarInsnNode(ALOAD, 0));
        ins.add(new VarInsnNode(ALOAD, 1));
        ins.add(new VarInsnNode(ALOAD, 6));
        ins.add(new VarInsnNode(ALOAD, 7));
        ins.add(new MethodInsnNode(INVOKESTATIC, O_UTIL, interMethod, INTER_DESC, false));
        ins.add(new VarInsnNode(ASTORE, 8));
        ins.add(new VarInsnNode(ALOAD, 8));
        ins.add(new JumpInsnNode(IFNULL, loopHead));
        ins.add(new VarInsnNode(ALOAD, 8)); ins.add(new FieldInsnNode(GETFIELD, VEC, "x", "F")); ins.add(new VarInsnNode(FSTORE, 30));
        ins.add(new VarInsnNode(ALOAD, 8)); ins.add(new FieldInsnNode(GETFIELD, VEC, "y", "F")); ins.add(new VarInsnNode(FSTORE, 31));

        ins.add(checkDist);
        // distSq = (ax - hx)^2 + (ay - hy)^2 (identical to Utils.Ö00000 / Õ00000)
        ins.add(new VarInsnNode(FLOAD, 13)); ins.add(new VarInsnNode(FLOAD, 30)); ins.add(new InsnNode(FSUB)); ins.add(new InsnNode(DUP)); ins.add(new InsnNode(FMUL));
        ins.add(new VarInsnNode(FLOAD, 14)); ins.add(new VarInsnNode(FLOAD, 31)); ins.add(new InsnNode(FSUB)); ins.add(new InsnNode(DUP)); ins.add(new InsnNode(FMUL));
        ins.add(new InsnNode(FADD)); ins.add(new VarInsnNode(FSTORE, 32));
        ins.add(new VarInsnNode(FLOAD, 32)); ins.add(new VarInsnNode(FLOAD, 17)); ins.add(new InsnNode(FCMPG));
        ins.add(new JumpInsnNode(IFGE, loopHead));
        ins.add(new VarInsnNode(FLOAD, 32)); ins.add(new VarInsnNode(FSTORE, 17));
        ins.add(new VarInsnNode(FLOAD, 30)); ins.add(new VarInsnNode(FSTORE, 18));
        ins.add(new VarInsnNode(FLOAD, 31)); ins.add(new VarInsnNode(FSTORE, 19));
        ins.add(new InsnNode(ICONST_1)); ins.add(new VarInsnNode(ISTORE, 12));
        ins.add(new JumpInsnNode(GOTO, loopHead));

        ins.add(loopEnd);
        ins.add(new VarInsnNode(ILOAD, 12));
        ins.add(new JumpInsnNode(IFEQ, retNull));
        ins.add(new TypeInsnNode(NEW, VEC));
        ins.add(new InsnNode(DUP));
        ins.add(new MethodInsnNode(INVOKESPECIAL, VEC, "<init>", "()V", false));
        ins.add(new VarInsnNode(ASTORE, 8));
        ins.add(new VarInsnNode(ALOAD, 8)); ins.add(new VarInsnNode(FLOAD, 18)); ins.add(new FieldInsnNode(PUTFIELD, VEC, "x", "F"));
        ins.add(new VarInsnNode(ALOAD, 8)); ins.add(new VarInsnNode(FLOAD, 19)); ins.add(new FieldInsnNode(PUTFIELD, VEC, "y", "F"));
        ins.add(new VarInsnNode(ALOAD, 8));
        ins.add(new InsnNode(ARETURN));

        ins.add(retNull);
        ins.add(new InsnNode(ACONST_NULL));
        ins.add(new InsnNode(ARETURN));

        resetMethodBody(m, ins);
    }

    @Override
    public boolean postVerify(ClassNode output) {
        if (O_UTIL.equals(output.name)) {
            List<MethodNode> dists = findStaticPublic(output, DIST_DESC);
            List<MethodNode> inters = findStaticPublic(output, INTER_DESC);
            if (dists.size() != 1 || inters.size() != 1) return false;
            MethodNode dist = dists.get(0);
            MethodNode inter = inters.get(0);
            return countNew(dist, VEC) == 0
                && countCall(dist, INVOKESTATIC, "java/lang/Math", "sqrt", "(D)D") == 1
                && countOp(inter, FDIV) == 1
                && countNew(inter, VEC) == 3;
        }
        if (OO0O_RC8.equals(output.name) || OO0O_RC10.equals(output.name)) {
            String boundsOwner = OO0O_RC8.equals(output.name) ? BOUNDS_RC8 : BOUNDS_RC10;
            String polyDesc = OO0O_RC8.equals(output.name) ? POLY_DESC_RC8 : POLY_DESC_RC10;
            List<MethodNode> polys = findStaticPublic(output, polyDesc);
            if (polys.size() != 1) return false;
            MethodNode poly = polys.get(0);
            String segOwner = boundsOwner + "$o";
            boolean hasRA = false;
            for (AbstractInsnNode i : poly.instructions) {
                if (i.getOpcode() == INSTANCEOF && i instanceof TypeInsnNode t && "java/util/RandomAccess".equals(t.desc)) {
                    hasRA = true; break;
                }
            }
            return hasRA
                && countNew(poly, VEC) == 1
                && countField(poly, GETFIELD, boundsOwner, "segments", "Ljava/util/List;") == 1
                && countField(poly, GETFIELD, segOwner, "p1", VD) == 1
                && countField(poly, GETFIELD, segOwner, "p2", VD) == 1;
        }
        return false;
    }
}
