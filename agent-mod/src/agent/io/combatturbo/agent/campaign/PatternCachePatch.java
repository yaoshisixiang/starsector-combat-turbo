package io.combatturbo.agent.campaign;

import io.combatturbo.agent.CombatPatch;
import io.combatturbo.agent.MatchPlan;
import io.combatturbo.agent.StructuralMatcher;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/** Cache only two fixed highlight regexes at the observed RC8 UI call sites. */
public final class PatternCachePatch implements CombatPatch {
    public static final String TARGET = "com/fs/graphics/A/oo" + "O".repeat(254);
    public static final String TARGET_RC10 = "com/fs/graphics/A/Object";
    static final String RUNTIME = "io/combatturbo/agent/campaign/PatternCacheRuntime";
    static final String STRING = "java/lang/String", OPEN = "<highlight>", CLOSE = "</highlight>";
    static final String ORIGINAL = "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;";
    static final String CACHED = "(Ljava/lang/String;)Ljava/lang/String;";
    public String id() { return "campaign-pattern-cache"; }
    public String description() { return "Reuse fixed highlight regexes in campaign text layout"; }
    public boolean defaultEnabled() { return false; }
    public boolean targetCandidateFilter(String name) { return TARGET.equals(name) || TARGET_RC10.equals(name); }
    public MatchPlan inspectDependencies(ClassLoader loader, ClassNode c, MatchPlan p) {
        return loader == ClassLoader.getSystemClassLoader() ? p : MatchPlan.miss("system loader required");
    }
    private static MethodNode method(ClassNode c) {
        if (!TARGET.equals(c.name) && !TARGET_RC10.equals(c.name)) throw new IllegalArgumentException("target");
        return c.methods.stream().filter(m -> m.name.equals("o00000") && m.desc.equals("(Ljava/lang/String;Z)V"))
            .findFirst().orElseThrow();
    }
    private record Site(AbstractInsnNode regex, AbstractInsnNode replacement, MethodInsnNode call) {}
    private static Site[] sites(ClassNode c) {
        var m = method(c);
        if (m.access != ACC_PUBLIC || !m.tryCatchBlocks.isEmpty()) throw new IllegalArgumentException("method");
        var found = new java.util.ArrayList<Site>(2);
        // Exact adjacent real instructions, also rejecting alternate control-flow entry between arguments.
        for (var i : m.instructions) if (i instanceof MethodInsnNode call &&
                MarketFastpathPatch.call(call, INVOKEVIRTUAL, STRING, "replaceAll", ORIGINAL)) {
            if (!(call.getPrevious() instanceof LdcInsnNode repl && "".equals(repl.cst)
                    && repl.getPrevious() instanceof LdcInsnNode re
                    && (OPEN.equals(re.cst) || CLOSE.equals(re.cst))
                    && re.getPrevious() instanceof VarInsnNode load && load.getOpcode() == ALOAD && load.var == 1
                    && call.getNext() instanceof VarInsnNode store && store.getOpcode() == ASTORE && store.var == 1))
                throw new IllegalArgumentException("site");
            found.add(new Site(re, repl, call));
        }
        if (found.size() != 2 || !OPEN.equals(((LdcInsnNode) found.get(0).regex()).cst)
                || !CLOSE.equals(((LdcInsnNode) found.get(1).regex()).cst))
            throw new IllegalArgumentException("regex anchors");
        return found.toArray(Site[]::new);
    }
    public MatchPlan inspect(ClassNode c) {
        try { sites(c); return MatchPlan.hit(id(), "fixed highlight regex anchors"); }
        catch (RuntimeException e) { return MatchPlan.miss("highlight regex shape changed"); }
    }
    public void apply(ClassNode c, MatchPlan p) {
        var s = sites(c);
        var instructions = method(c).instructions;
        for (int i = 0; i < s.length; i++) {
            instructions.remove(s[i].regex());
            instructions.remove(s[i].replacement());
            instructions.set(s[i].call(), new MethodInsnNode(INVOKESTATIC, RUNTIME,
                    i == 0 ? "stripOpen" : "stripClose", CACHED, false));
        }
    }
    public boolean postVerify(ClassNode c) {
        var m = method(c);
        return StructuralMatcher.calls(m, INVOKESTATIC, RUNTIME, "stripOpen", CACHED) == 1
            && StructuralMatcher.calls(m, INVOKESTATIC, RUNTIME, "stripClose", CACHED) == 1
            && StructuralMatcher.calls(m, INVOKEVIRTUAL, STRING, "replaceAll", ORIGINAL) == 0;
    }
}

