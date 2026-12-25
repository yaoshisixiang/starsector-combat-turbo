package io.combatturbo.agent.ai;

import io.combatturbo.agent.VersionProfile;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.Function;

/**
 * Wave 4 per-ship isolation runtime (breakout #1).
 *
 * <p>Generic mechanism only: no third-party mod class name is ever referenced.
 *
 * <p>Range view: ships whose range listeners are not the three stock vanilla listeners are frozen
 * on the owner thread before the parallel wave, per (ship, weapon) identity and only for the
 * listener bucket (WeaponBaseRangeModifier vs WeaponRangeModifier) that actually has a foreign
 * listener. The patched CombatListenerUtil helpers first check {@link #FROZEN_ACTIVE}; only while
 * frozen or while a parallel wave is running do they consult {@link #lookupFrozenRangeBits}.
 * A miss returns {@code -1L}; any hit (including a legitimate NaN, -0.0f or infinity) returns raw
 * float bits masked into a non-negative long. During a wave a miss for a ship whose queried bucket
 * carries a foreign listener trips the wave; the mod callback is never entered on a worker.
 *
 * <p>Flags view: {@link #lookupFrozenAiFlags} serves the per-frame read-only snapshot of foreign
 * AI ships' {@code ShipwideAIFlags} to the patched {@code Ship.getAIFlags()} entry.
 *
 * <p>Deferred system AI: the patch keeps the original invokeinterface; it asks
 * {@link #tryDeferSystemAi} first, which decides exclusively by the current worker slot's
 * mark (never by the target argument) and snapshots the vector coordinates. Owner-thread replay
 * uses the exact interface MethodHandle configured by the patch.
 *
 * <p>The constant pool of this class must not contain game class references.
 */
public final class Wave4IsolationRuntime {
    private Wave4IsolationRuntime() {}

    public static final String ENABLE_PROPERTY = "combatturbo.wave4.perShipIsolation";
    public static final String BUDGET_PROPERTY = "combatturbo.wave4.rangeFreezeBudgetMs";
    public static final String MAX_CONSECUTIVE_BUDGET_FAILS_PROPERTY = "combatturbo.wave4.rangeFreezeMaxConsecutiveBudgetFails";
    public static final int DEFAULT_MAX_CONSECUTIVE_BUDGET_FAILS = 8;
    public static final String DEFERRED_PATCH_ID = "wave4-ai-deferred-system-ai";
    public static final String ERROR_HULLS_PROPERTY = "io.combatturbo.diag.errorHulls";
    private static final int MAX_ERROR_HULLS = 64;
    private static final java.util.Set<String> ERROR_HULL_IDS = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.concurrent.ConcurrentLinkedQueue<String> ERROR_HULL_RECORDS = new java.util.concurrent.ConcurrentLinkedQueue<>();

    /** Pure-reflection slowpath recorder; never throws and introduces zero game-class constant-pool refs. */
    public static void recordErrorHull(Object ship, Throwable error) {
        if (ship == null || ERROR_HULL_IDS.size() >= MAX_ERROR_HULLS) return;
        try {
            Object spec = ship.getClass().getMethod("getHullSpec").invoke(ship);
            if (spec == null) return;
            Object rawId = spec.getClass().getMethod("getHullId").invoke(spec);
            if (!(rawId instanceof String id) || id.isBlank()) return;
            String hullId = sanitizeErrorField(id, 64);
            if (hullId.isEmpty() || !ERROR_HULL_IDS.add(hullId)) return;
            String exName = error == null ? "Unknown" : sanitizeErrorField(error.getClass().getSimpleName(), 48);
            String msg = error == null ? "" : sanitizeErrorField(error.getMessage(), 120);
            ERROR_HULL_RECORDS.add(hullId + "|" + exName + "|" + msg);
            System.setProperty(ERROR_HULLS_PROPERTY, String.join("\n", ERROR_HULL_RECORDS));
        } catch (Throwable ignored) {}
    }

    public static void clearErrorHulls() {
        ERROR_HULL_IDS.clear();
        ERROR_HULL_RECORDS.clear();
        System.clearProperty(ERROR_HULLS_PROPERTY);
    }

    private static String sanitizeErrorField(String raw, int maxLen) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder sb = new StringBuilder(Math.min(raw.length(), maxLen));
        boolean prevSpace = false;
        for (int i = 0; i < raw.length() && sb.length() < maxLen; i++) {
            char c = raw.charAt(i);
            if (c == '|' || c == '\r' || c == '\n' || c == '\t') c = ' ';
            if (c == ' ') {
                if (prevSpace || sb.length() == 0) continue;
                prevSpace = true;
            } else prevSpace = false;
            sb.append(c);
        }
        int len = sb.length();
        while (len > 0 && sb.charAt(len - 1) == ' ') len--;
        sb.setLength(len);
        return sb.toString();
    }

    // 0..2 are the base range helpers, 3..5 the range helpers (CombatListenerUtil order).
    static final int BASE_PERCENT = 0, BASE_MULT = 1, BASE_FLAT = 2,
            RANGE_PERCENT = 3, RANGE_MULT = 4, RANGE_FLAT = 5, HELPERS = 6, ALL_BUCKETS = 0x3F;
    public static final String[] HELPER_NAMES = {
            "getWeaponBaseRangePercentMod", "getWeaponBaseRangeMultMod", "getWeaponBaseRangeFlatMod",
            "getWeaponRangePercentMod", "getWeaponRangeMultMod", "getWeaponRangeFlatMod"
    };

    public static final int KIND_RANGE = 1, KIND_OP = 2, KIND_UNSAFE = 4;
    /** Listener-bucket bits for range prefetch: 1 = WeaponBaseRangeModifier (helpers 0..2), 2 = WeaponRangeModifier (helpers 3..5). */
    public static final int BUCKET_BASE = 1, BUCKET_RANGE = 2;

    /**
     * Pure mapping from the 2-bit listener-bucket mask (1 = base, 2 = range) to the 6-bit
     * helper mask. Base helpers are 0..2 (0x07), range helpers are 3..5 (0x38).
     * This is the only place the two encodings meet.
     */
    public static int bucketMaskToHelperMask(int bucketMask) {
        return ((bucketMask & 1) != 0 ? 0x07 : 0) | ((bucketMask & 2) != 0 ? 0x38 : 0);
    }

    /** Fast-path gate read by patched CombatListenerUtil helpers and Ship.getAIFlags. */
    public static volatile boolean FROZEN_ACTIVE;
    /** Marker returned when the flags read view does not apply; the patched method falls through. */
    public static final Object NO_FLAGS_SNAPSHOT = new Object();
    /** Marker stored for a foreign AI ship whose live getAIFlags() returned null. */
    public static final Object NULL_FLAGS_SENTINEL = new Object();

    private static boolean parseEnabledDefaultTrue(String raw){return raw==null||raw.isBlank()||!"false".equalsIgnoreCase(raw.trim());}
    private static volatile boolean enabled = parseEnabledDefaultTrue(System.getProperty(ENABLE_PROPERTY));
    private static volatile boolean deferredPatchApplied;
    private static volatile long budgetNanos = parseBudget(System.getProperty(BUDGET_PROPERTY, "2.0"));
    private static volatile int maxConsecutiveBudgetFails = parseMaxConsecutiveBudgetFails(
            System.getProperty(MAX_CONSECUTIVE_BUDGET_FAILS_PROPERTY, String.valueOf(DEFAULT_MAX_CONSECUTIVE_BUDGET_FAILS)));

    private static long parseBudget(String raw) {
        try {
            double ms = Double.parseDouble(raw.trim());
            if (!(ms > 0.0) || Double.isNaN(ms) || Double.isInfinite(ms)) return 2_000_000L;
            return (long) (ms * 1_000_000.0);
        } catch (RuntimeException bad) {
            return 2_000_000L;
        }
    }

    private static int parseMaxConsecutiveBudgetFails(String raw) {
        try {
            int n = Integer.parseInt(raw.trim());
            return n > 0 ? n : DEFAULT_MAX_CONSECUTIVE_BUDGET_FAILS;
        } catch (RuntimeException bad) {
            return DEFAULT_MAX_CONSECUTIVE_BUDGET_FAILS;
        }
    }

    public static void refreshConfiguration() {
        enabled = parseEnabledDefaultTrue(System.getProperty(ENABLE_PROPERTY));
        budgetNanos = parseBudget(System.getProperty(BUDGET_PROPERTY, "2.0"));
        maxConsecutiveBudgetFails = parseMaxConsecutiveBudgetFails(
                System.getProperty(MAX_CONSECUTIVE_BUDGET_FAILS_PROPERTY, String.valueOf(DEFAULT_MAX_CONSECUTIVE_BUDGET_FAILS)));
    }

    public static boolean enabled() { return enabled; }
    public static boolean isEnabled() { return enabled; }
    public static void setEnabledForTests(boolean value) {
        enabled = value;
        if (!value) {
            freezeDegraded = false;
            firstDegradeReason = "";
            CONSECUTIVE_BUDGET_FAILS.set(0);
            maxConsecutiveBudgetFails = DEFAULT_MAX_CONSECUTIVE_BUDGET_FAILS;
        }
    }
    public static void setBudgetNanosForTests(long nanos) { budgetNanos = nanos > 0L ? nanos : 1L; }
    public static long budgetNanos() { return budgetNanos; }
    public static void setMaxConsecutiveBudgetFailsForTests(int value) { maxConsecutiveBudgetFails = value > 0 ? value : 1; }
    public static int maxConsecutiveBudgetFails() { return maxConsecutiveBudgetFails; }
    public static void markDeferredPatchApplied(boolean applied) { deferredPatchApplied = applied; }
    public static boolean deferredPatchApplied() { return deferredPatchApplied; }
    /** True only when both the isolation property and the opt-in BasicShipAI deferral patch are committed. */
    public static boolean systemAiDeferralActive() { return enabled && deferredPatchApplied; }

    // ------------------------------------------------------------------ staging state
    private static final class Staging {
        final IdentityHashMap<Object, Boolean> rangeTraps = new IdentityHashMap<>();
        final IdentityHashMap<Object, Boolean> blockedShips = new IdentityHashMap<>();
        final IdentityHashMap<Object, Boolean> unsafeShips = new IdentityHashMap<>();
        final IdentityHashMap<Object, Boolean> deferredShips = new IdentityHashMap<>();
        final IdentityHashMap<Object, Integer> buckets = new IdentityHashMap<>();
        void clear() {
            rangeTraps.clear(); blockedShips.clear(); unsafeShips.clear();
            deferredShips.clear(); buckets.clear();
        }
    }

    private static final ThreadLocal<Staging> STAGING = new ThreadLocal<>();
    private static volatile Frame publishedFrame;
    private static volatile IdentityHashMap<Object, IdentityHashMap<Object, FrozenWeaponEntry>> frozenRanges;
    private static volatile IdentityHashMap<Object, Object> frozenForeignFlags;
    private static volatile IdentityHashMap<Object, Boolean> foreignAiShips;
    private static final ThreadLocal<Boolean> FREEZING = new ThreadLocal<>();
    /** One-shot allowance for the outer CombatListenerUtil call made by stockHelperSource during freeze. */
    private static final ThreadLocal<Boolean> FREEZE_OUTER_CALL = new ThreadLocal<>();
    private static final ThreadLocal<ArrayList<Object[]>> REENTRY = new ThreadLocal<>();
    /** Latched abort reason for the active freezeRanges call even if a listener catches and swallows the exception. */
    private static final ThreadLocal<String> FREEZE_ABORT_REASON = new ThreadLocal<>();
    private static final ThreadLocal<Frame> BOUND = new ThreadLocal<>();
    private static final ThreadLocal<Integer> SLOT = new ThreadLocal<>();
    private static volatile Function<Object, List<Object>> weaponExtractorForTests;
    private static volatile String lastFallback = "";
    private static volatile String firstDegradeReason = "";
    private static volatile long lastFreezeNanos;
    private static volatile boolean freezeDegraded;
    private static final java.util.concurrent.atomic.AtomicInteger CONSECUTIVE_BUDGET_FAILS = new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicLong MAX_FREEZE_NANOS = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.LongAdder STAT_FREEZE_OK = new java.util.concurrent.atomic.LongAdder();
    private static final java.util.concurrent.atomic.LongAdder STAT_FREEZE_FAIL = new java.util.concurrent.atomic.LongAdder();
    private static final java.util.concurrent.atomic.LongAdder STAT_BUDGET_OVERRUNS = new java.util.concurrent.atomic.LongAdder();
    private static final java.util.concurrent.atomic.LongAdder STAT_FREEZE_NANOS = new java.util.concurrent.atomic.LongAdder();
    private static final java.util.concurrent.atomic.LongAdder STAT_DEFERRED_REPLAYED = new java.util.concurrent.atomic.LongAdder();

    private static void updateMaxFreezeNanos(long elapsed) {
        long prev = MAX_FREEZE_NANOS.get();
        while (elapsed > prev && !MAX_FREEZE_NANOS.compareAndSet(prev, elapsed)) {
            prev = MAX_FREEZE_NANOS.get();
        }
    }

    private static void latchDegraded(String reason) {
        if (!freezeDegraded) {
            firstDegradeReason = reason == null ? "" : reason;
            freezeDegraded = true;
        } else if (firstDegradeReason.isEmpty() && reason != null && !reason.isEmpty()) {
            firstDegradeReason = reason;
        }
    }

    public static String statsLine() {
        return "enabled=" + enabled + " deferredActive=" + systemAiDeferralActive()
                + " freezeOk=" + STAT_FREEZE_OK.sum() + " freezeFail=" + STAT_FREEZE_FAIL.sum()
                + " budgetOverruns=" + STAT_BUDGET_OVERRUNS.sum()
                + " freezeTotalMs=" + String.format(java.util.Locale.ROOT, "%.2f", STAT_FREEZE_NANOS.sum() / 1_000_000.0)
                + " maxFreezeMs=" + String.format(java.util.Locale.ROOT, "%.2f", MAX_FREEZE_NANOS.get() / 1_000_000.0)
                + " freezeDegraded=" + freezeDegraded + " firstDegradeReason=" + firstDegradeReason
                + " lastFallback=" + lastFallback
                + " deferredReplayed=" + STAT_DEFERRED_REPLAYED.sum();
    }

    public static String lastFallbackReason() { return lastFallback; }
    public static String firstDegradeReason() { return firstDegradeReason; }
    public static long lastFreezeNanos() { return lastFreezeNanos; }
    public static long maxFreezeNanos() { return MAX_FREEZE_NANOS.get(); }
    public static long budgetOverruns() { return STAT_BUDGET_OVERRUNS.sum(); }
    public static int consecutiveBudgetFails() { return CONSECUTIVE_BUDGET_FAILS.get(); }
    public static boolean rangeFreezeDegraded() { return freezeDegraded; }
    public static void resetRangeFreezeDegradedForTests() {
        freezeDegraded = false;
        firstDegradeReason = "";
        CONSECUTIVE_BUDGET_FAILS.set(0);
    }

    public static void beginStaging() {
        Staging s = STAGING.get();
        if (s == null) { s = new Staging(); STAGING.set(s); }
        s.clear();
        lastFallback = "";
        lastFreezeNanos = 0L;
        // A previous frame must never leak its publish into this one.
        frozenRanges = null;
        frozenForeignFlags = null;
        foreignAiShips = null;
        publishedFrame = null;
        FROZEN_ACTIVE = false;
    }

    public static void noteListenerKinds(Object ship, int kinds) {
        noteListenerKinds(ship, kinds, -1);
    }

    /**
     * @param bucketMask -1 means "unknown, conservatively all 6"; otherwise bit 1 = base range bucket,
     *                   bit 2 = range bucket (foreign listeners only).
     */
    public static void noteListenerKinds(Object ship, int kinds, int bucketMask) {
        Staging s = STAGING.get();
        if (s == null || ship == null) return;
        if ((kinds & KIND_UNSAFE) != 0) {
            s.unsafeShips.put(ship, Boolean.TRUE);
            s.blockedShips.put(ship, Boolean.TRUE);
            return;
        }
        if ((kinds & KIND_RANGE) != 0) {
            s.rangeTraps.put(ship, Boolean.TRUE);
            if (bucketMask >= 0) s.buckets.put(ship, bucketMask);
        }
        if ((kinds & KIND_OP) != 0) s.blockedShips.put(ship, Boolean.TRUE);
    }

    /** A ship with any foreign range listener can be frozen as a receiver, even if it also has OP listeners. */
    public static boolean willFreezeRange(Object ship) {
        Staging s = STAGING.get();
        return s != null && ship != null && s.rangeTraps.containsKey(ship) && !s.unsafeShips.containsKey(ship);
    }

    /** True when any ship's listener classification was unreadable; prepare must fall back to serial. */
    public static boolean hasUnsafeReceiver() {
        Staging s = STAGING.get();
        return s != null && !s.unsafeShips.isEmpty();
    }

    public static void markNeedsDeferredSystemAi(Object ship) {
        Staging s = STAGING.get();
        if (s != null && ship != null) s.deferredShips.put(ship, Boolean.TRUE);
    }

    public static boolean isMarkedDeferred(Object ship) {
        Staging s = STAGING.get();
        return s != null && ship != null && s.deferredShips.containsKey(ship);
    }

    public static void abortStaging() {
        Staging s = STAGING.get();
        if (s != null) s.clear();
        STAGING.remove();
        frozenRanges = null;
        frozenForeignFlags = null;
        foreignAiShips = null;
        publishedFrame = null;
        FROZEN_ACTIVE = false;
        FREEZING.remove();
        FREEZE_OUTER_CALL.remove();
        REENTRY.remove();
        FREEZE_ABORT_REASON.remove();
    }

    // ------------------------------------------------------------------ range freeze
    /** One helper invocation source. Production uses the CombatListenerUtil static helpers. */
    @FunctionalInterface
    public interface HelperSource {
        float invoke(Object ship, Object weapon, int helperIndex) throws Throwable;
    }

    private static final class FrozenWeaponEntry {
        final float[] values = new float[HELPERS];
        int mask;
    }

    private static boolean budgetExceeded(long start) {
        return budgetNanos <= 1L || (System.nanoTime() - start) >= budgetNanos;
    }

    private static boolean budgetFail(long start) {
        long elapsed = System.nanoTime() - start;
        lastFallback = "rangeFreezeBudget";
        frozenRanges = null;
        lastFreezeNanos = elapsed;
        STAT_FREEZE_FAIL.increment();
        STAT_BUDGET_OVERRUNS.increment();
        STAT_FREEZE_NANOS.add(elapsed);
        updateMaxFreezeNanos(elapsed);
        if (CONSECUTIVE_BUDGET_FAILS.incrementAndGet() >= maxConsecutiveBudgetFails) {
            latchDegraded("rangeFreezeBudget");
        }
        return false;
    }

    private static boolean abortedFail(long start, String reason) {
        long elapsed = System.nanoTime() - start;
        lastFallback = reason;
        latchDegraded(reason);
        frozenRanges = null;
        lastFreezeNanos = elapsed;
        STAT_FREEZE_FAIL.increment();
        STAT_FREEZE_NANOS.add(elapsed);
        updateMaxFreezeNanos(elapsed);
        return false;
    }

    /** Push one frozen outer helper invocation. Always paired with popReentry in freezeRanges' finally. */
    private static void pushReentry(Object ship, Object weapon, int helper) {
        ArrayList<Object[]> stack = REENTRY.get();
        if (stack == null) { stack = new ArrayList<>(); REENTRY.set(stack); }
        stack.add(new Object[]{ship, weapon, Integer.valueOf(helper)});
    }

    private static void popReentry() {
        ArrayList<Object[]> stack = REENTRY.get();
        if (stack != null && !stack.isEmpty()) stack.remove(stack.size() - 1);
    }

    private static boolean reentryContains(Object ship, Object weapon, int helper) {
        ArrayList<Object[]> stack = REENTRY.get();
        if (stack == null) return false;
        for (int i = stack.size() - 1; i >= 0; i--) {
            Object[] key = stack.get(i);
            if (key[0] == ship && key[1] == weapon && ((Integer) key[2]).intValue() == helper) return true;
        }
        return false;
    }

    /**
     * Wave-front freeze. Returns false when the budget trips, an exception occurs, or a true
     * self-reentrant range query is observed. No half-built table is ever published.
     */
    public static boolean freezeRanges(List<Object> ships, HelperSource source) {
        long start = System.nanoTime();
        if (freezeDegraded) {
            lastFallback = "rangeFreezeDegraded";
            lastFreezeNanos = 0L;
            frozenRanges = null;
            return false;
        }
        if (ships == null || source == null) {
            lastFallback = "rangeFreezeException:nullInput";
            lastFreezeNanos = System.nanoTime() - start;
            frozenRanges = null;
            return false;
        }
        IdentityHashMap<Object, IdentityHashMap<Object, FrozenWeaponEntry>> built = new IdentityHashMap<>();
        boolean previousActive = FROZEN_ACTIVE;
        FREEZING.set(Boolean.TRUE);
        REENTRY.set(new ArrayList<>());
        FREEZE_ABORT_REASON.remove();
        FROZEN_ACTIVE = true;
        Object currentShip = null;
        try {
            if (budgetExceeded(start)) return budgetFail(start);
            Staging staging = STAGING.get();
            for (Object ship : ships) {
                if (ship == null) continue;
                currentShip = ship;
                if (budgetExceeded(start)) return budgetFail(start);
                List<Object> weapons;
                Function<Object, List<Object>> extractor = weaponExtractorForTests;
                weapons = extractor != null ? extractor.apply(ship) : DualLaneGate.freezeWeapons(ship);
                if (budgetExceeded(start)) return budgetFail(start);
                if (weapons == null) {
                    return abortedFail(start, "rangeFreezeException:noWeapons");
                }
                int helperMask = ALL_BUCKETS;
                if (staging != null && staging.buckets.containsKey(ship)) {
                    helperMask = bucketMaskToHelperMask(staging.buckets.get(ship).intValue());
                }
                for (Object weapon : weapons) {
                    if (weapon == null) {
                        return abortedFail(start, "rangeFreezeException:nullWeapon");
                    }
                    if (budgetExceeded(start)) return budgetFail(start);
                    FrozenWeaponEntry entry = new FrozenWeaponEntry();
                    for (int h = 0; h < HELPERS; h++) {
                        int bit = 1 << h;
                        if ((helperMask & bit) == 0) continue;
                        if (budgetExceeded(start)) return budgetFail(start);
                        pushReentry(ship, weapon, h);
                        try {
                            entry.values[h] = source.invoke(ship, weapon, h);
                        } finally {
                            popReentry();
                        }
                        String abort = FREEZE_ABORT_REASON.get();
                        if (abort != null) return abortedFail(start, abort);
                        if (budgetExceeded(start)) return budgetFail(start);
                        entry.mask |= bit;
                    }
                    IdentityHashMap<Object, FrozenWeaponEntry> inner = built.get(ship);
                    if (inner == null) { inner = new IdentityHashMap<>(); built.put(ship, inner); }
                    inner.put(weapon, entry);
                }
            }
            String finalAbort = FREEZE_ABORT_REASON.get();
            if (finalAbort != null) return abortedFail(start, finalAbort);
            if (budgetExceeded(start)) return budgetFail(start);
            frozenRanges = built; // volatile release
            lastFallback = "";
            CONSECUTIVE_BUDGET_FAILS.set(0);
            long elapsed = System.nanoTime() - start;
            lastFreezeNanos = elapsed;
            STAT_FREEZE_OK.increment();
            STAT_FREEZE_NANOS.add(elapsed);
            updateMaxFreezeNanos(elapsed);
            return true;
        } catch (Throwable failure) {
            recordErrorHull(currentShip, failure);
            return abortedFail(start, "rangeFreezeException:" + failure.getClass().getSimpleName());
        } finally {
            FROZEN_ACTIVE = previousActive;
            FREEZING.remove();
            FREEZE_OUTER_CALL.remove();
            REENTRY.remove();
            FREEZE_ABORT_REASON.remove();
        }
    }

    /**
     * Raw-bits lookup used by the six patched CombatListenerUtil helpers.
     * Miss = -1L. Hit = raw float bits masked into a non-negative long.
     */
    public static final class FrozenRangeMissException extends IllegalStateException { private final Object ship; public FrozenRangeMissException(Object ship) { super("wave4 frozen range miss for listener ship"); this.ship = ship; } public Object ship() { return ship; } } private static final IdentityHashMap<Object, Boolean> QUARANTINED_SHIPS = new IdentityHashMap<>(); private static volatile boolean hasQuarantinedShips; public static void quarantineShip(Object ship) { if (ship == null) return; synchronized (QUARANTINED_SHIPS) { QUARANTINED_SHIPS.put(ship, Boolean.TRUE); hasQuarantinedShips = true; } } public static boolean isShipQuarantined(Object ship) { if (!hasQuarantinedShips || ship == null) return false; synchronized (QUARANTINED_SHIPS) { return QUARANTINED_SHIPS.containsKey(ship); } } public static void clearQuarantinedShips() { synchronized (QUARANTINED_SHIPS) { QUARANTINED_SHIPS.clear(); hasQuarantinedShips = false; } } public static long lookupFrozenRangeBits(Object ship, Object weapon, int helperIndex) {
        if (helperIndex < 0 || helperIndex >= HELPERS) return -1L;
        if (FREEZING.get() == Boolean.TRUE) {
            if (FREEZE_OUTER_CALL.get() == Boolean.TRUE) {
                FREEZE_OUTER_CALL.set(Boolean.FALSE);
                return -1L;
            }
            if (ship != null && weapon != null && reentryContains(ship, weapon, helperIndex)) {
                FREEZE_ABORT_REASON.set("rangeFreezeSelfReentry");
                throw new IllegalStateException("wave4 range freeze self-reentry");
            }
            // Legal non-cyclic nested query: let the original helper evaluate. Only frozen outer
            // calls are pushed (paired with popReentry in freezeRanges' finally), so a returned
            // sibling query leaves no stale entry that could be mistaken for a cycle later.
            return -1L;
        }
        IdentityHashMap<Object, IdentityHashMap<Object, FrozenWeaponEntry>> table = frozenRanges;
        if (table != null && ship != null && weapon != null) {
            IdentityHashMap<Object, FrozenWeaponEntry> inner = table.get(ship);
            if (inner != null) {
                FrozenWeaponEntry entry = inner.get(weapon);
                if (entry != null && (entry.mask & (1 << helperIndex)) != 0) {
                    return ((long) Float.floatToRawIntBits(entry.values[helperIndex])) & 0xFFFFFFFFL;
                }
            }
        }
        Frame frame = BOUND.get();
        if (FROZEN_ACTIVE && frame != null && frame == publishedFrame && ship != null) {
            // shipBuckets stores the 6-bit helper mask (bucketMaskToHelperMask applied at frame creation).
            Integer helperMask = frame.shipBuckets.get(ship);
            if (helperMask != null && (helperMask.intValue() & (1 << helperIndex)) != 0) {
                FrozenRangeMissException ex = new FrozenRangeMissException(ship);
                recordErrorHull(ship, ex);
                throw ex;
            }
        }
        return -1L;
    }

    /** Legacy convenience lookup: frozen value or NaN when not hit. */
    public static float frozenRange(Object ship, Object weapon, int helperIndex) {
        long bits = lookupFrozenRangeBits(ship, weapon, helperIndex);
        return bits < 0L ? Float.NaN : Float.intBitsToFloat((int) bits);
    }

    /** Production helper source backed by the stock CombatListenerUtil static methods. */
    private static final ClassValue<Method[]> HELPER_METHODS = new ClassValue<>() {
        @Override protected Method[] computeValue(Class<?> anchor) {
            try {
                Class<?> util = Class.forName("com.fs.starfarer.api.combat.listeners.CombatListenerUtil",
                        false, anchor.getClassLoader());
                if (util.getClassLoader() != anchor.getClassLoader()) {
                    throw new IllegalStateException("CombatListenerUtil loader mismatch");
                }
                Method[] out = new Method[HELPERS];
                for (int i = 0; i < HELPERS; i++) {
                    Method match = null;
                    try { match = util.getMethod(HELPER_NAMES[i], shipClassOf(anchor), weaponClassOf(anchor)); }
                    catch (ReflectiveOperationException|RuntimeException missing) { match = null; }
                    if (match == null) throw new IllegalStateException("missing range helper " + HELPER_NAMES[i]);
                    if (!Modifier.isStatic(match.getModifiers()) || match.getReturnType() != float.class)
                        throw new IllegalStateException("bad range helper " + HELPER_NAMES[i]);
                    match.setAccessible(true);
                    out[i] = match;
                }
                return out;
            } catch (ReflectiveOperationException ex) {
                throw new IllegalStateException(ex);
            }
        }
    };
    private static final ClassValue<Class<?>> SHIP_API=new ClassValue<>() {
        @Override protected Class<?> computeValue(Class<?> anchor) {
            try { return Class.forName("com.fs.starfarer.api.combat.ShipAPI",false,anchor.getClassLoader()); }
            catch (ClassNotFoundException ex) { throw new IllegalStateException(ex); }
        }
    };
    private static final ClassValue<Class<?>> WEAPON_API=new ClassValue<>() {
        @Override protected Class<?> computeValue(Class<?> anchor) {
            try { return Class.forName("com.fs.starfarer.api.combat.WeaponAPI",false,anchor.getClassLoader()); }
            catch (ClassNotFoundException ex) { throw new IllegalStateException(ex); }
        }
    };
    private static Class<?> shipClassOf(Class<?> anchor){ return SHIP_API.get(anchor); }
    private static Class<?> weaponClassOf(Class<?> anchor){ return WEAPON_API.get(anchor); }

    public static HelperSource stockHelperSource(Object anchor) {
        final Method[] methods = HELPER_METHODS.get(anchor.getClass());
        return (ship, weapon, index) -> {
            Boolean previous = FREEZE_OUTER_CALL.get();
            FREEZE_OUTER_CALL.set(Boolean.TRUE);
            try {
                return ((Float) methods[index].invoke(null, ship, weapon)).floatValue();
            } catch (java.lang.reflect.InvocationTargetException ex) {
                throw ex.getCause();
            } finally {
                if (previous == null) FREEZE_OUTER_CALL.remove();
                else FREEZE_OUTER_CALL.set(previous);
            }
        };
    }

    public static boolean freezeRangesStock(List<Object> ships, Object anchor) {
        return freezeRanges(ships, stockHelperSource(anchor));
    }

    /** Test seam: synthetic ships cannot expose the game WeaponGroup raw fields. */
    public static void setWeaponExtractorForTests(Function<Object, List<Object>> extractor) {
        weaponExtractorForTests = extractor;
    }

    // ------------------------------------------------------------------ frame / deferral
    /** Per-frame isolation state. phase: 0 PENDING, 1 AI_DISPATCHED_NO_SYS, 2 SYS_DISPATCHED, 3 FULL_DISPATCHED. */
    public static final class Frame {
        public static final byte PENDING = 0, AI_DISPATCHED_NO_SYS = 1, SYS_DISPATCHED = 2, FULL_DISPATCHED = 3;
        final IdentityHashMap<Object, Boolean> deferredShips = new IdentityHashMap<>();
        final IdentityHashMap<Object, Boolean> listeningShips = new IdentityHashMap<>();
        final IdentityHashMap<Object, Integer> shipBuckets = new IdentityHashMap<>();
        byte[] phase = new byte[0];
        Object[] sysAi = new Object[0], vec1 = new Object[0], vec2 = new Object[0], ship = new Object[0];
        Class<?>[] vec1Type = new Class<?>[0], vec2Type = new Class<?>[0];
        float[] dt = new float[0];
        float[] dx = new float[0], dy = new float[0], cx = new float[0], cy = new float[0];
        byte[] vecMask = new byte[0];
        boolean[] deferredSlot = new boolean[0];
        int slots;

        public void beginBatch(int size) {
            if (size < 0) throw new IllegalArgumentException("size");
            slots = size;
            if (phase.length < size) {
                phase = new byte[size];
                sysAi = new Object[size];
                vec1 = new Object[size];
                vec2 = new Object[size];
                vec1Type = new Class<?>[size];
                vec2Type = new Class<?>[size];
                ship = new Object[size];
                dt = new float[size];
                dx = new float[size];
                dy = new float[size];
                cx = new float[size];
                cy = new float[size];
                vecMask = new byte[size];
                deferredSlot = new boolean[size];
            }
            if (size > 0) {
                Arrays.fill(phase, 0, size, (byte) 0);
                Arrays.fill(sysAi, 0, size, null);
                Arrays.fill(vec1, 0, size, null);
                Arrays.fill(vec2, 0, size, null);
                Arrays.fill(vec1Type, 0, size, null);
                Arrays.fill(vec2Type, 0, size, null);
                Arrays.fill(ship, 0, size, null);
                Arrays.fill(dt, 0, size, 0f);
                Arrays.fill(dx, 0, size, 0f);
                Arrays.fill(dy, 0, size, 0f);
                Arrays.fill(cx, 0, size, 0f);
                Arrays.fill(cy, 0, size, 0f);
                Arrays.fill(vecMask, 0, size, (byte) 0);
                Arrays.fill(deferredSlot, 0, size, false);
            }
        }

        public boolean needsDeferred(Object s) {
            return s != null && deferredShips.containsKey(s);
        }

        public boolean isSlotDeferredSystemAi(int slot) {
            return slot >= 0 && slot < slots && slot < deferredSlot.length && deferredSlot[slot];
        }

        void setSlotDeferred(int slot, boolean value) {
            if (slot >= 0 && slot < deferredSlot.length) deferredSlot[slot] = value;
        }

        public int slots() { return slots; }
        public byte phase(int slot) { return slot >= 0 && slot < slots ? phase[slot] : FULL_DISPATCHED; }
        public boolean hasDeferred() {
            for (int i = 0; i < slots; i++) if (phase[i] == AI_DISPATCHED_NO_SYS) return true;
            return false;
        }
    }

    public static Frame createFrameFromStaging() {
        Frame f = new Frame();
        Staging s = STAGING.get();
        if (s != null) {
            f.deferredShips.putAll(s.deferredShips);
            for (Object ship : s.rangeTraps.keySet()) {
                if (s.unsafeShips.containsKey(ship)) continue;
                f.listeningShips.put(ship, Boolean.TRUE);
                Integer mask = s.buckets.get(ship);
                int bucketMask = mask == null ? ALL_BUCKETS : mask.intValue();
                f.shipBuckets.put(ship, Integer.valueOf(bucketMaskToHelperMask(bucketMask)));
            }
        }
        return f;
    }

    public static Frame newFrameForTests(Object... deferredShips) {
        Frame f = new Frame();
        if (deferredShips != null) for (Object s : deferredShips) if (s != null) f.deferredShips.put(s, Boolean.TRUE);
        return f;
    }

    public static void publishFrame(Frame frame) { publishedFrame = frame; }
    public static Frame publishedFrame() { return publishedFrame; }

    public static void beginBatch(Frame frame, int size) {
        if (frame == null) return;
        frame.beginBatch(size);
        publishedFrame = frame;
        FROZEN_ACTIVE = true;
    }

    /** Begin the parallel batch and mark each slot whose actor ship is in the deferred set. */
    public static void beginBatch(Frame frame, int size, Object[] slotShips) {
        beginBatch(frame, size);
        if (frame == null || slotShips == null) return;
        int limit = Math.min(size, slotShips.length);
        for (int i = 0; i < limit; i++) {
            Object s = slotShips[i];
            if (s != null && frame.deferredShips.containsKey(s)) frame.deferredSlot[i] = true;
        }
    }

    public static void bindWorker(Frame frame, int slot) {
        if (frame == null) { BOUND.remove(); SLOT.remove(); return; }
        BOUND.set(frame);
        SLOT.set(slot);
    }

    public static void unbindWorker() {
        BOUND.remove();
        SLOT.remove();
    }

    public static boolean inWorkerTask() { return BOUND.get() != null; }
    public static int currentWorkerSlot() {
        Integer slot = SLOT.get();
        return slot == null ? -1 : slot.intValue();
    }

    /** Invalidate the frozen views after the parallel waves join and before SAFE/deferred work. */
    public static void endWave() {
        FROZEN_ACTIVE = false;
        frozenRanges = null;
        frozenForeignFlags = null;
        foreignAiShips = null;
        publishedFrame = null;
    }

    public static void publishForeignFlags(IdentityHashMap<Object, Object> snapshot) {
        frozenForeignFlags = snapshot == null ? null : new IdentityHashMap<>(snapshot);
    }

    public static void publishForeignAiShips(IdentityHashMap<Object, Boolean> ships) {
        foreignAiShips = ships == null ? null : new IdentityHashMap<>(ships);
    }

    public static void publishForeignAiShips(Collection<?> ships) {
        IdentityHashMap<Object, Boolean> copy = null;
        if (ships != null) {
            copy = new IdentityHashMap<>();
            for (Object s : ships) if (s != null) copy.put(s, Boolean.TRUE);
        }
        foreignAiShips = copy;
    }

    /**
     * Read view used by the patched Ship.getAIFlags() entry.
     * Returns NO_FLAGS_SNAPSHOT when the hook must fall through to the original path.
     */
    public static Object lookupFrozenAiFlags(Object ship) {
        if (!FROZEN_ACTIVE) return NO_FLAGS_SNAPSHOT;
        Frame frame = BOUND.get();
        if (frame == null || frame != publishedFrame) return NO_FLAGS_SNAPSHOT;
        IdentityHashMap<Object, Object> flags = frozenForeignFlags;
        if (flags != null && flags.containsKey(ship)) {
            Object value = flags.get(ship);
            return value == NULL_FLAGS_SENTINEL ? null : value;
        }
        IdentityHashMap<Object, Boolean> ships = foreignAiShips;
        if (ships != null && ships.containsKey(ship)) {
            throw new IllegalStateException("wave4 frozen ai-flags miss for foreign AI ship");
        }
        return NO_FLAGS_SNAPSHOT;
    }

    /** Worker callback returned or threw: a phase-0 actor is spent; a deferred actor stays mark 1. */
    public static void actorCompleted(Frame frame, int slot) {
        if (frame == null || slot < 0 || slot >= frame.slots) return;
        if (frame.phase[slot] == Frame.PENDING) frame.phase[slot] = Frame.FULL_DISPATCHED;
    }

    // ------------------------------------------------------------------ deferred systemAI
    private static final class VecField {
        final Field x, y;
        VecField(Field x, Field y) { this.x = x; this.y = y; }
    }
    private static final ClassValue<VecField> VEC_FIELDS = new ClassValue<>() {
        @Override protected VecField computeValue(Class<?> type) {
            try {
                Field x = type.getField("x"), y = type.getField("y");
                if (x.getType() != float.class || y.getType() != float.class) throw new NoSuchFieldException("float x,y");
                return new VecField(x, y);
            } catch (ReflectiveOperationException ex) {
                throw new IllegalArgumentException("unsupported vector shape " + type.getName(), ex);
            }
        }
    };
    private static final ClassValue<Constructor<?>> VEC_CTOR = new ClassValue<>() {
        @Override protected Constructor<?> computeValue(Class<?> type) {
            try {
                Constructor<?> c = type.getConstructor(float.class, float.class);
                c.setAccessible(true);
                return c;
            } catch (ReflectiveOperationException ex) {
                throw new IllegalArgumentException("unsupported vector shape " + type.getName(), ex);
            }
        }
    };

    private static VecField vecFields(Object v) {
        return VEC_FIELDS.get(v.getClass());
    }

    private static Object newVector(Class<?> type, float x, float y) {
        try {
            return VEC_CTOR.get(type).newInstance(x, y);
        } catch (ReflectiveOperationException | RuntimeException ex) {
            throw new IllegalStateException("wave4 vector replay failed", ex);
        }
    }

    /**
     * Called by the injected BasicShipAI guard before the original invokeinterface.
     * Returns true when the call was recorded for owner-thread replay (caller skips the original).
     * The decision depends exclusively on the current worker slot mark, never on {@code target}.
     */
    public static boolean tryDeferSystemAi(Object sys, float dt, Object v1, Object v2, Object target) {
        Frame frame = BOUND.get();
        Integer slotObj = SLOT.get();
        if (frame == null || slotObj == null || frame != publishedFrame) return false;
        int slot = slotObj.intValue();
        if (slot < 0 || slot >= frame.slots || !frame.isSlotDeferredSystemAi(slot)) return false;
        if (sys == null) return false;
        if (frame.phase[slot] != Frame.PENDING) return true;
        float dx = 0f, dy = 0f, cx = 0f, cy = 0f;
        Class<?> v1Type = null, v2Type = null;
        int mask = 0;
        if (v1 != null) {
            VecField f = vecFields(v1);
            try {
                dx = f.x.getFloat(v1);
                dy = f.y.getFloat(v1);
            } catch (IllegalAccessException ex) {
                throw new IllegalStateException("wave4 vector snapshot failed", ex);
            }
            v1Type = v1.getClass();
            mask |= 1;
        }
        if (v2 != null) {
            VecField f = vecFields(v2);
            try {
                cx = f.x.getFloat(v2);
                cy = f.y.getFloat(v2);
            } catch (IllegalAccessException ex) {
                throw new IllegalStateException("wave4 vector snapshot failed", ex);
            }
            v2Type = v2.getClass();
            mask |= 2;
        }
        frame.phase[slot] = Frame.AI_DISPATCHED_NO_SYS;
        frame.sysAi[slot] = sys;
        frame.dt[slot] = dt;
        frame.vec1[slot] = null; // never retain the mutable vector reference
        frame.vec2[slot] = null;
        frame.vec1Type[slot] = v1Type;
        frame.vec2Type[slot] = v2Type;
        frame.dx[slot] = dx;
        frame.dy[slot] = dy;
        frame.cx[slot] = cx;
        frame.cy[slot] = cy;
        frame.vecMask[slot] = (byte) mask;
        frame.ship[slot] = target;
        return true;
    }

    private static volatile MethodHandle sysAdvanceHandle;
    private static volatile ClassLoader sysAiConfiguredLoader;
    private static volatile String sysAiConfiguredMethod;

    /**
     * Bind the real system AI interface and its exact version method for owner-thread replay.
     * Called by DeferredSystemAiPatch.inspectDependencies; never heuristic per-object scanning.
     */
    public static void configureSystemAi(ClassLoader loader, Class<?> iface, String methodName,
                                         Class<?> vecClass, Class<?> shipClass) {
        try {
            if (loader == null || iface == null || methodName == null || vecClass == null || shipClass == null) {
                throw new IllegalArgumentException("systemAi configuration");
            }
            if (!iface.isInterface()) throw new IllegalArgumentException("systemAi not an interface");
            if (iface.getClassLoader() != loader) throw new IllegalArgumentException("systemAi loader mismatch");
            Method method = iface.getMethod(methodName, float.class, vecClass, vecClass, shipClass);
            if (method.getReturnType() != void.class || Modifier.isStatic(method.getModifiers())) {
                throw new IllegalArgumentException("systemAi signature mismatch");
            }
            MethodHandle handle = MethodHandles.publicLookup().findVirtual(iface, methodName,
                    MethodType.methodType(void.class, float.class, vecClass, vecClass, shipClass))
                    .asType(MethodType.methodType(void.class, Object.class, float.class,
                            Object.class, Object.class, Object.class));
            sysAdvanceHandle = handle;
            sysAiConfiguredLoader = loader;
            sysAiConfiguredMethod = methodName;
        } catch (ReflectiveOperationException | RuntimeException ex) {
            throw new IllegalStateException("systemAi configure failed", ex);
        }
    }

    /**
     * Resolve and bind the real version-specific ShipSystemAI interface on demand. The
     * transform-time dependency check does not load obfuscated game classes (which fail
     * strict verification in offline -Xverify:all tools); the real battle runtime calls this
     * once before admitting a wave that may defer systemAI. Failure fails the wave closed.
     */
    public static boolean ensureSystemAiConfigured(ClassLoader loader, VersionProfile profile) {
        if (loader == null || profile == null) return false;
        String method = profile == VersionProfile.RC10 ? "super"
                : profile == VersionProfile.RC8 ? "o00000" : null;
        if (method == null) return false;
        if (sysAdvanceHandle != null && sysAiConfiguredLoader == loader
                && method.equals(sysAiConfiguredMethod)) return true;
        try {
            Class<?> iface = Class.forName("com.fs.starfarer.combat.ai.system.M", false, loader);
            Class<?> vec = Class.forName("org.lwjgl.util.vector.Vector2f", false, loader);
            Class<?> ship = Class.forName("com.fs.starfarer.combat.entities.Ship", false, loader);
            configureSystemAi(loader, iface, method, vec, ship);
            return true;
        } catch (Throwable failure) {
            return false;
        }
    }

    /** Legacy direct dispatch used by tests/diagnostics. New production never calls this for non-deferred paths. */
    public static void systemAiAdvance(Object sys, float dt, Object v1, Object v2, Object target) {
        if (tryDeferSystemAi(sys, dt, v1, v2, target)) return;
        invokeSystemAi(sys, dt, v1, v2, target);
    }

    private static void invokeSystemAi(Object sys, float dt, Object v1, Object v2, Object target) {
        if (sys == null) throw new IllegalStateException("wave4 null systemAI");
        MethodHandle handle = sysAdvanceHandle;
        if (handle == null) throw new IllegalStateException("wave4 systemAI invoke interface not configured");
        try {
            handle.invokeExact(sys, dt, v1, v2, target);
        } catch (Throwable failure) {
            if (failure instanceof RuntimeException re) throw re;
            if (failure instanceof Error err) throw err;
            throw new IllegalStateException(failure);
        }
    }

    /** Owner thread, after every wave joined. Executes one deferred invocation with phase guard. */
    public static void executeDeferred(Frame frame, int slot) {
        if (frame == null || slot < 0 || slot >= frame.slots) return;
        if (frame.phase[slot] != Frame.AI_DISPATCHED_NO_SYS) return;
        Object sys = frame.sysAi[slot];
        float step = frame.dt[slot];
        Object target = frame.ship[slot];
        int mask = frame.vecMask[slot] & 0xFF;
        Class<?> t1 = frame.vec1Type[slot], t2 = frame.vec2Type[slot];
        float dx = frame.dx[slot], dy = frame.dy[slot], cx = frame.cx[slot], cy = frame.cy[slot];
        frame.sysAi[slot] = null; frame.vec1[slot] = null; frame.vec2[slot] = null; frame.ship[slot] = null;
        frame.vec1Type[slot] = null; frame.vec2Type[slot] = null;
        try {
            Object v1 = (mask & 1) != 0 ? newVector(t1, dx, dy) : null;
            Object v2 = (mask & 2) != 0 ? newVector(t2, cx, cy) : null;
            invokeSystemAi(sys, step, v1, v2, target);
            STAT_DEFERRED_REPLAYED.increment();
        } catch (Throwable failure) {
            recordErrorHull(target, failure);
            throw failure;
        } finally {
            frame.phase[slot] = Frame.SYS_DISPATCHED;
        }
    }

    /** Strict ascending batch-slot order on the owner thread. */
    public static int runDeferredInOrder(Frame frame, int size) {
        int ran = 0;
        if (frame == null) return 0;
        int limit = Math.min(size, frame.slots);
        for (int i = 0; i < limit; i++) {
            if (frame.phase[i] == Frame.AI_DISPATCHED_NO_SYS) {
                executeDeferred(frame, i);
                ran++;
            }
        }
        return ran;
    }

    /** True when the script class is neither undefined nor a same-source stock script. */
    public static boolean isForeignScriptName(String className, boolean sameSourceIsStock) {
        if (className == null) return false;
        boolean vanillaPrefix = className.startsWith("com.fs.starfarer.");
        return !(vanillaPrefix && sameSourceIsStock);
    }

    public static void clearFrame(Frame frame) {
        if (frame != null) {
            frame.deferredShips.clear();
            frame.listeningShips.clear();
            frame.shipBuckets.clear();
            if (frame.phase != null) Arrays.fill(frame.phase, 0, frame.phase.length, (byte) 0);
            if (frame.sysAi != null) Arrays.fill(frame.sysAi, 0, frame.sysAi.length, null);
            if (frame.vec1 != null) Arrays.fill(frame.vec1, 0, frame.vec1.length, null);
            if (frame.vec2 != null) Arrays.fill(frame.vec2, 0, frame.vec2.length, null);
            if (frame.vec1Type != null) Arrays.fill(frame.vec1Type, 0, frame.vec1Type.length, null);
            if (frame.vec2Type != null) Arrays.fill(frame.vec2Type, 0, frame.vec2Type.length, null);
            if (frame.ship != null) Arrays.fill(frame.ship, 0, frame.ship.length, null);
            if (frame.dt != null) Arrays.fill(frame.dt, 0, frame.dt.length, 0f);
            if (frame.dx != null) Arrays.fill(frame.dx, 0, frame.dx.length, 0f);
            if (frame.dy != null) Arrays.fill(frame.dy, 0, frame.dy.length, 0f);
            if (frame.cx != null) Arrays.fill(frame.cx, 0, frame.cx.length, 0f);
            if (frame.cy != null) Arrays.fill(frame.cy, 0, frame.cy.length, 0f);
            if (frame.vecMask != null) Arrays.fill(frame.vecMask, 0, frame.vecMask.length, (byte) 0);
            if (frame.deferredSlot != null) Arrays.fill(frame.deferredSlot, 0, frame.deferredSlot.length, false);
            frame.slots = 0;
            publishedFrame = null;
            FROZEN_ACTIVE = false;
            frozenRanges = null;
            frozenForeignFlags = null;
            foreignAiShips = null;
        } else if (publishedFrame != null) {
            // Batch.begin() calls clear() before setIsolationFrame(); never drop a freshly
            // prepared frozen view when no frame object is supplied for teardown.
            publishedFrame = null;
            FROZEN_ACTIVE = false;
        }
    }

    /** finally-path cleanup: frozen ranges, flags, frame, deferred args, staging and ThreadLocals all cleared. */
    public static void clearAll() {
        Frame f = publishedFrame;
        if (f != null) clearFrame(f);
        publishedFrame = null;
        FROZEN_ACTIVE = false;
        frozenRanges = null;
        frozenForeignFlags = null;
        foreignAiShips = null;
        Staging s = STAGING.get();
        if (s != null) s.clear();
        STAGING.remove();
        BOUND.remove();
        SLOT.remove();
        FREEZING.remove();
        REENTRY.remove();
        FREEZE_OUTER_CALL.remove();
        FREEZE_ABORT_REASON.remove();
    }

    public static void onCombatEnd() { clearQuarantinedShips();
        freezeDegraded = false;
        firstDegradeReason = "";
        CONSECUTIVE_BUDGET_FAILS.set(0);
        lastFallback = "";
        clearAll();
    }

    // ------------------------------------------------------------------ test diagnostics
    public static int frozenRangeCount() {
        IdentityHashMap<Object, IdentityHashMap<Object, FrozenWeaponEntry>> table = frozenRanges;
        if (table == null) return 0;
        int n = 0;
        for (IdentityHashMap<Object, FrozenWeaponEntry> inner : table.values()) n += inner.size();
        return n;
    }

    public static boolean hasFrozenRangeEntry(Object weapon) {
        IdentityHashMap<Object, IdentityHashMap<Object, FrozenWeaponEntry>> table = frozenRanges;
        if (table == null || weapon == null) return false;
        for (IdentityHashMap<Object, FrozenWeaponEntry> inner : table.values()) if (inner.containsKey(weapon)) return true;
        return false;
    }

    public static boolean hasFrozenRangeEntry(Object ship, Object weapon) {
        IdentityHashMap<Object, IdentityHashMap<Object, FrozenWeaponEntry>> table = frozenRanges;
        if (table == null || ship == null || weapon == null) return false;
        IdentityHashMap<Object, FrozenWeaponEntry> inner = table.get(ship);
        return inner != null && inner.containsKey(weapon);
    }

    public static boolean stagingEmpty() {
        Staging s = STAGING.get();
        return s == null || (s.rangeTraps.isEmpty() && s.blockedShips.isEmpty() && s.unsafeShips.isEmpty()
                && s.deferredShips.isEmpty() && s.buckets.isEmpty());
    }

    public static boolean frameLeaked() {
        return publishedFrame != null || frozenRanges != null || BOUND.get() != null || SLOT.get() != null
                || frozenForeignFlags != null || foreignAiShips != null || FROZEN_ACTIVE;
    }

    public static void setOffsetForTests(int ignored) { /* reserved */ }

    static List<Object> listOf(Object... items) {
        List<Object> out = new ArrayList<>();
        if (items != null) for (Object o : items) if (o != null) out.add(o);
        return out;
    }
}
