package io.combatturbo.agent;

import io.combatturbo.agent.ai.ParallelAiRuntime;
import io.combatturbo.agent.ai.ShipWeaponSummaryRuntime;
import io.combatturbo.agent.ai.Wave4Ai;
import io.combatturbo.agent.ai.Wave4IsolationRuntime;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiPredicate;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * R2-03 / R2-04 regression tests for ParallelAiRuntime.
 *
 * <p>Entry: {@code main(<starsector-core dir> <fixture workspace dir>)} (or call
 * {@link #run(Path, Path)}). Synthetic com.fs.starfarer.* fixture classes are generated under
 * the workspace directory and loaded first on the classpath of a child JVM started with this
 * same test class ({@code --child}). The child drives the real production
 * {@code ParallelAiRuntime$Live.prepare} (via reflection) and the real public Batch API; it
 * never loads real game classes beyond resource-based version detection and never boots the game.
 *
 * <p>What is asserted:
 * <ul>
 *   <li>R2-04: below MIN_FAST or with a missing admission prerequisite (any of the 17 required
 *       ids, explicitly including wave4-ai-guard-ship-target, or the six per-loader
 *       CombatListenerUtil helpers), foreign getAIFlags()/isFighter() probes and range-helper
 *       freeze callbacks stay at exactly 0; a positive control proves the fixture reaches them
 *       when admitted.</li>
 *   <li>R2-03: a helper frozen for ship A mutates ship B's weapon range 500 -> 1200 during
 *       freeze; the summary built after the freeze sees 1200 (dist=900 -> skip=false), while a
 *       pre-freeze summary over the same ships mis-skips (positive counterexample).</li>
 *   <li>R2-03 serial closure: a reachable receiver with a non-vanilla range listener keeps #3A
 *       out of the pure serial path, and the Batch serial window does not activate the summary
 *       unless every receiver was proven safe; a non-pure actor clears the active window and it
 *       is never re-activated.</li>
 * </ul>
 */
public final class ParallelSnapshotOrderTests {
    private ParallelSnapshotOrderTests() {}

    public enum FakeWeaponType { BALLISTIC, MISSILE, ENERGY }
    public enum FakeHints { DO_NOT_AIM, GUIDED_POOR, BOMB, PD }

    // ------------------------------------------------------------------ child-side harness state
    static final AtomicLong CLU_CALLS = new AtomicLong();
    static final AtomicLong AI_FLAGS_CALLS = new AtomicLong();
    static final AtomicLong IS_FIGHTER_CALLS = new AtomicLong();
    static final AtomicInteger ADVANCE_CALLS = new AtomicInteger();
    static final java.util.IdentityHashMap<Object, List<Object>> LM_LISTENERS = new java.util.IdentityHashMap<>();
    static volatile Object mutateShip, mutateTrigger, mutateTarget;
    static volatile boolean mutated;

    /** Called by the generated CombatListenerUtil static helpers. */
    public static float cluCall(Object ship, Object weapon, int helper) {
        CLU_CALLS.incrementAndGet();
        Object trigger = mutateTrigger;
        if (mutateShip != null && ship == mutateShip && weapon == trigger && !mutated) {
            try {
                set(mutateTarget, "range", Float.valueOf(1200f));
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            }
            mutated = true;
        }
        return 0f;
    }

    public static Object harnessShipGetAIFlags(Object ship) {
        AI_FLAGS_CALLS.incrementAndGet();
        return null;
    }

    public static boolean harnessIsFighter(Object ship) {
        IS_FIGHTER_CALLS.incrementAndGet();
        return false;
    }

    public static void harnessAdvance(Object ai, float dt) {
        ADVANCE_CALLS.incrementAndGet();
    }

    public static List harnessListeners(Object lm, Class iface) {
        synchronized (LM_LISTENERS) {
            List<Object> all = LM_LISTENERS.get(lm);
            if (all == null || all.isEmpty()) return List.of();
            ArrayList<Object> out = new ArrayList<>();
            for (Object listener : all) if (iface.isInstance(listener)) out.add(listener);
            return out;
        }
    }

    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    // ------------------------------------------------------------------ reflection utilities
    static Field findField(Object o, String name) throws NoSuchFieldException {
        for (Class<?> c = o.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            try { return c.getDeclaredField(name); } catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(name + " on " + o.getClass().getName());
    }

    static void set(Object o, String name, Object value) throws ReflectiveOperationException {
        Field f = findField(o, name);
        f.setAccessible(true);
        f.set(o, value);
    }

    static Object get(Object o, String name) throws ReflectiveOperationException {
        Field f = findField(o, name);
        f.setAccessible(true);
        return f.get(o);
    }

    static float getFloat(Object o, String name) throws ReflectiveOperationException {
        Field f = findField(o, name);
        f.setAccessible(true);
        return f.getFloat(o);
    }

    static Object newLive() throws Exception {
        Class<?> live = Class.forName("io.combatturbo.agent.ai.ParallelAiRuntime$Live");
        Constructor<?> c = live.getDeclaredConstructor();
        c.setAccessible(true);
        return c.newInstance();
    }

    static Method prepareMethod() throws Exception {
        Method m = Class.forName("io.combatturbo.agent.ai.ParallelAiRuntime$Live")
                .getDeclaredMethod("prepare", Object.class, Object.class, Object.class, Object.class, Object.class);
        m.setAccessible(true);
        return m;
    }

    static boolean invokePrepare(Object live, Object engine, Object input) throws Exception {
        try {
            return (Boolean) prepareMethod().invoke(live, engine, new Object(), input, null, null);
        } catch (InvocationTargetException e) {
            Throwable c = e.getCause();
            if (c instanceof Exception ex) throw ex;
            if (c instanceof Error er) throw er;
            throw e;
        }
    }

    static void clearLive(Object live) throws Exception {
        Method m = live.getClass().getDeclaredMethod("clear");
        m.setAccessible(true);
        try { m.invoke(live); } catch (InvocationTargetException e) {
            Throwable c = e.getCause();
            if (c instanceof Exception ex) throw ex;
            if (c instanceof Error er) throw er;
            throw e;
        }
    }

    // ------------------------------------------------------------------ fixture class generation
    static final String AI = "com/fs/starfarer/combat/ai/AI";
    static final String SHIP = "com/fs/starfarer/combat/entities/Ship";
    static final String BASIC = "com/fs/starfarer/combat/ai/BasicShipAI";
    static final String WG = "com/fs/starfarer/combat/systems/WeaponGroup";
    static final String ENGINE = "com/fs/starfarer/combat/CombatEngine";
    static final String LM8 = "com/fs/starfarer/combat/O";
    static final String LM10 = "com/fs/starfarer/combat/while";
    static final String WPN8 = "com/fs/starfarer/combat/systems/o00O";
    static final String WPN10 = "com/fs/starfarer/combat/systems/Q";
    // "ai/oOoO" would collide case-insensitively with the eval class "ai/ooOO" on Windows.
    static final String WEAPON_IMPL8 = "com/fs/starfarer/combat/entities/ship/A/return";
    static final String WEAPON_IMPL10 = "com/fs/starfarer/combat/entities/ship/oOOO/void";
    static final String STATS8 = "com/fs/starfarer/combat/entities/ship/o0OO";
    static final String STATS10 = "com/fs/starfarer/combat/entities/ship/E";
    static final String EVAL8 = "com/fs/starfarer/combat/ai/ooOO";
    static final String EVAL10 = "com/fs/starfarer/combat/ai/Object";
    static final String MY = "io/combatturbo/agent/ParallelSnapshotOrderTests";
    static final String FAKE_TYPE = "io/combatturbo/agent/ParallelSnapshotOrderTests$FakeWeaponType";
    static final String FAKE_HINTS = "io/combatturbo/agent/ParallelSnapshotOrderTests$FakeHints";
    static final String[] HELPER_NAMES = {
            "getWeaponBaseRangePercentMod", "getWeaponBaseRangeMultMod", "getWeaponBaseRangeFlatMod",
            "getWeaponRangePercentMod", "getWeaponRangeMultMod", "getWeaponRangeFlatMod"
    };

    static ClassWriter cw(String name, String superName, String... ifaces) {
        ClassWriter w = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS) {
            @Override protected String getCommonSuperClass(String a, String b) { return "java/lang/Object"; }
            @Override protected ClassLoader getClassLoader() { return ParallelSnapshotOrderTests.class.getClassLoader(); }
        };
        w.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, null, superName,
                ifaces.length == 0 ? null : ifaces);
        return w;
    }

    static ClassWriter interfaceWriter(String name) {
        ClassWriter w = new ClassWriter(0);
        w.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE, name, null,
                "java/lang/Object", null);
        return w;
    }

    static void defCtor(ClassWriter w, String owner, String superName) {
        MethodVisitor m = w.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        m.visitCode();
        m.visitVarInsn(Opcodes.ALOAD, 0);
        m.visitMethodInsn(Opcodes.INVOKESPECIAL, superName, "<init>", "()V", false);
        m.visitInsn(Opcodes.RETURN);
        m.visitMaxs(0, 0);
        m.visitEnd();
    }

    static void pubField(ClassWriter w, String name, String desc) {
        w.visitField(Opcodes.ACC_PUBLIC, name, desc, null, null).visitEnd();
    }

    static void pubStaticField(ClassWriter w, String name, String desc) {
        w.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, name, desc, null, null).visitEnd();
    }

    static void writeClass(Path dir, ClassWriter w, String internalName) throws Exception {
        w.visitEnd();
        Path p = dir.resolve(internalName + ".class");
        Files.createDirectories(p.getParent());
        Files.write(p, w.toByteArray());
    }

    static void genEmptyClass(Path dir, String name, String... ifaces) throws Exception {
        ClassWriter w = cw(name, "java/lang/Object", ifaces);
        defCtor(w, name, "java/lang/Object");
        writeClass(dir, w, name);
    }

    static void genEmptyInterface(Path dir, String name) throws Exception {
        ClassWriter w = interfaceWriter(name);
        writeClass(dir, w, name);
    }

    static void genWeapon(Path dir, String name, String weaponInterface) throws Exception {
        ClassWriter w = cw(name, "java/lang/Object", "com/fs/starfarer/api/combat/WeaponAPI", weaponInterface);
        pubField(w, "range", "F");
        pubField(w, "fade", "F");
        pubField(w, "beam", "Z");
        defCtor(w, name, "java/lang/Object");
        MethodVisitor m = w.visitMethod(Opcodes.ACC_PUBLIC, "getRange", "()F", null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0); m.visitFieldInsn(Opcodes.GETFIELD, name, "range", "F");
        m.visitInsn(Opcodes.FRETURN); m.visitMaxs(0, 0); m.visitEnd();
        m = w.visitMethod(Opcodes.ACC_PUBLIC, "getProjectileFadeRange", "()F", null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0); m.visitFieldInsn(Opcodes.GETFIELD, name, "fade", "F");
        m.visitInsn(Opcodes.FRETURN); m.visitMaxs(0, 0); m.visitEnd();
        m = w.visitMethod(Opcodes.ACC_PUBLIC, "isBeam", "()Z", null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0); m.visitFieldInsn(Opcodes.GETFIELD, name, "beam", "Z");
        m.visitInsn(Opcodes.IRETURN); m.visitMaxs(0, 0); m.visitEnd();
        m = w.visitMethod(Opcodes.ACC_PUBLIC, "getType", "()L" + FAKE_TYPE + ";", null, null);
        m.visitCode();
        m.visitFieldInsn(Opcodes.GETSTATIC, FAKE_TYPE, "BALLISTIC", "L" + FAKE_TYPE + ";");
        m.visitInsn(Opcodes.ARETURN); m.visitMaxs(0, 0); m.visitEnd();
        m = w.visitMethod(Opcodes.ACC_PUBLIC, "hasAIHint", "(L" + FAKE_HINTS + ";)Z", null, null);
        m.visitCode(); m.visitInsn(Opcodes.ICONST_0); m.visitInsn(Opcodes.IRETURN); m.visitMaxs(0, 0); m.visitEnd();
        writeClass(dir, w, name);
    }

    static void genListenerUtil(Path dir) throws Exception {
        String name = "com/fs/starfarer/api/combat/listeners/CombatListenerUtil";
        ClassWriter w = cw(name, "java/lang/Object");
        defCtor(w, name, "java/lang/Object");
        for (int i = 0; i < HELPER_NAMES.length; i++) {
            MethodVisitor m = w.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, HELPER_NAMES[i],
                    "(Lcom/fs/starfarer/api/combat/ShipAPI;Lcom/fs/starfarer/api/combat/WeaponAPI;)F", null, null);
            m.visitCode();
            m.visitVarInsn(Opcodes.ALOAD, 0);
            m.visitVarInsn(Opcodes.ALOAD, 1);
            m.visitIntInsn(Opcodes.BIPUSH, i);
            m.visitMethodInsn(Opcodes.INVOKESTATIC, MY, "cluCall", "(Ljava/lang/Object;Ljava/lang/Object;I)F", false);
            m.visitInsn(Opcodes.FRETURN);
            m.visitMaxs(0, 0);
            m.visitEnd();
        }
        writeClass(dir, w, name);
    }

    static void genShip(Path dir) throws Exception {
        String name = SHIP;
        ClassWriter w = cw(name, "java/lang/Object", "com/fs/starfarer/api/combat/ShipAPI");
        pubField(w, "ai", "Ljava/lang/Object;");
        pubField(w, "wing", "Ljava/lang/Object;");
        pubField(w, "groups", "Ljava/util/ArrayList;");
        pubField(w, "listenerManager", "Ljava/lang/Object;");
        pubField(w, "station", "Ljava/lang/Object;");
        pubField(w, "phaseCloak", "Ljava/lang/Object;");
        pubField(w, "bounds", "Ljava/lang/Object;");
        pubField(w, "stats", "Ljava/lang/Object;");
        pubField(w, "system", "Ljava/lang/Object;");
        pubField(w, "childModules", "Ljava/util/ArrayList;");
        pubField(w, "stationSlot", "Ljava/lang/Object;");
        pubField(w, "isShipWithModules", "Z");
        pubField(w, "isDrone", "Z");
        pubField(w, "isHulk", "Z");
        pubField(w, "isStation", "Z");
        pubField(w, "phased", "Z");
        pubField(w, "owner", "I");
        pubField(w, "wg", "Lcom/fs/starfarer/combat/systems/WeaponGroup;");
        defCtor(w, name, "java/lang/Object");
        MethodVisitor m = w.visitMethod(Opcodes.ACC_PUBLIC, "getWeaponGroup",
                "(I)Lcom/fs/starfarer/combat/systems/WeaponGroup;", null, null);
        m.visitCode();
        Label other = new Label();
        m.visitVarInsn(Opcodes.ILOAD, 1);
        m.visitJumpInsn(Opcodes.IFNE, other);
        m.visitVarInsn(Opcodes.ALOAD, 0);
        m.visitFieldInsn(Opcodes.GETFIELD, name, "wg", "Lcom/fs/starfarer/combat/systems/WeaponGroup;");
        m.visitInsn(Opcodes.ARETURN);
        m.visitLabel(other);
        m.visitInsn(Opcodes.ACONST_NULL);
        m.visitInsn(Opcodes.ARETURN);
        m.visitMaxs(0, 0);
        m.visitEnd();
        m = w.visitMethod(Opcodes.ACC_PUBLIC, "isFighter", "()Z", null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0);
        m.visitMethodInsn(Opcodes.INVOKESTATIC, MY, "harnessIsFighter", "(Ljava/lang/Object;)Z", false);
        m.visitInsn(Opcodes.IRETURN); m.visitMaxs(0, 0); m.visitEnd();
        m = w.visitMethod(Opcodes.ACC_PUBLIC, "isHulk", "()Z", null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0);
        m.visitFieldInsn(Opcodes.GETFIELD, name, "isHulk", "Z");
        m.visitInsn(Opcodes.IRETURN); m.visitMaxs(0, 0); m.visitEnd();
        m = w.visitMethod(Opcodes.ACC_PUBLIC, "isTargetable", "()Z", null, null);
        m.visitCode(); m.visitInsn(Opcodes.ICONST_0); m.visitInsn(Opcodes.IRETURN); m.visitMaxs(0, 0); m.visitEnd();
        m = w.visitMethod(Opcodes.ACC_PUBLIC, "getStationSlot", "()Ljava/lang/Object;", null, null);
        m.visitCode(); m.visitInsn(Opcodes.ACONST_NULL); m.visitInsn(Opcodes.ARETURN); m.visitMaxs(0, 0); m.visitEnd();
        m = w.visitMethod(Opcodes.ACC_PUBLIC, "isAlive", "()Z", null, null);
        m.visitCode(); m.visitInsn(Opcodes.ICONST_1); m.visitInsn(Opcodes.IRETURN); m.visitMaxs(0, 0); m.visitEnd();
        m = w.visitMethod(Opcodes.ACC_PUBLIC, "getAIFlags", "()Ljava/lang/Object;", null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0);
        m.visitMethodInsn(Opcodes.INVOKESTATIC, MY, "harnessShipGetAIFlags", "(Ljava/lang/Object;)Ljava/lang/Object;", false);
        m.visitInsn(Opcodes.ARETURN); m.visitMaxs(0, 0); m.visitEnd();
        m = w.visitMethod(Opcodes.ACC_PUBLIC, "getListenerManager", "()Ljava/lang/Object;", null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0);
        m.visitFieldInsn(Opcodes.GETFIELD, name, "listenerManager", "Ljava/lang/Object;");
        m.visitInsn(Opcodes.ARETURN); m.visitMaxs(0, 0); m.visitEnd();
        writeClass(dir, w, name);
    }

    static void genBasicAi(Path dir) throws Exception {
        String name = BASIC;
        ClassWriter w = cw(name, "java/lang/Object", "com/fs/starfarer/combat/ai/AI");
        for (String f : List.of("ship", "shieldAI", "systemAI", "attackAI", "threatEvalAI", "eval", "wing"))
            pubField(w, f, "Ljava/lang/Object;");
        defCtor(w, name, "java/lang/Object");
        MethodVisitor m = w.visitMethod(Opcodes.ACC_PUBLIC, "advance", "(F)V", null, null);
        m.visitCode();
        m.visitVarInsn(Opcodes.ALOAD, 0);
        m.visitVarInsn(Opcodes.FLOAD, 1);
        m.visitMethodInsn(Opcodes.INVOKESTATIC, MY, "harnessAdvance", "(Ljava/lang/Object;F)V", false);
        m.visitInsn(Opcodes.RETURN); m.visitMaxs(0, 0); m.visitEnd();
        writeClass(dir, w, name);
    }

    static void genEngine(Path dir) throws Exception {
        String name = ENGINE;
        ClassWriter w = cw(name, "java/lang/Object");
        pubField(w, "\u00f5\u00d40000", "Z");
        pubField(w, "ships", "Ljava/util/List;");
        pubField(w, "customData", "Ljava/lang/Object;");
        defCtor(w, name, "java/lang/Object");
        MethodVisitor m = w.visitMethod(Opcodes.ACC_PUBLIC, "getShips", "()Ljava/util/List;", null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0);
        m.visitFieldInsn(Opcodes.GETFIELD, name, "ships", "Ljava/util/List;");
        m.visitInsn(Opcodes.ARETURN); m.visitMaxs(0, 0); m.visitEnd();
        m = w.visitMethod(Opcodes.ACC_PUBLIC, "getObjects", "()Lfixture/Repository;", null, null);
        m.visitCode();
        m.visitTypeInsn(Opcodes.NEW, "fixture/Repository"); m.visitInsn(Opcodes.DUP);
        m.visitMethodInsn(Opcodes.INVOKESPECIAL, "fixture/Repository", "<init>", "()V", false);
        m.visitInsn(Opcodes.ARETURN); m.visitMaxs(0, 0); m.visitEnd();
        m = w.visitMethod(Opcodes.ACC_PUBLIC, "getCustomData", "()Ljava/lang/Object;", null, null);
        m.visitCode(); m.visitVarInsn(Opcodes.ALOAD, 0);
        m.visitFieldInsn(Opcodes.GETFIELD, name, "customData", "Ljava/lang/Object;");
        m.visitInsn(Opcodes.ARETURN); m.visitMaxs(0, 0); m.visitEnd();
        writeClass(dir, w, name);
    }

    static void genListenerManager(Path dir, String name) throws Exception {
        ClassWriter w = cw(name, "java/lang/Object");
        pubField(w, "super", "Ljava/lang/Object;");
        pubField(w, "o00000", "Ljava/lang/Object;");
        defCtor(w, name, "java/lang/Object");
        MethodVisitor m = w.visitMethod(Opcodes.ACC_PUBLIC, "getListeners", "(Ljava/lang/Class;)Ljava/util/List;", null, null);
        m.visitCode();
        m.visitVarInsn(Opcodes.ALOAD, 0);
        m.visitVarInsn(Opcodes.ALOAD, 1);
        m.visitMethodInsn(Opcodes.INVOKESTATIC, MY, "harnessListeners", "(Ljava/lang/Object;Ljava/lang/Class;)Ljava/util/List;", false);
        m.visitInsn(Opcodes.ARETURN); m.visitMaxs(0, 0); m.visitEnd();
        writeClass(dir, w, name);
    }

    static void genHelper(Path dir, String name) throws Exception {
        ClassWriter w = cw(name, "java/lang/Object");
        pubStaticField(w, "new", "Ljava/util/List;");
        pubStaticField(w, "\u00d200000", "Ljava/util/List;");
        defCtor(w, name, "java/lang/Object");
        writeClass(dir, w, name);
    }

    static void generate(Path dir) throws Exception {
        // AI interface with advance(float)
        ClassWriter ai = new ClassWriter(0);
        ai.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE, AI, null, "java/lang/Object", null);
        ai.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT, "advance", "(F)V", null, null).visitEnd();
        writeClass(dir, ai, AI);
        genEmptyInterface(dir, "com/fs/starfarer/api/combat/ShipAPI");
        genEmptyInterface(dir, "com/fs/starfarer/api/combat/WeaponAPI");
        for (String li : List.of("WeaponRangeModifier", "WeaponBaseRangeModifier", "WeaponOPCostModifier", "FighterOPCostModifier"))
            genEmptyInterface(dir, "com/fs/starfarer/api/combat/listeners/" + li);
        genEmptyClass(dir, "com/fs/starfarer/combat/ai/attack/AttackAIModule");
        genEmptyClass(dir, "com/fs/starfarer/combat/ai/D");
        genEmptyClass(dir, "com/fs/starfarer/combat/ai/ooOO");
        genEmptyClass(dir, "com/fs/starfarer/combat/ai/Object");
        ClassWriter stat = cw("com/fs/starfarer/api/combat/MutableStat", "java/lang/Object");
        pubField(stat, "modified", "F");
        pubField(stat, "needsRecompute", "Z");
        defCtor(stat, "com/fs/starfarer/api/combat/MutableStat", "java/lang/Object");
        writeClass(dir, stat, "com/fs/starfarer/api/combat/MutableStat");
        for (String ts : List.of(STATS8, STATS10)) {
            ClassWriter w = cw(ts, "java/lang/Object");
            pubField(w, "\u00f5o0000", "Ljava/lang/Object;");
            defCtor(w, ts, "java/lang/Object");
            writeClass(dir, w, ts);
        }
        ClassWriter group = cw(WG, "java/lang/Object");
        pubField(group, "ais", "Ljava/util/ArrayList;");
        pubField(group, "weapons", "Ljava/util/List;");
        defCtor(group, WG, "java/lang/Object");
        writeClass(dir, group, WG);
        // The reviewed-stock weapon check requires exact stock interface names (o00O / Q) and one
        // of the enumerated concrete stock implementation names implementing that interface.
        genEmptyInterface(dir, WPN8);
        genEmptyInterface(dir, WPN10);
        genWeapon(dir, WEAPON_IMPL8, WPN8);
        genWeapon(dir, WEAPON_IMPL10, WPN10);
        ClassWriter repo = cw("com/fs/util/container/repo/ObjectRepository", "java/lang/Object");
        pubField(repo, "forFastContains", "Ljava/util/HashSet;");
        defCtor(repo, "com/fs/util/container/repo/ObjectRepository", "java/lang/Object");
        writeClass(dir, repo, "com/fs/util/container/repo/ObjectRepository");
        genListenerManager(dir, LM8);
        genListenerManager(dir, LM10);
        genEmptyClass(dir, "fixture/ModRangeListener", "com/fs/starfarer/api/combat/listeners/WeaponRangeModifier");
        genEmptyClass(dir, "fixture/DamageListener");
        genEmptyClass(dir, "fixture/ForeignAi");
        ClassWriter repository = cw("fixture/Repository", "java/lang/Object");
        defCtor(repository, "fixture/Repository", "java/lang/Object");
        MethodVisitor gl = repository.visitMethod(Opcodes.ACC_PUBLIC, "getList", "(Ljava/lang/Class;)Ljava/util/List;", null, null);
        gl.visitCode();
        gl.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/List", "of", "()Ljava/util/List;", true);
        gl.visitInsn(Opcodes.ARETURN);
        gl.visitMaxs(0, 0);
        gl.visitEnd();
        writeClass(dir, repository, "fixture/Repository");
        ClassWriter out = cw("fixture/Out", "java/lang/Object");
        pubField(out, "o00000", "F");
        pubField(out, "\u00d400000", "F");
        defCtor(out, "fixture/Out", "java/lang/Object");
        writeClass(dir, out, "fixture/Out");
        genEngine(dir);
        genHelper(dir, "com/fs/starfarer/combat/ai/OO0O");
        genHelper(dir, "com/fs/starfarer/combat/ai/N");
        genShip(dir);
        ClassWriter subShip = cw("fixture/SubShip", SHIP);
        defCtor(subShip, "fixture/SubShip", SHIP);
        writeClass(dir, subShip, "fixture/SubShip");
        genBasicAi(dir);
        genListenerUtil(dir);
    }

    // ------------------------------------------------------------------ child-side class handles
    static boolean rc10;
    static Class<?> SHIP_CLASS, SUB_SHIP_CLASS, GROUP_CLASS, WEAPON_CLASS, LM_CLASS, STATS_CLASS, EVAL_CLASS,
            BASIC_CLASS, ATTACK_CLASS, D_CLASS, ENGINE_CLASS, OUT_CLASS, MOD_LISTENER_CLASS,
            FOREIGN_AI_CLASS, MUTABLE_STAT_CLASS;

    static void loadHandles() throws Exception {
        rc10 = io.combatturbo.agent.VersionProfile.detect(ClassLoader.getSystemClassLoader()).isRc10();
        SHIP_CLASS = Class.forName("com.fs.starfarer.combat.entities.Ship");
        SUB_SHIP_CLASS = Class.forName("fixture.SubShip");
        GROUP_CLASS = Class.forName("com.fs.starfarer.combat.systems.WeaponGroup");
        WEAPON_CLASS = Class.forName(rc10 ? "com.fs.starfarer.combat.entities.ship.oOOO.void" : "com.fs.starfarer.combat.entities.ship.A.return");
        LM_CLASS = Class.forName(rc10 ? "com.fs.starfarer.combat.while" : "com.fs.starfarer.combat.O");
        STATS_CLASS = Class.forName(rc10 ? "com.fs.starfarer.combat.entities.ship.E" : "com.fs.starfarer.combat.entities.ship.o0OO");
        EVAL_CLASS = Class.forName(rc10 ? "com.fs.starfarer.combat.ai.Object" : "com.fs.starfarer.combat.ai.ooOO");
        BASIC_CLASS = Class.forName("com.fs.starfarer.combat.ai.BasicShipAI");
        ATTACK_CLASS = Class.forName("com.fs.starfarer.combat.ai.attack.AttackAIModule");
        D_CLASS = Class.forName("com.fs.starfarer.combat.ai.D");
        ENGINE_CLASS = Class.forName("com.fs.starfarer.combat.CombatEngine");
        OUT_CLASS = Class.forName("fixture.Out");
        MOD_LISTENER_CLASS = Class.forName("fixture.ModRangeListener");
        FOREIGN_AI_CLASS = Class.forName("fixture.ForeignAi");
        MUTABLE_STAT_CLASS = Class.forName("com.fs.starfarer.api.combat.MutableStat");
    }

    static Object newInstance(Class<?> c) throws Exception {
        return c.getConstructor().newInstance();
    }

    static Object ship() throws Exception {
        Object s = newInstance(SHIP_CLASS);
        Object g = newInstance(GROUP_CLASS);
        set(g, "ais", new ArrayList<>());
        set(g, "weapons", new ArrayList<>());
        set(s, "groups", new ArrayList<>(List.of(g)));
        set(s, "wg", g);
        Object stats = newInstance(STATS_CLASS);
        Object stat = newInstance(MUTABLE_STAT_CLASS);
        set(stat, "modified", Float.valueOf(1f));
        set(stat, "needsRecompute", Boolean.FALSE);
        set(stats, "\u00f5o0000", stat);
        set(s, "stats", stats);
        Object lm = newInstance(LM_CLASS);
        Object repo = newInstance(Class.forName("com.fs.util.container.repo.ObjectRepository"));
        set(lm, "super", repo);
        set(lm, "o00000", repo);
        set(repo, "forFastContains", new HashSet<>());
        synchronized (LM_LISTENERS) { LM_LISTENERS.put(lm, new ArrayList<>()); }
        set(s, "listenerManager", lm);
        return s;
    }

    static Object bindBasic(Object ship) throws Exception {
        Object ai = newInstance(BASIC_CLASS);
        set(ai, "ship", ship);
        set(ai, "shieldAI", null);
        set(ai, "systemAI", null);
        set(ai, "attackAI", newInstance(ATTACK_CLASS));
        set(ai, "threatEvalAI", newInstance(D_CLASS));
        set(ai, "eval", newInstance(EVAL_CLASS));
        set(ai, "wing", null);
        set(ship, "ai", ai);
        return ai;
    }

    static Object stockActor() throws Exception {
        Object s = ship();
        bindBasic(s);
        return s;
    }

    static Object newWeapon(float range) throws Exception {
        Object w = newInstance(WEAPON_CLASS);
        set(w, "range", Float.valueOf(range));
        set(w, "fade", Float.valueOf(0f));
        set(w, "beam", Boolean.FALSE);
        return w;
    }

    static void addWeaponObject(Object ship, Object weapon) throws Exception {
        Object g = get(ship, "wg");
        @SuppressWarnings("unchecked")
        List<Object> weapons = (List<Object>) get(g, "weapons");
        weapons.add(weapon);
    }

    static void addListener(Object ship, Object listener) throws Exception {
        Object lm = get(ship, "listenerManager");
        Object repo = get(lm, "super");
        @SuppressWarnings("unchecked")
        HashSet<Object> set = (HashSet<Object>) get(repo, "forFastContains");
        set.add(listener);
        synchronized (LM_LISTENERS) {
            List<Object> list = LM_LISTENERS.get(lm);
            if (list == null) { list = new ArrayList<>(); LM_LISTENERS.put(lm, list); }
            list.add(listener);
        }
    }

    static Object engine(List<Object> ships) throws Exception {
        Object e = newInstance(ENGINE_CLASS);
        set(e, "ships", ships);
        set(e, "customData", new Object());
        return e;
    }

    static Object newOut() throws Exception {
        return newInstance(OUT_CLASS);
    }

    // ------------------------------------------------------------------ admission helpers
    static void setIsolation(boolean on) {
        System.setProperty(Wave4IsolationRuntime.ENABLE_PROPERTY, Boolean.toString(on));
        System.setProperty(Wave4IsolationRuntime.BUDGET_PROPERTY, "5000");
    }

    static void markAll() {
        for (String id : TurboRuntime.WAVE4_REQUIRED_IDS)
            TurboRuntime.report(id, TurboRuntime.State.APPLIED, "fixture", "", 0L);
    }

    static void clearCommitted() throws Exception {
        Field f = ListenerRangeFastpathPatch.class.getDeclaredField("APPLIED");
        f.setAccessible(true);
        ((CommittedLoaders) f.get(null)).clearForTest();
    }

    static void commitHelpers() {
        new ListenerRangeFastpathPatch().onCommit(ClassLoader.getSystemClassLoader(),
                "com/fs/starfarer/api/combat/listeners/CombatListenerUtil");
    }

    static void resetWorld() throws Exception {
        Wave4IsolationRuntime.clearAll();
        Wave4IsolationRuntime.resetRangeFreezeDegradedForTests();
        Wave4IsolationRuntime.setWeaponExtractorForTests(null);
        Wave4IsolationRuntime.markDeferredPatchApplied(false);
        TurboRuntime.resetForTests();
        Wave4Ai.resetForTests();
        ShipWeaponSummaryRuntime.clearActive();
        ShipWeaponSummaryRuntime.resetStats();
        ParallelAiRuntime.onCombatEnd();
        CLU_CALLS.set(0);
        AI_FLAGS_CALLS.set(0);
        IS_FIGHTER_CALLS.set(0);
        ADVANCE_CALLS.set(0);
        mutateShip = mutateTrigger = mutateTarget = null;
        mutated = false;
        synchronized (LM_LISTENERS) { LM_LISTENERS.clear(); }
    }

    static void configureSummary() throws Exception {
        boolean ok = ShipWeaponSummaryRuntime.configure(
                SHIP_CLASS, GROUP_CLASS, WEAPON_CLASS, OUT_CLASS,
                Set.of(
                        "com.fs.starfarer.api.impl.hullmods.BallisticRangefinder$RangefinderRangeModifier",
                        "com.fs.starfarer.api.impl.hullmods.EnergyBoltCoherer$EnergyBoltCohererRangeModifier",
                        "com.fs.starfarer.api.impl.hullmods.HighScatterAmp$HighScatterAmpRangeMod"),
                Class.forName("com.fs.starfarer.api.combat.listeners.WeaponRangeModifier"),
                Class.forName("com.fs.starfarer.api.combat.listeners.WeaponBaseRangeModifier"));
        check(ok, "ShipWeaponSummaryRuntime.configure rejected the fixture classes");
    }

    // ------------------------------------------------------------------ tests
    static void testMinFastPrecondition() throws Exception {
        resetWorld();
        setIsolation(true);
        ShipWeaponSummaryRuntime.setEnabledForTests(true);
        markAll();
        commitHelpers();
        ArrayList<Object> entities = new ArrayList<>();
        for (int i = 0; i < 3; i++) entities.add(stockActor());
        Object foreignShip = ship();
        set(foreignShip, "ai", newInstance(FOREIGN_AI_CLASS));
        Object listenerShip = stockActor();
        addWeaponObject(listenerShip, newWeapon(500f));
        addListener(listenerShip, newInstance(MOD_LISTENER_CLASS));
        ArrayList<Object> ships = new ArrayList<>(entities);
        ships.add(foreignShip);
        ships.add(listenerShip);
        Object eng = engine(ships);
        Object live = newLive();
        boolean staged = invokePrepare(live, eng, entities);
        check(!staged, "frame below MIN_FAST must not stage");
        check(AI_FLAGS_CALLS.get() == 0, "foreign getAIFlags() prefetched " + AI_FLAGS_CALLS.get() + " times below MIN_FAST");
        check(IS_FIGHTER_CALLS.get() == 0, "isFighter() probed " + IS_FIGHTER_CALLS.get() + " times below MIN_FAST");
        check(CLU_CALLS.get() == 0, "range freeze callbacks ran " + CLU_CALLS.get() + " times below MIN_FAST");
        check(get(live, "summary") == null, "summary must not be built below MIN_FAST");
        clearLive(live);
        System.out.println("PASS R2-04 MIN_FAST<8: getAIFlags=0 isFighter=0 freezeHelpers=0 (candidate lanes=3)");
    }

    static void testMissingPrerequisites() throws Exception {
        resetWorld();
        setIsolation(true);
        ShipWeaponSummaryRuntime.setEnabledForTests(true);
        ArrayList<Object> entities = new ArrayList<>();
        for (int i = 0; i < 8; i++) entities.add(stockActor());
        Object foreignShip = ship();
        set(foreignShip, "ai", newInstance(FOREIGN_AI_CLASS));
        Object listenerShip = stockActor();
        addWeaponObject(listenerShip, newWeapon(500f));
        addListener(listenerShip, newInstance(MOD_LISTENER_CLASS));
        ArrayList<Object> ships = new ArrayList<>(entities);
        ships.add(foreignShip);
        ships.add(listenerShip);
        Object eng = engine(ships);

        // (a) 16 of 17 ids: wave4-ai-guard-ship-target missing.
        clearCommitted();
        for (String id : TurboRuntime.WAVE4_REQUIRED_IDS)
            if (!id.equals("wave4-ai-guard-ship-target"))
                TurboRuntime.report(id, TurboRuntime.State.APPLIED, "fixture", "", 0L);
        Object live = newLive();
        check(!invokePrepare(live, eng, entities), "prepare admitted without wave4-ai-guard-ship-target");
        check(AI_FLAGS_CALLS.get() == 0 && IS_FIGHTER_CALLS.get() == 0 && CLU_CALLS.get() == 0,
                "speculative calls with missing ship-target: flags=" + AI_FLAGS_CALLS + " isFighter=" + IS_FIGHTER_CALLS + " clu=" + CLU_CALLS);
        clearLive(live);

        // (b) all 17 ids applied, but the six per-loader CombatListenerUtil helpers are absent.
        TurboRuntime.report("wave4-ai-guard-ship-target", TurboRuntime.State.APPLIED, "fixture", "", 0L);
        check(!io.combatturbo.agent.ListenerRangeFastpathPatch.isApplied(ClassLoader.getSystemClassLoader()),
                "fixture expected uncommitted helpers");
        live = newLive();
        check(!invokePrepare(live, eng, entities), "prepare admitted with six CLU helpers missing");
        check(AI_FLAGS_CALLS.get() == 0 && IS_FIGHTER_CALLS.get() == 0 && CLU_CALLS.get() == 0,
                "speculative calls with missing CLU helpers: flags=" + AI_FLAGS_CALLS + " isFighter=" + IS_FIGHTER_CALLS + " clu=" + CLU_CALLS);
        clearLive(live);

        // (c) positive control: committing the helpers lets the frame stage and reach the probes.
        commitHelpers();
        live = newLive();
        boolean staged = invokePrepare(live, eng, entities);
        check(staged, "prepare did not stage with all prerequisites and 8 fast lanes (lastFallback="
                + Wave4IsolationRuntime.lastFallbackReason() + ")");
        check(CLU_CALLS.get() == 3, "positive control expected 3 range helpers for the RANGE bucket, got " + CLU_CALLS.get());
        check(AI_FLAGS_CALLS.get() > 0, "positive control did not probe foreign getAIFlags()");
        check(IS_FIGHTER_CALLS.get() > 0, "positive control did not probe isFighter()");
        check(get(live, "summary") != null, "positive control summary not built");
        clearLive(live);
        System.out.println("PASS R2-04 admission: missing ship-target/6 CLU helpers -> 0 callbacks; committed -> freeze helpers="
                + CLU_CALLS.get() + " getAIFlags=" + AI_FLAGS_CALLS.get());
    }

    static void testCrossShipWriteAfterRead() throws Exception {
        resetWorld();
        setIsolation(true);
        ShipWeaponSummaryRuntime.setEnabledForTests(true);
        markAll();
        commitHelpers();
        ArrayList<Object> entities = new ArrayList<>();
        for (int i = 0; i < 8; i++) entities.add(stockActor());
        Object a = stockActor();
        Object weaponA = newWeapon(500f);
        addWeaponObject(a, weaponA);
        addListener(a, newInstance(MOD_LISTENER_CLASS));
        Object b = stockActor();
        Object weaponB = newWeapon(500f);
        addWeaponObject(b, weaponB);
        ArrayList<Object> ships = new ArrayList<>(entities);
        ships.add(a);
        ships.add(b);
        Object eng = engine(ships);

        // Counterexample baseline: a summary built before the freeze mis-skips dist=900 for range 500.
        ShipWeaponSummaryRuntime.Snapshot pre = ShipWeaponSummaryRuntime.build(new ArrayList<>(ships));
        ShipWeaponSummaryRuntime.activate(pre);
        Object out = newOut();
        check(ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(b, out, 900f, 0f, 0f, false),
                "baseline pre-freeze summary (range 500) should skip at dist=900");
        ShipWeaponSummaryRuntime.clearActive();

        // Real prepare(): freeze A first (its helper writes B's range 500 -> 1200), then build #3A.
        mutateShip = a;
        mutateTrigger = weaponA;
        mutateTarget = weaponB;
        mutated = false;
        Object live = newLive();
        boolean staged = invokePrepare(live, eng, entities);
        check(staged, "prepare did not stage with 8 fast lanes");
        check(mutated, "freeze helper for A was not invoked");
        check(getFloat(weaponB, "range") == 1200f, "B weapon range after freeze " + getFloat(weaponB, "range"));
        check(CLU_CALLS.get() == 3, "expected 3 RANGE-bucket helpers for A, got " + CLU_CALLS.get());
        Object snap = get(live, "summary");
        check(snap instanceof ShipWeaponSummaryRuntime.Snapshot, "summary not built after freeze");
        ShipWeaponSummaryRuntime.activate((ShipWeaponSummaryRuntime.Snapshot) snap);
        Object out2 = newOut();
        boolean skip = ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(b, out2, 900f, 0f, 0f, false);
        check(!skip, "post-freeze summary skipped despite B now being 1200 at dist=900");
        check(Boolean.FALSE.equals(get(live, "serialSummarySafe")),
                "serialSummarySafe must be false with a foreign-range-listener receiver");
        ShipWeaponSummaryRuntime.clearActive();
        clearLive(live);
        System.out.println("PASS R2-03 epoch: pre-freeze summary skip=true, post-freeze summary range=1200 skip=false, cluCalls=3");
    }

    static void testPureSerialSummaryDisabled() throws Exception {
        resetWorld();
        setIsolation(false);
        ShipWeaponSummaryRuntime.setEnabledForTests(true);
        ArrayList<Object> entities = new ArrayList<>();
        for (int i = 0; i < 8; i++) entities.add(stockActor());
        Object a = stockActor();
        addWeaponObject(a, newWeapon(300f));
        addListener(a, newInstance(MOD_LISTENER_CLASS));
        ArrayList<Object> ships = new ArrayList<>(entities);
        ships.add(a);
        Object eng = engine(ships);
        Object live = newLive();
        boolean staged = invokePrepare(live, eng, entities);
        check(!staged, "pure #3A serial prepare must refuse with a reachable foreign range listener");
        check(get(live, "summary") == null, "pure #3A serial summary must stay null");
        ShipWeaponSummaryRuntime.clearActive();
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(a, newOut(), 900f, 0f, 0f, false),
                "summary active in the pure serial path with a foreign listener receiver");
        Method safe = Class.forName("io.combatturbo.agent.ai.ParallelAiRuntime$Live")
                .getDeclaredMethod("serialSummaryReadersSafe", java.util.List.class);
        safe.setAccessible(true);
        check(Boolean.FALSE.equals(safe.invoke(null, ships)),
                "serialSummaryReadersSafe must reject a foreign-range-listener receiver");
        ArrayList<Object> clean = new ArrayList<>();
        clean.add(stockActor()); clean.add(stockActor());
        check(Boolean.TRUE.equals(safe.invoke(null, clean)),
                "serialSummaryReadersSafe must accept exact stock receivers with no foreign range listener");
        clearLive(live);
        System.out.println("PASS R2-03 pure serial: foreign range listener receiver keeps summary inactive, skip=false");
    }

    static void testInputOnlyShipSubclassDisablesSerialSummary() throws Exception {
        resetWorld();
        setIsolation(false);
        ShipWeaponSummaryRuntime.setEnabledForTests(true);
        ArrayList<Object> stockShips = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Object s = stockActor();
            addWeaponObject(s, newWeapon(500f));
            stockShips.add(s);
        }
        Object sub = newInstance(SUB_SHIP_CLASS);
        Object g = newInstance(GROUP_CLASS);
        set(g, "ais", new ArrayList<>());
        set(g, "weapons", new ArrayList<>());
        set(sub, "groups", new ArrayList<>(List.of(g)));
        set(sub, "wg", g);
        bindBasic(sub);

        // Case 1 (R3-02): Ship subclass appears ONLY in input entities, NOT in engine.getShips().
        ArrayList<Object> inputWithSub = new ArrayList<>(stockShips);
        inputWithSub.add(sub);
        Object engOnlyStock = engine(new ArrayList<>(stockShips));
        Object live1 = newLive();
        invokePrepare(live1, engOnlyStock, inputWithSub);
        check(Boolean.FALSE.equals(get(live1, "serialSummarySafe")),
                "R3-02 input-only Ship subclass must set serialSummarySafe=false");
        check(get(live1, "summary") == null,
                "R3-02 input-only Ship subclass must keep non-isolated summary null");
        // Verify publish() on non-isolated Live also does not activate #3A.
        ((Runnable) get(live1, "publish")).run();
        try {
            check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(stockShips.get(0), newOut(), 900f, 0f, 0f, false),
                    "R3-02 non-isolated publish must not activate summary with input-only Ship subclass");
        } finally {
            ((Runnable) get(live1, "unpublish")).run();
            clearLive(live1);
        }

        // Case 2: Ship subclass appears in BOTH getShips() and input entities.
        ArrayList<Object> shipsWithSub = new ArrayList<>(stockShips);
        shipsWithSub.add(sub);
        Object engWithSub = engine(shipsWithSub);
        Object live2 = newLive();
        invokePrepare(live2, engWithSub, inputWithSub);
        check(Boolean.FALSE.equals(get(live2, "serialSummarySafe")),
                "R3-02 getShips+input Ship subclass must set serialSummarySafe=false");
        check(get(live2, "summary") == null,
                "R3-02 getShips+input Ship subclass must keep non-isolated summary null");
        clearLive(live2);
        System.out.println("PASS R3-02 input-only Ship subclass: serialSummarySafe=false, summary=null, publish/serial skip=false");
    }

    static void finishBatch(ParallelAiRuntime.Batch batch, ParallelAiRuntime.Advance advance) throws Exception {
        try {
            batch.finish(advance);
        } catch (Throwable t) {
            if (t instanceof Error e) throw e;
            if (t instanceof RuntimeException re) throw re;
            throw new RuntimeException(t);
        }
    }

    static void testBatchSerialSummaryGating() throws Exception {
        resetWorld();
        ShipWeaponSummaryRuntime.setEnabledForTests(true);
        Object b = stockActor();
        Object weaponB = newWeapon(500f);
        addWeaponObject(b, weaponB);
        ShipWeaponSummaryRuntime.Snapshot snap = ShipWeaponSummaryRuntime.build(List.of(b));
        Object actor = new Object();

        // (1) serialSummarySafe=false: the serial window must not activate #3A.
        boolean[] seen = new boolean[1];
        boolean[] skipUnsafe = runSerialOnce(snap, actor, b, (a, s) -> true, false, newOut(), seen);
        check(!skipUnsafe[0], "serialSummarySafe=false still activated the summary");
        // (2) positive: serialSummarySafe=true and a pure actor -> summary is active.
        seen = new boolean[1];
        boolean[] skipSafe = runSerialOnce(snap, actor, b, (a, s) -> a == actor && s == b, true, newOut(), seen);
        check(skipSafe[0], "safe pure serial window did not activate the summary");
        // (3) ordering: a non-pure actor first clears the window and it is never re-activated.
        Object actor1 = new Object(), actor2 = new Object();
        boolean[] seen2 = new boolean[2];
        runSerialTwo(snap, actor1, actor2, b, (a, s) -> a == actor2 && s == b, true, newOut(), seen2);
        check(!seen2[0], "summary skip observed before a non-pure actor was cleared");
        check(!seen2[1], "summary re-activated for a later pure actor after a non-pure actor");
        System.out.println("PASS R2-03 serial window: unsafe window skip=false; safe pure skip=true; non-pure clears and never re-activates");
    }

    static boolean[] runSerialOnce(Object snapshot, Object actor, Object ownShip,
                                   BiPredicate<Object, Object> pure, boolean safe, Object out, boolean[] seen) throws Exception {
        ParallelAiRuntime.Batch batch = new ParallelAiRuntime.Batch(1);
        batch.begin();
        Method setSummary = ParallelAiRuntime.Batch.class.getDeclaredMethod("setSummary",
                ShipWeaponSummaryRuntime.Snapshot.class, BiPredicate.class);
        setSummary.setAccessible(true);
        setSummary.invoke(batch, snapshot, pure);
        Method setSafe = ParallelAiRuntime.Batch.class.getDeclaredMethod("setSerialSummarySafe", boolean.class);
        setSafe.setAccessible(true);
        setSafe.invoke(batch, safe);
        batch.add(ParallelAiRuntime.SAFE, actor, 1f, ownShip, null);
        try {
            finishBatch(batch, (a, dt) -> {
                seen[0] = ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(ownShip, out, 900f, 0f, 0f, false);
            });
        } finally { batch.close(); }
        return seen;
    }

    static void runSerialTwo(Object snapshot, Object actor1, Object actor2, Object ownShip,
                             BiPredicate<Object, Object> pure, boolean safe, Object out, boolean[] seen) throws Exception {
        ParallelAiRuntime.Batch batch = new ParallelAiRuntime.Batch(1);
        batch.begin();
        Method setSummary = ParallelAiRuntime.Batch.class.getDeclaredMethod("setSummary",
                ShipWeaponSummaryRuntime.Snapshot.class, BiPredicate.class);
        setSummary.setAccessible(true);
        setSummary.invoke(batch, snapshot, pure);
        Method setSafe = ParallelAiRuntime.Batch.class.getDeclaredMethod("setSerialSummarySafe", boolean.class);
        setSafe.setAccessible(true);
        setSafe.invoke(batch, safe);
        batch.add(ParallelAiRuntime.SAFE, actor1, 1f, ownShip, null);
        batch.add(ParallelAiRuntime.SAFE, actor2, 1f, ownShip, null);
        AtomicInteger idx = new AtomicInteger();
        try {
            finishBatch(batch, (a, dt) -> {
                int i = idx.getAndIncrement();
                seen[i] = ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(ownShip, out, 900f, 0f, 0f, false);
            });
        } finally { batch.close(); }
    }

    // ------------------------------------------------------------------ child / parent entry points
    static void child(Path workDir) throws Exception {
        check(Files.isDirectory(workDir), "missing fixture work dir " + workDir);
        loadHandles();
        configureSummary();
        testMinFastPrecondition();
        testMissingPrerequisites();
        testCrossShipWriteAfterRead();
        testPureSerialSummaryDisabled();
        testInputOnlyShipSubclassDisablesSerialSummary();
        testBatchSerialSummaryGating();
        ParallelAiRuntime.onCombatEnd();
        ShipWeaponSummaryRuntime.clearActive();
        Wave4IsolationRuntime.clearAll();
        System.out.println("PARALLEL_SNAPSHOT_ORDER_OK profile=" + (rc10 ? "RC10" : "RC8"));
    }

    public static void run(Path coreDir, Path workDir) throws Exception {
        check(Files.isDirectory(coreDir), "missing game core dir " + coreDir);
        Files.createDirectories(workDir);
        generate(workDir);
        Path javaHome = Path.of(System.getProperty("java.home"), "bin");
        Path java = javaHome.resolve("java.exe");
        if (!Files.isRegularFile(java)) java = javaHome.resolve("java");
        check(Files.isRegularFile(java), "java executable missing: " + java);
        String cp = workDir.toAbsolutePath() + File.pathSeparator + System.getProperty("java.class.path");
        ProcessBuilder pb = new ProcessBuilder(java.toString(), "-Dfile.encoding=UTF-8", "-cp", cp,
                ParallelSnapshotOrderTests.class.getName(), "--child", workDir.toAbsolutePath().toString());
        Path log = workDir.resolve("child-output.log");
        pb.redirectErrorStream(true);
        pb.redirectOutput(log.toFile());
        Process p = pb.start();
        boolean finished = p.waitFor(180, TimeUnit.SECONDS);
        if (!finished) {
            p.destroyForcibly();
            throw new AssertionError("ParallelSnapshotOrderTests child timed out");
        }
        String output = Files.exists(log) ? new String(Files.readAllBytes(log), StandardCharsets.UTF_8) : "";
        int code = p.exitValue();
        System.out.print(output);
        check(code == 0, "ParallelSnapshotOrderTests child exit " + code + "\n" + output);
        check(output.contains("PARALLEL_SNAPSHOT_ORDER_OK"), "child did not reach the success marker:\n" + output);
        System.out.println("PASS ParallelSnapshotOrderTests run: R2-03 epoch + serial closure, R2-04 admission ordering");
    }

    public static void main(String[] args) throws Exception {
        if (args.length >= 2 && "--child".equals(args[0])) {
            child(Path.of(args[1]));
            return;
        }
        if (args.length != 2) throw new IllegalArgumentException("usage: <starsector-core dir> <fixture workspace dir>");
        run(Path.of(args[0]), Path.of(args[1]));
    }
}
