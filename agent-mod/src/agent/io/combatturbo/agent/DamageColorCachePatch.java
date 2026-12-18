package io.combatturbo.agent;

import java.util.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/** Replaces only NEW/DUP/<init>, preserving the actual CLAMP / float math and every channel getter. */
final class DamageColorCachePatch implements SystemBridgePatch {
    static final String BURST = "com/fs/starfarer/renderers/damage/OOoO";
    static final String SPARK = "com/fs/starfarer/renderers/damage/E";
    static final String SPARK_RC10 = "com/fs/starfarer/renderers/damage/class";
    static final String TRAIL = "com/fs/starfarer/combat/entities/ContrailEmitter";
    static final String COLOR = "java/awt/Color";
    static final String CACHE = "io/combatturbo/agent/DamageColorCache";
    static final String FACTORY = "(IIII)Ljava/awt/Color;";
    record Site(MethodNode method, List<AbstractInsnNode> instructions, int start,
                int allocation, int constructor, int end) {}

    public String id() { return Config.DAMAGE_COLOR; }
    public String description() { return "Cache exact damage and contrail colors"; }
    public boolean defaultEnabled() { return true; }
    public boolean targetCandidateFilter(String name) {
        return BURST.equals(name) || TRAIL.equals(name) || (VersionProfile.current().isRc10()?SPARK_RC10:SPARK).equals(name);
    }

    static List<AbstractInsnNode> code(MethodNode m) {
        return Arrays.stream(m.instructions.toArray()).filter(x -> x.getOpcode() >= 0).toList();
    }
    private static AbstractInsnNode destination(LabelNode label) {
        AbstractInsnNode x = label;
        while (x != null && x.getOpcode() < 0) x = x.getNext();
        return x;
    }

    private static final class Scan {
        final List<AbstractInsnNode> code;
        int at;
        boolean good = true;
        Scan(List<AbstractInsnNode> code, int at) { this.code = code; this.at = at; }
        AbstractInsnNode take() { return at < code.size() ? code.get(at++) : null; }
        void expect(boolean ok) { good &= ok; }
        void op(int op) { var x=take(); expect(x instanceof InsnNode && x.getOpcode()==op); }
        void variable(int op,int v) { expect(take() instanceof VarInsnNode x && x.getOpcode()==op && x.var==v); }
        void constant(float f) { expect(take() instanceof LdcInsnNode x && Float.valueOf(f).equals(x.cst)); }
        void red() { expect(take() instanceof IntInsnNode x && x.getOpcode()==SIPUSH && x.operand==255); }
        void jump(int op, int offset) {
            int to = at + offset;
            expect(take() instanceof JumpInsnNode x && x.getOpcode()==op
                && to<code.size() && destination(x.label)==code.get(to));
        }
        void newColor() { expect(take() instanceof TypeInsnNode x && x.getOpcode()==NEW && COLOR.equals(x.desc)); op(DUP); }
        void field(String owner) {
            expect(take() instanceof FieldInsnNode x && x.getOpcode()==GETFIELD && owner.equals(x.owner)
                && "color".equals(x.name) && "Ljava/awt/Color;".equals(x.desc));
        }
        void call(int op,String owner,String method,String desc) {
            expect(take() instanceof MethodInsnNode x && x.getOpcode()==op && owner.equals(x.owner)
                && method.equals(x.name) && desc.equals(x.desc) && !x.itf);
        }
    }

    static Site locate(ClassNode c, boolean patched) {
        boolean trail = TRAIL.equals(c.name), spark = SPARK.equals(c.name) || SPARK_RC10.equals(c.name);
        if (!(trail || spark || BURST.equals(c.name))) return null;
        Site found = null;
        for (MethodNode m : c.methods) {
            if ((m.access & ACC_STATIC) != 0) continue;
            if (trail ? !("emit".equals(m.name) && "(F)V".equals(m.desc))
                      : !("(F)Ljava/awt/Color;".equals(m.desc) && (m.access & ACC_PRIVATE)!=0)) continue;
            var code = code(m);
            int constructors=0;
            for (var x:code) if (x instanceof MethodInsnNode call &&
                (COLOR.equals(call.owner) && "<init>".equals(call.name) && "(IIII)V".equals(call.desc)
                || CACHE.equals(call.owner) && FACTORY.equals(call.desc))) constructors++;
            if (constructors != 1) continue;
            for (int i=0; i<(trail ? code.size() : Math.min(1, code.size())); i++) {
                var s = new Scan(code, i);
                int alpha = trail ? 7 : 1;
                boolean lowerFirst = BURST.equals(c.name) && VersionProfile.current().isRc10();
                if (lowerFirst) {
                    s.variable(FLOAD,alpha); s.op(FCONST_0); s.op(FCMPG); s.jump(IFGE,3);
                    s.op(FCONST_0); s.variable(FSTORE,alpha);
                }
                s.variable(FLOAD,alpha);
                if (trail) s.op(FCONST_1); else s.constant(255f);
                s.op(FCMPL); s.jump(IFLE,3);
                if (trail) s.op(FCONST_1); else s.constant(255f);
                s.variable(FSTORE,alpha);
                if (spark) {
                    s.variable(FLOAD,alpha); s.op(FCONST_0); s.op(FCMPG); s.jump(IFGE,3);
                    s.op(FCONST_0); s.variable(FSTORE,alpha);
                }
                int alloc=s.at;
                if (!patched) s.newColor();
                if (trail) {
                    for (String channel : List.of("getRed","getGreen","getBlue","getAlpha")) {
                        s.variable(ALOAD,0); s.field(c.name); s.call(INVOKEVIRTUAL,COLOR,channel,"()I");
                    }
                    s.op(I2F); s.variable(FLOAD,alpha); s.op(FMUL); s.op(F2I);
                } else {
                    s.red();
                    s.variable(FLOAD,alpha); s.constant(.65f); s.op(FMUL); s.op(F2I);
                    s.variable(FLOAD,alpha); s.constant(.25f); s.op(FMUL); s.op(F2I);
                    s.variable(FLOAD,alpha); s.op(F2I);
                }
                int ctor=s.at;
                if (patched) s.call(INVOKESTATIC,CACHE,trail?"cachedRgba":"cachedColor",FACTORY);
                else s.call(INVOKESPECIAL,COLOR,"<init>","(IIII)V");
                s.variable(ASTORE,trail?8:2);
                if (!trail) { s.variable(ALOAD,2); s.op(ARETURN); s.expect(s.at==code.size()); }
                if (!s.good || !noInteriorEntry(m, code.subList(i+1,s.at),code.get(i+(lowerFirst?9:3)),lowerFirst?code.get(i+3):spark?code.get(i+9):null)) continue;
                if (found!=null) return null;
                found=new Site(m,code,i,alloc,ctor,s.at);
            }
        }
        return found;
    }

    private static boolean noInteriorEntry(MethodNode m, List<AbstractInsnNode> interior,
                                           AbstractInsnNode upperJump, AbstractInsnNode lowerJump) {
        for (AbstractInsnNode x:m.instructions) {
            if (x instanceof JumpInsnNode j) {
                var to=destination(j.label);
                if (interior.contains(to) && x!=upperJump && x!=lowerJump) return false;
            } else if (x instanceof TableSwitchInsnNode t) {
                if (interior.contains(destination(t.dflt)) || t.labels.stream().anyMatch(l->interior.contains(destination(l)))) return false;
            } else if (x instanceof LookupSwitchInsnNode t) {
                if (interior.contains(destination(t.dflt)) || t.labels.stream().anyMatch(l->interior.contains(destination(l)))) return false;
            }
        }
        for (var t:m.tryCatchBlocks)
            if (interior.contains(destination(t.start)) || interior.contains(destination(t.end))
                || interior.contains(destination(t.handler))) return false;
        return true;
    }

    public MatchPlan inspect(ClassNode c) {
        var site = locate(c,false);
        return site==null ? MatchPlan.miss("damage-color constructor/clamp contract drift")
            : MatchPlan.hit(site.method.name,site.method.desc);
    }
    public void apply(ClassNode c, MatchPlan plan) {
        var site = locate(c,false);
        if (site==null || !site.method.name.equals(plan.method()) || !site.method.desc.equals(plan.desc()))
            throw new IllegalStateException("lost damage-color site");
        var insns=site.method.instructions;
        insns.remove(site.instructions.get(site.allocation));
        insns.remove(site.instructions.get(site.allocation+1));
        insns.set(site.instructions.get(site.constructor),new MethodInsnNode(INVOKESTATIC,CACHE,
            TRAIL.equals(c.name)?"cachedRgba":"cachedColor",FACTORY,false));
    }
    public boolean postVerify(ClassNode c) { return locate(c,true)!=null; }
}

