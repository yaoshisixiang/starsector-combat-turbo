package io.combatturbo.agent;

import java.io.*;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import org.lwjgl.util.vector.Vector2f;
import org.objectweb.asm.*;

/**
 * Real-JAR differential equivalence, stacking, idempotency, strict-CFLH, and W060AUDIT tests
 * for GeomScalarFastpathPatch (Phase W5 P0-2) on both RC8 and RC10.
 */
public final class GeomScalarFastpathTests {
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    private static byte[] readResource(ClassLoader cl, String internalName) throws IOException {
        try (InputStream in = cl.getResourceAsStream(internalName + ".class")) {
            if (in == null) throw new AssertionError("missing resource " + internalName);
            return in.readAllBytes();
        }
    }

    private static final class IsolatedClassLoader extends ClassLoader {
        private final Map<String, byte[]> overrides;
        IsolatedClassLoader(ClassLoader parent, Map<String, byte[]> overrides) {
            super(parent);
            this.overrides = overrides;
        }
        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            byte[] b = overrides.get(name);
            if (b != null) {
                Class<?> c = findLoadedClass(name);
                if (c == null) c = defineClass(name, b, 0, b.length);
                if (resolve) resolveClass(c);
                return c;
            }
            return super.loadClass(name, resolve);
        }
    }

    private static void assertFloatEq(float stock, float patched, String ctx) {
        if (Float.isNaN(stock)) {
            check(Float.isNaN(patched), ctx + ": expected NaN, got " + patched);
            return;
        }
        if (Float.isInfinite(stock)) {
            check(stock == patched, ctx + ": expected " + stock + ", got " + patched);
            return;
        }
        float diff = Math.abs(stock - patched);
        float tol = Math.max(1e-3f, Math.abs(stock) * 1e-4f);
        check(diff <= tol, ctx + ": stock=" + stock + " patched=" + patched + " diff=" + diff);
    }

    private static void assertVecEq(Vector2f stock, Vector2f patched, String ctx) {
        if (stock == null) {
            if (patched != null) throw new AssertionError(ctx + ": expected null, got (" + patched.x + "," + patched.y + ")");
            return;
        }
        if (patched == null) throw new AssertionError(ctx + ": expected (" + stock.x + "," + stock.y + "), got null");
        assertFloatEq(stock.x, patched.x, ctx + ".x");
        assertFloatEq(stock.y, patched.y, ctx + ".y");
    }

    private static boolean invokesNpe(Method m, Object... args) {
        try {
            m.invoke(null, args);
            return false;
        } catch (InvocationTargetException e) {
            return e.getCause() instanceof NullPointerException;
        } catch (Exception e) {
            throw new AssertionError("unexpected reflection error", e);
        }
    }

    public static float distSq(Vector2f a, Vector2f b) {
        float dx = a.x - b.x, dy = a.y - b.y;
        return dx * dx + dy * dy;
    }

    private static byte[] extractSingleMethodClass(byte[] ownerClassBytes, String methodName, String methodDesc, String outInternalName) {
        org.objectweb.asm.tree.ClassNode src = new org.objectweb.asm.tree.ClassNode();
        new ClassReader(ownerClassBytes).accept(src, 0);
        org.objectweb.asm.tree.MethodNode target = null;
        for (org.objectweb.asm.tree.MethodNode m : src.methods) {
            if (methodName.equals(m.name) && methodDesc.equals(m.desc)) { target = m; break; }
        }
        check(target != null, "missing method " + methodName + methodDesc + " in " + src.name);
        org.objectweb.asm.tree.ClassNode out = new org.objectweb.asm.tree.ClassNode();
        out.version = Opcodes.V17;
        out.access = Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL;
        out.name = outInternalName;
        out.superName = "java/lang/Object";
        org.objectweb.asm.tree.MethodNode copy = new org.objectweb.asm.tree.MethodNode(
            Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "eval", target.desc, null, null);
        target.accept(copy);
        // Under -Xverify:all, stock Utils has dotted obfuscated fields; redirect its exact distSq call to our identical helper.
        for (org.objectweb.asm.tree.AbstractInsnNode insn : copy.instructions) {
            if (insn instanceof org.objectweb.asm.tree.MethodInsnNode mi
                && "com/fs/starfarer/prototype/Utils".equals(mi.owner)
                && "(Lorg/lwjgl/util/vector/Vector2f;Lorg/lwjgl/util/vector/Vector2f;)F".equals(mi.desc)) {
                mi.owner = "io/combatturbo/agent/GeomScalarFastpathTests";
                mi.name = "distSq";
            }
        }
        out.methods.add(copy);
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        out.accept(cw);
        return cw.toByteArray();
    }

    private static Object makeBounds(ClassLoader cl, String boundsClsName, List<float[]> segCoords, boolean linkedList) throws Exception {
        Field uf = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        uf.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) uf.get(null);
        Class<?> boundsCls = cl.loadClass(boundsClsName);
        Class<?> segCls = cl.loadClass(boundsClsName + "$o");
        Object bounds = unsafe.allocateInstance(boundsCls);
        List<Object> list = linkedList ? new LinkedList<>() : new ArrayList<>();
        Field p1f = segCls.getDeclaredField("p1");
        Field p2f = segCls.getDeclaredField("p2");
        p1f.setAccessible(true);
        p2f.setAccessible(true);
        for (float[] c : segCoords) {
            Object seg = unsafe.allocateInstance(segCls);
            p1f.set(seg, new Vector2f(c[0], c[1]));
            p2f.set(seg, new Vector2f(c[2], c[3]));
            list.add(seg);
        }
        Field f = boundsCls.getDeclaredField("segments");
        f.setAccessible(true);
        f.set(bounds, list);
        return bounds;
    }

    public static void main(String[] args) throws Exception {
        ClassLoader sys = ClassLoader.getSystemClassLoader();
        VersionProfile profile = VersionProfile.detect(sys);
        check(profile != VersionProfile.UNKNOWN, "unknown game profile");
        Path propsPath = Path.of(args[1]);
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(propsPath)) { props.load(in); }

        // 1. Registration + default-on + W060AUDIT constant-pool scan
        List<CombatPatch> all = AgentMain.patches(true);
        CombatPatch geom = all.stream().filter(p -> GeomScalarFastpathPatch.ID.equals(p.id())).findFirst()
            .orElseThrow(() -> new AssertionError("geom-scalar-fastpath not registered"));
        check(geom.defaultEnabled(), "geom-scalar-fastpath must default true");
        check("true".equals(props.getProperty("patch.geom-scalar-fastpath")), "config must set patch.geom-scalar-fastpath=true");
        check(new Config(props).enabled(geom), "default config must enable geom-scalar-fastpath");

        byte[] patchClassBytes = readResource(sys, "io/combatturbo/agent/GeomScalarFastpathPatch");
        ClassReader cr = new ClassReader(patchClassBytes);
        char[] cbuf = new char[cr.getMaxStringLength()];
        for (int i = 1; i < cr.getItemCount(); i++) {
            int pos = cr.getItem(i);
            if (pos > 0 && cr.readByte(pos - 1) == 7) {
                String cn = cr.readUTF8(pos, cbuf);
                check(!cn.startsWith("com/fs/") && !cn.startsWith("org/lwjgl/") && !cn.startsWith("org/dark/") && !cn.startsWith("fixture/"),
                    "W060AUDIT forbidden class ref in GeomScalarFastpathPatch: " + cn);
            }
        }

        // 2. Transform real stock com/fs/util/oOOO and OO0O/N stacked with all 47 default-on patches
        String oName = GeomScalarFastpathPatch.O_UTIL;
        String aiName = profile.isRc10() ? GeomScalarFastpathPatch.OO0O_RC10 : GeomScalarFastpathPatch.OO0O_RC8;
        String boundsName = profile.isRc10() ? GeomScalarFastpathPatch.BOUNDS_RC10 : GeomScalarFastpathPatch.BOUNDS_RC8;
        byte[] stockO = readResource(sys, oName);
        byte[] stockAi = readResource(sys, aiName);

        Properties enabledProps = new Properties();
        enabledProps.putAll(props);
        enabledProps.setProperty("patch.geom-scalar-fastpath", "true");
        TurboRuntime.configure(null, "OFF", false);
        PatchEngine engine = new PatchEngine(new Config(enabledProps), all, false);

        byte[] patchedO = engine.transform(sys, oName, null, null, stockO);
        check(patchedO != null, "oOOO transform returned null");
        check(engine.transform(sys, oName, null, null, patchedO) == null, "oOOO transform not idempotent");

        byte[] patchedAi = engine.transform(sys, aiName, null, null, stockAi);
        check(patchedAi != null, aiName + " transform returned null");
        check(engine.transform(sys, aiName, null, null, patchedAi) == null, aiName + " transform not idempotent");

        // 2b. Strict CFLH (Java 24) check: oOOO has zero dotted names and MUST still transform cleanly!
        PatchEngine strictEngine = new PatchEngine(new Config(enabledProps), all, true);
        byte[] strictO = strictEngine.transform(sys, oName, null, null, stockO);
        check(strictO != null, "oOOO must still transform under strict CFLH (Java 24)");

        // 3. Differential equivalence on oOOO (dist + inter)
        String oDot = oName.replace('/', '.');
        IsolatedClassLoader stockOLoader = new IsolatedClassLoader(sys, Map.of(oDot, stockO));
        IsolatedClassLoader patchedOLoader = new IsolatedClassLoader(sys, Map.of(oDot, patchedO));
        Class<?> stockOCls = stockOLoader.loadClass(oDot);
        Class<?> patchedOCls = patchedOLoader.loadClass(oDot);
        String distMethodName = profile.isRc10() ? "super" : "o00000";
        String interMethodName = profile.isRc10() ? "super" : "o00000";
        Method stockDist = stockOCls.getMethod(distMethodName, Vector2f.class, Vector2f.class, Vector2f.class);
        Method patchedDist = patchedOCls.getMethod(distMethodName, Vector2f.class, Vector2f.class, Vector2f.class);
        Method stockInter = stockOCls.getMethod(interMethodName, Vector2f.class, Vector2f.class, Vector2f.class, Vector2f.class);
        Method patchedInter = patchedOCls.getMethod(interMethodName, Vector2f.class, Vector2f.class, Vector2f.class, Vector2f.class);

        // NPE equivalence
        check(invokesNpe(stockDist, null, new Vector2f(), new Vector2f()) == invokesNpe(patchedDist, null, new Vector2f(), new Vector2f()), "dist NPE a");
        check(invokesNpe(stockDist, new Vector2f(), null, new Vector2f()) == invokesNpe(patchedDist, new Vector2f(), null, new Vector2f()), "dist NPE b");
        check(invokesNpe(stockDist, new Vector2f(), new Vector2f(), null) == invokesNpe(patchedDist, new Vector2f(), new Vector2f(), null), "dist NPE p");
        check(invokesNpe(stockInter, null, new Vector2f(), new Vector2f(), new Vector2f()) == invokesNpe(patchedInter, null, new Vector2f(), new Vector2f(), new Vector2f()), "inter NPE a");
        check(invokesNpe(stockInter, new Vector2f(), new Vector2f(), new Vector2f(), null) == invokesNpe(patchedInter, new Vector2f(), new Vector2f(), new Vector2f(), null), "inter NPE d");

        // Adversarial edge cases for dist
        Vector2f[][] distEdges = {
            { new Vector2f(0, 0), new Vector2f(0, 0), new Vector2f(1, 2) },
            { new Vector2f(0, 0), new Vector2f(10, 0), new Vector2f(5, 0) },
            { new Vector2f(0, 0), new Vector2f(10, 0), new Vector2f(5, 7.5f) },
            { new Vector2f(-1000, -500), new Vector2f(1000, 500), new Vector2f(0, 100) },
            { new Vector2f(Float.NaN, 0), new Vector2f(1, 1), new Vector2f(2, 2) },
            { new Vector2f(0, 0), new Vector2f(Float.POSITIVE_INFINITY, 0), new Vector2f(1, 1) }
        };
        for (int i = 0; i < distEdges.length; i++) {
            float s = (Float) stockDist.invoke(null, distEdges[i][0], distEdges[i][1], distEdges[i][2]);
            float p = (Float) patchedDist.invoke(null, distEdges[i][0], distEdges[i][1], distEdges[i][2]);
            assertFloatEq(s, p, "distEdge[" + i + "]");
        }

        // Adversarial edge cases for inter (crossing, parallel, collinear overlap c/d, collinear disjoint, endpoint, NaN/Inf)
        Vector2f[][] interEdges = {
            { new Vector2f(0, 0), new Vector2f(10, 10), new Vector2f(0, 10), new Vector2f(10, 0) },
            { new Vector2f(0, 0), new Vector2f(10, 0), new Vector2f(0, 5), new Vector2f(10, 5) },
            { new Vector2f(0, 0), new Vector2f(10, 0), new Vector2f(3, 0), new Vector2f(12, 0) },
            { new Vector2f(0, 0), new Vector2f(10, 0), new Vector2f(-5, 0), new Vector2f(4, 0) },
            { new Vector2f(0, 0), new Vector2f(10, 0), new Vector2f(12, 0), new Vector2f(20, 0) },
            { new Vector2f(10, 10), new Vector2f(0, 0), new Vector2f(5, 5), new Vector2f(2, 2) },
            { new Vector2f(0, 0), new Vector2f(10, 0), new Vector2f(10, 0), new Vector2f(10, 10) },
            { new Vector2f(0, 0), new Vector2f(0, 0), new Vector2f(0, 0), new Vector2f(5, 5) },
            { new Vector2f(Float.NaN, 0), new Vector2f(10, 0), new Vector2f(5, -5), new Vector2f(5, 5) },
            { new Vector2f(0, 0), new Vector2f(Float.POSITIVE_INFINITY, 0), new Vector2f(1, -1), new Vector2f(1, 1) }
        };
        for (int i = 0; i < interEdges.length; i++) {
            Vector2f s = (Vector2f) stockInter.invoke(null, interEdges[i][0], interEdges[i][1], interEdges[i][2], interEdges[i][3]);
            Vector2f p = (Vector2f) patchedInter.invoke(null, interEdges[i][0], interEdges[i][1], interEdges[i][2], interEdges[i][3]);
            assertVecEq(s, p, "interEdge[" + i + "]");
        }

        // 5,000 randomized dist + 5,000 randomized inter differential checks
        Random rng = new Random(0xC0B475L);
        int interHits = 0;
        for (int i = 0; i < 5000; i++) {
            Vector2f a = new Vector2f((rng.nextFloat() - 0.5f) * 2000f, (rng.nextFloat() - 0.5f) * 2000f);
            Vector2f b = new Vector2f((rng.nextFloat() - 0.5f) * 2000f, (rng.nextFloat() - 0.5f) * 2000f);
            Vector2f c = new Vector2f((rng.nextFloat() - 0.5f) * 2000f, (rng.nextFloat() - 0.5f) * 2000f);
            Vector2f d = new Vector2f((rng.nextFloat() - 0.5f) * 2000f, (rng.nextFloat() - 0.5f) * 2000f);
            float sd = (Float) stockDist.invoke(null, a, b, c);
            float pd = (Float) patchedDist.invoke(null, a, b, c);
            assertFloatEq(sd, pd, "randDist[" + i + "]");

            Vector2f si = (Vector2f) stockInter.invoke(null, a, b, c, d);
            Vector2f pi = (Vector2f) patchedInter.invoke(null, a, b, c, d);
            if (si != null) interHits++;
            assertVecEq(si, pi, "randInter[" + i + "]");
        }
        check(interHits > 500, "expected substantial random intersection hits, got " + interHits);

        // 4. Differential equivalence on OO0O.super / N.o00000 (Vec,Vec,Bounds)Vec
        // Isolate ONLY the GeomScalarFastpathPatch transform on OO0O/N + oOOO for pure differential testing
        PatchEngine soloGeom = new PatchEngine(new Config(enabledProps), List.of(new GeomScalarFastpathPatch()), false);
        byte[] soloPatchedAi = soloGeom.transform(sys, aiName, null, null, stockAi);
        check(soloPatchedAi != null, "soloGeom transform of " + aiName + " failed");

        String boundsDot = boundsName.replace('/', '.');
        String polyMethodName = profile.isRc10() ? "o00000" : "super";
        String polyDesc = profile.isRc10() ? GeomScalarFastpathPatch.POLY_DESC_RC10 : GeomScalarFastpathPatch.POLY_DESC_RC8;
        String hStockName = "io/combatturbo/agent/GeomPolyHarnessStock";
        String hPatchName = "io/combatturbo/agent/GeomPolyHarnessPatched";
        byte[] stockHarness = extractSingleMethodClass(stockAi, polyMethodName, polyDesc, hStockName);
        byte[] patchedHarness = extractSingleMethodClass(soloPatchedAi, polyMethodName, polyDesc, hPatchName);

        IsolatedClassLoader stockAiLoader = new IsolatedClassLoader(sys, Map.of(hStockName.replace('/', '.'), stockHarness, oDot, stockO));
        IsolatedClassLoader patchedAiLoader = new IsolatedClassLoader(sys, Map.of(hPatchName.replace('/', '.'), patchedHarness, oDot, patchedO));
        Class<?> stockAiCls = stockAiLoader.loadClass(hStockName.replace('/', '.'));
        Class<?> patchedAiCls = patchedAiLoader.loadClass(hPatchName.replace('/', '.'));
        Class<?> boundsCls = sys.loadClass(boundsDot);
        Method stockPoly = stockAiCls.getMethod("eval", Vector2f.class, Vector2f.class, boundsCls);
        Method patchedPoly = patchedAiCls.getMethod("eval", Vector2f.class, Vector2f.class, boundsCls);

        // Empty bounds (must return null without dereferencing a/b)
        Object emptyBounds = makeBounds(sys, boundsDot, List.of(), false);
        check(stockPoly.invoke(null, null, null, emptyBounds) == null, "stock empty bounds");
        check(patchedPoly.invoke(null, null, null, emptyBounds) == null, "patched empty bounds");

        // 24-segment polygon (ArrayList RandomAccess + LinkedList non-RandomAccess) + collinear edge test
        List<float[]> polyCoords = new ArrayList<>();
        int sides = 24;
        for (int k = 0; k < sides; k++) {
            double ang1 = (2 * Math.PI * k) / sides;
            double ang2 = (2 * Math.PI * (k + 1)) / sides;
            float r1 = (k % 3 == 0) ? 260f : 180f; // concave star-like hull!
            float r2 = ((k + 1) % 3 == 0) ? 260f : 180f;
            polyCoords.add(new float[]{
                (float) (Math.cos(ang1) * r1), (float) (Math.sin(ang1) * r1),
                (float) (Math.cos(ang2) * r2), (float) (Math.sin(ang2) * r2)
            });
        }
        Object raBounds = makeBounds(sys, boundsDot, polyCoords, false);
        Object llBounds = makeBounds(sys, boundsDot, polyCoords, true);

        int polyHits = 0;
        for (int i = 0; i < 1000; i++) {
            Vector2f a = new Vector2f((rng.nextFloat() - 0.5f) * 900f, (rng.nextFloat() - 0.5f) * 900f);
            Vector2f b = new Vector2f((rng.nextFloat() - 0.5f) * 900f, (rng.nextFloat() - 0.5f) * 900f);
            Object bObj = (i % 5 == 0) ? llBounds : raBounds;
            Vector2f sp = (Vector2f) stockPoly.invoke(null, a, b, bObj);
            Vector2f pp = (Vector2f) patchedPoly.invoke(null, a, b, bObj);
            if (sp != null) polyHits++;
            assertVecEq(sp, pp, "polyRay[" + i + "]");
        }
        check(polyHits > 300, "expected substantial polygon ray hits, got " + polyHits);

        // Collinear polygon edge hit
        Object collinearBounds = makeBounds(sys, boundsDot, List.of(new float[]{ 0f, 0f, 100f, 0f }, new float[]{ 100f, 0f, 100f, 100f }), false);
        Vector2f sCol = (Vector2f) stockPoly.invoke(null, new Vector2f(-50f, 0f), new Vector2f(150f, 0f), collinearBounds);
        Vector2f pCol = (Vector2f) patchedPoly.invoke(null, new Vector2f(-50f, 0f), new Vector2f(150f, 0f), collinearBounds);
        assertVecEq(sCol, pCol, "collinearPoly");

        System.out.printf("PASS GeomScalarFastpathTests %s: W060AUDIT clean, strict-CFLH oOOO OK, stacked idempotent, 5000 dist + 5000 inter (%d hits) + 1000 polyRay (%d hits, ArrayList+LinkedList+collinear) differential PASS%n",
            profile, interHits, polyHits);
    }
}
