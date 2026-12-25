package io.combatturbo.agent.ai;

import java.util.*;
import java.util.concurrent.*;

/**
 * Standalone adversarial negative & differential unit tests for:
 * <ul>
 *   <li>Part A: {@link ShipWeaponSummaryRuntime} (window-scoped conservative skipping,
 *       float-overflow safety, exact reportedMax write-back, trust boundary sentinels,
 *       NaN/Inf/extreme coordinates, non-weapon threat preservation, Wave 4 concurrency)</li>
 *   <li>Part B: {@link ThreatMemo} with {@code threatMemoSkipLookup=true} (100% scratch reuse,
 *       detach isolation, zero retained target references on clear)</li>
 * </ul>
 *
 * <p>Run directly with {@code java} (no JUnit required).
 */
public final class ShipWeaponSummaryTests {

    // -------------------------------------------------------------------------
    // Minimal faithful mock hierarchy mirroring RC8 & RC10 D$Oo, Ship, Weapon
    // -------------------------------------------------------------------------
    public interface FakeWeaponRangeModifier {}
    public interface FakeWeaponBaseRangeModifier {}
    public static final class VanillaRangeMod implements FakeWeaponRangeModifier {}
    public static final class VanillaRangeMod2 implements FakeWeaponRangeModifier {}
    public static final class VanillaBaseRangeMod implements FakeWeaponBaseRangeModifier {}
    public static final class ForeignModRangeListener implements FakeWeaponRangeModifier {}
    public static final class ForeignBaseRangeListener implements FakeWeaponBaseRangeModifier {}

    static final Set<String> STOCK_LISTENERS = Set.of(
            VanillaRangeMod.class.getName(),
            VanillaRangeMod2.class.getName(),
            VanillaBaseRangeMod.class.getName());

    public static class FakeListenerManager {
        final List<Object> rangeMods = new ArrayList<>();
        final List<Object> baseRangeMods = new ArrayList<>();

        public List<?> getListeners(Class<?> cls) {
            if (cls == FakeWeaponRangeModifier.class) return rangeMods;
            if (cls == FakeWeaponBaseRangeModifier.class) return baseRangeMods;
            return List.of();
        }
    }

    public enum FakeWeaponType { BALLISTIC, ENERGY, MISSILE }
    public enum FakeAIHints { DO_NOT_AIM, GUIDED_POOR, BOMB, PD, STRIKE }

    public interface FakeWeaponApi {
        float getRange();
        float getProjectileFadeRange();
        boolean isBeam();
        FakeWeaponType getType();
        boolean hasAIHint(FakeAIHints hint);
    }

    public static class FakeWeapon implements FakeWeaponApi {
        float range;
        float fadeRange;
        boolean beam;
        FakeWeaponType type;
        final EnumSet<FakeAIHints> hints;

        public FakeWeapon() {
            this(500f, 0f, false, FakeWeaponType.BALLISTIC);
        }

        public FakeWeapon(float range, float fadeRange, boolean beam, FakeWeaponType type, FakeAIHints... h) {
            this.range = range;
            this.fadeRange = fadeRange;
            this.beam = beam;
            this.type = type;
            this.hints = h.length == 0 ? EnumSet.noneOf(FakeAIHints.class) : EnumSet.copyOf(Arrays.asList(h));
        }

        public float getRange() { return range; }
        public float getProjectileFadeRange() { return fadeRange; }
        public boolean isBeam() { return beam; }
        public FakeWeaponType getType() { return type; }
        public boolean hasAIHint(FakeAIHints hint) { return hints.contains(hint); }
    }

    public static class FakeWeaponGroup {
        final List<FakeWeapon> weapons = new ArrayList<>();

        public List<FakeWeapon> getWeapons() { return weapons; }
    }

    static final class ForeignGroupSubclass extends FakeWeaponGroup {}

    public static class FakeShip {
        final FakeListenerManager lm = new FakeListenerManager();
        final List<FakeWeaponGroup> groups = new ArrayList<>();
        boolean hulk;
        boolean fighter;
        float collisionRadius = 50.0f;

        public FakeShip() {
            for (int i = 0; i < 7; i++) groups.add(new FakeWeaponGroup());
        }

        public FakeWeaponGroup getWeaponGroup(int idx) {
            return idx >= 0 && idx < groups.size() ? groups.get(idx) : null;
        }
        public boolean isHulk() { return hulk; }
        public boolean isFighter() { return fighter; }
        public FakeListenerManager getListenerManager() { return lm; }
        public float getCollisionRadius() { return collisionRadius; }
    }

    static final class ForeignShipSubclass extends FakeShip {}

    /** Exact configured ship class whose getListenerManager is missing (must be SENTINEL). */
    public static class FakeShipNoLM {
        final List<FakeWeaponGroup> groups = new ArrayList<>();

        public FakeShipNoLM() {
            for (int i = 0; i < 7; i++) groups.add(new FakeWeaponGroup());
        }
        public FakeWeaponGroup getWeaponGroup(int idx) {
            return idx >= 0 && idx < groups.size() ? groups.get(idx) : null;
        }
        public boolean isHulk() { return false; }
        public boolean isFighter() { return false; }
    }

    /** RC8-layout threat record matching ShipWeaponSummaryRuntime out layout. */
    static final class FakeOutRC8 {
        Object \u00f400000;        // target Ship
        boolean \u00d500000 = true; // flag
        float \u00d400000 = 0.0f;   // f0: reportedBeamMax
        float o00000 = 0.0f;        // f1: reportedMax
        float \u00d800000 = 0.0f;   // f4: total threat
        float \u00d200000 = 0.0f;   // f5: max dmg
        float Object = 1000.0f;
    }

    static final class ExactD {}

    // -------------------------------------------------------------------------
    // Stock formula reference oracle (mirrors D.java:605-690 exactly)
    // -------------------------------------------------------------------------
    static final class StockRef {
        float reportedMax;
        float reportedBeamMax;
        boolean anyWeaponInRange;

        void eval(FakeShip enemy, float dist, float rSum, float closingSpeed, boolean selfFrontShield, float initMax) {
            reportedMax = initMax;
            reportedBeamMax = 0.0f;
            anyWeaponInRange = false;
            for (int g = 0; g < 7; g++) {
                FakeWeaponGroup wg = enemy.getWeaponGroup(g);
                if (wg == null) continue;
                for (FakeWeapon w : wg.getWeapons()) {
                    float var26 = w.getRange();
                    float var27 = 1.0f;
                    if (selfFrontShield) {
                        var27 = 1.05f;
                        if (closingSpeed > 0.0f) {
                            var27 += 2.0f * closingSpeed / var26;
                        }
                    } else {
                        var27 = 1.05f;
                    }
                    if (enemy.isFighter()) {
                        var26 += 150.0f;
                        if (selfFrontShield) var26 += 250.0f;
                    }
                    boolean suppress = w.hasAIHint(FakeAIHints.GUIDED_POOR) || w.hasAIHint(FakeAIHints.DO_NOT_AIM);
                    if (!w.isBeam() && (w.getType() != FakeWeaponType.MISSILE || !suppress)) {
                        var26 += w.getProjectileFadeRange();
                    }
                    if (w.isBeam()) {
                        var27 = 1.0f;
                    }
                    var26 *= var27;
                    if ((w.getType() != FakeWeaponType.MISSILE || !suppress) && !w.hasAIHint(FakeAIHints.BOMB)) {
                        if (var26 / var27 > reportedMax) reportedMax = var26 / var27;
                        if (w.isBeam() && var26 / var27 > reportedBeamMax) reportedBeamMax = var26 / var27;
                    }
                    if (!(dist > var26 + rSum)) {
                        anyWeaponInRange = true;
                    }
                }
            }
        }
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAILED: " + msg);
    }

    private static void checkBits(float got, float want, String msg) {
        int g = Float.floatToRawIntBits(got);
        int w = Float.floatToRawIntBits(want);
        if (g != w) {
            throw new AssertionError("FAILED: " + msg + ": got " + got + " (0x" + Integer.toHexString(g)
                    + ") vs want " + want + " (0x" + Integer.toHexString(w) + ")");
        }
    }

    private static void configureRuntime() {
        ShipWeaponSummaryRuntime.resetStats();
        ShipWeaponSummaryRuntime.clearActive();
        ShipWeaponSummaryRuntime.setEnabledForTests(true);
        boolean ok = ShipWeaponSummaryRuntime.configure(
                FakeShip.class,
                FakeWeaponGroup.class,
                FakeWeaponApi.class,
                FakeOutRC8.class,
                STOCK_LISTENERS,
                FakeWeaponRangeModifier.class,
                FakeWeaponBaseRangeModifier.class);
        check(ok, "configure must accept exact fake classes/layout");
    }

    private static ShipWeaponSummaryRuntime.Snapshot buildActivate(List<?> ships) {
        ShipWeaponSummaryRuntime.Snapshot snap = ShipWeaponSummaryRuntime.build(ships);
        check(snap != null, "build must never return null");
        ShipWeaponSummaryRuntime.activate(snap);
        return snap;
    }

    // -------------------------------------------------------------------------
    // Test 1: Normal skip + exact reportedMax / reportedBeamMax write-back
    // -------------------------------------------------------------------------
    private static void testNormalSkipAndReportedFidelity() {
        configureRuntime();
        FakeShip enemy = new FakeShip();
        enemy.lm.rangeMods.add(new VanillaRangeMod());
        enemy.groups.get(0).weapons.add(new FakeWeapon(800f, 100f, false, FakeWeaponType.BALLISTIC));
        enemy.groups.get(1).weapons.add(new FakeWeapon(1000f, 0f, true, FakeWeaponType.ENERGY));
        enemy.groups.get(2).weapons.add(new FakeWeapon(2000f, 500f, false, FakeWeaponType.MISSILE, FakeAIHints.GUIDED_POOR));
        enemy.groups.get(3).weapons.add(new FakeWeapon(600f, 0f, true, FakeWeaponType.ENERGY, FakeAIHints.BOMB));

        buildActivate(List.of(enemy));

        FakeOutRC8 out = new FakeOutRC8();
        float dist = 5000f, rSum = 100f, closing = 100f;
        StockRef ref = new StockRef();
        ref.eval(enemy, dist, rSum, closing, true, 0f);
        check(!ref.anyWeaponInRange, "oracle confirms no weapon in range");
        boolean skipped = ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(enemy, out, dist, rSum, closing, true);
        check(skipped, "expected skip at dist=5000");
        checkBits(out.o00000, ref.reportedMax, "reportedMax mismatch");
        checkBits(out.\u00d400000, ref.reportedBeamMax, "reportedBeamMax mismatch");

        // Close enough to be inside range -> MUST NOT skip and MUST NOT modify out.
        FakeOutRC8 outClose = new FakeOutRC8();
        boolean skippedClose = ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(enemy, outClose, 1800f, rSum, closing, true);
        check(!skippedClose, "must NOT skip when within effective range");
        check(outClose.o00000 == 0f && outClose.\u00d400000 == 0f, "miss must leave out untouched");

        // Zero-weapon ship at finite distance > 1.0 + rSum -> safe skip
        FakeShip unarmed = new FakeShip();
        buildActivate(List.of(enemy, unarmed));
        FakeOutRC8 outUnarmed = new FakeOutRC8();
        check(ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(unarmed, outUnarmed, 200f, 100f, 50f, false),
                "unarmed ship beyond rSum+pad should skip");
        check(outUnarmed.o00000 == 0f && outUnarmed.\u00d400000 == 0f,
                "unarmed ship must keep reportedMax=0");

        System.out.println("[PASS] testNormalSkipAndReportedFidelity");
    }

    // -------------------------------------------------------------------------
    // Test 2: Adversarial negative - non-vanilla range listener / subclass / frozen
    // -------------------------------------------------------------------------
    private static void testForeignRangeListenerNeverSkips() {
        configureRuntime();
        Wave4IsolationRuntime.abortStaging();

        FakeShip vanilla = new FakeShip();
        vanilla.lm.rangeMods.add(new VanillaRangeMod());
        vanilla.groups.get(0).weapons.add(new FakeWeapon(500f, 0f, false, FakeWeaponType.BALLISTIC));

        FakeShip foreignRange = new FakeShip();
        foreignRange.lm.rangeMods.add(new ForeignModRangeListener());
        foreignRange.groups.get(0).weapons.add(new FakeWeapon(500f, 0f, false, FakeWeaponType.BALLISTIC));

        FakeShip foreignBase = new FakeShip();
        foreignBase.lm.baseRangeMods.add(new ForeignBaseRangeListener());
        foreignBase.groups.get(0).weapons.add(new FakeWeapon(500f, 0f, false, FakeWeaponType.BALLISTIC));

        FakeShip subclass = new ForeignShipSubclass();
        subclass.groups.get(0).weapons.add(new FakeWeapon(500f, 0f, false, FakeWeaponType.BALLISTIC));

        buildActivate(Arrays.asList(vanilla, foreignRange, foreignBase, subclass));

        check(ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(vanilla, new FakeOutRC8(), 10000f, 100f, 0f, false),
                "vanilla ship must NOT be punished by neighbor's foreign listener");
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(foreignRange, new FakeOutRC8(), 10000f, 100f, 0f, false),
                "foreign weapon-range listener ship must NEVER skip");
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(foreignBase, new FakeOutRC8(), 10000f, 100f, 0f, false),
                "foreign base-range listener ship must NEVER skip");
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(subclass, new FakeOutRC8(), 10000f, 100f, 0f, false),
                "Ship subclass must NEVER skip");
        check(ShipWeaponSummaryRuntime.queryConservativeBound(foreignRange, 0f, false) == Float.POSITIVE_INFINITY,
                "foreign listener sentinel must be POSITIVE_INFINITY");
        check(ShipWeaponSummaryRuntime.queryConservativeBound(foreignBase, 0f, false) == Float.POSITIVE_INFINITY,
                "foreign base listener sentinel must be POSITIVE_INFINITY");
        check(ShipWeaponSummaryRuntime.queryConservativeBound(subclass, 0f, false) == Float.POSITIVE_INFINITY,
                "subclass sentinel must be POSITIVE_INFINITY");

        // Even when staging marks the ship for a range freeze, the snapshot is built before the
        // frozen listener view is active; a stateful listener's getRange() cannot be proven equal
        // to the frozen value, so foreign-listener ships stay sentinels (never skip).
        Wave4IsolationRuntime.beginStaging();
        Wave4IsolationRuntime.noteListenerKinds(foreignRange, Wave4IsolationRuntime.KIND_RANGE);
        check(Wave4IsolationRuntime.willFreezeRange(foreignRange), "staging must mark foreignRange frozen");
        buildActivate(List.of(foreignRange));
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(foreignRange, new FakeOutRC8(), 10000f, 100f, 0f, false),
                "frozen foreign-listener ship must still be sentinel (snapshot reads getRange() before frozen view)");
        check(ShipWeaponSummaryRuntime.queryConservativeBound(foreignRange, 0f, false) == Float.POSITIVE_INFINITY,
                "frozen foreign-listener ship sentinel bound must be POSITIVE_INFINITY");
        Wave4IsolationRuntime.abortStaging();
        check(!Wave4IsolationRuntime.willFreezeRange(foreignRange), "staging must be cleared");

        System.out.println("[PASS] testForeignRangeListenerNeverSkips");
    }

    // -------------------------------------------------------------------------
    // Test 3: Unknown / mid-frame spawned ship MUST NOT skip
    // -------------------------------------------------------------------------
    private static void testUnknownAndMidFrameSpawnedShipNeverSkips() {
        configureRuntime();
        FakeShip known = new FakeShip();
        known.groups.get(0).weapons.add(new FakeWeapon(400f, 0f, false, FakeWeaponType.BALLISTIC));
        buildActivate(List.of(known));

        FakeShip spawnedMidFrame = new FakeShip();
        spawnedMidFrame.groups.get(0).weapons.add(new FakeWeapon(400f, 0f, false, FakeWeaponType.BALLISTIC));

        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(spawnedMidFrame, new FakeOutRC8(), 14000f, 100f, 0f, false),
                "mid-frame spawned ship missing from snapshot must NEVER skip");
        check(ShipWeaponSummaryRuntime.queryConservativeBound(spawnedMidFrame, 0f, false) == Float.POSITIVE_INFINITY,
                "missing ship bound must be POSITIVE_INFINITY");

        ShipWeaponSummaryRuntime.clearActive();
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(known, new FakeOutRC8(), 14000f, 100f, 0f, false),
                "after clearActive() no ship may skip");

        System.out.println("[PASS] testUnknownAndMidFrameSpawnedShipNeverSkips");
    }

    // -------------------------------------------------------------------------
    // Test 4: NaN / Infinity / extreme coordinates / invalid weapon stats / fuzz
    // -------------------------------------------------------------------------
    private static void testNanInfinityAndExtremeCoordsNeverSkip() {
        configureRuntime();
        FakeShip normal = new FakeShip();
        normal.groups.get(0).weapons.add(new FakeWeapon(800f, 100f, false, FakeWeaponType.BALLISTIC));

        FakeShip zeroRange = new FakeShip();
        zeroRange.groups.get(0).weapons.add(new FakeWeapon(0f, 100f, false, FakeWeaponType.BALLISTIC));

        FakeShip nanRange = new FakeShip();
        nanRange.groups.get(0).weapons.add(new FakeWeapon(Float.NaN, 100f, false, FakeWeaponType.BALLISTIC));

        FakeShip infFade = new FakeShip();
        infFade.groups.get(0).weapons.add(new FakeWeapon(500f, Float.POSITIVE_INFINITY, false, FakeWeaponType.BALLISTIC));

        FakeShip negFade = new FakeShip();
        negFade.groups.get(0).weapons.add(new FakeWeapon(500f, -1f, false, FakeWeaponType.BALLISTIC));

        buildActivate(Arrays.asList(normal, zeroRange, nanRange, infFade, negFade));

        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(normal, new FakeOutRC8(), Float.NaN, 100f, 0f, false), "NaN dist");
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(normal, new FakeOutRC8(), 10000f, Float.NaN, 0f, false), "NaN rSum");
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(normal, new FakeOutRC8(), 10000f, 100f, Float.NaN, false), "NaN closing");
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(normal, new FakeOutRC8(), Float.POSITIVE_INFINITY, 100f, 0f, false), "+Inf dist");
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(normal, new FakeOutRC8(), 10000f, 100f, Float.POSITIVE_INFINITY, true), "+Inf closing");
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(normal, new FakeOutRC8(), 1.0e30f, 1.0e30f, 0f, false), "extreme float32 near boundary");

        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(zeroRange, new FakeOutRC8(), 14000f, 100f, 0f, true), "zero range weapon");
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(nanRange, new FakeOutRC8(), 14000f, 100f, 0f, false), "NaN range weapon");
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(infFade, new FakeOutRC8(), 14000f, 100f, 0f, false), "Inf fade weapon");
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(negFade, new FakeOutRC8(), 14000f, 100f, 0f, false), "negative fade weapon");
        check(ShipWeaponSummaryRuntime.queryConservativeBound(negFade, 0f, false) == Float.POSITIVE_INFINITY,
                "negative fade sentinel");

        // Randomized differential oracle: 200x25 fixed-seed trials, exact reported bits on skip.
        Random rng = new Random(20261223L);
        FakeShip fuzz = new FakeShip();
        StockRef ref = new StockRef();
        for (int t = 0; t < 200; t++) {
            fuzz.fighter = rng.nextBoolean();
            for (FakeWeaponGroup g : fuzz.groups) g.weapons.clear();
            int wc = rng.nextInt(12);
            for (int w = 0; w < wc; w++) {
                float r = 50f + rng.nextFloat() * 3500f;
                float fade = rng.nextFloat() * 600f;
                boolean beam = rng.nextBoolean();
                FakeWeaponType ty = FakeWeaponType.values()[rng.nextInt(3)];
                List<FakeAIHints> hs = new ArrayList<>();
                if (rng.nextInt(5) == 0) hs.add(FakeAIHints.GUIDED_POOR);
                if (rng.nextInt(5) == 0) hs.add(FakeAIHints.DO_NOT_AIM);
                if (rng.nextInt(6) == 0) hs.add(FakeAIHints.BOMB);
                fuzz.groups.get(rng.nextInt(7)).weapons.add(
                        new FakeWeapon(r, fade, beam, ty, hs.toArray(new FakeAIHints[0])));
            }
            buildActivate(List.of(fuzz));
            for (int q = 0; q < 25; q++) {
                float dist = rng.nextFloat() * 14999f;
                float rSum = rng.nextFloat() * 500f;
                float closing = (rng.nextFloat() - 0.3f) * 800f;
                boolean front = rng.nextBoolean();
                FakeOutRC8 o = new FakeOutRC8();
                boolean skipped = ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(fuzz, o, dist, rSum, closing, front);
                ref.eval(fuzz, dist, rSum, closing, front, 0f);
                if (skipped) {
                    check(!ref.anyWeaponInRange, "FALSE NEGATIVE in fuzz trial " + t + "/" + q);
                    checkBits(o.o00000, ref.reportedMax, "reportedMax bit mismatch in fuzz trial " + t + "/" + q);
                    checkBits(o.\u00d400000, ref.reportedBeamMax, "reportedBeamMax bit mismatch in fuzz trial " + t + "/" + q);
                }
            }
        }

        System.out.println("[PASS] testNanInfinityAndExtremeCoordsNeverSkip (including 5000 fuzz trials, 0 false negatives, exact reported bits)");
    }

    // -------------------------------------------------------------------------
    // Test 5: Non-weapon threat (tactical system) preserved on skip
    // -------------------------------------------------------------------------
    private static void testNonWeaponThreatPreserved() {
        configureRuntime();
        FakeShip enemy = new FakeShip();
        enemy.groups.get(0).weapons.add(new FakeWeapon(400f, 0f, false, FakeWeaponType.BALLISTIC));
        buildActivate(List.of(enemy));

        FakeOutRC8 out = new FakeOutRC8();
        float systemThreat = 12.5f;
        float systemRange = 2200.0f;
        out.\u00d800000 = systemThreat;
        out.o00000 = systemRange;
        out.\u00d500000 = false;

        boolean skipped = ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(enemy, out, 5000f, 100f, 0f, false);
        check(skipped, "weapon loop should skip at dist=5000");
        check(out.\u00d800000 == systemThreat, "tactical system threat amount must be preserved");
        check(out.o00000 == systemRange, "higher tactical system threat range must NOT be overwritten by lower weapon range");
        check(!out.\u00d500000, "candidate flag=false from system threat must NOT be cleared on skip");

        System.out.println("[PASS] testNonWeaponThreatPreserved");
    }

    // -------------------------------------------------------------------------
    // Test 6: Wave 4 concurrent lock-free read + cleanup
    // -------------------------------------------------------------------------
    private static void testConcurrentReadAndCleanup() throws Exception {
        configureRuntime();
        List<FakeShip> fleet = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            FakeShip s = new FakeShip();
            s.groups.get(0).weapons.add(new FakeWeapon(500f + (i % 5) * 200f, 50f, (i & 1) == 0, FakeWeaponType.ENERGY));
            fleet.add(s);
        }
        buildActivate(fleet);

        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<Integer>> futs = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                final int tid = t;
                futs.add(pool.submit(() -> {
                    int skips = 0;
                    for (int i = 0; i < fleet.size(); i++) {
                        FakeOutRC8 o = new FakeOutRC8();
                        if (ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(
                                fleet.get((i + tid * 37) % fleet.size()), o, 9000f, 100f, 50f, (tid & 1) == 0)) {
                            skips++;
                        }
                    }
                    return skips;
                }));
            }
            for (Future<Integer> f : futs) {
                check(f.get() == fleet.size(), "all 200 ships should skip concurrently at dist=9000");
            }
        } finally {
            pool.shutdownNow();
        }
        ShipWeaponSummaryRuntime.clearActive();
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(fleet.get(0), new FakeOutRC8(), 9000f, 100f, 0f, false),
                "clearActive() must stop all skipping");

        System.out.println("[PASS] testConcurrentReadAndCleanup");
    }

    // -------------------------------------------------------------------------
    // Test 7: ThreatMemo with threatMemoSkipLookup=true
    //   Uses an exact runtime-defined RC8 D$Oo class generated with minimal bytecode
    //   so field name `return` matches ThreatMemo.Struct exactly.
    // -------------------------------------------------------------------------
    private static void testThreatMemoSkipLookup() throws Exception {
        Class<?> recCls = loadExactRC8Record();
        ThreatMemo memo = new ThreatMemo(ExactD.class, FakeShip.class, recCls, false, false, true);
        check(memo.isSkipLookup(), "skipLookup must be true");

        ExactD d = new ExactD();
        FakeShip ship1 = new FakeShip();
        FakeShip ship2 = new FakeShip();
        Map<Object, Object> vanillaMap = new HashMap<>();

        Object s1 = memo.scratchCore(d, ship1, vanillaMap);
        int lease1 = memo.beginCore(d, ship1, s1, vanillaMap);
        check(lease1 == io.combatturbo.agent.ai.ThreatMemo.LEASE_SKIP_LOOKUP, "skipLookup beginCore must return LEASE_SKIP_LOOKUP (direct compute without busy lease)");
        memo.putCore(vanillaMap, ship1, s1);
        check(vanillaMap.isEmpty(), "skipLookup putCore must NOT populate vanillaMap");
        memo.endCore(lease1, s1);
        Object detached1 = memo.detachCore(s1);
        check(detached1 != s1, "detachCore MUST allocate a fresh copy for scratch");
        memo.releaseScratchCore(s1);

        Object s2 = memo.scratchCore(d, ship2, vanillaMap);
        check(s2 == s1, "scratch MUST be reused 100% after releaseScratch");
        int lease2 = memo.beginCore(d, ship2, s2, vanillaMap);
        check(lease2 == io.combatturbo.agent.ai.ThreatMemo.LEASE_SKIP_LOOKUP, "second ship must also skip lookup with LEASE_SKIP_LOOKUP");
        memo.putCore(vanillaMap, ship2, s2);
        check(vanillaMap.isEmpty(), "vanillaMap must remain empty");
        memo.endCore(lease2, s2);
        memo.releaseScratchCore(s2);

        memo.clearCore(vanillaMap);
        java.lang.reflect.Field targetField = recCls.getDeclaredField("\u00f400000");
        targetField.setAccessible(true);
        check(targetField.get(s2) == null, "clearCore must null out scratch target reference");

        vanillaMap.put(ship1, detached1);
        Object outHit = recCls.getDeclaredConstructor().newInstance();
        int hitLease = memo.beginCore(d, ship1, outHit, vanillaMap);
        check(hitLease == 0, "pre-populated vanillaMap must still return cache hit (0)");

        ThreatMemo normalMemo = new ThreatMemo(ExactD.class, FakeShip.class, recCls, false, false, false);
        check(!normalMemo.isSkipLookup(), "normalMemo skipLookup must be false");
        Map<Object, Object> m2 = new HashMap<>();
        Object nOut = normalMemo.scratchCore(d, ship1, m2);
        int nl = normalMemo.beginCore(d, ship1, nOut, m2);
        check(nl == 1, "normalMemo first miss must return exclusive lease (1)");
        normalMemo.putCore(m2, ship1, nOut);
        normalMemo.endCore(nl, nOut);
        normalMemo.releaseScratchCore(nOut);
        Object nHit = normalMemo.scratchCore(d, ship1, m2);
        check(normalMemo.beginCore(d, ship1, nHit, m2) == 0, "normalMemo second lookup must hit (0)");

        System.out.println("[PASS] testThreatMemoSkipLookup (100% scratch reuse, detach isolation, zero ref leak)");
    }

    // -------------------------------------------------------------------------
    // Test 8: OBS4 window lifecycle (not activated / clearActive / window invariance)
    // -------------------------------------------------------------------------
    private static void testWindowLifecycleOBS4() {
        configureRuntime();
        FakeShip enemy = new FakeShip();
        FakeWeapon weapon = new FakeWeapon(500f, 0f, false, FakeWeaponType.BALLISTIC);
        enemy.groups.get(0).weapons.add(weapon);

        ShipWeaponSummaryRuntime.Snapshot snap = ShipWeaponSummaryRuntime.build(List.of(enemy));
        // Not activated yet: outside window must miss.
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(enemy, new FakeOutRC8(), 900f, 0f, 0f, false),
                "snapshot must not be active before activate()");
        check(ShipWeaponSummaryRuntime.queryConservativeBound(enemy, 0f, false) == Float.POSITIVE_INFINITY,
                "query before activate must miss");

        ShipWeaponSummaryRuntime.activate(snap);
        check(ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(enemy, new FakeOutRC8(), 900f, 0f, 0f, false),
                "activated snapshot range 500 must skip at dist=900");

        // Same ship object mutates to range=1200 while the window snapshot is still active.
        weapon.range = 1200f;
        check(ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(enemy, new FakeOutRC8(), 900f, 0f, 0f, false),
                "active snapshot value is invariant for the window until clearActive()");

        ShipWeaponSummaryRuntime.clearActive();
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(enemy, new FakeOutRC8(), 900f, 0f, 0f, false),
                "after clearActive() a mutated range=1200 ship must miss (vanilla loop)");

        // Activating null also clears.
        ShipWeaponSummaryRuntime.activate(snap);
        ShipWeaponSummaryRuntime.activate(null);
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(enemy, new FakeOutRC8(), 5000f, 0f, 0f, false),
                "activate(null) must clear active snapshot");

        // build(null) -> empty snapshot, no throw.
        ShipWeaponSummaryRuntime.Snapshot empty = ShipWeaponSummaryRuntime.build(null);
        check(empty != null, "build(null) must return empty snapshot");
        ShipWeaponSummaryRuntime.activate(empty);
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(enemy, new FakeOutRC8(), 5000f, 0f, 0f, false),
                "empty snapshot must miss");

        System.out.println("[PASS] testWindowLifecycleOBS4");
    }

    // -------------------------------------------------------------------------
    // Test 9: OBS5 float intermediate overflow (P0-02)
    // -------------------------------------------------------------------------
    private static void testFloatOverflowOBS5() {
        configureRuntime();
        FakeShip tiny = new FakeShip();
        tiny.groups.get(0).weapons.add(new FakeWeapon(1e-40f, 0f, false, FakeWeaponType.BALLISTIC));
        buildActivate(List.of(tiny));
        FakeOutRC8 out = new FakeOutRC8();
        boolean skipped = ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(tiny, out, 900f, 0f, 2f, true);
        check(!skipped, "OBS5: float 2*closing/minRaw overflows to +Inf -> must return false");
        check(out.o00000 == 0f && out.\u00d400000 == 0f, "OBS5 miss must leave out untouched");

        // Huge finite closing value likewise overflows 2*closing.
        FakeShip normal = new FakeShip();
        normal.groups.get(0).weapons.add(new FakeWeapon(500f, 0f, false, FakeWeaponType.BALLISTIC));
        buildActivate(List.of(normal));
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(normal, new FakeOutRC8(), 900f, 0f, Float.MAX_VALUE, true),
                "OBS5: 2*Float.MAX_VALUE overflow -> must return false");

        System.out.println("[PASS] testFloatOverflowOBS5");
    }

    // -------------------------------------------------------------------------
    // Test 10: OBS6 reportedMax 0 ULP exactness + negative fade no skip
    // -------------------------------------------------------------------------
    private static void testReportedMaxExactOBS6() {
        configureRuntime();
        FakeShip ship = new FakeShip();
        FakeWeapon w = new FakeWeapon(489f, 0f, false, FakeWeaponType.BALLISTIC);
        ship.groups.get(0).weapons.add(w);
        buildActivate(List.of(ship));

        FakeOutRC8 out = new FakeOutRC8();
        boolean skipped = ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(ship, out, 5000f, 0f, 0f, false);
        check(skipped, "OBS6 ship must skip at dist=5000");
        int bits = Float.floatToRawIntBits(out.o00000);
        check(bits == 0x43f47fff, "OBS6 reportedMax must be 0x43f47fff (488.99997f) but was 0x" + Integer.toHexString(bits)
                + " value=" + out.o00000);
        checkBits(out.o00000, 488.99997f, "OBS6 expected float value");
        check(out.\u00d400000 == 0f, "non-beam ship leaves reportedBeamMax untouched");

        // Negative fade -> whole ship SENTINEL, no skip, out untouched.
        FakeShip neg = new FakeShip();
        neg.groups.get(0).weapons.add(new FakeWeapon(489f, -0.5f, false, FakeWeaponType.BALLISTIC));
        buildActivate(List.of(neg));
        FakeOutRC8 outNeg = new FakeOutRC8();
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(neg, outNeg, 5000f, 0f, 0f, false),
                "negative fade must force SENTINEL and no skip");
        check(outNeg.o00000 == 0f && outNeg.\u00d400000 == 0f, "negative-fade miss must leave out untouched");

        System.out.println("[PASS] testReportedMaxExactOBS6");
    }

    // -------------------------------------------------------------------------
    // Test 11: P0-01/P1-05 trust boundary sentinels
    // -------------------------------------------------------------------------
    private static void testTrustBoundarySentinels() throws Exception {
        configureRuntime();

        // Non-exact WeaponGroup subclass -> SENTINEL.
        FakeShip badGroup = new FakeShip();
        badGroup.groups.set(0, new ForeignGroupSubclass());
        badGroup.groups.get(0).weapons.add(new FakeWeapon(500f, 0f, false, FakeWeaponType.BALLISTIC));
        buildActivate(List.of(badGroup));
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(badGroup, new FakeOutRC8(), 10000f, 100f, 0f, false),
                "non-exact WeaponGroup must be SENTINEL");
        check(ShipWeaponSummaryRuntime.queryConservativeBound(badGroup, 0f, false) == Float.POSITIVE_INFINITY,
                "non-exact WeaponGroup bound sentinel");

        // Foreign-code-source Weapon subclass (different ClassLoader) -> SENTINEL.
        Class<?> foreignWeaponClass = defineForeignWeaponSubclass();
        FakeWeapon foreignWeapon = (FakeWeapon) foreignWeaponClass.getDeclaredConstructor().newInstance();
        foreignWeapon.range = 500f;
        FakeShip badWeapon = new FakeShip();
        badWeapon.groups.get(0).weapons.add(foreignWeapon);
        buildActivate(List.of(badWeapon));
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(badWeapon, new FakeOutRC8(), 10000f, 100f, 0f, false),
                "foreign-classloader Weapon must be SENTINEL");
        check(ShipWeaponSummaryRuntime.queryConservativeBound(badWeapon, 0f, false) == Float.POSITIVE_INFINITY,
                "foreign Weapon bound sentinel");

        // Missing getListenerManager -> conservative SENTINEL.
        Wave4IsolationRuntime.abortStaging();
        ShipWeaponSummaryRuntime.clearActive();
        boolean ok = ShipWeaponSummaryRuntime.configure(
                FakeShipNoLM.class,
                FakeWeaponGroup.class,
                FakeWeaponApi.class,
                FakeOutRC8.class,
                STOCK_LISTENERS,
                FakeWeaponRangeModifier.class,
                FakeWeaponBaseRangeModifier.class);
        check(ok, "configure must accept ship class lacking getListenerManager");
        FakeShipNoLM noLm = new FakeShipNoLM();
        noLm.groups.get(0).weapons.add(new FakeWeapon(500f, 0f, false, FakeWeaponType.BALLISTIC));
        buildActivate(List.of(noLm));
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(noLm, new FakeOutRC8(), 10000f, 100f, 0f, false),
                "missing getListenerManager must be conservative SENTINEL");
        check(ShipWeaponSummaryRuntime.queryConservativeBound(noLm, 0f, false) == Float.POSITIVE_INFINITY,
                "missing getListenerManager bound sentinel");

        // Bad output layout / mismatched classes -> configure false (fail-closed).
        ShipWeaponSummaryRuntime.clearActive();
        boolean bad = ShipWeaponSummaryRuntime.configure(
                FakeShip.class, FakeWeaponGroup.class, FakeWeaponApi.class, Object.class,
                STOCK_LISTENERS, FakeWeaponRangeModifier.class, FakeWeaponBaseRangeModifier.class);
        check(!bad, "unresolvable output layout must fail configure");
        FakeShip afterFail = new FakeShip();
        afterFail.groups.get(0).weapons.add(new FakeWeapon(500f, 0f, false, FakeWeaponType.BALLISTIC));
        ShipWeaponSummaryRuntime.Snapshot snap = ShipWeaponSummaryRuntime.build(List.of(afterFail));
        ShipWeaponSummaryRuntime.activate(snap);
        check(!ShipWeaponSummaryRuntime.shouldSkipAndApplyReported(afterFail, new FakeOutRC8(), 10000f, 100f, 0f, false),
                "failed configure must leave runtime fail-closed");

        // Restore normal config for subsequent callers.
        configureRuntime();
        System.out.println("[PASS] testTrustBoundarySentinels");
    }

    private static final class ForeignDefiner extends ClassLoader {
        ForeignDefiner(ClassLoader parent) { super(parent); }
        Class<?> def(byte[] b) {
            return defineClass("io.combatturbo.agent.ai.ForeignWeaponSub", b, 0, b.length);
        }
    }

    private static Class<?> defineForeignWeaponSubclass() throws Exception {
        String internal = "io/combatturbo/agent/ai/ForeignWeaponSub";
        String superInternal = "io/combatturbo/agent/ai/ShipWeaponSummaryTests$FakeWeapon";
        byte[] bytes = simpleSubclassBytes(internal, superInternal);
        return new ForeignDefiner(ShipWeaponSummaryTests.class.getClassLoader()).def(bytes);
    }

    private static byte[] simpleSubclassBytes(String internal, String superInternal) throws Exception {
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream dos = new java.io.DataOutputStream(baos);
        List<byte[]> cp = new ArrayList<>();
        cp.add(null);
        cp.add(utf8(internal));          // 1
        cp.add(ref1(7, 1));               // 2
        cp.add(utf8(superInternal));     // 3
        cp.add(ref1(7, 3));               // 4
        cp.add(utf8("<init>"));          // 5
        cp.add(utf8("()V"));             // 6
        cp.add(ref2(12, 5, 6));          // 7
        cp.add(ref2(10, 4, 7));          // 8
        cp.add(utf8("Code"));            // 9
        dos.writeInt(0xCAFEBABE);
        dos.writeShort(0);
        dos.writeShort(55);
        dos.writeShort(cp.size());
        for (int i = 1; i < cp.size(); i++) dos.write(cp.get(i));
        dos.writeShort(0x0021);
        dos.writeShort(2);
        dos.writeShort(4);
        dos.writeShort(0); // interfaces
        dos.writeShort(0); // fields
        dos.writeShort(1); // methods
        dos.writeShort(0x0001);
        dos.writeShort(5);
        dos.writeShort(6);
        dos.writeShort(1);
        dos.writeShort(9);
        dos.writeInt(17);
        dos.writeShort(1);
        dos.writeShort(1);
        dos.writeInt(5);
        dos.writeByte(0x2A);
        dos.writeByte(0xB7);
        dos.writeShort(8);
        dos.writeByte(0xB1);
        dos.writeShort(0);
        dos.writeShort(0);
        dos.writeShort(0);
        return baos.toByteArray();
    }

    /**
     * Generates a minimal valid JVM class matching RC8 D$Oo's exact 8 field names (including `return`).
     */
    private static Class<?> loadExactRC8Record() throws Exception {
        String internalName = "io/combatturbo/agent/ai/GeneratedRC8Out";
        String shipDesc = "L" + FakeShip.class.getName().replace('.', '/') + ";";
        java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream dos = new java.io.DataOutputStream(baos);

        List<byte[]> cp = new ArrayList<>();
        cp.add(null);
        cp.add(utf8(internalName));
        cp.add(ref1(7, 1));
        cp.add(utf8("java/lang/Object"));
        cp.add(ref1(7, 3));
        cp.add(utf8("<init>"));
        cp.add(utf8("()V"));
        cp.add(ref2(12, 5, 6));
        cp.add(ref2(10, 4, 7));
        cp.add(utf8("Code"));

        String[][] fields = {
                {"\u00f400000", shipDesc},
                {"\u00d500000", "Z"},
                {"\u00d400000", "F"},
                {"o00000", "F"},
                {"return", "F"},
                {"Object", "F"},
                {"\u00d800000", "F"},
                {"\u00d200000", "F"},
        };
        int[][] fieldNameDescIdx = new int[fields.length][2];
        for (int i = 0; i < fields.length; i++) {
            fieldNameDescIdx[i][0] = cp.size();
            cp.add(utf8(fields[i][0]));
            fieldNameDescIdx[i][1] = cp.size();
            cp.add(utf8(fields[i][1]));
        }

        dos.writeInt(0xCAFEBABE);
        dos.writeShort(0);
        dos.writeShort(55);
        dos.writeShort(cp.size());
        for (int i = 1; i < cp.size(); i++) dos.write(cp.get(i));

        dos.writeShort(0x0021);
        dos.writeShort(2);
        dos.writeShort(4);
        dos.writeShort(0);

        dos.writeShort(fields.length);
        for (int i = 0; i < fields.length; i++) {
            dos.writeShort(0x0001);
            dos.writeShort(fieldNameDescIdx[i][0]);
            dos.writeShort(fieldNameDescIdx[i][1]);
            dos.writeShort(0);
        }

        dos.writeShort(1);
        dos.writeShort(0x0001);
        dos.writeShort(5);
        dos.writeShort(6);
        dos.writeShort(1);
        dos.writeShort(9);
        dos.writeInt(17);
        dos.writeShort(1);
        dos.writeShort(1);
        dos.writeInt(5);
        dos.writeByte(0x2A);
        dos.writeByte(0xB7);
        dos.writeShort(8);
        dos.writeByte(0xB1);
        dos.writeShort(0);
        dos.writeShort(0);

        dos.writeShort(0);
        byte[] bytes = baos.toByteArray();
        return java.lang.invoke.MethodHandles.lookup().defineClass(bytes);
    }

    private static byte[] utf8(String s) throws Exception {
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        java.io.DataOutputStream d = new java.io.DataOutputStream(b);
        d.writeByte(1);
        d.writeUTF(s);
        return b.toByteArray();
    }

    private static byte[] ref1(int tag, int idx) {
        return new byte[]{(byte) tag, (byte) (idx >>> 8), (byte) idx};
    }

    private static byte[] ref2(int tag, int a, int b) {
        return new byte[]{(byte) tag, (byte) (a >>> 8), (byte) a, (byte) (b >>> 8), (byte) b};
    }

    private static final String REALJAR_CHILD_PROP = "combatturbo.summary.realJarChild";

    public static void main(String[] args) throws Exception {
        if ("1".equals(System.getProperty(REALJAR_CHILD_PROP))) {
            if (args.length != 2) {
                throw new IllegalArgumentException("real-JAR child requires <starsector-core-dir> <combat_turbo.properties>");
            }
            io.combatturbo.agent.ShipWeaponSummaryRealJarTests.run(
                    java.nio.file.Path.of(args[0]), java.nio.file.Path.of(args[1]), new ShipWeaponSummaryPatch());
            return;
        }
        testNormalSkipAndReportedFidelity();
        testForeignRangeListenerNeverSkips();
        testUnknownAndMidFrameSpawnedShipNeverSkips();
        testNanInfinityAndExtremeCoordsNeverSkip();
        testNonWeaponThreatPreserved();
        testConcurrentReadAndCleanup();
        testThreatMemoSkipLookup();
        testWindowLifecycleOBS4();
        testFloatOverflowOBS5();
        testReportedMaxExactOBS6();
        testTrustBoundarySentinels();
        System.out.println("ALL 11 TEST GROUPS PASSED.");
        if (args.length == 2) {
            spawnRealJarChild(args);
        } else if (args.length == 0) {
            System.out.println("SKIP real-JAR stacked checks (pass <starsector-core-dir> <combat_turbo.properties>)");
        } else {
            throw new IllegalArgumentException("usage: [<starsector-core-dir> <combat_turbo.properties>]");
        }
    }

    /**
     * JDK 21 rejects Starsector's obfuscated (dot-containing) field/method names under -Xverify:all,
     * so the real-JAR dependency check runs in a child JVM with -Xverify:none. This is test-harness
     * only: the game's own JVM loads these classes normally.
     */
    private static void spawnRealJarChild(String[] args) throws Exception {
        String javaBin = java.nio.file.Path.of(System.getProperty("java.home"), "bin", "java").toString();
        List<String> cmd = new ArrayList<>();
        cmd.add(javaBin);
        cmd.add("-Xverify:none");
        cmd.add("-D" + REALJAR_CHILD_PROP + "=1");
        cmd.add("-cp");
        cmd.add(System.getProperty("java.class.path"));
        cmd.add(ShipWeaponSummaryTests.class.getName());
        cmd.add(args[0]);
        cmd.add(args[1]);
        Process p = new ProcessBuilder(cmd).inheritIO().start();
        int rc = p.waitFor();
        if (rc != 0) {
            throw new AssertionError("real-JAR child JVM failed with exit " + rc);
        }
    }
}
