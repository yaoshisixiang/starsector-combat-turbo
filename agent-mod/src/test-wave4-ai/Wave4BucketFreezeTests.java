package io.combatturbo.agent;

import io.combatturbo.agent.ai.Wave4IsolationRuntime;
import io.combatturbo.agent.ai.Wave4IsolationRuntime.Frame;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Regression tests for the three audit findings fixed in Wave4IsolationRuntime:
 * bucket-to-helper mask mapping (R2-02), nested freeze reentry lifecycle (P1-new1) and
 * the post-callback/publish budget check (P1-new2).
 *
 * <p>Runtime-only assertions run in this JVM. The real transformed CombatListenerUtil
 * fixture runs in a child JVM so the child-first definition of the patched game class
 * cannot collide with the parent's loader.
 */
public final class Wave4BucketFreezeTests {
    private Wave4BucketFreezeTests() {}

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static long bits(float value) {
        return ((long) Float.floatToRawIntBits(value)) & 0xFFFFFFFFL;
    }

    static void enable() {
        Wave4IsolationRuntime.clearAll();
        Wave4IsolationRuntime.setEnabledForTests(true);
        Wave4IsolationRuntime.resetRangeFreezeDegradedForTests();
        Wave4IsolationRuntime.setBudgetNanosForTests(50_000_000L);
        Wave4IsolationRuntime.setWeaponExtractorForTests(null);
    }

    static void disable() {
        Wave4IsolationRuntime.setWeaponExtractorForTests(null);
        Wave4IsolationRuntime.clearAll();
        Wave4IsolationRuntime.setEnabledForTests(false);
        Wave4IsolationRuntime.resetRangeFreezeDegradedForTests();
        Wave4IsolationRuntime.setBudgetNanosForTests(50_000_000L);
    }

    /** Raw bits written into frozen entries; covers NaN payloads, -0.0f and both infinities. */
    static final float[] HIT_VALUES = {
            Float.intBitsToFloat(0x7fc01234), -0.0f, Float.POSITIVE_INFINITY,
            Float.intBitsToFloat(0xffc01234), Float.NEGATIVE_INFINITY, 17.5f
    };

    static final int BUCKETS_ALL = Wave4IsolationRuntime.BUCKET_BASE | Wave4IsolationRuntime.BUCKET_RANGE;
    static final int HELPERS = 6;

    static void bucketMaskMapping() {
        check(Wave4IsolationRuntime.bucketMaskToHelperMask(0) == 0, "0 must map to 0");
        check(Wave4IsolationRuntime.bucketMaskToHelperMask(1) == 0x07, "base bucket must map to 0x07");
        check(Wave4IsolationRuntime.bucketMaskToHelperMask(2) == 0x38, "range bucket must map to 0x38");
        check(Wave4IsolationRuntime.bucketMaskToHelperMask(3) == 0x3F, "dual bucket must map to 0x3f");
        check(Wave4IsolationRuntime.bucketMaskToHelperMask(0x3F) == 0x3F, "ALL_BUCKETS must map to 0x3f");
        System.out.println("PASS W4-B-01 bucketMaskToHelperMask: 0->0, 1->0x07, 2->0x38, 3->0x3f");
    }

    /**
     * 3 buckets x 6 helpers x {frozen-table hit, missing-entry miss} = 36 combinations.
     * Trap rule: base 0x07 -> TTTMMM, range 0x38 -> MMMTTT, dual 0x3f -> TTTTTT.
     */
    static void bucketHelperMatrix() {
        enable();
        try {
            int combos = 0, hitLookups = 0, missingLookups = 0, trapped = 0;
            int[] buckets = {
                    Wave4IsolationRuntime.BUCKET_BASE,
                    Wave4IsolationRuntime.BUCKET_RANGE,
                    BUCKETS_ALL
            };
            for (int bucket : buckets) {
                Object ship = new Object(), weapon = new Object(), missingWeapon = new Object();
                Wave4IsolationRuntime.beginStaging();
                Wave4IsolationRuntime.noteListenerKinds(ship, Wave4IsolationRuntime.KIND_RANGE, bucket);
                Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of(weapon));
                AtomicInteger sourceCalls = new AtomicInteger();
                boolean ok = Wave4IsolationRuntime.freezeRanges(List.of(ship), (sh, w, h) -> {
                    sourceCalls.incrementAndGet();
                    return HIT_VALUES[h];
                });
                check(ok, "freeze failed for bucket " + bucket + ": " + Wave4IsolationRuntime.lastFallbackReason());
                int helperMask = Wave4IsolationRuntime.bucketMaskToHelperMask(bucket);
                check(sourceCalls.get() == Integer.bitCount(helperMask),
                        "bucket " + bucket + " freeze source calls " + sourceCalls.get()
                                + " expected " + Integer.bitCount(helperMask));
                check(Wave4IsolationRuntime.frozenRangeCount() == 1,
                        "bucket " + bucket + " frozen entry count " + Wave4IsolationRuntime.frozenRangeCount());
                check(!Wave4IsolationRuntime.rangeFreezeDegraded(), "bucket " + bucket + " freeze degraded");

                Frame f = Wave4IsolationRuntime.createFrameFromStaging();
                Wave4IsolationRuntime.publishFrame(f);
                Wave4IsolationRuntime.beginBatch(f, 1, new Object[]{ship});
                Wave4IsolationRuntime.bindWorker(f, 0);

                for (int h = 0; h < HELPERS; h++) {
                    boolean inBucket = (helperMask & (1 << h)) != 0;

                    // Frozen-table lookup (hit row): values only exist for helpers of this bucket.
                    long raw;
                    try {
                        raw = Wave4IsolationRuntime.lookupFrozenRangeBits(ship, weapon, h);
                    } catch (IllegalStateException unexpected) {
                        throw new AssertionError("frozen-table lookup trapped bucket=" + bucket + " h=" + h, unexpected);
                    }
                    if (inBucket) {
                        check(raw == bits(HIT_VALUES[h]),
                                "raw bits mismatch bucket=" + bucket + " h=" + h
                                        + " expected=0x" + Long.toHexString(bits(HIT_VALUES[h]))
                                        + " got=0x" + Long.toHexString(raw));
                    } else {
                        check(raw == -1L, "helper outside bucket must miss bucket=" + bucket + " h=" + h + " got " + raw);
                    }
                    hitLookups++;

                    // Missing-entry lookup (miss row): listener ship, unfrozen weapon.
                    boolean trap = trapped(ship, missingWeapon, h, "bucket=" + bucket + " h=" + h);
                    boolean expectedTrap = inBucket;
                    check(trap == expectedTrap, "miss trap mismatch bucket=" + bucket + " h=" + h
                            + " expected=" + (expectedTrap ? "T" : "M") + " got=" + (trap ? "T" : "M"));
                    missingLookups++;
                    if (trap) trapped++;
                    combos += 2;
                }

                Wave4IsolationRuntime.unbindWorker();
                Wave4IsolationRuntime.clearAll();
                check(!Wave4IsolationRuntime.FROZEN_ACTIVE && !Wave4IsolationRuntime.frameLeaked(),
                        "bucket " + bucket + " cleanup leaked");
            }
            check(combos == 36, "expected 36 hit/miss combinations, ran " + combos);
            check(hitLookups == 18 && missingLookups == 18, "hit/miss split " + hitLookups + "/" + missingLookups);
            check(trapped == 12, "expected 12 trapped misses (3+3+6), got " + trapped);
            System.out.println("PASS W4-B-02 36-combination matrix: base TTTMMM, range MMMTTT, dual TTTTTT; "
                    + "raw NaN/-0/Inf bits preserved; hit/miss lookups=" + hitLookups + "/" + missingLookups);
        } finally {
            disable();
        }
    }

    /** True when the lookup traps; false when it returns -1L (the only non-trap miss outcome). */
    static boolean trapped(Object ship, Object weapon, int helper, String label) {
        try {
            long got = Wave4IsolationRuntime.lookupFrozenRangeBits(ship, weapon, helper);
            check(got == -1L, "non-trapping miss must be -1L (" + label + "), got " + got);
            return false;
        } catch (IllegalStateException expected) {
            check(expected.getMessage() != null && expected.getMessage().contains("wave4 frozen range miss"),
                    "unexpected trap message (" + label + "): " + expected.getMessage());
            return true;
        }
    }

    /** P1-new1: paired outer lifecycle; no stale nested entry may be mistaken for a cycle. */
    static void freezeReentryLifecycle() {
        enable();
        try {
            // 1) Sibling repeated A->B lookups: same key twice in one callback and again in the next helper.
            Object shipA = new Object(), weaponA = new Object(), weaponB = new Object();
            AtomicInteger nested = new AtomicInteger();
            Wave4IsolationRuntime.beginStaging();
            Wave4IsolationRuntime.noteListenerKinds(shipA, Wave4IsolationRuntime.KIND_RANGE, BUCKETS_ALL);
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of(weaponA));
            boolean siblings = Wave4IsolationRuntime.freezeRanges(List.of(shipA), (sh, w, h) -> {
                if (h == 0) {
                    check(Wave4IsolationRuntime.lookupFrozenRangeBits(shipA, weaponB, 0) == -1L,
                            "first sibling A->B lookup must return -1");
                    nested.incrementAndGet();
                }
                if (h == 1) {
                    check(Wave4IsolationRuntime.lookupFrozenRangeBits(shipA, weaponB, 0) == -1L,
                            "second sibling A->B lookup must return -1");
                    check(Wave4IsolationRuntime.lookupFrozenRangeBits(shipA, weaponB, 0) == -1L,
                            "repeated sibling A->B lookup must return -1");
                    nested.incrementAndGet();
                    nested.incrementAndGet();
                }
                return 1f + h;
            });
            check(siblings, "sibling repeated A->B freeze failed: " + Wave4IsolationRuntime.lastFallbackReason());
            check(!Wave4IsolationRuntime.rangeFreezeDegraded(), "sibling repeated A->B must not degrade");
            check(nested.get() == 3, "sibling lookup count " + nested.get());
            check(Wave4IsolationRuntime.frozenRangeCount() == 1, "sibling freeze entry count " + Wave4IsolationRuntime.frozenRangeCount());

            // 2) Diamond shared dependency: A->B->D and A->C->D both query D, in one and across helpers.
            Object a = new Object(), wa = new Object(), b = new Object(), wb = new Object();
            Object c = new Object(), wc = new Object(), d = new Object(), wd = new Object();
            AtomicInteger diamondLookups = new AtomicInteger();
            Wave4IsolationRuntime.beginStaging();
            Wave4IsolationRuntime.noteListenerKinds(a, Wave4IsolationRuntime.KIND_RANGE, Wave4IsolationRuntime.BUCKET_BASE);
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of(wa));
            boolean diamond = Wave4IsolationRuntime.freezeRanges(List.of(a), (sh, w, h) -> {
                if (h == 0) {
                    check(Wave4IsolationRuntime.lookupFrozenRangeBits(b, wb, 0) == -1L, "diamond B lookup must be -1");
                    check(Wave4IsolationRuntime.lookupFrozenRangeBits(d, wd, 0) == -1L, "diamond D(B) lookup must be -1");
                    check(Wave4IsolationRuntime.lookupFrozenRangeBits(c, wc, 0) == -1L, "diamond C lookup must be -1");
                    check(Wave4IsolationRuntime.lookupFrozenRangeBits(d, wd, 0) == -1L, "diamond D(C) lookup must be -1");
                    diamondLookups.addAndGet(4);
                }
                if (h == 1) {
                    check(Wave4IsolationRuntime.lookupFrozenRangeBits(c, wc, 0) == -1L, "diamond C2 lookup must be -1");
                    check(Wave4IsolationRuntime.lookupFrozenRangeBits(d, wd, 0) == -1L, "diamond D2 lookup must be -1");
                    diamondLookups.addAndGet(2);
                }
                if (h == 2) {
                    check(Wave4IsolationRuntime.lookupFrozenRangeBits(d, wd, 0) == -1L, "diamond D3 lookup must be -1");
                    diamondLookups.addAndGet(1);
                }
                return 2f + h;
            });
            check(diamond, "diamond freeze failed: " + Wave4IsolationRuntime.lastFallbackReason());
            check(!Wave4IsolationRuntime.rangeFreezeDegraded(), "diamond freeze must not degrade");
            check(diamondLookups.get() == 7, "diamond lookup count " + diamondLookups.get());

            // 3) True cycles fail closed: A->B->A and A->A.
            Object cycleA = new Object(), cycleWA = new Object(), cycleWB = new Object();
            AtomicInteger cycleTraps = new AtomicInteger();
            Wave4IsolationRuntime.beginStaging();
            Wave4IsolationRuntime.noteListenerKinds(cycleA, Wave4IsolationRuntime.KIND_RANGE, BUCKETS_ALL);
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of(cycleWA));
            boolean cycleABA = Wave4IsolationRuntime.freezeRanges(List.of(cycleA), (sh, w, h) -> {
                if (h == 0) {
                    check(Wave4IsolationRuntime.lookupFrozenRangeBits(cycleA, cycleWB, 0) == -1L,
                            "A->B must evaluate before the cycle");
                    try {
                        Wave4IsolationRuntime.lookupFrozenRangeBits(cycleA, cycleWA, 0);
                        check(false, "A->B->A lookup did not throw");
                    } catch (IllegalStateException expected) {
                        cycleTraps.incrementAndGet();
                        throw expected;
                    }
                }
                return 1f;
            });
            check(!cycleABA, "A->B->A must fail closed");
            check(cycleTraps.get() == 1, "A->B->A trap count " + cycleTraps.get());
            check(Wave4IsolationRuntime.frozenRangeCount() == 0, "A->B->A published partial table");
            check(Wave4IsolationRuntime.rangeFreezeDegraded(), "A->B->A must set degraded");
            check(Wave4IsolationRuntime.lastFallbackReason().startsWith("rangeFreezeException:"),
                    "A->B->A fallback reason " + Wave4IsolationRuntime.lastFallbackReason());
            check(!Wave4IsolationRuntime.FROZEN_ACTIVE, "A->B->A leaked FROZEN_ACTIVE");

            Wave4IsolationRuntime.resetRangeFreezeDegradedForTests();
            Object selfShip = new Object(), selfWeapon = new Object();
            AtomicInteger selfTraps = new AtomicInteger();
            Wave4IsolationRuntime.beginStaging();
            Wave4IsolationRuntime.noteListenerKinds(selfShip, Wave4IsolationRuntime.KIND_RANGE, BUCKETS_ALL);
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of(selfWeapon));
            boolean cycleAA = Wave4IsolationRuntime.freezeRanges(List.of(selfShip), (sh, w, h) -> {
                if (h == 0) {
                    try {
                        Wave4IsolationRuntime.lookupFrozenRangeBits(selfShip, selfWeapon, 0);
                        check(false, "A->A lookup did not throw");
                    } catch (IllegalStateException expected) {
                        selfTraps.incrementAndGet();
                        throw expected;
                    }
                }
                return 1f;
            });
            check(!cycleAA, "A->A must fail closed");
            check(selfTraps.get() == 1, "A->A trap count " + selfTraps.get());
            check(Wave4IsolationRuntime.frozenRangeCount() == 0, "A->A published partial table");
            check(Wave4IsolationRuntime.rangeFreezeDegraded(), "A->A must set degraded");
            check(Wave4IsolationRuntime.lastFallbackReason().startsWith("rangeFreezeException:"),
                    "A->A fallback reason " + Wave4IsolationRuntime.lastFallbackReason());
            System.out.println("PASS W4-B-03 reentry lifecycle: sibling A->B repeated ok (degraded=false), "
                    + "diamond A->B->D/A->C->D ok, true cycles A->B->A and A->A fail closed (degraded=true)");
        } finally {
            disable();
        }
    }

    /** P1-new2: budget must be re-checked after each callback and before publishing the frozen table. */
    static void budgetTailAfterCallback() throws Exception {
        enable();
        try {
            Wave4IsolationRuntime.setBudgetNanosForTests(30_000_000L); // 30 ms
            Object ship = new Object(), weapon = new Object();
            Wave4IsolationRuntime.beginStaging();
            Wave4IsolationRuntime.noteListenerKinds(ship, Wave4IsolationRuntime.KIND_RANGE, BUCKETS_ALL);
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of(weapon));
            AtomicInteger calls = new AtomicInteger();
            long start = System.nanoTime();
            boolean ok = Wave4IsolationRuntime.freezeRanges(List.of(ship), (sh, w, h) -> {
                int n = calls.incrementAndGet();
                if (n == 6) Thread.sleep(50L); // first five return instantly; the sixth overruns the budget
                return 1f;
            });
            long elapsed = System.nanoTime() - start;
            check(!ok, "over-budget freeze must return false");
            check(calls.get() == 6, "expected 6 helper callbacks (5 instant + 1 sleeping), got " + calls.get()
                    + " elapsedMs=" + (elapsed / 1_000_000L));
            check(!Wave4IsolationRuntime.rangeFreezeDegraded(), "single budget failure must not permanently degrade");
            check(Wave4IsolationRuntime.firstDegradeReason().isEmpty(), "single overrun must not latch firstDegradeReason");
            check(Wave4IsolationRuntime.consecutiveBudgetFails() == 1, "consecutiveBudgetFails=" + Wave4IsolationRuntime.consecutiveBudgetFails());
            check(Wave4IsolationRuntime.budgetOverruns() >= 1L, "budgetOverruns must increment");
            check(Wave4IsolationRuntime.maxFreezeNanos() >= 30_000_000L, "maxFreezeNanos must record overrun");
            check("rangeFreezeBudget".equals(Wave4IsolationRuntime.lastFallbackReason()),
                    "fallback reason " + Wave4IsolationRuntime.lastFallbackReason());
            check(Wave4IsolationRuntime.frozenRangeCount() == 0, "partial frozen table published: "
                    + Wave4IsolationRuntime.frozenRangeCount());
            check(!Wave4IsolationRuntime.hasFrozenRangeEntry(ship, weapon), "partial entry visible");
            check(Wave4IsolationRuntime.lookupFrozenRangeBits(ship, weapon, 0) == -1L,
                    "failed freeze left a visible lookup value");
            check(!Wave4IsolationRuntime.FROZEN_ACTIVE, "budget failure leaked FROZEN_ACTIVE");
            check(elapsed >= 30_000_000L, "elapsed " + elapsed + "ns did not exceed the 30ms budget");
            boolean nextOk = Wave4IsolationRuntime.freezeRanges(List.of(ship), (sh, w, h) -> 1f);
            check(nextOk, "next normal frame after single budget overrun must succeed: " + Wave4IsolationRuntime.lastFallbackReason());
            check(Wave4IsolationRuntime.consecutiveBudgetFails() == 0, "success must reset consecutiveBudgetFails");
            System.out.println("PASS W4-B-04 budget tail: 6th callback sleep 50ms, freeze=false, degraded=false, "
                    + "no table published, next frame recovers (calls=" + calls.get() + ", elapsedMs=" + (elapsed / 1_000_000L) + ")");
        } finally {
            disable();
        }
    }

    // ---------------------------------------------------------------- real transformed CLU fixture
    static byte[] jarEntry(Path jar, String name) throws Exception {
        try (ZipFile z = new ZipFile(jar.toFile())) {
            ZipEntry e = z.getEntry(name);
            check(e != null, "missing JAR entry " + jar + "!" + name);
            try (InputStream in = z.getInputStream(e)) {
                return in.readAllBytes();
            }
        }
    }

    static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) return null;
        if (type == boolean.class) return Boolean.FALSE;
        if (type == byte.class) return Byte.valueOf((byte) 0);
        if (type == short.class) return Short.valueOf((short) 0);
        if (type == char.class) return Character.valueOf((char) 0);
        if (type == int.class) return Integer.valueOf(0);
        if (type == long.class) return Long.valueOf(0L);
        if (type == float.class) return Float.valueOf(0f);
        if (type == double.class) return Double.valueOf(0d);
        return null;
    }

    /** Foreign range listener that counts every callback and returns a recognizable value. */
    public static final class CountingRangeListener
            implements com.fs.starfarer.api.combat.listeners.WeaponRangeModifier {
        volatile int calls;
        volatile boolean throwOnCall;
        @Override public float getWeaponRangePercentMod(com.fs.starfarer.api.combat.ShipAPI ship,
                                                        com.fs.starfarer.api.combat.WeaponAPI weapon) {
            calls++;
            if (throwOnCall) throw new IllegalStateException("listener-boom");
            return 17f;
        }
        @Override public float getWeaponRangeMultMod(com.fs.starfarer.api.combat.ShipAPI ship,
                                                    com.fs.starfarer.api.combat.WeaponAPI weapon) {
            calls++;
            return 1.25f;
        }
        @Override public float getWeaponRangeFlatMod(com.fs.starfarer.api.combat.ShipAPI ship,
                                                    com.fs.starfarer.api.combat.WeaponAPI weapon) {
            calls++;
            return 33f;
        }
    }

    /** Read-only reentrant range listener that catches internal self-reentry exception and returns fallback 7f (R3-01). */
    public static final class SwallowingReentrantRangeListener
            implements com.fs.starfarer.api.combat.listeners.WeaponRangeModifier {
        final Method percentHelper;
        final ThreadLocal<Integer> depth = ThreadLocal.withInitial(() -> 0);
        volatile int caught;
        SwallowingReentrantRangeListener(Method percentHelper) { this.percentHelper = percentHelper; }
        @Override public float getWeaponRangePercentMod(com.fs.starfarer.api.combat.ShipAPI ship,
                                                        com.fs.starfarer.api.combat.WeaponAPI weapon) {
            int d = depth.get().intValue();
            if (d > 0) return 41f;
            depth.set(1);
            try {
                float nested = ((Float) percentHelper.invoke(null, ship, weapon)).floatValue();
                return nested + 1f;
            } catch (InvocationTargetException ite) {
                if (ite.getCause() instanceof IllegalStateException) {
                    caught++;
                    return 7f;
                }
                throw new RuntimeException(ite.getCause());
            } catch (IllegalStateException ise) {
                caught++;
                return 7f;
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            } finally {
                depth.set(0);
            }
        }
        @Override public float getWeaponRangeMultMod(com.fs.starfarer.api.combat.ShipAPI ship,
                                                    com.fs.starfarer.api.combat.WeaponAPI weapon) {
            return 1f;
        }
        @Override public float getWeaponRangeFlatMod(com.fs.starfarer.api.combat.ShipAPI ship,
                                                    com.fs.starfarer.api.combat.WeaponAPI weapon) {
            return 0f;
        }
    }

    /** Loader anchor for the child-first transformed CombatListenerUtil (stockHelperSource resolves via anchor's loader). */
    public static final class Anchor {
        public Anchor() {}
    }

    static void realCluRangeOnlyMiss(Path coreDir) throws Exception {
        String javaHome = System.getProperty("java.home");
        Path java = Path.of(javaHome, "bin", "java.exe");
        if (!Files.exists(java)) java = Path.of(javaHome, "bin", "java");
        check(Files.exists(java), "child java executable missing: " + java);
        List<String> cmd = new ArrayList<>();
        cmd.add(java.toString());
        cmd.add("-Xverify:all");
        cmd.add("-Dfile.encoding=UTF-8");
        cmd.add("-cp");
        cmd.add(System.getProperty("java.class.path"));
        cmd.add("io.combatturbo.agent.Wave4BucketFreezeTests$CluChild");
        cmd.add(coreDir.toAbsolutePath().toString());
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        boolean finished = p.waitFor(90, TimeUnit.SECONDS);
        if (!finished) {
            p.destroyForcibly();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            throw new AssertionError("real CLU child fixture timed out; output:\n" + out);
        }
        String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.exitValue();
        System.out.println(output);
        check(code == 0, "real CLU child fixture failed (exit " + code + "):\n" + output);
        check(output.contains("CLU_FIXTURE_OK"), "real CLU child did not reach success marker:\n" + output);
        check(output.contains("W4CLU profile="), "real CLU child did not report profile:\n" + output);
        System.out.println("PASS W4-B-05 real transformed CombatListenerUtil fixture: range-only missing entry traps "
                + "with 0 mod listener callbacks (RC8/RC10 child)");
    }

    /** Child JVM entry: transforms the real CombatListenerUtil, defines it child-first, runs it bound to a worker slot. */
    public static final class CluChild {
        private CluChild() {}

        static void expectTrap(Method method, Object ship, Object weapon, String label) throws Exception {
            try {
                method.invoke(null, ship, weapon);
            } catch (InvocationTargetException ite) {
                Throwable cause = ite.getCause();
                if (cause instanceof IllegalStateException ise && ise.getMessage() != null
                        && ise.getMessage().contains("wave4 frozen range miss")) {
                    return;
                }
                throw new AssertionError(label + " unexpected cause: " + cause, cause);
            }
            throw new AssertionError(label + " did not trap");
        }

        public static void main(String[] args) throws Exception {
            Path coreDir = Path.of(args[0]);
            ClassLoader sys = ClassLoader.getSystemClassLoader();
            VersionProfile profile = VersionProfile.detect(sys);
            check(profile != VersionProfile.UNKNOWN, "unknown game profile for " + coreDir);

            String internal = "com/fs/starfarer/api/combat/listeners/CombatListenerUtil";
            String binary = "com.fs.starfarer.api.combat.listeners.CombatListenerUtil";
            byte[] raw = jarEntry(coreDir.resolve("starfarer.api.jar"), internal + ".class");
            String anchorBinary = "io.combatturbo.agent.Wave4BucketFreezeTests$Anchor";
            byte[] anchorRaw;
            try (InputStream in = sys.getResourceAsStream(anchorBinary.replace('.', '/') + ".class")) {
                check(in != null, "missing Anchor class resource");
                anchorRaw = in.readAllBytes();
            }
            final byte[] anchorBytes = anchorRaw;
            Properties props = new Properties();
            props.setProperty("patch.listener-range-fastpath.enabled", "true");
            PatchEngine engine = new PatchEngine(new Config(props), List.of(new ListenerRangeFastpathPatch()));
            byte[] transformed = engine.transform(sys, internal, null, null, raw);
            check(transformed != null, "ListenerRangeFastpathPatch transform returned null for " + internal);
            check(ListenerRangeFastpathPatch.isApplied(sys), "listener patch did not commit for system loader");

            ClassLoader cl = new ClassLoader(sys) {
                @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                    if (!name.equals(binary) && !name.equals(anchorBinary)) return super.loadClass(name, resolve);
                    synchronized (getClassLoadingLock(name)) {
                        Class<?> c = findLoadedClass(name);
                        if (c == null) {
                            byte[] bytes = name.equals(binary) ? transformed : anchorBytes;
                            c = defineClass(name, bytes, 0, bytes.length);
                        }
                        if (resolve) resolveClass(c);
                        return c;
                    }
                }
            };
            Class<?> clu = cl.loadClass(binary);
            Object anchor = cl.loadClass(anchorBinary).getDeclaredConstructor().newInstance();
            Class<?> shipApi = Class.forName("com.fs.starfarer.api.combat.ShipAPI", false, sys);
            Class<?> weaponApi = Class.forName("com.fs.starfarer.api.combat.WeaponAPI", false, sys);
            Class<?> rangeIf = Class.forName("com.fs.starfarer.api.combat.listeners.WeaponRangeModifier", false, sys);
            Class<?> baseIf = Class.forName("com.fs.starfarer.api.combat.listeners.WeaponBaseRangeModifier", false, sys);
            Class<?> managerIf = Class.forName("com.fs.starfarer.api.combat.listeners.CombatListenerManagerAPI", false, sys);

            CountingRangeListener listener = new CountingRangeListener();
            Object manager = Proxy.newProxyInstance(sys, new Class<?>[]{managerIf},
                    (proxy, method, margs) -> defaultValue(method.getReturnType()));
            Object weapon = Proxy.newProxyInstance(sys, new Class<?>[]{weaponApi},
                    (proxy, method, margs) -> defaultValue(method.getReturnType()));
            Object otherWeapon = Proxy.newProxyInstance(sys, new Class<?>[]{weaponApi},
                    (proxy, method, margs) -> defaultValue(method.getReturnType()));
            Object ship = Proxy.newProxyInstance(sys, new Class<?>[]{shipApi}, (proxy, method, margs) -> {
                switch (method.getName()) {
                    case "getListeners": {
                        Class<?> asked = (Class<?>) margs[0];
                        if (asked == rangeIf) return List.of(listener);
                        if (asked == baseIf) return List.of();
                        return List.of();
                    }
                    case "hasListenerOfClass": {
                        Class<?> asked = (Class<?>) margs[0];
                        return Boolean.valueOf(asked == rangeIf);
                    }
                    case "getListenerManager":
                        return manager;
                    case "equals":
                        return Boolean.valueOf(proxy == margs[0]);
                    case "hashCode":
                        return Integer.valueOf(System.identityHashCode(proxy));
                    case "toString":
                        return "Wave4CluShipProxy";
                    default:
                        return defaultValue(method.getReturnType());
                }
            });

            Method[] helpers = new Method[HELPERS];
            for (int h = 0; h < helpers.length; h++) {
                helpers[h] = clu.getMethod(Wave4IsolationRuntime.HELPER_NAMES[h], shipApi, weaponApi);
            }

            // Staging: foreign range listener only, no frozen weapon entries -> missing entries.
            Wave4IsolationRuntime.clearAll();
            Wave4IsolationRuntime.setEnabledForTests(true);
            Wave4IsolationRuntime.resetRangeFreezeDegradedForTests();
            Wave4IsolationRuntime.setBudgetNanosForTests(50_000_000L);
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of());
            Wave4IsolationRuntime.beginStaging();
            Wave4IsolationRuntime.noteListenerKinds(ship, Wave4IsolationRuntime.KIND_RANGE,
                    Wave4IsolationRuntime.BUCKET_RANGE);
            boolean frozen = Wave4IsolationRuntime.freezeRanges(List.of(ship), (sh, w, h) -> 1f);
            check(frozen, "empty-weapon freeze failed: " + Wave4IsolationRuntime.lastFallbackReason());
            check(Wave4IsolationRuntime.frozenRangeCount() == 0, "expected no frozen entries");
            Frame frame = Wave4IsolationRuntime.createFrameFromStaging();
            Wave4IsolationRuntime.publishFrame(frame);
            Wave4IsolationRuntime.beginBatch(frame, 1, new Object[]{ship});
            Wave4IsolationRuntime.bindWorker(frame, 0);
            check(Wave4IsolationRuntime.FROZEN_ACTIVE, "beginBatch did not set FROZEN_ACTIVE");

            // Range-only bucket: helpers 3..5 must trap before any original body / listener callback.
            for (int h = 3; h < 6; h++) {
                expectTrap(helpers[h], ship, weapon, "range-only missing h=" + h);
                check(listener.calls == 0, "mod range listener callback on trapped helper h=" + h
                        + " count=" + listener.calls);
            }
            // Helpers 0..2 are outside the range-only bucket: no trap, original body runs with no base listeners.
            float[] baseDefaults = {0f, 1f, 0f};
            for (int h = 0; h < 3; h++) {
                float got = ((Float) helpers[h].invoke(null, ship, weapon)).floatValue();
                check(Float.floatToRawIntBits(got) == Float.floatToRawIntBits(baseDefaults[h]),
                        "base helper h=" + h + " default mismatch: expected " + baseDefaults[h] + " got " + got);
                check(listener.calls == 0, "base helper h=" + h + " unexpectedly invoked the range listener");
            }

            // Production freeze path via stockHelperSource: the transformed CLU is resolved through the anchor's
            // child-first loader, so the real helper entry hook runs with FREEZING true.
            Wave4IsolationRuntime.unbindWorker();
            Wave4IsolationRuntime.clearAll();
            Wave4IsolationRuntime.beginStaging();
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of(weapon));
            Wave4IsolationRuntime.noteListenerKinds(ship, Wave4IsolationRuntime.KIND_RANGE,
                    Wave4IsolationRuntime.BUCKET_RANGE);
            listener.calls = 0;
            listener.throwOnCall = true;
            boolean failedFreeze = Wave4IsolationRuntime.freezeRangesStock(List.of(ship), anchor);
            check(!failedFreeze, "throwing listener must make the stock freeze fail closed");
            check(Wave4IsolationRuntime.rangeFreezeDegraded(), "throwing listener freeze must set degraded");
            check(Wave4IsolationRuntime.frozenRangeCount() == 0, "throwing listener freeze published a table");
            check(Wave4IsolationRuntime.lastFallbackReason().contains("IllegalStateException"),
                    "throwing listener fallback " + Wave4IsolationRuntime.lastFallbackReason());
            check(listener.calls == 1, "throwing listener callback count " + listener.calls);
            check(!Wave4IsolationRuntime.FROZEN_ACTIVE, "failed stock freeze leaked FROZEN_ACTIVE");

            Wave4IsolationRuntime.resetRangeFreezeDegradedForTests();
            Wave4IsolationRuntime.beginStaging();
            Wave4IsolationRuntime.noteListenerKinds(ship, Wave4IsolationRuntime.KIND_RANGE,
                    Wave4IsolationRuntime.BUCKET_RANGE);
            listener.throwOnCall = false;
            listener.calls = 0;
            boolean stockFrozen = Wave4IsolationRuntime.freezeRangesStock(List.of(ship), anchor);
            check(stockFrozen, "stock freeze retry failed after exception: " + Wave4IsolationRuntime.lastFallbackReason());
            check(listener.calls == 3, "stock freeze should invoke three range helpers on the owner thread, got "
                    + listener.calls);
            check(Wave4IsolationRuntime.frozenRangeCount() == 1, "stock freeze entry count "
                    + Wave4IsolationRuntime.frozenRangeCount());
            Frame stockFrame = Wave4IsolationRuntime.createFrameFromStaging();
            Wave4IsolationRuntime.publishFrame(stockFrame);
            Wave4IsolationRuntime.beginBatch(stockFrame, 1, new Object[]{ship});
            Wave4IsolationRuntime.bindWorker(stockFrame, 0);
            check(Wave4IsolationRuntime.lookupFrozenRangeBits(ship, weapon, 3) == bits(17f),
                    "stock frozen percent bits mismatch");
            check(Wave4IsolationRuntime.lookupFrozenRangeBits(ship, weapon, 4) == bits(1.25f),
                    "stock frozen mult bits mismatch");
            check(Wave4IsolationRuntime.lookupFrozenRangeBits(ship, weapon, 5) == bits(33f),
                    "stock frozen flat bits mismatch");
            check(listener.calls == 3, "stock frozen wave lookups invoked the mod listener: " + listener.calls);
            expectTrap(helpers[3], ship, otherWeapon, "stock frozen missing entry h=3");
            check(listener.calls == 3, "stock frozen missing-entry trap leaked a mod callback: " + listener.calls);

            // Dual bucket: all six helpers trap and the listener stays at 0.
            Wave4IsolationRuntime.unbindWorker();
            Wave4IsolationRuntime.clearAll();
            listener.calls = 0;
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of());
            Wave4IsolationRuntime.beginStaging();
            Wave4IsolationRuntime.noteListenerKinds(ship, Wave4IsolationRuntime.KIND_RANGE, BUCKETS_ALL);
            frozen = Wave4IsolationRuntime.freezeRanges(List.of(ship), (sh, w, h) -> 1f);
            check(frozen, "dual empty freeze failed: " + Wave4IsolationRuntime.lastFallbackReason());
            Frame dual = Wave4IsolationRuntime.createFrameFromStaging();
            Wave4IsolationRuntime.publishFrame(dual);
            Wave4IsolationRuntime.beginBatch(dual, 1, new Object[]{ship});
            Wave4IsolationRuntime.bindWorker(dual, 0);
            for (int h = 0; h < 6; h++) {
                expectTrap(helpers[h], ship, weapon, "dual missing h=" + h);
                check(listener.calls == 0, "dual trap h=" + h + " leaked listener callback count=" + listener.calls);
            }

            // Positive control: without the frozen view the same transformed helper does call the listener.
            Wave4IsolationRuntime.unbindWorker();
            Wave4IsolationRuntime.clearAll();
            check(!Wave4IsolationRuntime.FROZEN_ACTIVE, "clearAll left FROZEN_ACTIVE true");
            int before = listener.calls;
            float live = ((Float) helpers[3].invoke(null, ship, weapon)).floatValue();
            check(live == 17f, "unfrozen positive control expected 17.0 got " + live);
            check(listener.calls == before + 1, "unfrozen positive control callback count " + (listener.calls - before));

            // R3-01: read-only reentrant listener catches self-reentry IllegalStateException and returns 7.0f;
            // freezer must STILL abort without publishing 7.0f, set degraded, and leave unfrozen path returning 42.0f.
            SwallowingReentrantRangeListener swallow = new SwallowingReentrantRangeListener(helpers[3]);
            Object reentrantShip = Proxy.newProxyInstance(sys, new Class<?>[]{shipApi}, (proxy, method, margs) -> {
                switch (method.getName()) {
                    case "getListeners": {
                        Class<?> asked = (Class<?>) margs[0];
                        return asked == rangeIf ? List.of(swallow) : List.of();
                    }
                    case "hasListenerOfClass":
                        return Boolean.valueOf(margs[0] == rangeIf);
                    case "getListenerManager":
                        return manager;
                    case "equals":
                        return Boolean.valueOf(proxy == margs[0]);
                    case "hashCode":
                        return Integer.valueOf(System.identityHashCode(proxy));
                    case "toString":
                        return "Wave4CluReentrantShipProxy";
                    default:
                        return defaultValue(method.getReturnType());
                }
            });
            float liveReentrant = ((Float) helpers[3].invoke(null, reentrantShip, weapon)).floatValue();
            check(Float.floatToRawIntBits(liveReentrant) == Float.floatToRawIntBits(42f),
                    "R3-01 unfrozen reentrant listener expected 42.0 got " + liveReentrant);
            check(swallow.caught == 0, "R3-01 unfrozen path should not catch reentry exception: " + swallow.caught);

            Wave4IsolationRuntime.resetRangeFreezeDegradedForTests();
            Wave4IsolationRuntime.clearAll();
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of(weapon));
            Wave4IsolationRuntime.beginStaging();
            Wave4IsolationRuntime.noteListenerKinds(reentrantShip, Wave4IsolationRuntime.KIND_RANGE,
                    Wave4IsolationRuntime.BUCKET_RANGE);
            boolean swallowedFreeze = Wave4IsolationRuntime.freezeRangesStock(List.of(reentrantShip), anchor);
            check(!swallowedFreeze, "R3-01 swallowed self-reentry must fail closed and NOT publish 7.0f");
            check(swallow.caught == 1, "R3-01 expected listener to catch reentry exception once, got " + swallow.caught);
            check(Wave4IsolationRuntime.rangeFreezeDegraded(), "R3-01 swallowed self-reentry must set degraded");
            check(Wave4IsolationRuntime.frozenRangeCount() == 0, "R3-01 must not publish partial table");
            check("rangeFreezeSelfReentry".equals(Wave4IsolationRuntime.lastFallbackReason()),
                    "R3-01 unexpected fallback reason: " + Wave4IsolationRuntime.lastFallbackReason());
            check("rangeFreezeSelfReentry".equals(Wave4IsolationRuntime.firstDegradeReason()),
                    "R3-01 firstDegradeReason: " + Wave4IsolationRuntime.firstDegradeReason());
            check(!Wave4IsolationRuntime.FROZEN_ACTIVE, "R3-01 leaked FROZEN_ACTIVE");
            boolean degradedAgain = Wave4IsolationRuntime.freezeRangesStock(List.of(reentrantShip), anchor);
            check(!degradedAgain, "R3-01 degraded short-circuit must return false");
            check("rangeFreezeDegraded".equals(Wave4IsolationRuntime.lastFallbackReason()),
                    "R3-01 degraded lastFallback: " + Wave4IsolationRuntime.lastFallbackReason());
            check("rangeFreezeSelfReentry".equals(Wave4IsolationRuntime.firstDegradeReason()),
                    "R3-01 firstDegradeReason overwritten: " + Wave4IsolationRuntime.firstDegradeReason());
            float afterFallback = ((Float) helpers[3].invoke(null, reentrantShip, weapon)).floatValue();
            check(Float.floatToRawIntBits(afterFallback) == Float.floatToRawIntBits(42f),
                    "R3-01 post-fallback path must still return 42.0 got " + afterFallback);

            Wave4IsolationRuntime.setWeaponExtractorForTests(null);
            Wave4IsolationRuntime.setEnabledForTests(false);
            System.out.println("W4CLU profile=" + profile + " core=" + coreDir
                    + " rangeOnlyTraps=3 dualTraps=6 modCallbacks=0 positiveControlCallbacks="
                    + (listener.calls - before) + " r301SwallowedFallback=42.0");
            System.out.println("CLU_FIXTURE_OK");
        }
    }

    public static void run(Path coreDir) throws Exception {
        bucketMaskMapping();
        bucketHelperMatrix();
        freezeReentryLifecycle();
        budgetTailAfterCallback();
        realCluRangeOnlyMiss(coreDir);
        System.out.println("PASS Wave4BucketFreezeTests complete: mapping + 36 matrix + sibling/diamond/cycles "
                + "+ budget tail + real transformed CLU trap");
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("usage: <starsector-core dir>");
        run(Path.of(args[0]));
    }
}
