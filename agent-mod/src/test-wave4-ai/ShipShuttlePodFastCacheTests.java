package io.combatturbo.agent.ai;

import io.combatturbo.agent.*;
import java.io.InputStream;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.util.CheckClassAdapter;

/**
 * Real-bytecode (RC8/RC10 Ship + HullVariantSpec + ShipHullSpec) + synthetic runtime behavioral tests
 * for ShipShuttlePodFastCachePatch, including P0 in-place HullVariantSpec / ShipHullSpec mutation
 * invalidation and P1 concurrent read/write tests.
 */
final class ShipShuttlePodFastCacheTests {
    static void run() throws Throwable {
        VersionProfile profile = VersionProfile.current();
        if (profile == VersionProfile.UNKNOWN) throw new AssertionError("unknown profile");

        var patch = new ShipShuttlePodFastCachePatch();
        check(patch.defaultEnabled(), "defaultEnabled must be true");

        String hullSpecTarget = ShipShuttlePodFastCachePatch.hullSpecOwner();
        check(hullSpecTarget != null, "missing hullSpec owner");

        verifyRealClass(patch, ShipShuttlePodFastCachePatch.SHIP, "5");
        verifyRealClass(patch, ShipShuttlePodFastCachePatch.SPEC_OWNER, "variant:4");
        verifyRealClass(patch, hullSpecTarget, "hullspec:2");

        runSyntheticRuntimeChecks(patch, hullSpecTarget);
        System.out.println("PASS ShipShuttlePodFastCache (" + profile + "): real bytecode (Ship:5 + Variant:4 + HullSpec:2) + P0 in-place mutation + 6-thread test");
    }

    private static void verifyRealClass(ShipShuttlePodFastCachePatch patch, String target, String expectedDesc) throws Throwable {
        byte[] raw;
        try (InputStream in = ShipShuttlePodFastCacheTests.class.getClassLoader().getResourceAsStream(target + ".class")) {
            if (in == null) throw new AssertionError("missing game class " + target);
            raw = in.readAllBytes();
        }
        ClassNode cn = new ClassNode();
        new ClassReader(raw).accept(cn, ClassReader.EXPAND_FRAMES);
        check(patch.targetCandidateFilter(target), "filter rejected " + target);
        MatchPlan plan = patch.inspect(cn);
        check(plan.matched(), "inspect failed on " + target + ": " + plan.reason());
        check(expectedDesc.equals(plan.desc()), "expected " + expectedDesc + " on " + target + ", got " + plan.desc());
        patch.apply(cn, plan);
        check(patch.postVerify(cn), "postVerify failed on " + target);

        byte[] out = Wave4StackTests.serializeAndVerifyNoLoad(raw, cn, ShipShuttlePodFastCacheTests.class.getClassLoader());
        ClassNode cn2 = new ClassNode();
        new ClassReader(out).accept(cn2, ClassReader.EXPAND_FRAMES);
        check(!patch.inspect(cn2).matched(), "second inspect should miss already-patched " + target);
    }

    private static byte[] patchSynthetic(ShipShuttlePodFastCachePatch patch, byte[] raw) {
        ClassNode cn = new ClassNode();
        new ClassReader(raw).accept(cn, ClassReader.EXPAND_FRAMES);
        MatchPlan sp = patch.inspect(cn);
        check(sp.matched(), "synthetic inspect failed on " + cn.name + ": " + sp.reason());
        patch.apply(cn, sp);
        check(patch.postVerify(cn), "synthetic postVerify failed on " + cn.name);
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cn.accept(cw);
        byte[] out = cw.toByteArray();
        new ClassReader(out).accept(new CheckClassAdapter(new ClassNode(), true), ClassReader.EXPAND_FRAMES);
        return out;
    }

    private static void runSyntheticRuntimeChecks(ShipShuttlePodFastCachePatch patch, String hullSpecOwner) throws Throwable {
        String ship = ShipShuttlePodFastCachePatch.SHIP;
        String spec = ShipShuttlePodFastCachePatch.SPEC_OWNER;
        String size = ShipShuttlePodFastCachePatch.HULL_SIZE_OWNER;
        String sizeDesc = ShipShuttlePodFastCachePatch.HULL_SIZE_DESC;
        String specDesc = ShipShuttlePodFastCachePatch.SPEC_DESC;
        String hullSpecDesc = "L" + hullSpecOwner + ";";

        byte[] sizeBytes = buildHullSize(size, sizeDesc);
        byte[] hullSpecOut = patchSynthetic(patch, buildHullSpec(hullSpecOwner, sizeDesc));
        byte[] specOut = patchSynthetic(patch, buildSpec(spec, hullSpecOwner, hullSpecDesc, sizeDesc));
        byte[] shipOut = patchSynthetic(patch, buildSyntheticShip(ship, spec, specDesc, size, sizeDesc));

        Map<String, byte[]> defs = Map.of(
            size.replace('/', '.'), sizeBytes,
            hullSpecOwner.replace('/', '.'), hullSpecOut,
            spec.replace('/', '.'), specOut,
            ship.replace('/', '.'), shipOut
        );
        ClassLoader cl = new ClassLoader(ShipShuttlePodFastCacheTests.class.getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                byte[] b = defs.get(name);
                if (b != null) {
                    Class<?> c = findLoadedClass(name);
                    if (c == null) c = defineClass(name, b, 0, b.length);
                    if (resolve) resolveClass(c);
                    return c;
                }
                return super.loadClass(name, resolve);
            }
        };

        Class<?> sizeCls = cl.loadClass(size.replace('/', '.'));
        Object FRIGATE = sizeCls.getField("FRIGATE").get(null);
        Object CRUISER = sizeCls.getField("CRUISER").get(null);
        Class<?> hullSpecCls = cl.loadClass(hullSpecOwner.replace('/', '.'));
        Constructor<?> hullSpecCtor = hullSpecCls.getConstructor(sizeCls);
        Method setHullSize = hullSpecCls.getMethod("setHullSize", sizeCls);

        Class<?> specCls = cl.loadClass(spec.replace('/', '.'));
        Constructor<?> specCtor = specCls.getConstructor(hullSpecCls, String.class);
        Method setVariantId = specCls.getMethod("setHullVariantId", String.class);
        Method setHullSpec = specCls.getMethod("setHullSpec", hullSpecCls);
        AtomicInteger idCalls = (AtomicInteger) specCls.getField("idCalls").get(null);

        Object frigHull = hullSpecCtor.newInstance(FRIGATE);
        Object cruiserHull = hullSpecCtor.newInstance(CRUISER);
        Object normalFrig = specCtor.newInstance(frigHull, "wolf_Standard");
        Object shuttleSpec = specCtor.newInstance(frigHull, "shuttlepod_xfer");
        Object cruiserSpec = specCtor.newInstance(cruiserHull, "shuttlepod_xfer");

        Class<?> shipCls = cl.loadClass(ship.replace('/', '.'));
        Constructor<?> shipCtor = shipCls.getConstructor(specCls);
        Method isShuttle = shipCls.getMethod("isShuttlePod");
        Method setVar = shipCls.getMethod("setVariantForHullmodCheckOnly", specCls);
        Method split = shipCls.getMethod("splitShip", shipCls, specCls, specCls);

        idCalls.set(0);
        Object s1 = shipCtor.newInstance(normalFrig);
        check(!(boolean) isShuttle.invoke(s1) && idCalls.get() == 1, "normal frigate first call");
        check(!(boolean) isShuttle.invoke(s1) && idCalls.get() == 1, "normal frigate cached false");

        // P0 regression: in-place setHullVariantId on live HullVariantSpec must invalidate cache!
        setVariantId.invoke(normalFrig, "shuttlepod_xfer");
        check((boolean) isShuttle.invoke(s1), "P0 in-place setHullVariantId -> true");
        setVariantId.invoke(normalFrig, "wolf_Standard");
        check(!(boolean) isShuttle.invoke(s1), "P0 in-place setHullVariantId -> false");

        // P0 regression: in-place setHullSpec and setHullSize must invalidate cache!
        Object s2 = shipCtor.newInstance(shuttleSpec);
        check((boolean) isShuttle.invoke(s2), "shuttlepod initial true");
        setHullSpec.invoke(shuttleSpec, cruiserHull);
        check(!(boolean) isShuttle.invoke(s2), "P0 in-place setHullSpec(CRUISER) -> false");
        setHullSpec.invoke(shuttleSpec, frigHull);
        check((boolean) isShuttle.invoke(s2), "P0 in-place setHullSpec(FRIGATE) -> true");
        setHullSize.invoke(frigHull, CRUISER);
        check(!(boolean) isShuttle.invoke(s2), "P0 in-place setHullSize(CRUISER) -> false");
        setHullSize.invoke(frigHull, FRIGATE);
        check((boolean) isShuttle.invoke(s2), "P0 in-place setHullSize(FRIGATE) -> true");

        idCalls.set(0);
        Object s3 = shipCtor.newInstance(cruiserSpec);
        check(!(boolean) isShuttle.invoke(s3) && idCalls.get() == 0, "cruiser short-circuits");

        setVar.invoke(s1, shuttleSpec);
        check((boolean) isShuttle.invoke(s1), "s1 mutated to shuttlepod");
        setVar.invoke(s1, normalFrig);
        check(!(boolean) isShuttle.invoke(s1), "s1 mutated back to normal");

        Object child = shipCtor.newInstance(normalFrig);
        check(!(boolean) isShuttle.invoke(child), "child initially false");
        check((boolean) isShuttle.invoke(s2), "parent initially true");
        split.invoke(s2, child, normalFrig, shuttleSpec);
        check(!(boolean) isShuttle.invoke(s2), "parent invalidated to false by splitShip");
        check((boolean) isShuttle.invoke(child), "child invalidated to true by splitShip");

        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Future<Boolean>> futs = new ArrayList<>();
            for (int t = 0; t < 6; t++) {
                futs.add(pool.submit(() -> {
                    for (int i = 0; i < 10_000; i++) {
                        if (!(boolean) isShuttle.invoke(child)) return false;
                        if ((boolean) isShuttle.invoke(s2)) return false;
                    }
                    return true;
                }));
            }
            for (var f : futs) check(f.get(), "6-thread concurrent read mismatch");
        } finally {
            pool.shutdownNow();
        }
    }

    private static byte[] buildHullSize(String owner, String desc) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, owner, null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "FRIGATE", desc, null, null);
        cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "CRUISER", desc, null, null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        mv.visitCode(); mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        mv.visitInsn(Opcodes.RETURN); mv.visitMaxs(1, 1); mv.visitEnd();
        mv = cw.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        mv.visitCode();
        for (String n : new String[]{"FRIGATE", "CRUISER"}) {
            mv.visitTypeInsn(Opcodes.NEW, owner); mv.visitInsn(Opcodes.DUP);
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, owner, "<init>", "()V", false);
            mv.visitFieldInsn(Opcodes.PUTSTATIC, owner, n, desc);
        }
        mv.visitInsn(Opcodes.RETURN); mv.visitMaxs(2, 0); mv.visitEnd();
        cw.visitEnd(); return cw.toByteArray();
    }

    private static byte[] buildHullSpec(String owner, String sizeDesc) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, owner, null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PRIVATE, "size", sizeDesc, null, null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(" + sizeDesc + ")V", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0); mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        mv.visitVarInsn(Opcodes.ALOAD, 0); mv.visitVarInsn(Opcodes.ALOAD, 1); mv.visitFieldInsn(Opcodes.PUTFIELD, owner, "size", sizeDesc);
        mv.visitInsn(Opcodes.RETURN); mv.visitMaxs(2, 2); mv.visitEnd();
        mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "getHullSize", "()" + sizeDesc, null, null);
        mv.visitCode(); mv.visitVarInsn(Opcodes.ALOAD, 0); mv.visitFieldInsn(Opcodes.GETFIELD, owner, "size", sizeDesc);
        mv.visitInsn(Opcodes.ARETURN); mv.visitMaxs(1, 1); mv.visitEnd();
        mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "setHullSize", "(" + sizeDesc + ")V", null, null);
        mv.visitCode(); mv.visitVarInsn(Opcodes.ALOAD, 0); mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitFieldInsn(Opcodes.PUTFIELD, owner, "size", sizeDesc);
        mv.visitInsn(Opcodes.RETURN); mv.visitMaxs(2, 2); mv.visitEnd();
        cw.visitEnd(); return cw.toByteArray();
    }

    private static byte[] buildSpec(String owner, String hullSpecOwner, String hullSpecDesc, String sizeDesc) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, owner, null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC | Opcodes.ACC_FINAL, "idCalls", "Ljava/util/concurrent/atomic/AtomicInteger;", null, null);
        cw.visitField(Opcodes.ACC_PRIVATE, "hullSpec", hullSpecDesc, null, null);
        cw.visitField(Opcodes.ACC_PRIVATE, "hullVariantId", "Ljava/lang/String;", null, null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null);
        mv.visitCode();
        mv.visitTypeInsn(Opcodes.NEW, "java/util/concurrent/atomic/AtomicInteger"); mv.visitInsn(Opcodes.DUP);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/util/concurrent/atomic/AtomicInteger", "<init>", "()V", false);
        mv.visitFieldInsn(Opcodes.PUTSTATIC, owner, "idCalls", "Ljava/util/concurrent/atomic/AtomicInteger;");
        mv.visitInsn(Opcodes.RETURN); mv.visitMaxs(2, 0); mv.visitEnd();
        mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(" + hullSpecDesc + "Ljava/lang/String;)V", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0); mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        mv.visitVarInsn(Opcodes.ALOAD, 0); mv.visitVarInsn(Opcodes.ALOAD, 1); mv.visitFieldInsn(Opcodes.PUTFIELD, owner, "hullSpec", hullSpecDesc);
        mv.visitVarInsn(Opcodes.ALOAD, 0); mv.visitVarInsn(Opcodes.ALOAD, 2); mv.visitFieldInsn(Opcodes.PUTFIELD, owner, "hullVariantId", "Ljava/lang/String;");
        mv.visitInsn(Opcodes.RETURN); mv.visitMaxs(2, 3); mv.visitEnd();
        mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "getHullSize", "()" + sizeDesc, null, null);
        mv.visitCode(); mv.visitVarInsn(Opcodes.ALOAD, 0); mv.visitFieldInsn(Opcodes.GETFIELD, owner, "hullSpec", hullSpecDesc);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, hullSpecOwner, "getHullSize", "()" + sizeDesc, false);
        mv.visitInsn(Opcodes.ARETURN); mv.visitMaxs(1, 1); mv.visitEnd();
        mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "setHullSpec", "(" + hullSpecDesc + ")V", null, null);
        mv.visitCode(); mv.visitVarInsn(Opcodes.ALOAD, 0); mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitFieldInsn(Opcodes.PUTFIELD, owner, "hullSpec", hullSpecDesc);
        mv.visitInsn(Opcodes.RETURN); mv.visitMaxs(2, 2); mv.visitEnd();
        mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "setHullVariantId", "(Ljava/lang/String;)V", null, null);
        mv.visitCode(); mv.visitVarInsn(Opcodes.ALOAD, 0); mv.visitVarInsn(Opcodes.ALOAD, 1);
        mv.visitFieldInsn(Opcodes.PUTFIELD, owner, "hullVariantId", "Ljava/lang/String;");
        mv.visitInsn(Opcodes.RETURN); mv.visitMaxs(2, 2); mv.visitEnd();
        mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "getHullVariantId", "()Ljava/lang/String;", null, null);
        mv.visitCode();
        mv.visitFieldInsn(Opcodes.GETSTATIC, owner, "idCalls", "Ljava/util/concurrent/atomic/AtomicInteger;");
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/util/concurrent/atomic/AtomicInteger", "incrementAndGet", "()I", false);
        mv.visitInsn(Opcodes.POP);
        mv.visitVarInsn(Opcodes.ALOAD, 0); mv.visitFieldInsn(Opcodes.GETFIELD, owner, "hullVariantId", "Ljava/lang/String;");
        mv.visitInsn(Opcodes.ARETURN); mv.visitMaxs(1, 1); mv.visitEnd();
        cw.visitEnd(); return cw.toByteArray();
    }

    private static byte[] buildSyntheticShip(String ship, String spec, String specDesc, String size, String sizeDesc) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, ship, null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PUBLIC, "spec", specDesc, null, null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(" + specDesc + ")V", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0); mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        mv.visitVarInsn(Opcodes.ALOAD, 0); mv.visitVarInsn(Opcodes.ALOAD, 1); mv.visitFieldInsn(Opcodes.PUTFIELD, ship, "spec", specDesc);
        mv.visitInsn(Opcodes.RETURN); mv.visitMaxs(2, 2); mv.visitEnd();
        mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "isShuttlePod", "()Z", null, null);
        Label lFalse = new Label();
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0); mv.visitFieldInsn(Opcodes.GETFIELD, ship, "spec", specDesc);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, spec, "getHullSize", "()" + sizeDesc, false);
        mv.visitFieldInsn(Opcodes.GETSTATIC, size, "FRIGATE", sizeDesc);
        mv.visitJumpInsn(Opcodes.IF_ACMPNE, lFalse);
        mv.visitVarInsn(Opcodes.ALOAD, 0); mv.visitFieldInsn(Opcodes.GETFIELD, ship, "spec", specDesc);
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, spec, "getHullVariantId", "()Ljava/lang/String;", false);
        mv.visitLdcInsn("shuttlepod_xfer");
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/lang/String", "equals", "(Ljava/lang/Object;)Z", false);
        mv.visitJumpInsn(Opcodes.IFEQ, lFalse);
        mv.visitInsn(Opcodes.ICONST_1); mv.visitInsn(Opcodes.IRETURN);
        mv.visitLabel(lFalse); mv.visitInsn(Opcodes.ICONST_0); mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(2, 1); mv.visitEnd();
        mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "setVariantForHullmodCheckOnly", "(" + specDesc + ")V", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0); mv.visitVarInsn(Opcodes.ALOAD, 1); mv.visitFieldInsn(Opcodes.PUTFIELD, ship, "spec", specDesc);
        mv.visitInsn(Opcodes.RETURN); mv.visitMaxs(2, 2); mv.visitEnd();
        mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "splitShip", "(L" + ship + ";" + specDesc + specDesc + ")V", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0); mv.visitVarInsn(Opcodes.ALOAD, 2); mv.visitFieldInsn(Opcodes.PUTFIELD, ship, "spec", specDesc);
        mv.visitVarInsn(Opcodes.ALOAD, 1); mv.visitVarInsn(Opcodes.ALOAD, 3); mv.visitFieldInsn(Opcodes.PUTFIELD, ship, "spec", specDesc);
        mv.visitInsn(Opcodes.RETURN); mv.visitMaxs(2, 4); mv.visitEnd();
        cw.visitEnd(); return cw.toByteArray();
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError("ShipShuttlePodFastCacheTests failed: " + why);
    }
}
