package io.combatturbo.agent;

import io.combatturbo.agent.render.Breakout4Render;
import io.combatturbo.agent.render.ContrailCullPatch;
import io.combatturbo.agent.render.ContrailCullRuntime;
import io.combatturbo.agent.render.ShaderLibCachePatch;
import io.combatturbo.agent.render.ShaderLibCacheRuntime;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.util.CheckClassAdapter;

import java . io . IOException;
import java . io . InputStream;
import java . io . PrintWriter;
import java . io . StringWriter;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Breakout #4 adversarial unit & real-jar regression tests.
 *
 * Usage:
 *   java -Xverify:all ... io.combatturbo.agent.Breakout4RenderTests <starsector-core-dir> [combat_turbo.properties]
 */
public final class Breakout4RenderTests {

    private static final String[] FORBIDDEN_CP_PREFIXES = {
            "com/fs/",
            "org/lwjgl/",
            "org/dark/",
            "org/objectweb/asm/",
            "fixture/"
    };

    private static int passed;

    private Breakout4RenderTests() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            throw new IllegalArgumentException(
                    "Usage: Breakout4RenderTests <starsector-core-dir> [combat_turbo.properties]");
        }
        Path coreDir = Path.of(args[0]);
        Path propsPath = args.length >= 2 ? Path.of(args[1]) : null;

        testRegistrationAndDefaultOff(propsPath);
        testW060AuditConstantPools();

        testContrailAdversarialCases();
        testContrailRealJarTransformAndVerify(coreDir);

        testShaderLibWeaponFrameSwitching();
        testShaderLibNegativeCacheAndInvalidation();
        testTextureDataUnloadedAndReloadSafety();
        testLightPassVisibleShipReuseAndInvalidation();
        testShaderLibSyntheticBytecodeEndToEnd();
        testShaderLibTamperedSignatureFailClosed();
        testInvalidateAllDoesNotBreakIterationAndPreservesReuse();
        testMapSpriteToMNSWithAutoGenDoesNotInvalidateCache();

        System.out.println("Breakout4RenderTests OK (" + passed + " checks)");
    }

    // -------------------------------------------------------------------------
    // (a) Registration chain, default-off gate & W060AUDIT constant-pool scan
    // -------------------------------------------------------------------------

    private static void testRegistrationAndDefaultOff(Path propsPath) throws Exception {
        List<CombatPatch> b4 = Breakout4Render.patches();
        check(b4 != null && b4.size() == 2, "Breakout4Render.patches() must return exactly 2 patches");

        boolean hasContrail = false;
        boolean hasShaderLib = false;
        for (CombatPatch p : b4) {
            if (ContrailCullPatch.ID.equals(p.id())) {
                hasContrail = true;
                check(!p.defaultEnabled(), "ContrailCullPatch must default to disabled");
            } else if (ShaderLibCachePatch.ID.equals(p.id())) {
                hasShaderLib = true;
                check(!p.defaultEnabled(), "ShaderLibCachePatch must default to disabled");
            }
        }
        check(hasContrail, "Missing patch id: " + ContrailCullPatch.ID);
        check(hasShaderLib, "Missing patch id: " + ShaderLibCachePatch.ID);

        if (propsPath != null && Files.exists(propsPath)) {
            Properties props = new Properties();
            try (InputStream in = Files.newInputStream(propsPath)) {
                props.load(in);
            }
            check("false".equals(props.getProperty("patch.render-contrail-cull")),
                    "combat_turbo.properties must set patch.render-contrail-cull=false");
            check("false".equals(props.getProperty("patch.render-shaderlib-cache")),
                    "combat_turbo.properties must set patch.render-shaderlib-cache=false");
        }

        // Verify default-off PatchEngine returns null (zero bytecode rewrite)
        Properties defaultOff = new Properties();
        defaultOff.setProperty("patch.render-contrail-cull", "false");
        defaultOff.setProperty("patch.render-shaderlib-cache", "false");
        Object engine = createPatchEngine(defaultOff, b4);
        byte[] dummyShaderLib = buildSyntheticShaderLib(false);
        byte[] out = invokeTransform(engine, "org/dark/shaders/util/ShaderLib", dummyShaderLib);
        check(out == null, "Default-off PatchEngine must return null for ShaderLib");

        Breakout4Render.onCombatEnd();
    }

    private static void testW060AuditConstantPools() throws IOException {
        Class<?>[] runtimeClasses = {
                Breakout4Render.class,
                ContrailCullRuntime.class,
                ShaderLibCacheRuntime.class
        };
        for (Class<?> cls : runtimeClasses) {
            byte[] bytes = readClassBytes(cls);
            checkConstantPoolClean(cls.getName(), bytes);
        }
    }

    private static void checkConstantPoolClean(String className, byte[] bytecode) {
        ClassReader cr = new ClassReader(bytecode);
        int itemCount = cr.getItemCount();
        char[] buf = new char[cr.getMaxStringLength()];
        for (int i = 1; i < itemCount; i++) {
            int offset = cr.getItem(i);
            if (offset == 0) {
                continue;
            }
            int tag = bytecode[offset - 1] & 0xFF;
            // CONSTANT_Class = 7
            if (tag == 7) {
                String ref = cr.readUTF8(offset, buf);
                for (String prefix : FORBIDDEN_CP_PREFIXES) {
                    check(!ref.startsWith(prefix),
                            "W060AUDIT violation in " + className + ": forbidden CONSTANT_Class " + ref);
                }
            }
        }
    }

    // -------------------------------------------------------------------------
    // (b) ContrailEngine adversarial negative cases & real jar transform
    // -------------------------------------------------------------------------

    private static void testContrailAdversarialCases() {
        final String spec = "points|tailAnchor|pos|normal|width";
        ContrailCullRuntime.resetForTests();

        FakeViewport vp = new FakeViewport(0f, 0f, 100f, 100f, false, null);
        ContrailCullRuntime.setViewportSupplierForTests(() -> vp);

        try {
            // 1. Partially visible trail crossing left boundary -> must render
            FakeTrail crossing = new FakeTrail(
                    Arrays.asList(new FakePoint(-50f, 50f, 0f, 1f, 4f), new FakePoint(20f, 50f, 0f, 1f, 4f)),
                    null);
            check(ContrailCullRuntime.shouldRenderTrail(new Object(), crossing, spec),
                    "Partially visible crossing trail must render");

            // 2. Particle center outside viewport (llx - 8), half-width (20/2 = 10) overlaps -> must render
            FakeTrail wideEdge = new FakeTrail(
                    Arrays.asList(new FakePoint(-8f, 50f, 0f, 1f, 20f), new FakePoint(-8f, 60f, 0f, 1f, 20f)),
                    null);
            check(ContrailCullRuntime.shouldRenderTrail(new Object(), wideEdge, spec),
                    "Center outside viewport but half-width overlapping boundary must render");

            // 3. Particles all outside viewport, tailAnchor overlaps boundary -> must render
            FakeTrail tailOverlap = new FakeTrail(
                    Arrays.asList(new FakePoint(-60f, 50f, 0f, 1f, 2f), new FakePoint(-40f, 50f, 0f, 1f, 2f)),
                    new FakeVec2(5f, 50f));
            check(ContrailCullRuntime.shouldRenderTrail(new Object(), tailOverlap, spec),
                    "Particles outside viewport but tailAnchor overlapping must render");

            // 4. Completely offscreen trail -> must cull and increment culledTrails
            long culledBefore = ContrailCullRuntime.culledTrails();
            FakeTrail offscreen = new FakeTrail(
                    Arrays.asList(new FakePoint(-120f, -120f, 0f, 1f, 4f), new FakePoint(-100f, -100f, 0f, 1f, 4f)),
                    new FakeVec2(-90f, -90f));
            check(!ContrailCullRuntime.shouldRenderTrail(new Object(), offscreen, spec),
                    "Completely offscreen trail must be culled");
            check(ContrailCullRuntime.culledTrails() == culledBefore + 1,
                    "culledTrails must increment when trail is culled");

            // 5. Inset sub-viewport hit -> must render
            FakeViewport insetVp = new FakeViewport(500f, 500f, 50f, 50f, false, null);
            FakeViewport mainWithInset = new FakeViewport(0f, 0f, 100f, 100f, false, insetVp);
            ContrailCullRuntime.setViewportSupplierForTests(() -> mainWithInset);
            FakeTrail inInset = new FakeTrail(
                    Arrays.asList(new FakePoint(510f, 510f, 0f, 1f, 4f), new FakePoint(520f, 520f, 0f, 1f, 4f)),
                    null);
            check(ContrailCullRuntime.shouldRenderTrail(new Object(), inInset, spec),
                    "Trail inside inset sub-viewport must render");

            // 6. everythingNearViewport == true -> must render
            FakeViewport nearAll = new FakeViewport(0f, 0f, 100f, 100f, true, null);
            ContrailCullRuntime.setViewportSupplierForTests(() -> nearAll);
            check(ContrailCullRuntime.shouldRenderTrail(new Object(), offscreen, spec),
                    "everythingNearViewport=true must force render");

            // 7. NaN / Infinity coordinates or widths -> fail-closed render & fallbackTrails++
            ContrailCullRuntime.setViewportSupplierForTests(() -> vp);
            long fallbackBefore = ContrailCullRuntime.fallbackTrails();
            FakeTrail nanPos = new FakeTrail(
                    Arrays.asList(new FakePoint(Float.NaN, 50f, 0f, 1f, 4f), new FakePoint(-200f, 50f, 0f, 1f, 4f)),
                    null);
            check(ContrailCullRuntime.shouldRenderTrail(new Object(), nanPos, spec),
                    "NaN coordinate must fail-closed to render");
            FakeTrail infWidth = new FakeTrail(
                    Arrays.asList(new FakePoint(-200f, 50f, 0f, 1f, Float.POSITIVE_INFINITY),
                            new FakePoint(-210f, 50f, 0f, 1f, 4f)),
                    null);
            check(ContrailCullRuntime.shouldRenderTrail(new Object(), infWidth, spec),
                    "Infinite width must fail-closed to render");
            // Unknown field name / null trail -> fail-closed
            check(ContrailCullRuntime.shouldRenderTrail(new Object(), offscreen, "bad|tailAnchor|pos|normal|width"),
                    "Unknown field spec must fail-closed to render");
            check(ContrailCullRuntime.shouldRenderTrail(new Object(), null, spec),
                    "Null trail must fail-closed to render");
            check(ContrailCullRuntime.fallbackTrails() >= fallbackBefore + 2,
                    "fallbackTrails must increment on invalid/fail-closed inputs");

            // 8. Zero mutation on points list and particle fields
            FakePoint p0 = new FakePoint(-500f, -500f, 0.3f, 0.9f, 6f);
            FakePoint p1 = new FakePoint(-510f, -505f, 0.3f, 0.9f, 5f);
            List<FakePoint> list = new ArrayList<>(Arrays.asList(p0, p1));
            FakeVec2 tail = new FakeVec2(-520f, -510f);
            FakeTrail immut = new FakeTrail(list, tail);
            ContrailCullRuntime.shouldRenderTrail(new Object(), immut, spec);
            check(list.size() == 2 && list.get(0) == p0 && list.get(1) == p1,
                    "Trail points list must remain untouched");
            check(p0.pos.x == -500f && p0.pos.y == -500f && p0.normal.x == 0.3f
                            && p0.normal.y == 0.9f && p0.width == 6f && tail.x == -520f && tail.y == -510f,
                    "Particle and tailAnchor fields must remain untouched");

            // Counters sanity
            check(ContrailCullRuntime.testedTrails() > 0 && ContrailCullRuntime.renderedTrails() > 0,
                    "testedTrails and renderedTrails must be populated");

            // 9. onCombatEnd cleanup
            ContrailCullRuntime.onCombatEnd();
        } finally {
            ContrailCullRuntime.resetForTests();
        }
    }

    private static void testContrailRealJarTransformAndVerify(Path coreDir) throws Exception {
        Path jarPath = coreDir.resolve("starfarer_obf.jar");
        check(Files.exists(jarPath), "Missing starfarer_obf.jar at " + jarPath);

        byte[] origBytes = readJarEntry(jarPath, "com/fs/starfarer/combat/entities/ContrailEngine.class");
        check(origBytes != null && origBytes.length > 0,
                "ContrailEngine.class not found in starfarer_obf.jar");

        Properties props = new Properties();
        props.setProperty("patch.render-contrail-cull", "true");
        props.setProperty("patch.render-shaderlib-cache", "false");

        Object engine = createPatchEngine(props, Breakout4Render.patches());
        byte[] transformed = invokeTransform(engine, "com/fs/starfarer/combat/entities/ContrailEngine", origBytes);
        check(transformed != null, "ContrailCullPatch must transform real ContrailEngine.class when enabled (inspect=" + new ContrailCullPatch().inspect(BytecodeChecks.read(origBytes)).reason() + ")");

        // Idempotency check: second transform must return null
        byte[] second = invokeTransform(engine, "com/fs/starfarer/combat/entities/ContrailEngine", transformed);
        check(second == null, "Second transform on already-patched ContrailEngine must be idempotent (null)");

        // Bytecode structural verification via ASM CheckClassAdapter
        verifyBytecode(transformed, "ContrailEngine (patched)");

        // Compatibility with NextGenProbePatch stacked after Breakout4Render
        String prevProbe = System.setProperty("combatturbo.probe.nextgen", "true");
        try {
            List<CombatPatch> stacked = new ArrayList<>(Breakout4Render.patches());
            for (CombatPatch p : AgentMain.patches(false)) {
                if (p.id() != null && p.id().toLowerCase().contains("probe")) {
                    stacked.add(p);
                    props.setProperty("patch." + p.id(), "true");
                }
            }
            check(stacked.size() == 3, "Expected Breakout4(2) + NextGenProbe(1), got " + stacked.size());
            Object stackedEngine = createPatchEngine(props, stacked);
            byte[] stackedOut = invokeTransform(
                    stackedEngine, "com/fs/starfarer/combat/entities/ContrailEngine", origBytes);
            check(stackedOut != null, "Stacked Breakout4 + NextGenProbe transformation must succeed");
            verifyBytecode(stackedOut, "ContrailEngine (stacked with NextGenProbe)");
        } finally {
            if (prevProbe == null) System.clearProperty("combatturbo.probe.nextgen");
            else System.setProperty("combatturbo.probe.nextgen", prevProbe);
        }
    }

    // -------------------------------------------------------------------------
    // (c) ShaderLib / TextureData / LightShader adversarial negative cases
    // -------------------------------------------------------------------------

    private static void testShaderLibWeaponFrameSwitching() {
        ShaderLibCacheRuntime.resetForTests();
        FakeEngine engine = new FakeEngine();
        int[] settingsMask = { 0b1111 };
        ShaderLibCacheRuntime.setEngineSupplierForTests(() -> engine);
        ShaderLibCacheRuntime.setSettingsMaskSupplierForTests(() -> settingsMask[0]);

        try {
            Object weapon = new Object();
            FakeTexType texType = FakeTexType.NORMAL;
            FakeObjType objType = FakeObjType.TURRET;

            FakeTextureEntry f0 = new FakeTextureEntry(true, new Object());
            FakeTextureEntry f1 = new FakeTextureEntry(true, new Object());
            FakeTextureEntry f2 = new FakeTextureEntry(true, new Object());

            ShaderLibCacheRuntime.storeWeaponTexture(f0, weapon, texType, objType, 0);
            ShaderLibCacheRuntime.storeWeaponTexture(f1, weapon, texType, objType, 1);
            ShaderLibCacheRuntime.storeWeaponTexture(f2, weapon, texType, objType, 2);

            check(ShaderLibCacheRuntime.unwrap(
                    ShaderLibCacheRuntime.lookupWeaponTexture(weapon, texType, objType, 0)) == f0,
                    "Frame 0 must hit f0");
            check(ShaderLibCacheRuntime.unwrap(
                    ShaderLibCacheRuntime.lookupWeaponTexture(weapon, texType, objType, 1)) == f1,
                    "Frame 1 must hit f1 (never stale f0)");
            check(ShaderLibCacheRuntime.unwrap(
                    ShaderLibCacheRuntime.lookupWeaponTexture(weapon, texType, objType, 2)) == f2,
                    "Frame 2 must hit f2");
            check(ShaderLibCacheRuntime.unwrap(
                    ShaderLibCacheRuntime.lookupWeaponTexture(weapon, texType, objType, 0)) == f0,
                    "Frame 0 wraparound must still hit f0");
            check(ShaderLibCacheRuntime.isCacheMiss(
                    ShaderLibCacheRuntime.lookupWeaponTexture(weapon, texType, objType, 3)),
                    "Unseen frame 3 must be CACHE_MISS");
            check(ShaderLibCacheRuntime.weaponHits() >= 4 && ShaderLibCacheRuntime.weaponMisses() >= 1,
                    "weaponHits/weaponMisses counters must track lookups");
        } finally {
            ShaderLibCacheRuntime.resetForTests();
        }
    }

    private static void testShaderLibNegativeCacheAndInvalidation() {
        ShaderLibCacheRuntime.resetForTests();
        FakeEngine engine = new FakeEngine();
        int[] settingsMask = { 0b0111 };
        ShaderLibCacheRuntime.setEngineSupplierForTests(() -> engine);
        ShaderLibCacheRuntime.setSettingsMaskSupplierForTests(() -> settingsMask[0]);

        try {
            Object weapon = new Object();
            FakeTexType texType = FakeTexType.NORMAL;
            FakeObjType objType = FakeObjType.HARDPOINT;

            // Negative cache for null entry
            ShaderLibCacheRuntime.storeWeaponTexture(null, weapon, texType, objType, 0);
            Object cachedNull = ShaderLibCacheRuntime.lookupWeaponTexture(weapon, texType, objType, 0);
            check(!ShaderLibCacheRuntime.isCacheMiss(cachedNull)
                            && ShaderLibCacheRuntime.unwrap(cachedNull) == null,
                    "Null entry must be negatively cached");

            // Explicit invalidateAll clears negative cache
            long invBefore = ShaderLibCacheRuntime.invalidations();
            ShaderLibCacheRuntime.invalidateAll();
            check(ShaderLibCacheRuntime.invalidations() > invBefore,
                    "invalidateAll must increment invalidations counter");
            check(ShaderLibCacheRuntime.isCacheMiss(
                    ShaderLibCacheRuntime.lookupWeaponTexture(weapon, texType, objType, 0)),
                    "invalidateAll must evict negative cache");

            // SL_wpnTexOvd direct mutation invalidates slot without overrideWeaponTexture
            FakeTextureEntry base = new FakeTextureEntry(true, new Object());
            FakeTextureEntry ovd = new FakeTextureEntry(true, new Object());
            ShaderLibCacheRuntime.storeWeaponTexture(base, weapon, texType, objType, 0);
            check(ShaderLibCacheRuntime.unwrap(
                    ShaderLibCacheRuntime.lookupWeaponTexture(weapon, texType, objType, 0)) == base,
                    "Base entry must hit before SL_wpnTexOvd mutation");

            Map<Object, String> ovdMap = new HashMap<>();
            ovdMap.put(weapon, "skin_alt_v2");
            engine.customData.put("SL_wpnTexOvd", ovdMap);
            check(ShaderLibCacheRuntime.isCacheMiss(
                    ShaderLibCacheRuntime.lookupWeaponTexture(weapon, texType, objType, 0)),
                    "Direct SL_wpnTexOvd mutation must immediately cause CACHE_MISS");
            ShaderLibCacheRuntime.storeWeaponTexture(ovd, weapon, texType, objType, 0);
            check(ShaderLibCacheRuntime.unwrap(
                    ShaderLibCacheRuntime.lookupWeaponTexture(weapon, texType, objType, 0)) == ovd,
                    "Overridden entry must hit after re-store");

            // settingsMask switch invalidates cache
            settingsMask[0] = 0b0101;
            check(ShaderLibCacheRuntime.isCacheMiss(
                    ShaderLibCacheRuntime.lookupWeaponTexture(weapon, texType, objType, 0)),
                    "settingsMask change must immediately invalidate cache");
        } finally {
            ShaderLibCacheRuntime.resetForTests();
        }
    }

    private static void testTextureDataUnloadedAndReloadSafety() {
        ShaderLibCacheRuntime.resetForTests();
        FakeEngine engine = new FakeEngine();
        int[] settingsMask = { 0b1111 };
        ShaderLibCacheRuntime.setEngineSupplierForTests(() -> engine);
        ShaderLibCacheRuntime.setSettingsMaskSupplierForTests(() -> settingsMask[0]);

        try {
            FakeTexType map = FakeTexType.SURFACE;
            FakeObjType type = FakeObjType.SHIP;

            // 1. loaded=false must NOT pollute cache
            FakeTextureEntry unloaded = new FakeTextureEntry(false, new Object());
            ShaderLibCacheRuntime.storeTextureData(unloaded, "ship_hull", map, type, 0, null, false);
            check(ShaderLibCacheRuntime.isCacheMiss(
                    ShaderLibCacheRuntime.lookupTextureData("ship_hull", map, type, 0, null, false)),
                    "Entry with loaded=false must never be cached");

            // 2. sprite=null must NOT pollute cache
            FakeTextureEntry noSprite = new FakeTextureEntry(true, null);
            ShaderLibCacheRuntime.storeTextureData(noSprite, "ship_hull", map, type, 0, null, false);
            check(ShaderLibCacheRuntime.isCacheMiss(
                    ShaderLibCacheRuntime.lookupTextureData("ship_hull", map, type, 0, null, false)),
                    "Entry with sprite=null must never be cached");

            // 3. unloadedOk=true must bypass cache completely
            FakeTextureEntry valid = new FakeTextureEntry(true, new Object());
            ShaderLibCacheRuntime.storeTextureData(valid, "ship_hull", map, type, 0, null, true);
            check(ShaderLibCacheRuntime.isCacheMiss(
                    ShaderLibCacheRuntime.lookupTextureData("ship_hull", map, type, 0, null, true)),
                    "unloadedOk=true must bypass cache");

            // 4. Valid loaded entry hits, then unloads -> immediate CACHE_MISS, then reloads -> new entry hits
            ShaderLibCacheRuntime.storeTextureData(valid, "ship_hull", map, type, 0, null, false);
            check(ShaderLibCacheRuntime.unwrap(
                    ShaderLibCacheRuntime.lookupTextureData("ship_hull", map, type, 0, null, false)) == valid,
                    "Loaded TextureEntry must hit");

            valid.loaded = false;
            check(ShaderLibCacheRuntime.isCacheMiss(
                    ShaderLibCacheRuntime.lookupTextureData("ship_hull", map, type, 0, null, false)),
                    "Unloaded TextureEntry must immediately miss");

            FakeTextureEntry reloaded = new FakeTextureEntry(true, new Object());
            ShaderLibCacheRuntime.storeTextureData(reloaded, "ship_hull", map, type, 0, null, false);
            check(ShaderLibCacheRuntime.unwrap(
                    ShaderLibCacheRuntime.lookupTextureData("ship_hull", map, type, 0, null, false)) == reloaded,
                    "Reloaded TextureEntry must hit immediately");
            check(ShaderLibCacheRuntime.texDataHits() >= 2 && ShaderLibCacheRuntime.texDataMisses() >= 4,
                    "texDataHits/texDataMisses counters must track lookups");
        } finally {
            ShaderLibCacheRuntime.resetForTests();
        }
    }

    private static void testLightPassVisibleShipReuseAndInvalidation() {
        ShaderLibCacheRuntime.resetForTests();
        FakeEngine engine = new FakeEngine();
        ShaderLibCacheRuntime.setEngineSupplierForTests(() -> engine);
        ShaderLibCacheRuntime.setOnScreenPredicateForTests((s, r) -> ((FakeShip) s).onScreen);

        try {
            FakeViewport vp = new FakeViewport(0f, 0f, 1000f, 800f, false, null);
            FakeShip s1 = new FakeShip(2, true);
            FakeShip s2 = new FakeShip(1, false);
            FakeShip s3 = new FakeShip(3, true);
            List<FakeShip> ships = new ArrayList<>(Arrays.asList(s1, s2, s3));
            Comparator<FakeShip> cmp = Comparator.comparingInt(s -> s.order);

            // Same-frame pass 0 -> pass 1 with identical viewport & ship count -> reuse
            ShaderLibCacheRuntime.beginLightPass(new Object(), vp);
            List<?> vis0 = ShaderLibCacheRuntime.prepareVisibleShips(ships, cmp, vp, 0);
            check(vis0.size() == 2 && vis0.get(0) == s1 && vis0.get(1) == s3,
                    "Pass 0 must sort and filter visible ships only");
            long reuseBefore = ShaderLibCacheRuntime.visibleListReuses();
            List<?> vis1 = ShaderLibCacheRuntime.prepareVisibleShips(ships, cmp, vp, 1);
            check(vis1 == vis0 || vis1.equals(vis0), "Pass 1 must reuse pass 0 visible list");
            check(ShaderLibCacheRuntime.visibleListReuses() == reuseBefore + 1,
                    "visibleListReuses must increment to 1 on same-frame reuse");
            ShaderLibCacheRuntime.endLightPass();

            // Mid-frame viewport pan/zoom change -> pass 1 must reject stale cache
            ShaderLibCacheRuntime.beginLightPass(new Object(), vp);
            ShaderLibCacheRuntime.prepareVisibleShips(ships, cmp, vp, 0);
            vp.llx = 250f; // panned mid-frame
            long reuseMidPan = ShaderLibCacheRuntime.visibleListReuses();
            FakeShip s4 = new FakeShip(0, true);
            ships.add(s4);
            List<?> visAfterPan = ShaderLibCacheRuntime.prepareVisibleShips(ships, cmp, vp, 1);
            check(ShaderLibCacheRuntime.visibleListReuses() == reuseMidPan,
                    "Viewport pan or ship count change must reject stale pass 0 list");
            check(visAfterPan.contains(s4), "Recomputed pass 1 list must include newly added ship");
            ShaderLibCacheRuntime.endLightPass();

            // Ship count change only (same viewport) -> must also reject stale cache
            ShaderLibCacheRuntime.beginLightPass(new Object(), vp);
            ShaderLibCacheRuntime.prepareVisibleShips(ships, cmp, vp, 0);
            ships.remove(s4);
            long reuseMidSize = ShaderLibCacheRuntime.visibleListReuses();
            List<?> visAfterShrink = ShaderLibCacheRuntime.prepareVisibleShips(ships, cmp, vp, 1);
            check(ShaderLibCacheRuntime.visibleListReuses() == reuseMidSize,
                    "Ship count shrink must reject stale pass 0 list");
            check(!visAfterShrink.contains(s4), "Recomputed list must drop removed ship");
            ShaderLibCacheRuntime.endLightPass();

            // Engine switch & onCombatEnd cleanup
            FakeEngine engine2 = new FakeEngine();
            ShaderLibCacheRuntime.setEngineSupplierForTests(() -> engine2);
            ShaderLibCacheRuntime.onCombatEnd();
        } finally {
            ShaderLibCacheRuntime.resetForTests();
        }
    }

    private static void testShaderLibSyntheticBytecodeEndToEnd() throws Exception {
        ShaderLibCacheRuntime.resetForTests();
        FakeEngine engine = new FakeEngine();
        ShaderLibCacheRuntime.setEngineSupplierForTests(() -> engine);
        ShaderLibCacheRuntime.setSettingsMaskSupplierForTests(() -> 0b1111);

        try {
            byte[] shaderLibBytes = buildSyntheticShaderLib(false);
            byte[] texDataBytes = buildSyntheticTextureData(false);
            byte[] lightShaderBytes = buildSyntheticLightShader(false);

            Properties props = new Properties();
            props.setProperty("patch.render-contrail-cull", "false");
            props.setProperty("patch.render-shaderlib-cache", "true");
            Map<String, byte[]> stubDefs = new HashMap<>();
            stubDefs.put("org.dark.shaders.util.ShaderLib", shaderLibBytes);
            stubDefs.put("org.dark.shaders.util.TextureData", texDataBytes);
            stubDefs.put("org.dark.shaders.light.LightShader", lightShaderBytes);
            stubDefs.put("org.dark.shaders.util.TextureEntry", buildEmptyClass("org/dark/shaders/util/TextureEntry"));
            stubDefs.put("org.dark.shaders.util.TextureData$TextureDataType",
                    buildEmptyEnumStub("org/dark/shaders/util/TextureData$TextureDataType"));
            stubDefs.put("org.dark.shaders.util.TextureData$ObjectType",
                    buildEmptyEnumStub("org/dark/shaders/util/TextureData$ObjectType"));
            stubDefs.put("com.fs.starfarer.api.combat.WeaponAPI",
                    buildEmptyInterface("com/fs/starfarer/api/combat/WeaponAPI"));
            stubDefs.put("com.fs.starfarer.api.combat.ViewportAPI",
                    buildEmptyInterface("com/fs/starfarer/api/combat/ViewportAPI"));
            IsolatedClassLoader stubCl = new IsolatedClassLoader(stubDefs, Breakout4RenderTests.class.getClassLoader());

            Object pe = createPatchEngine(props, Breakout4Render.patches());

            byte[] pShaderLib = invokeTransform(pe, stubCl, "org/dark/shaders/util/ShaderLib", shaderLibBytes);
            byte[] pTexData = invokeTransform(pe, stubCl, "org/dark/shaders/util/TextureData", texDataBytes);
            byte[] pLightShader = invokeTransform(pe, stubCl, "org/dark/shaders/light/LightShader", lightShaderBytes);

            check(pShaderLib != null, "ShaderLibCachePatch must transform synthetic ShaderLib");
            check(pTexData != null, "ShaderLibCachePatch must transform synthetic TextureData");
            check(pLightShader != null, "ShaderLibCachePatch must transform synthetic LightShader");

            // Idempotency
            check(invokeTransform(pe, stubCl, "org/dark/shaders/util/ShaderLib", pShaderLib) == null,
                    "ShaderLib transform must be idempotent");
            check(invokeTransform(pe, stubCl, "org/dark/shaders/util/TextureData", pTexData) == null,
                    "TextureData transform must be idempotent");
            check(invokeTransform(pe, stubCl, "org/dark/shaders/light/LightShader", pLightShader) == null,
                    "LightShader transform must be idempotent");

            verifyBytecode(pShaderLib, stubCl, "synthetic ShaderLib (patched)");
            verifyBytecode(pTexData, stubCl, "synthetic TextureData (patched)");
            verifyBytecode(pLightShader, stubCl, "synthetic LightShader (patched)");

            // Load into isolated ClassLoader & exercise end-to-end
            Map<String, byte[]> defs = new HashMap<>();
            defs.put("org.dark.shaders.util.ShaderLib", pShaderLib);
            defs.put("org.dark.shaders.util.TextureData", pTexData);
            defs.put("org.dark.shaders.light.LightShader", pLightShader);
            defs.put("org.dark.shaders.util.TextureEntry", buildEmptyClass("org/dark/shaders/util/TextureEntry"));
            defs.put("org.dark.shaders.util.TextureData$TextureDataType",
                    buildEmptyEnumStub("org/dark/shaders/util/TextureData$TextureDataType"));
            defs.put("org.dark.shaders.util.TextureData$ObjectType",
                    buildEmptyEnumStub("org/dark/shaders/util/TextureData$ObjectType"));
            defs.put("com.fs.starfarer.api.combat.WeaponAPI",
                    buildEmptyInterface("com/fs/starfarer/api/combat/WeaponAPI"));
            defs.put("com.fs.starfarer.api.combat.ViewportAPI",
                    buildEmptyInterface("com/fs/starfarer/api/combat/ViewportAPI"));

            IsolatedClassLoader cl = new IsolatedClassLoader(defs, Breakout4RenderTests.class.getClassLoader());
            Class<?> slCls = cl.loadClass("org.dark.shaders.util.ShaderLib");
            Class<?> tdCls = cl.loadClass("org.dark.shaders.util.TextureData");
            Class<?> lsCls = cl.loadClass("org.dark.shaders.light.LightShader");

            Method overrideWpn = slCls.getMethod("overrideWeaponTexture",
                    cl.loadClass("com.fs.starfarer.api.combat.WeaponAPI"), String.class);
            long invBefore = ShaderLibCacheRuntime.invalidations();
            overrideWpn.invoke(null, null, "skin_reset");
            check(ShaderLibCacheRuntime.invalidations() > invBefore,
                    "Patched overrideWeaponTexture must call ShaderLibCacheRuntime.invalidateAll()");

            Method unloadPreload = tdCls.getMethod("unloadAndPreloadTextures", java.util.Collection.class);
            invBefore = ShaderLibCacheRuntime.invalidations();
            unloadPreload.invoke(null, List.of());
            check(ShaderLibCacheRuntime.invalidations() > invBefore,
                    "Patched unloadAndPreloadTextures must call ShaderLibCacheRuntime.invalidateAll()");

            // LightShader drawLights + pass 0 + pass 1 invocation sanity
            Object lsInstance = lsCls.getDeclaredConstructor().newInstance();
            Method drawLights = lsCls.getMethod("drawLights", cl.loadClass("com.fs.starfarer.api.combat.ViewportAPI"));
            drawLights.invoke(lsInstance, new Object[] { null });
            passed++;
        } finally {
            ShaderLibCacheRuntime.resetForTests();
        }
    }

    private static void testShaderLibTamperedSignatureFailClosed() throws Exception {
        Properties props = new Properties();
        props.setProperty("patch.render-contrail-cull", "false");
        props.setProperty("patch.render-shaderlib-cache", "true");
        Object pe = createPatchEngine(props, Breakout4Render.patches());

        byte[] badShaderLib = buildSyntheticShaderLib(true);
        byte[] badTexData = buildSyntheticTextureData(true);
        byte[] badLightShader = buildSyntheticLightShader(true);

        check(invokeTransform(pe, "org/dark/shaders/util/ShaderLib", badShaderLib) == null,
                "Tampered ShaderLib signature must fail-closed (MatchPlan.miss -> null)");
        check(invokeTransform(pe, "org/dark/shaders/util/TextureData", badTexData) == null,
                "Tampered TextureData signature must fail-closed (MatchPlan.miss -> null)");
        check(invokeTransform(pe, "org/dark/shaders/light/LightShader", badLightShader) == null,
                "Tampered LightShader signature must fail-closed (MatchPlan.miss -> null)");
    }

    // -------------------------------------------------------------------------
    private static void testInvalidateAllDoesNotBreakIterationAndPreservesReuse() {
        ShaderLibCacheRuntime.resetForTests();
        FakeEngine engine = new FakeEngine();
        ShaderLibCacheRuntime.setEngineSupplierForTests(() -> engine);
        ShaderLibCacheRuntime.setOnScreenPredicateForTests((s, r) -> ((FakeShip) s).onScreen);
        try {
            FakeViewport vp = new FakeViewport(0f, 0f, 1000f, 800f, false, null);
            FakeShip s1 = new FakeShip(1, true);
            FakeShip s2 = new FakeShip(2, true);
            FakeShip s3 = new FakeShip(3, true);
            List<FakeShip> ships = new ArrayList<>(Arrays.asList(s1, s2, s3));
            Comparator<FakeShip> cmp = Comparator.comparingInt(s -> s.order);
            ShaderLibCacheRuntime.beginLightPass(new Object(), vp);
            List<?> vis0 = ShaderLibCacheRuntime.prepareVisibleShips(ships, cmp, vp, 0);
            check(vis0.size() == 3, "vis0 must contain 3 visible ships");
            int iterated = 0;
            long invBefore = ShaderLibCacheRuntime.invalidations();
            for (Object s : vis0) {
                if (iterated == 0) {
                    ShaderLibCacheRuntime.invalidateAll();
                }
                check(s != null, "Iterated ship must remain non-null after invalidateAll");
                iterated++;
            }
            check(iterated == 3, "Iteration must complete all 3 ships without ConcurrentModificationException");
            check(ShaderLibCacheRuntime.invalidations() == invBefore + 1,
                    "invalidateAll must still increment invalidations counter");
            long reuseBefore = ShaderLibCacheRuntime.visibleListReuses();
            List<?> vis1 = ShaderLibCacheRuntime.prepareVisibleShips(ships, cmp, vp, 1);
            check(vis1 == vis0, "Pass 1 must still reuse vis0 snapshot after mid-pass invalidateAll");
            check(ShaderLibCacheRuntime.visibleListReuses() == reuseBefore + 1,
                    "visibleListReuses must increment by 1 after mid-pass invalidateAll");
            ShaderLibCacheRuntime.endLightPass();
        } finally {
            ShaderLibCacheRuntime.resetForTests();
        }
    }

    private static void testMapSpriteToMNSWithAutoGenDoesNotInvalidateCache() throws Exception {
        ShaderLibCacheRuntime.resetForTests();
        FakeEngine engine = new FakeEngine();
        ShaderLibCacheRuntime.setEngineSupplierForTests(() -> engine);
        ShaderLibCacheRuntime.setSettingsMaskSupplierForTests(() -> 0b1111);
        try {
            byte[] texEntryBytes = buildLoadedTextureEntryStub();
            byte[] texDataBytes = buildSyntheticTextureDataWithAutoGen();
            byte[] texTypeBytes = buildEmptyEnumStub("org/dark/shaders/util/TextureData$TextureDataType");
            byte[] objTypeBytes = buildEmptyEnumStub("org/dark/shaders/util/TextureData$ObjectType");
            Properties props = new Properties();
            props.setProperty("patch.render-contrail-cull", "false");
            props.setProperty("patch.render-shaderlib-cache", "true");
            Map<String, byte[]> stubDefs = new HashMap<>();
            stubDefs.put("org.dark.shaders.util.TextureData", texDataBytes);
            stubDefs.put("org.dark.shaders.util.TextureEntry", texEntryBytes);
            stubDefs.put("org.dark.shaders.util.TextureData$TextureDataType", texTypeBytes);
            stubDefs.put("org.dark.shaders.util.TextureData$ObjectType", objTypeBytes);
            IsolatedClassLoader stubCl = new IsolatedClassLoader(stubDefs, Breakout4RenderTests.class.getClassLoader());
            Object pe = createPatchEngine(props, Breakout4Render.patches());
            byte[] pTexData = invokeTransform(pe, stubCl, "org/dark/shaders/util/TextureData", texDataBytes);
            check(pTexData != null, "ShaderLibCachePatch must transform synthetic TextureData");
            verifyBytecode(pTexData, stubCl, "synthetic TextureDataWithAutoGen (patched)");
            Map<String, byte[]> defs = new HashMap<>(stubDefs);
            defs.put("org.dark.shaders.util.TextureData", pTexData);
            IsolatedClassLoader cl = new IsolatedClassLoader(defs, Breakout4RenderTests.class.getClassLoader());
            Class<?> tdCls = cl.loadClass("org.dark.shaders.util.TextureData");
            Class<?> texTypeCls = cl.loadClass("org.dark.shaders.util.TextureData$TextureDataType");
            Class<?> objTypeCls = cl.loadClass("org.dark.shaders.util.TextureData$ObjectType");
            Method getTd = tdCls.getMethod("getTextureDataWithAutoGen",
                    String.class, texTypeCls, objTypeCls, int.class, Object.class, boolean.class);
            ShaderLibCacheRuntime.lookupTextureData("__warmup__", null, null, 0, null, false);
            long invBefore = ShaderLibCacheRuntime.invalidations();
            long hitBefore = ShaderLibCacheRuntime.texDataHits();
            long missBefore = ShaderLibCacheRuntime.texDataMisses();
            Object r1 = getTd.invoke(null, "ship_normal_autogen", null, null, 0, null, false);
            Object r2 = getTd.invoke(null, "ship_normal_autogen", null, null, 0, null, false);
            check(r1 != null && r1 == r2, "Second getTextureDataWithAutoGen must return cached entry");
            check(ShaderLibCacheRuntime.invalidations() == invBefore,
                    "mapSpriteToMNSWithAutoGen must NOT trigger invalidateAll()");
            check(ShaderLibCacheRuntime.texDataMisses() == missBefore + 1,
                    "First getTextureDataWithAutoGen must record 1 miss");
            check(ShaderLibCacheRuntime.texDataHits() == hitBefore + 1,
                    "Second getTextureDataWithAutoGen must record 1 hit");
        } finally {
            ShaderLibCacheRuntime.resetForTests();
        }
    }

    private static byte[] buildLoadedTextureEntryStub() {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "org/dark/shaders/util/TextureEntry", null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PUBLIC, "loaded", "Z", null, null).visitEnd();
        cw.visitField(Opcodes.ACC_PUBLIC, "sprite", "Ljava/lang/Object;", null, null).visitEnd();
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitInsn(Opcodes.ICONST_1);
        mv.visitFieldInsn(Opcodes.PUTFIELD, "org/dark/shaders/util/TextureEntry", "loaded", "Z");
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitTypeInsn(Opcodes . NEW, "java/lang/Object");
        mv.visitInsn(Opcodes.DUP);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        mv.visitFieldInsn(Opcodes.PUTFIELD, "org/dark/shaders/util/TextureEntry", "sprite", "Ljava/lang/Object;");
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildSyntheticTextureDataWithAutoGen() {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "org/dark/shaders/util/TextureData", null, "java/lang/Object", null);
        MethodVisitor mv = cw.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "mapSpriteToMNSWithAutoGen", "()V", null, null);
        mv.visitCode();
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        String desc = "(Ljava/lang/String;Lorg/dark/shaders/util/TextureData$TextureDataType;"
                + "Lorg/dark/shaders/util/TextureData$ObjectType;ILjava/lang/Object;Z)"
                + "Lorg/dark/shaders/util/TextureEntry;";
        mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "getTextureDataWithAutoGen", desc, null, null);
        mv.visitCode();
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "org/dark/shaders/util/TextureData",
                "mapSpriteToMNSWithAutoGen", "()V", false);
        mv.visitTypeInsn(Opcodes . NEW, "org/dark/shaders/util/TextureEntry");
        mv.visitInsn(Opcodes.DUP);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "org/dark/shaders/util/TextureEntry", "<init>", "()V", false);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "unloadAndPreloadTextures",
                "(Ljava/util/Collection;)V", null, null);
        mv.visitCode();
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    // ASM synthetic class builders
    // -------------------------------------------------------------------------

    private static byte[] buildSyntheticShaderLib(boolean tampered) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "org/dark/shaders/util/ShaderLib", null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "SHIP_DRAW_ORDER", "Ljava/util/Comparator;", null, null)
                .visitEnd();

        String desc = tampered
                ? "(Lcom/fs/starfarer/api/combat/WeaponAPI;)Lorg/dark/shaders/util/TextureEntry;"
                : "(Lcom/fs/starfarer/api/combat/WeaponAPI;Lorg/dark/shaders/util/TextureData$TextureDataType;"
                        + "Lorg/dark/shaders/util/TextureData$ObjectType;I)Lorg/dark/shaders/util/TextureEntry;";
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "getWeaponTexture", desc, null, null);
        mv.visitCode();
        mv.visitInsn(Opcodes.ACONST_NULL);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();

        mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "overrideWeaponTexture",
                "(Lcom/fs/starfarer/api/combat/WeaponAPI;Ljava/lang/String;)V", null, null);
        mv.visitCode();
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildSyntheticTextureData(boolean tampered) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "org/dark/shaders/util/TextureData", null, "java/lang/Object", null);

        String desc = tampered
                ? "(Ljava/lang/String;)Lorg/dark/shaders/util/TextureEntry;"
                : "(Ljava/lang/String;Lorg/dark/shaders/util/TextureData$TextureDataType;"
                        + "Lorg/dark/shaders/util/TextureData$ObjectType;ILjava/lang/Object;Z)"
                        + "Lorg/dark/shaders/util/TextureEntry;";
        MethodVisitor mv = cw.visitMethod(
                Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "getTextureDataWithAutoGen", desc, null, null);
        mv.visitCode();
        mv.visitInsn(Opcodes.ACONST_NULL);
        mv.visitInsn(Opcodes.ARETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();

        mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "unloadAndPreloadTextures",
                "(Ljava/util/Collection;)V", null, null);
        mv.visitCode();
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildSyntheticLightShader(boolean tampered) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "org/dark/shaders/light/LightShader", null, "java/lang/Object", null);

        // <init>
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();

        // drawLights(ViewportAPI)
        String vpDesc = tampered ? "()V" : "(Lcom/fs/starfarer/api/combat/ViewportAPI;)V";
        mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "drawLights", vpDesc, null, null);
        mv.visitCode();
        if (!tampered) {
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitVarInsn(Opcodes.ALOAD, 1);
            mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "org/dark/shaders/light/LightShader",
                    "drawNormalMaps", vpDesc, false);
            mv.visitVarInsn(Opcodes.ALOAD, 0);
            mv.visitVarInsn(Opcodes.ALOAD, 1);
            mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "org/dark/shaders/light/LightShader",
                    "drawSurfaceMaps", vpDesc, false);
        }
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();

        emitLightPassMethod(cw, "drawNormalMaps", vpDesc, tampered);
        emitLightPassMethod(cw, "drawSurfaceMaps", vpDesc, tampered);

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void emitLightPassMethod(ClassWriter cw, String name, String desc, boolean tampered) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, name, desc, null, null);
        mv.visitCode();
        if (!tampered) {
            mv.visitTypeInsn(Opcodes . NEW, "java/util/ArrayList");
            mv.visitInsn(Opcodes.DUP);
            mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/util/ArrayList", "<init>", "()V", false);
            mv.visitVarInsn(Opcodes.ASTORE, 2);
            mv.visitVarInsn(Opcodes.ALOAD, 2);
            mv.visitFieldInsn(Opcodes.GETSTATIC, "org/dark/shaders/util/ShaderLib",
                    "SHIP_DRAW_ORDER", "Ljava/util/Comparator;");
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Collections",
                    "sort", "(Ljava/util/List;Ljava/util/Comparator;)V", false);
        }
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static byte[] buildEmptyClass(String internalName) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildEmptyInterface(String internalName) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_INTERFACE,
                internalName, null, "java/lang/Object", null);
        cw.visitEnd();
        return cw.toByteArray();
    }

    private static byte[] buildEmptyEnumStub(String internalName) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL, internalName, null, "java/lang/Object", null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "ordinal", "()I", null, null);
        mv.visitCode();
        mv.visitInsn(Opcodes.ICONST_0);
        mv.visitInsn(Opcodes.IRETURN);
        mv.visitMaxs(1, 1);
        mv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    // -------------------------------------------------------------------------
    // Helpers & test doubles
    // -------------------------------------------------------------------------

    private static PatchEngine createPatchEngine(Properties props, List<CombatPatch> patches) {
        TurboRuntime.configure(null, "OFF", false);
        return new PatchEngine(new Config(props), patches);
    }

    private static byte[] invokeTransform(Object engine, String internalName, byte[] classBytes) {
        return invokeTransform(engine, ClassLoader.getSystemClassLoader(), internalName, classBytes);
    }

    private static byte[] invokeTransform(Object engine, ClassLoader loader, String internalName, byte[] classBytes) {
        return ((PatchEngine) engine).transform(loader, internalName, null, null, classBytes);
    }

    private static void verifyBytecode(byte[] bytecode, ClassLoader loader, String label) {
        StringWriter sw = new StringWriter();
        CheckClassAdapter.verify(new ClassReader(bytecode), loader, false, new PrintWriter(sw));
        String out = sw.toString();
        check(out.isEmpty(), "CheckClassAdapter failed for " + label + ":\n" + out);
    }

    private static void verifyBytecode(byte[] bytecode, String label) {
        StringWriter sw = new StringWriter();
        CheckClassAdapter.verify(new ClassReader(bytecode), ClassLoader.getSystemClassLoader(), false, new PrintWriter(sw));
        String out0 = sw.toString();
        check(out0.isEmpty(), "CheckClassAdapter failed for " + label + ":\n" + out0);
        if (true) return;
        String out = sw.toString();
        check(out.isEmpty(), "CheckClassAdapter failed for " + label + ":\n" + out);
    }

    private static byte[] readClassBytes(Class<?> cls) throws IOException {
        String res = cls.getName().replace('.', '/') + ".class";
        try (InputStream in = cls.getClassLoader().getResourceAsStream(res)) {
            if (in == null) {
                throw new IOException("Class resource not found: " + res);
            }
            return in.readAllBytes();
        }
    }

    private static byte[] readJarEntry(Path jarPath, String entryName) throws IOException {
        try (JarFile jar = new JarFile(jarPath.toFile())) {
            JarEntry entry = jar.getJarEntry(entryName);
            if (entry == null) {
                return null;
            }
            try (InputStream in = jar.getInputStream(entry)) {
                return in.readAllBytes();
            }
        }
    }

    private static void check(boolean cond, String msg) {
        if (!cond) {
            throw new AssertionError("FAIL: " + msg);
        }
        passed++;
    }

    private static final class IsolatedClassLoader extends ClassLoader {
        private final Map<String, byte[]> defs;

        IsolatedClassLoader(Map<String, byte[]> defs, ClassLoader parent) {
            super(parent);
            this.defs = defs;
        }

        @Override
        protected Class<?> findClass(String name) throws ClassNotFoundException {
            byte[] b = defs.get(name);
            if (b != null) {
                return defineClass(name, b, 0, b.length);
            }
            return super.findClass(name);
        }
    }

    enum FakeTexType { MATERIAL, NORMAL, SURFACE }
    enum FakeObjType { SHIP, TURRET, HARDPOINT }

    static final class FakeEngine {
        final Map<String, Object> customData = new HashMap<>();
        public Map<String, Object> getCustomData() { return customData; }
    }

    static final class FakeTextureEntry {
        boolean loaded;
        Object sprite;
        FakeTextureEntry(boolean loaded, Object sprite) {
            this.loaded = loaded;
            this.sprite = sprite;
        }
    }

    static final class FakeShip {
        final int order;
        final boolean onScreen;
        FakeShip(int order, boolean onScreen) {
            this.order = order;
            this.onScreen = onScreen;
        }
        public boolean isDoNotRender() { return false; }
    }

    static final class FakeVec2 {
        float x;
        float y;
        FakeVec2(float x, float y) {
            this.x = x;
            this.y = y;
        }
    }

    static final class FakePoint {
        FakeVec2 pos;
        FakeVec2 normal;
        float width;
        FakePoint(float x, float y, float nx, float ny, float w) {
            this.pos = new FakeVec2(x, y);
            this.normal = new FakeVec2(nx, ny);
            this.width = w;
        }
    }

    static final class FakeTrail {
        List<FakePoint> points;
        FakeVec2 tailAnchor;
        FakeTrail(List<FakePoint> points, FakeVec2 tailAnchor) {
            this.points = points;
            this.tailAnchor = tailAnchor;
        }
    }

    static final class FakeViewport {
        float llx;
        float lly;
        float visibleWidth;
        float visibleHeight;
        boolean everythingNear;
        FakeViewport inset;

        FakeViewport(float llx, float lly, float w, float h, boolean everythingNear, FakeViewport inset) {
            this.llx = llx;
            this.lly = lly;
            this.visibleWidth = w;
            this.visibleHeight = h;
            this.everythingNear = everythingNear;
            this.inset = inset;
        }

        public float getLLX() { return llx; }
        public float getLLY() { return lly; }
        public float getVisibleWidth() { return visibleWidth; }
        public float getVisibleHeight() { return visibleHeight; }
        public boolean isEverythingNearViewport() { return everythingNear; }
        public FakeViewport getInset() { return inset; }
    }
}
