package io.combatturbo.agent;

import io.combatturbo.agent.ai.ThreatMemo;
import io.combatturbo.agent.probe.NextGenProbePatch;
import io.combatturbo.agent.probe.NextGenProbeRuntime;
import java.io.File;
import java.lang.invoke.MethodHandles;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Offline real-JAR verification and runtime unit tests for the opt-in Next-Gen 4-in-1 probe.
 */
public final class NextGenProbeTests {
    private static final String RT = "io/combatturbo/agent/probe/NextGenProbeRuntime";
    private static final String DEFAULT_GRAPHICS_JAR = "E:\\\u8fdc\u884c\u661f\u53f70.98.2\\mods\\GraphicsLib\\jars\\Graphics.jar";

    private static void need(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    @SuppressWarnings("unchecked")
    private static Set<String> marks(byte[] data) {
        ClassNode n = BytecodeChecks.read(data);
        if (n.invisibleAnnotations != null) {
            for (var a : n.invisibleAnnotations) {
                if ("Lio/combatturbo/agent/Ownership;".equals(a.desc)) {
                    return new TreeSet<>((List<String>) a.values.get(1));
                }
            }
        }
        return Set.of();
    }

    private static int countCall(ClassNode n, String name, String desc) {
        int c = 0;
        for (MethodNode m : n.methods) {
            for (AbstractInsnNode x = m.instructions.getFirst(); x != null; x = x.getNext()) {
                if (x instanceof MethodInsnNode mi && mi.owner.equals(RT) && mi.name.equals(name) && mi.desc.equals(desc)) {
                    c++;
                }
            }
        }
        return c;
    }

    private static int countStaticFieldAccess(ClassNode n, String fieldName, int opcode) {
        int c = 0;
        for (MethodNode m : n.methods) {
            for (AbstractInsnNode x = m.instructions.getFirst(); x != null; x = x.getNext()) {
                if (x instanceof FieldInsnNode fi && fi.getOpcode() == opcode && fi.owner.equals(n.name) && fi.name.equals(fieldName) && fi.desc.equals("Ljava/util/List;")) {
                    c++;
                }
            }
        }
        return c;
    }

    private static byte[] readJarEntry(Path jar, String internalName) throws Exception {
        try (ZipFile z = new ZipFile(jar.toFile())) {
            ZipEntry e = z.getEntry(internalName + ".class");
            if (e == null) return null;
            try (var in = z.getInputStream(e)) {
                return in.readAllBytes();
            }
        }
    }

    private static void verifyDefaultOffContract() {
        String prev = System.clearProperty("combatturbo.probe.nextgen");
        try {
            List<CombatPatch> patches = AgentMain.patches(true);
            long nonTimingCount = patches.stream().filter(p -> !(p instanceof MethodTimingProbe)).count();
            need(nonTimingCount == 51, "Default AgentMain.patches(true) non-timing count must remain 51 IDs, got " + nonTimingCount + " (total=" + patches.size() + ")");
            need(patches.stream().noneMatch(p -> NextGenProbePatch.ID.equals(p.id())),
                "NextGenProbePatch must not be registered when flag is unset");
            need(!NextGenProbePatch.isEnabled(), "NextGenProbePatch.isEnabled() must be false when unset");
            NextGenProbePatch probe = new NextGenProbePatch();
            need(!probe.targetCandidateFilter("com/fs/starfarer/combat/CombatEngine"),
                "targetCandidateFilter must return false when disabled");
            PatchEngine engine = new PatchEngine(new Config(new Properties()), patches);
            byte[] out = engine.transform(ClassLoader.getSystemClassLoader(), "org/dark/shaders/light/LightShader", null, null, new byte[]{1, 2, 3});
            need(out == null, "PatchEngine must ignore org/dark/shaders/* when nextgen probe is disabled");
            System.setProperty("combatturbo.probe.nextgen", "false");
            need(AgentMain.patches(true).stream().filter(p -> !(p instanceof MethodTimingProbe)).count() == 51, "Default non-timing count must remain 51 IDs when flag=false");
        } finally {
            if (prev == null) System.clearProperty("combatturbo.probe.nextgen");
            else System.setProperty("combatturbo.probe.nextgen", prev);
        }
    }

    private static void verifyRuntimeConstantPoolClean() throws Exception {
        String res = RT + ".class";
        try (var in = NextGenProbeRuntime.class.getClassLoader().getResourceAsStream(res)) {
            need(in != null, "Cannot read " + res);
            byte[] bytes = in.readAllBytes();
            ClassReader cr = new ClassReader(bytes);
            char[] buf = new char[cr.getMaxStringLength()];
            for (int i = 1; i < cr.getItemCount(); i++) {
                int pos = cr.getItem(i);
                if (pos > 0 && cr.readByte(pos - 1) == 7) { // CONSTANT_Class
                    String cn = cr.readUTF8(pos, buf);
                    need(!cn.startsWith("com/fs/") && !cn.startsWith("org/lwjgl/") && !cn.startsWith("org/objectweb/asm/") && !cn.startsWith("fixture/"),
                        "NextGenProbeRuntime constant pool contains forbidden class ref: " + cn);
                }
            }
        }
    }

    private static void verifyStackedRealJars(Path coreDir, Path graphicsJar) throws Exception {
        String prev = System.setProperty("combatturbo.probe.nextgen", "true");
        try {
            List<CombatPatch> patches = AgentMain.patches(true);
            long nonTimingCount = patches.stream().filter(p -> !(p instanceof MethodTimingProbe)).count();
            need(nonTimingCount == 52, "Enabled AgentMain.patches(true) non-timing count must be 52 IDs (51+probe), got " + nonTimingCount + " (total=" + patches.size() + ")");
            need(NextGenProbePatch.ID.equals(patches.get(patches.size() - 1).id()),
                "NextGenProbePatch must be registered LAST in AgentMain.patches()");

            Properties props = new Properties();
            for (CombatPatch p : patches) {
                if (p.defaultEnabled() || p.id().startsWith("wave4-ai-guard-") || p.id().equals("wave4-ai-parallel-loop")) {
                    props.setProperty("patch." + p.id(), "true");
                }
            }
            TurboRuntime.configure(null, "OFF", false);
            PatchEngine engine = new PatchEngine(new Config(props), patches);
            ClassLoader sys = ClassLoader.getSystemClassLoader();
            VersionProfile profile = VersionProfile.detect(sys);
            need(profile == VersionProfile.RC8 || profile == VersionProfile.RC10, "Unexpected VersionProfile: " + profile);

            Path coreJar = coreDir.resolve("starfarer_obf.jar");
            String scanClass = profile == VersionProfile.RC10 ? "com/fs/starfarer/combat/ai/N" : "com/fs/starfarer/combat/ai/OO0O";
            String hulkField = profile == VersionProfile.RC10 ? "\u00d200000" : "new";
            List<String> coreTargets = List.of(
                "com/fs/starfarer/combat/CombatEngine",
                scanClass,
                "com/fs/starfarer/combat/ai/D",
                "com/fs/starfarer/combat/entities/ContrailEngine",
                "com/fs/starfarer/combat/entities/Ship"
            );

            for (String target : coreTargets) {
                byte[] raw = readJarEntry(coreJar, target);
                need(raw != null, "Missing " + target + " in " + coreJar);
                byte[] out = engine.transform(sys, target, null, null, raw);
                need(out != null, "Expected transform output for " + target + ": " + TurboRuntime.entry(NextGenProbePatch.ID));
                Set<String> m = marks(out);
                need(m.contains(NextGenProbePatch.ID), "Missing ownership marker " + NextGenProbePatch.ID + " on " + target + ": " + TurboRuntime.entry(NextGenProbePatch.ID) + " marks=" + m);
                need(engine.transform(sys, target, null, null, out) == null, "Not idempotent on " + target);

                ClassNode cn = BytecodeChecks.read(out);
                switch (target) {
                    case "com/fs/starfarer/combat/CombatEngine" -> {
                        need(countCall(cn, "onFrame", "()V") == 1, "CombatEngine missing onFrame");
                        need(countCall(cn, "onWaveFront", "(Ljava/lang/Object;Ljava/util/List;)V") == 1, "CombatEngine missing onWaveFront");
                        need(countCall(cn, "p3FrameShips", "(Ljava/util/List;)V") == 1, "CombatEngine missing p3FrameShips");
                        need(countCall(cn, "onCombatEnd", "()V") >= 2, "CombatEngine missing onCombatEnd");
                    }
                    case "com/fs/starfarer/combat/ai/OO0O", "com/fs/starfarer/combat/ai/N" -> {
                        need(countCall(cn, "p2Enter", "(I)J") == NextGenProbeRuntime.P2_METHOD_COUNT, "Expected 54 p2Enter hooks on " + target);
                        need(countCall(cn, "p2Exit", "(IJ)V") >= NextGenProbeRuntime.P2_METHOD_COUNT, "Expected >=54 p2Exit hooks on " + target);
                        need(countCall(cn, "p2LosPair", "(Ljava/lang/Object;Ljava/lang/Object;Z)V") == 1, "Missing p2LosPair on " + target);
                        need(countCall(cn, "p2HulkRebuild", "()V") == 1, "Missing p2HulkRebuild on " + target);
                        need(countCall(cn, "p2HulkListObserved", "(Ljava/util/List;)V") == 1, "Missing p2HulkListObserved on " + target);
                        need(countStaticFieldAccess(cn, hulkField, org.objectweb.asm.Opcodes.GETSTATIC) == 3, "Hulk cache GETSTATIC count changed");
                        need(countStaticFieldAccess(cn, hulkField, org.objectweb.asm.Opcodes.PUTSTATIC) == 3, "Hulk cache PUTSTATIC count changed");
                    }
                    case "com/fs/starfarer/combat/ai/D" -> {
                        need(countCall(cn, "p3PairEnter", "()V") == 1, "D missing p3PairEnter");
                        need(countCall(cn, "p3Weapon", "(FFF)V") == 1, "D missing p3Weapon");
                        need(countCall(cn, "p3PairEnd", "(FF)V") == 1, "D missing p3PairEnd");
                        need(countCall(cn, "p3MemoBegin", "(I)V") == 1, "D missing p3MemoBegin (ThreatMemoPatch stacked)");
                        need(countCall(cn, "p3ScratchObj", "(Ljava/lang/Object;)V") == 1, "D missing p3ScratchObj");
                        need(countCall(cn, "p3DetachObj", "(Ljava/lang/Object;)V") == 1, "D missing p3DetachObj");
                    }
                    case "com/fs/starfarer/combat/entities/ContrailEngine" -> {
                        need(countCall(cn, "p4ContrailFrame", "(Ljava/lang/Object;)V") == 1, "ContrailEngine missing p4ContrailFrame");
                    }
                    case "com/fs/starfarer/combat/entities/Ship" -> {
                        need(countCall(cn, "p4ShipCulled", "(Ljava/lang/Object;Ljava/lang/Object;)V") == 1, "Ship missing p4ShipCulled");
                        need(countCall(cn, "p4ShipVisible", "(Ljava/lang/Object;Ljava/lang/Object;)V") == 1, "Ship missing p4ShipVisible");
                    }
                }
            }

            int graphicsVerified = 0;
            if (graphicsJar != null && Files.isRegularFile(graphicsJar)) {
                try (URLClassLoader gcl = new URLClassLoader(new URL[]{graphicsJar.toUri().toURL()}, sys)) {
                    for (String[] row : new String[][]{
                        {"org/dark/shaders/light/LightShader", "3"},
                        {"org/dark/shaders/util/ShaderLib", "2"},
                        {"org/dark/shaders/util/TextureData", "1"}
                    }) {
                        String cls = row[0];
                        int expected = Integer.parseInt(row[1]);
                        byte[] raw = readJarEntry(graphicsJar, cls);
                        need(raw != null, "Missing " + cls + " in " + graphicsJar);
                        byte[] out = engine.transform(gcl, cls, null, null, raw);
                        need(out != null, "Expected transform output for " + cls + ": " + TurboRuntime.entry(NextGenProbePatch.ID));
                        need(marks(out).contains(NextGenProbePatch.ID), "Missing marker on " + cls);
                        need(engine.transform(gcl, cls, null, null, out) == null, "Not idempotent on " + cls);
                        ClassNode cn = BytecodeChecks.read(out);
                        need(countCall(cn, "p4ShaderEnter", "(I)J") == expected, "ShaderEnter count mismatch on " + cls);
                        need(countCall(cn, "p4ShaderExit", "(IJ)V") >= expected, "ShaderExit count mismatch on " + cls);
                        graphicsVerified++;
                    }
                }
            }
            System.out.println("PASS NextGenProbeTests stacked " + profile + ": 5 core classes verified (44+1 stacked, 54 OO0O/N hooks, ThreatMemo hooks, hulk GET/PUT=3/3) + GraphicsLib=" + graphicsVerified + "/3");
        } finally {
            if (prev == null) System.clearProperty("combatturbo.probe.nextgen");
            else System.setProperty("combatturbo.probe.nextgen", prev);
        }
    }

    private static void verifyRuntimeUnitTests() throws Exception {
        NextGenProbeRuntime.resetForTests();
        Path tmpOut = Files.createTempFile("nextgen-probe-test-", ".txt");
        try {
            NextGenProbeRuntime.setConfigForTests(1, true, tmpOut.toString(), 1500L);

            // Null safety
            NextGenProbeRuntime.onWaveFront(null, null);
            NextGenProbeRuntime.onWaveFront(null, List.of());
            NextGenProbeRuntime.p3FrameShips(null);
            NextGenProbeRuntime.p4ContrailFrame(null);
            NextGenProbeRuntime.p4ShipCulled(null, null);
            NextGenProbeRuntime.p4ShipVisible(null, null);
            NextGenProbeRuntime.p2HulkListObserved(null);
            NextGenProbeRuntime.p2LosPair(null, null, false);
            NextGenProbeRuntime.p3ScratchObj(null);
            NextGenProbeRuntime.p3DetachObj(null);
            need(NextGenProbeRuntime.errorCount() == 0, "Null inputs must not cause errors");

            // Probe 2: directed vs unordered pair counts + frame rollover
            NextGenProbeRuntime.resetForTests();
            NextGenProbeRuntime.setConfigForTests(1, true, tmpOut.toString(), 1500L);
            NextGenProbeRuntime.onFrame();
            Object a = new Object(), b = new Object();
            NextGenProbeRuntime.p2LosPair(a, b, false);
            NextGenProbeRuntime.p2LosPair(b, a, false); // same unordered, different directed!
            NextGenProbeRuntime.p2LosPair(a, b, false); // dup for both
            NextGenProbeRuntime.p2LosPair(a, b, true);  // different flag -> distinct for both
            String json = NextGenProbeRuntime.buildSummaryJson();
            need(json.contains("\"losTotalPairs\": 4"), "Expected 4 total pairs: " + json);
            need(json.contains("\"losDirectedDistinct\": 3"), "Expected 3 directed distinct: " + json);
            need(json.contains("\"losDirectedDupes\": 1"), "Expected 1 directed dupe: " + json);
            need(json.contains("\"losUnorderedDistinct\": 2"), "Expected 2 unordered distinct: " + json);
            need(json.contains("\"losUnorderedDupes\": 2"), "Expected 2 unordered dupes: " + json);

            // Next frame resets pair dedup set
            NextGenProbeRuntime.onFrame();
            NextGenProbeRuntime.p2LosPair(a, b, false);
            json = NextGenProbeRuntime.buildSummaryJson();
            need(json.contains("\"losTotalPairs\": 5"), "Expected 5 total pairs across 2 frames");
            need(json.contains("\"losDirectedDistinct\": 4"), "Expected 4 directed distinct across 2 frames");

            // Probe 2: p2Enter/p2Exit sampling + hulk list stats
            for (int i = 0; i < 32; i++) {
                long t = NextGenProbeRuntime.p2Enter(NextGenProbeRuntime.P2_LOS_ID);
                NextGenProbeRuntime.p2Exit(NextGenProbeRuntime.P2_LOS_ID, t);
            }
            NextGenProbeRuntime.p2HulkRebuild();
            NextGenProbeRuntime.p2HulkListObserved(List.of(a, b));
            NextGenProbeRuntime.p2HulkListObserved(List.of(a, b, new Object(), new Object()));

            // Probe 3: skippable / non-skippable / zero-weapon / NaN
            NextGenProbeRuntime.p3PairEnter();
            NextGenProbeRuntime.p3Weapon(1000f, 500f, 100f);
            NextGenProbeRuntime.p3Weapon(1000f, 800f, 100f);
            NextGenProbeRuntime.p3PairEnd(1000f, 100f); // skippable (1000 > 800+100)

            NextGenProbeRuntime.p3PairEnter();
            NextGenProbeRuntime.p3Weapon(500f, 800f, 100f);
            NextGenProbeRuntime.p3PairEnd(500f, 100f); // not skippable

            NextGenProbeRuntime.p3PairEnter();
            NextGenProbeRuntime.p3PairEnd(500f, 100f); // zero-weapon -> skippable

            NextGenProbeRuntime.p3PairEnter();
            NextGenProbeRuntime.p3Weapon(1000f, Float.NaN, 100f);
            NextGenProbeRuntime.p3PairEnd(1000f, 100f); // NaN -> not skippable

            NextGenProbeRuntime.p3MemoBegin(0);
            NextGenProbeRuntime.p3MemoBegin(1);
            NextGenProbeRuntime.p3MemoBegin(ThreatMemo.LEASE_SKIP_LOOKUP);
            Object s1 = new Object(), s2 = new Object();
            NextGenProbeRuntime.p3ScratchObj(s1);
            NextGenProbeRuntime.p3ScratchObj(s1);
            NextGenProbeRuntime.p3DetachObj(s2);

            json = NextGenProbeRuntime.buildSummaryJson();
            need(json.contains("\"pairTotal\": 4"), "Expected 4 p3 pairs: " + json);
            need(json.contains("\"pairSkippable\": 2"), "Expected 2 skippable p3 pairs: " + json);
            need(json.contains("\"pairZeroWeapon\": 1"), "Expected 1 zero-weapon pair: " + json);
            need(json.contains("\"pairNaN\": 1"), "Expected 1 NaN pair: " + json);
            need(json.contains("\"memoHits\": 1") && json.contains("\"memoMisses\": 1")
                && json.contains("\"memoBypasses\": 1") && json.contains("\"memoFallbacks\": 0"),
                "Expected memo hit/miss/bypass=1/1/1 and fallbacks=0: " + json);
            String text = NextGenProbeRuntime.buildSummaryText();
            need(text.contains("threatMemo: hits=1 misses=1 bypasses=1 fallbacks=0"),
                "Summary text must report bypasses separately from fallbacks: " + text);

            // Lease 2 (busy-key/dirty-key fallback) and unknown leases stay in fallbacks, never bypasses.
            NextGenProbeRuntime.p3MemoBegin(ThreatMemo.LEASE_FALLBACK);
            NextGenProbeRuntime.p3MemoBegin(-1);
            json = NextGenProbeRuntime.buildSummaryJson();
            need(json.contains("\"memoHits\": 1") && json.contains("\"memoMisses\": 1")
                && json.contains("\"memoBypasses\": 1") && json.contains("\"memoFallbacks\": 2"),
                "Fallback and unknown memo leases must count as fallbacks: " + json);
            need(json.contains("\"scratchCalls\": 2") && json.contains("\"scratchReused\": 1") && json.contains("\"detachAllocated\": 1"), "Expected scratch/detach counts");

            // Probe 4 shader counters
            long st = NextGenProbeRuntime.p4ShaderEnter(0);
            NextGenProbeRuntime.p4ShaderExit(0, st);

            // Report output (idempotent + atomic file write)
            NextGenProbeRuntime.flushReport();
            String written = Files.readString(tmpOut, StandardCharsets.UTF_8);
            need(written.contains(NextGenProbeRuntime.MARKER), "Report missing summary marker");
            need(written.contains("=== JSON ==="), "Report missing JSON section");
            need(written.contains("\"probe1\"") && written.contains("\"probe2\"") && written.contains("\"probe3\"") && written.contains("\"probe4\""),
                "Report missing probe sections");
            need(written.contains("\"top20\""), "Report missing OO0O top20");
            need(written.contains("\"hulkAvgLen\": 3.0000"), "Expected hulkAvgLen=3.0");
            Files.writeString(tmpOut, "sentinel", StandardCharsets.UTF_8);
            NextGenProbeRuntime.flushReport(); // must be idempotent no-op when no new frames arrived
            need("sentinel".equals(Files.readString(tmpOut, StandardCharsets.UTF_8)), "flushReport must be idempotent for same frame");

            // P1-1 regression: new battle frames after an earlier onCombatEnd() must overwrite with latest report
            NextGenProbeRuntime.onFrame();
            NextGenProbeRuntime.onCombatEnd();
            String updated = Files.readString(tmpOut, StandardCharsets.UTF_8);
            need(updated.contains("frames=3") && !"sentinel".equals(updated), "onCombatEnd after new frames must overwrite report");

            // P1-2 regression: worker thread calling p2Enter must mark multiThreadP2=true
            Thread worker = new Thread(() -> {
                long t = NextGenProbeRuntime.p2Enter(0);
                NextGenProbeRuntime.p2Exit(0, t);
            }, "p2-worker-test");
            worker.start();
            worker.join();
            need(NextGenProbeRuntime.buildSummaryJson().contains("\"multiThreadP2\": true"), "p2Enter on worker thread must set multiThreadP2=true");

            // P2-4 regression: defaultEnabled() returns false when system property is unset
            String prevProp = System.clearProperty("combatturbo.probe.nextgen");
            try {
                need(!new NextGenProbePatch().defaultEnabled(), "defaultEnabled must be false when probe prop unset");
            } finally {
                if (prevProp != null) System.setProperty("combatturbo.probe.nextgen", prevProp);
            }

            // Bounded dedup cap test (exceed 2^18 distinct directed keys cleanly)
            NextGenProbeRuntime.resetForTests();
            NextGenProbeRuntime.setConfigForTests(1, true, "", 1500L);
            NextGenProbeRuntime.onFrame();
            Object[] ships = new Object[520];
            for (int i = 0; i < ships.length; i++) ships[i] = new Object();
            for (int i = 0; i < ships.length; i++) {
                for (int j = 0; j < ships.length; j++) {
                    NextGenProbeRuntime.p2LosPair(ships[i], ships[j], false);
                }
            }
            String capJson = NextGenProbeRuntime.buildSummaryJson();
            need(capJson.contains("\"losDirectedDistinct\": 262144"), "Directed dedup must cap at 2^18=262144: " + capJson);
            need(!capJson.contains("\"losDirectedOverflow\": 0,"), "Overflow must be >0 when exceeding 2^18 keys");

            // Circuit breaker test
            NextGenProbeRuntime.resetForTests();
            for (int i = 0; i < 15; i++) NextGenProbeRuntime.recordErrorForTests(new RuntimeException("e" + i));
            need(!NextGenProbeRuntime.isTripped(), "Should not trip before 16 errors");
            NextGenProbeRuntime.recordErrorForTests(new RuntimeException("e15"));
            need(NextGenProbeRuntime.isTripped(), "Must trip at 16 errors");
            long beforeFrame = NextGenProbeRuntime.frameId();
            NextGenProbeRuntime.onFrame();
            need(NextGenProbeRuntime.frameId() == beforeFrame, "Tripped probe must ignore subsequent calls");

            // P1-新4 regression: real ThreatMemo lease codes keep skipLookup bypasses and
            // skipLookup=false busy/dirty fallbacks in separate probe counters.
            verifyThreatMemoLeaseAttribution(tmpOut.toString());

            System.out.println("PASS NextGenProbeTests runtime unit tests: null safety, directed/unordered pairs, 2^18 cap, NaN/zero-weapon/skip math, circuit breaker, idempotent report");
        } finally {
            NextGenProbeRuntime.resetForTests();
            Files.deleteIfExists(tmpOut);
        }
    }

    private static final class ProbeThreatD {}
    private static final class ProbeThreatShip {}
    private static Class<?> probeThreatRecord;

    private static synchronized Class<?> probeThreatRecord(Class<?> shipType) throws Exception {
        if (probeThreatRecord != null) return probeThreatRecord;
        String internalName = "io/combatturbo/agent/ProbeThreatRecord";
        String shipDesc = "L" + shipType.getName().replace('.', '/') + ";";
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V11, Opcodes.ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        String[][] layout = {
            {"\u00f400000", shipDesc},
            {"\u00d500000", "Z"},
            {"\u00d400000", "F"},
            {"o00000", "F"},
            {"return", "F"},
            {"Object", "F"},
            {"\u00d800000", "F"},
            {"\u00d200000", "F"}
        };
        for (String[] f : layout) cw.visitField(Opcodes.ACC_PUBLIC, f[0], f[1], null, null).visitEnd();
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(1, 1);
        mv.visitEnd();
        cw.visitEnd();
        probeThreatRecord = MethodHandles.lookup().defineClass(cw.toByteArray());
        return probeThreatRecord;
    }

    /**
     * P1-新4: the probe must read the lease code produced at the ThreatMemo branch source.
     * skipLookup=false busy-key and dirty-key misses are fallbacks; only the clean
     * skipLookup=true skip is a bypass.
     */
    private static void verifyThreatMemoLeaseAttribution(String outPath) throws Exception {
        NextGenProbeRuntime.resetForTests();
        NextGenProbeRuntime.setConfigForTests(1, true, outPath, 1500L);

        Class<?> recClass = probeThreatRecord(ProbeThreatShip.class);
        var ctor = ThreatMemo.class.getDeclaredConstructor(Class.class, Class.class, Class.class,
            boolean.class, boolean.class, boolean.class);
        ctor.setAccessible(true);

        ProbeThreatD d = new ProbeThreatD();
        var noSkip = (ThreatMemo) ctor.newInstance(ProbeThreatD.class, ProbeThreatShip.class,
            recClass, false, false, false);
        ProbeThreatShip s1 = new ProbeThreatShip(), s2 = new ProbeThreatShip(), s3 = new ProbeThreatShip();
        Object o1 = recClass.getDeclaredConstructor().newInstance();
        Object o2 = recClass.getDeclaredConstructor().newInstance();
        Object o3 = recClass.getDeclaredConstructor().newInstance();
        Map<Object, Object> clean = new HashMap<>();
        int miss = noSkip.begin(d, s1, o1, clean);
        need(miss == ThreatMemo.LEASE_MISS, "skipLookup=false first miss must return LEASE_MISS(1): " + miss);
        NextGenProbeRuntime.p3MemoBegin(miss);
        int busy = noSkip.begin(d, s2, o2, clean);
        need(busy == ThreatMemo.LEASE_FALLBACK, "skipLookup=false busy key must return LEASE_FALLBACK(2): " + busy);
        NextGenProbeRuntime.p3MemoBegin(busy);
        noSkip.end(miss, o1);
        noSkip.end(busy, o2);
        Map<Object, Object> dirty = new HashMap<>();
        dirty.put(new Object(), new Object());
        int dirtyMiss = noSkip.begin(d, s3, o3, dirty);
        need(dirtyMiss == ThreatMemo.LEASE_FALLBACK, "skipLookup=false dirty/foreign key must return LEASE_FALLBACK(2): " + dirtyMiss);
        NextGenProbeRuntime.p3MemoBegin(dirtyMiss);
        noSkip.end(dirtyMiss, o3);

        var skip = (ThreatMemo) ctor.newInstance(ProbeThreatD.class, ProbeThreatShip.class,
            recClass, false, false, true);
        ProbeThreatShip s4 = new ProbeThreatShip(), s5 = new ProbeThreatShip();
        Object o4 = recClass.getDeclaredConstructor().newInstance();
        Object o5 = recClass.getDeclaredConstructor().newInstance();
        int bypass = skip.begin(d, s4, o4, new HashMap<>());
        need(bypass == ThreatMemo.LEASE_SKIP_LOOKUP, "skipLookup=true clean exact-stock must return LEASE_SKIP_LOOKUP(3): " + bypass);
        NextGenProbeRuntime.p3MemoBegin(bypass);
        skip.end(bypass, o4);
        Map<Object, Object> skipDirty = new HashMap<>();
        skipDirty.put(new Object(), new Object());
        int skipFallback = skip.begin(d, s5, o5, skipDirty);
        need(skipFallback == ThreatMemo.LEASE_FALLBACK, "skipLookup=true dirty/foreign key must return LEASE_FALLBACK(2): " + skipFallback);
        NextGenProbeRuntime.p3MemoBegin(skipFallback);
        skip.end(skipFallback, o5);

        String json = NextGenProbeRuntime.buildSummaryJson();
        need(json.contains("\"memoHits\": 0")
            && json.contains("\"memoMisses\": 1")
            && json.contains("\"memoBypasses\": 1")
            && json.contains("\"memoFallbacks\": 3"),
            "Only skipLookup bypass may count as bypass; busy/dirty misses must be fallbacks: " + json);
    }

    public static void main(String[] args) throws Exception {
        Path coreDir = Path.of(args[0]);
        Path graphicsJar = args.length > 1 ? Path.of(args[1])
            : (VersionProfile.detect(ClassLoader.getSystemClassLoader()) == VersionProfile.RC8 ? Path.of(DEFAULT_GRAPHICS_JAR) : null);
        verifyDefaultOffContract();
        verifyRuntimeConstantPoolClean();
        verifyStackedRealJars(coreDir, graphicsJar);
        verifyRuntimeUnitTests();
        System.out.println("PASS NextGenProbeTests all checks");
    }
}
