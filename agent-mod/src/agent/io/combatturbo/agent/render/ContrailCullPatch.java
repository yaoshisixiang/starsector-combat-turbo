package io.combatturbo.agent.render;

import io.combatturbo.agent.CombatPatch;
import io.combatturbo.agent.MatchPlan;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Structurally guards ContrailEngine quad-strip trail rendering with a conservative
 * viewport-disjointness cull check. Zero hardcoded obfuscated field names.
 */
public final class ContrailCullPatch implements CombatPatch, Opcodes {
    public static final String ID = "render-contrail-cull";

    private static final String TARGET_CLASS = "com/fs/starfarer/combat/entities/ContrailEngine";
    private static final String GL11_OWNER = "org/lwjgl/opengl/GL11";
    private static final String LIST_OWNER = "java/util/List";
    private static final String VEC2_OWNER = "org/lwjgl/util/vector/Vector2f";
    private static final String VEC2_DESC = "Lorg/lwjgl/util/vector/Vector2f;";
    private static final String LIST_DESC = "Ljava/util/List;";
    private static final String RUNTIME_OWNER = "io/combatturbo/agent/render/ContrailCullRuntime";
    private static final String RUNTIME_METHOD = "shouldRenderTrail";
    private static final String RUNTIME_DESC = "(Ljava/lang/Object;Ljava/lang/Object;Ljava/lang/String;)Z";

    @Override
    public String description() {
        return "Conservative offscreen viewport AABB cull for ContrailEngine render trails";
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean defaultEnabled() {
        return false;
    }

    @Override
    public boolean targetCandidateFilter(String internalName) {
        return TARGET_CLASS.equals(internalName);
    }

    @Override
    public MatchPlan inspect(ClassNode classNode) {
        if (classNode == null || !TARGET_CLASS.equals(classNode . name)) {
            return MatchPlan.miss("target-class-mismatch");
        }
        MatchResult match = locate(classNode);
        if (match.error != null) {
            return MatchPlan.miss(match.error);
        }
        return new MatchPlan(true, match.method . name, match.method.desc, match.fieldSpec());
    }

    @Override
    public void apply(ClassNode classNode, MatchPlan plan) {
        if (classNode == null || !TARGET_CLASS.equals(classNode . name)) {
            return;
        }
        MatchResult match = locate(classNode);
        if (match.error != null) {
            return;
        }

        InsnList guard = new InsnList();
        guard.add(new VarInsnNode(ALOAD, 0));
        guard.add(new VarInsnNode(ALOAD, match.trailVar));
        guard.add(new LdcInsnNode(match.fieldSpec()));
        guard.add(new MethodInsnNode(INVOKESTATIC, RUNTIME_OWNER, RUNTIME_METHOD, RUNTIME_DESC, false));
        guard.add(new JumpInsnNode(IFEQ, match.skipLabel));

        match.method.instructions.insert(match.ifIcmple, guard);
    }

    @Override
    public boolean postVerify(ClassNode classNode) {
        if (classNode == null || !TARGET_CLASS.equals(classNode . name)) {
            return false;
        }
        MethodNode render = findRenderMethod(classNode);
        if (render == null) {
            return false;
        }
        int guardCalls = 0;
        int glBeginCount = 0;
        int glEndCount = 0;
        for (AbstractInsnNode insn = render.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode m) {
                if (m.getOpcode() == INVOKESTATIC
                        && RUNTIME_OWNER.equals(m.owner)
                        && RUNTIME_METHOD.equals(m . name)
                        && RUNTIME_DESC.equals(m.desc)) {
                    guardCalls++;
                } else if (m.getOpcode() == INVOKESTATIC
                        && GL11_OWNER.equals(m.owner)
                        && "glBegin".equals(m . name)
                        && "(I)V".equals(m.desc)) {
                    glBeginCount++;
                } else if (m.getOpcode() == INVOKESTATIC
                        && GL11_OWNER.equals(m.owner)
                        && "glEnd".equals(m . name)
                        && "()V".equals(m.desc)) {
                    glEndCount++;
                }
            }
        }
        return guardCalls == 1 && glBeginCount >= 1 && glEndCount >= 1;
    }

    private static MatchResult locate(ClassNode cn) {
        MethodNode render = findRenderMethod(cn);
        if (render == null) {
            return MatchResult.miss("render-method-not-unique-or-missing");
        }
        if (countGuardCalls(render) > 0) {
            return MatchResult.miss("already-patched");
        }

        // Locate unique anchor:
        // ALOAD trailVar; GETFIELD <trailOwner>.<pointsField> Ljava/util/List;;
        // INVOKEINTERFACE java/util/List.size ()I; ICONST_1; IF_ICMPLE <skipLabel>
        int anchorCount = 0;
        int trailVar = -1;
        String trailOwner = null;
        String pointsField = null;
        JumpInsnNode ifIcmple = null;
        LabelNode skipLabel = null;

        for (AbstractInsnNode n0 = render.instructions.getFirst(); n0 != null; n0 = n0.getNext()) {
            if (!(n0 instanceof VarInsnNode load) || load.getOpcode() != ALOAD) {
                continue;
            }
            AbstractInsnNode n1 = nextReal(n0);
            AbstractInsnNode n2 = nextReal(n1);
            AbstractInsnNode n3 = nextReal(n2);
            AbstractInsnNode n4 = nextReal(n3);
            if (!(n1 instanceof FieldInsnNode getPoints)
                    || getPoints.getOpcode() != GETFIELD
                    || !LIST_DESC.equals(getPoints.desc)) {
                continue;
            }
            if (!(n2 instanceof MethodInsnNode sizeCall)
                    || sizeCall.getOpcode() != INVOKEINTERFACE
                    || !LIST_OWNER.equals(sizeCall.owner)
                    || !"size".equals(sizeCall . name)
                    || !"()I".equals(sizeCall.desc)) {
                continue;
            }
            if (n3 == null || n3.getOpcode() != ICONST_1) {
                continue;
            }
            if (!(n4 instanceof JumpInsnNode jump) || jump.getOpcode() != IF_ICMPLE || jump.label == null) {
                continue;
            }
            anchorCount++;
            trailVar = load.var;
            trailOwner = getPoints.owner;
            pointsField = getPoints . name;
            ifIcmple = jump;
            skipLabel = jump.label;
        }
        if (anchorCount != 1) {
            return MatchResult.miss("points-size-anchor-count=" + anchorCount);
        }

        // Extract tailAnchorField: unique GETFIELD <trailOwner>.<tailAnchorField> Lorg/lwjgl/util/vector/Vector2f;
        // and confirm presence of LDC 4.0f; FDIV pattern.
        String tailAnchorField = null;
        boolean hasDiv4 = false;
        for (AbstractInsnNode cur = render.instructions.getFirst(); cur != null; cur = cur.getNext()) {
            if (cur instanceof FieldInsnNode f
                    && f.getOpcode() == GETFIELD
                    && trailOwner.equals(f.owner)
                    && VEC2_DESC.equals(f.desc)) {
                if (tailAnchorField == null) {
                    tailAnchorField = f . name;
                } else if (!tailAnchorField.equals(f . name)) {
                    return MatchResult.miss("ambiguous-tail-anchor-field");
                }
            }
            if (cur instanceof LdcInsnNode ldc && ldc.cst instanceof Float fv && fv == 4.0f) {
                AbstractInsnNode next = nextReal(cur);
                if (next != null && next.getOpcode() == FDIV) {
                    hasDiv4 = true;
                }
            }
        }
        if (tailAnchorField == null || !hasDiv4) {
            return MatchResult.miss("tail-anchor-field-or-div4-missing");
        }

        // Extract posField, normalField, widthField from vertex coordinate calculation:
        // ALOAD pt; GETFIELD <ptOwner>.<posField> Vector2f; GETFIELD Vector2f.(x|y) F;
        // ALOAD pt; GETFIELD <ptOwner>.<normalField> Vector2f; GETFIELD Vector2f.(x|y) F;
        // ALOAD pt; GETFIELD <ptOwner>.<widthField> F;
        // FMUL; LDC 2.0f; FDIV; FSUB
        String posField = null;
        String normalField = null;
        String widthField = null;
        int vertexMatches = 0;

        for (AbstractInsnNode n0 = render.instructions.getFirst(); n0 != null; n0 = n0.getNext()) {
            if (!(n0 instanceof VarInsnNode pt0) || pt0.getOpcode() != ALOAD) {
                continue;
            }
            AbstractInsnNode n1 = nextReal(n0);
            AbstractInsnNode n2 = nextReal(n1);
            AbstractInsnNode n3 = nextReal(n2);
            AbstractInsnNode n4 = nextReal(n3);
            AbstractInsnNode n5 = nextReal(n4);
            AbstractInsnNode n6 = nextReal(n5);
            AbstractInsnNode n7 = nextReal(n6);
            AbstractInsnNode n8 = nextReal(n7);
            AbstractInsnNode n9 = nextReal(n8);
            AbstractInsnNode n10 = nextReal(n9);
            AbstractInsnNode n11 = nextReal(n10);
            if (n11 == null) {
                continue;
            }
            if (!(n1 instanceof FieldInsnNode fPos)
                    || fPos.getOpcode() != GETFIELD
                    || !VEC2_DESC.equals(fPos.desc)) {
                continue;
            }
            if (!(n2 instanceof FieldInsnNode fPosComp)
                    || fPosComp.getOpcode() != GETFIELD
                    || !VEC2_OWNER.equals(fPosComp.owner)
                    || !"F".equals(fPosComp.desc)) {
                continue;
            }
            if (!(n3 instanceof VarInsnNode pt1) || pt1.getOpcode() != ALOAD || pt1.var != pt0.var) {
                continue;
            }
            if (!(n4 instanceof FieldInsnNode fNorm)
                    || fNorm.getOpcode() != GETFIELD
                    || !VEC2_DESC.equals(fNorm.desc)
                    || !fPos.owner.equals(fNorm.owner)) {
                continue;
            }
            if (!(n5 instanceof FieldInsnNode fNormComp)
                    || fNormComp.getOpcode() != GETFIELD
                    || !VEC2_OWNER.equals(fNormComp.owner)
                    || !"F".equals(fNormComp.desc)
                    || !fPosComp . name.equals(fNormComp . name)) {
                continue;
            }
            if (!(n6 instanceof VarInsnNode pt2) || pt2.getOpcode() != ALOAD || pt2.var != pt0.var) {
                continue;
            }
            if (!(n7 instanceof FieldInsnNode fWidth)
                    || fWidth.getOpcode() != GETFIELD
                    || !"F".equals(fWidth.desc)
                    || !fPos.owner.equals(fWidth.owner)) {
                continue;
            }
            if (n8.getOpcode() != FMUL) {
                continue;
            }
            if (!(n9.getOpcode() == FCONST_2 || (n9 instanceof LdcInsnNode ldc2 && ldc2.cst instanceof Float f2 && f2 == 2.0f))) {
                continue;
            }
            if (n10.getOpcode() != FDIV || n11.getOpcode() != FSUB) {
                continue;
            }

            if (vertexMatches == 0) {
                posField = fPos . name;
                normalField = fNorm . name;
                widthField = fWidth . name;
            } else if (!posField.equals(fPos . name)
                    || !normalField.equals(fNorm . name)
                    || !widthField.equals(fWidth . name)) {
                return MatchResult.miss("inconsistent-point-fields");
            }
            vertexMatches++;
        }

        if (vertexMatches == 0 || posField == null || normalField == null || widthField == null) {
            return MatchResult.miss("point-fields-not-found");
        }
        if (hasPipe(pointsField) || hasPipe(tailAnchorField) || hasPipe(posField)
                || hasPipe(normalField) || hasPipe(widthField)) {
            return MatchResult.miss("invalid-field-name-delimiter");
        }

        return MatchResult.hit(render, trailVar, ifIcmple, skipLabel,
                pointsField, tailAnchorField, posField, normalField, widthField);
    }

    private static MethodNode findRenderMethod(ClassNode cn) {
        MethodNode found = null;
        for (MethodNode m : cn.methods) {
            if ((m.access & ACC_STATIC) != 0 || !"(F)V".equals(m.desc) || m.instructions == null) {
                continue;
            }
            boolean hasGlBeginQuadStrip = false;
            boolean hasGlEnd = false;
            for (AbstractInsnNode insn = m.instructions.getFirst(); insn != null; insn = insn.getNext()) {
                if (insn instanceof MethodInsnNode mi && mi.getOpcode() == INVOKESTATIC && GL11_OWNER.equals(mi.owner)) {
                    if ("glBegin".equals(mi . name) && "(I)V".equals(mi.desc)) {
                        AbstractInsnNode prev = prevReal(insn);
                        if ((prev instanceof org.objectweb.asm.tree.IntInsnNode intInsn && intInsn.operand == 8)
                                || (prev instanceof LdcInsnNode ldcInsn && Integer.valueOf(8).equals(ldcInsn.cst))) {
                            hasGlBeginQuadStrip = true;
                        }
                    } else if ("glEnd".equals(mi . name) && "()V".equals(mi.desc)) {
                        hasGlEnd = true;
                    }
                }
            }
            if (hasGlBeginQuadStrip && hasGlEnd) {
                if (found != null) {
                    return null;
                }
                found = m;
            }
        }
        return found;
    }

    private static int countGuardCalls(MethodNode m) {
        int count = 0;
        for (AbstractInsnNode insn = m.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof MethodInsnNode mi
                    && mi.getOpcode() == INVOKESTATIC
                    && RUNTIME_OWNER.equals(mi.owner)
                    && RUNTIME_METHOD.equals(mi . name)
                    && RUNTIME_DESC.equals(mi.desc)) {
                count++;
            }
        }
        return count;
    }

    private static AbstractInsnNode nextReal(AbstractInsnNode node) {
        if (node == null) {
            return null;
        }
        AbstractInsnNode cur = node.getNext();
        while (cur instanceof LineNumberNode || cur instanceof FrameNode || cur instanceof LabelNode) {
            cur = cur.getNext();
        }
        return cur;
    }

    private static AbstractInsnNode prevReal(AbstractInsnNode node) {
        if (node == null) {
            return null;
        }
        AbstractInsnNode cur = node.getPrevious();
        while (cur instanceof LineNumberNode || cur instanceof FrameNode || cur instanceof LabelNode) {
            cur = cur.getPrevious();
        }
        return cur;
    }

    private static boolean hasPipe(String s) {
        return s == null || s.isEmpty() || s.indexOf('|') >= 0;
    }

    private static final class MatchResult {
        final String error;
        final MethodNode method;
        final int trailVar;
        final JumpInsnNode ifIcmple;
        final LabelNode skipLabel;
        final String pointsField;
        final String tailAnchorField;
        final String posField;
        final String normalField;
        final String widthField;

        private MatchResult(
                String error,
                MethodNode method,
                int trailVar,
                JumpInsnNode ifIcmple,
                LabelNode skipLabel,
                String pointsField,
                String tailAnchorField,
                String posField,
                String normalField,
                String widthField) {
            this.error = error;
            this.method = method;
            this.trailVar = trailVar;
            this.ifIcmple = ifIcmple;
            this.skipLabel = skipLabel;
            this.pointsField = pointsField;
            this.tailAnchorField = tailAnchorField;
            this.posField = posField;
            this.normalField = normalField;
            this.widthField = widthField;
        }

        static MatchResult miss(String reason) {
            return new MatchResult(reason, null, -1, null, null, null, null, null, null, null);
        }

        static MatchResult hit(
                MethodNode method,
                int trailVar,
                JumpInsnNode ifIcmple,
                LabelNode skipLabel,
                String pointsField,
                String tailAnchorField,
                String posField,
                String normalField,
                String widthField) {
            return new MatchResult(null, method, trailVar, ifIcmple, skipLabel,
                    pointsField, tailAnchorField, posField, normalField, widthField);
        }

        String fieldSpec() {
            return pointsField + "|" + tailAnchorField + "|" + posField + "|" + normalField + "|" + widthField;
        }
    }
}
