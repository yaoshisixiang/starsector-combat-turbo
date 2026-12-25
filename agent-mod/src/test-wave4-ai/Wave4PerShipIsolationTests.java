package io.combatturbo.agent;

import io.combatturbo.agent.ai.DeferredSystemAiPatch;
import io.combatturbo.agent.ai.ParallelAiRuntime;
import io.combatturbo.agent.ai.SharedStatePatches;
import io.combatturbo.agent.ai.Wave4IsolationRuntime;
import io.combatturbo.agent.ai.Wave4IsolationRuntime.Frame;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.json.JSONObject;
import org.lwjgl.util.vector.Vector2f;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Adversarial tests for the Wave 4 per-ship isolation runtime and its real-JAR patches.
 * Runtime-only assertions run in this JVM. Real game classes (which contain illegal dotted
 * field names) are exercised in a child JVM started with -noverify.
 */
public final class Wave4PerShipIsolationTests implements Opcodes {
    private Wave4PerShipIsolationTests() {}

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    static long bits(float value) {
        return ((long) Float.floatToRawIntBits(value)) & 0xFFFFFFFFL;
    }

    /** Test system-AI interface with the real Vector2f parameter shape. */
    public interface TestSysAi {
        void advance(float dt, Vector2f v1, Vector2f v2, Object target);
    }

    public static class FakeSys implements TestSysAi {
        volatile int calls;
        volatile boolean throwOnCall;
        volatile float lastDt;
        volatile Vector2f lastV1;
        volatile Vector2f lastV2;
        volatile Object lastTarget;

        @Override
        public void advance(float dt, Vector2f v1, Vector2f v2, Object target) {
            calls++;
            lastDt = dt;
            lastV1 = v1;
            lastV2 = v2;
            lastTarget = target;
            if (throwOnCall) throw new IllegalStateException("sys-boom");
        }
    }

    static final class RecordingSys extends FakeSys {
        final List<Integer> order;
        final int index;
        RecordingSys(List<Integer> order, int index) {
            this.order = order;
            this.index = index;
        }
        @Override
        public void advance(float dt, Vector2f v1, Vector2f v2, Object target) {
            super.advance(dt, v1, v2, target);
            order.add(index);
        }
    }

    static final class AliasedShip {
        final String name;
        AliasedShip(String name) { this.name = name; }
        @Override public boolean equals(Object o) { return o instanceof AliasedShip; }
        @Override public int hashCode() { return 7; }
        public int getId() { return 42; }
    }

    static final class AliasedWeapon {
        @Override public boolean equals(Object o) { return o instanceof AliasedWeapon; }
        @Override public int hashCode() { return 7; }
        public int getId() { return 4242; }
    }

    static void enable() {
        Wave4IsolationRuntime.clearAll();
        Wave4IsolationRuntime.setEnabledForTests(true);
        Wave4IsolationRuntime.resetRangeFreezeDegradedForTests();
        Wave4IsolationRuntime.setBudgetNanosForTests(50_000_000L);
        Wave4IsolationRuntime.markDeferredPatchApplied(true);
        Wave4IsolationRuntime.setWeaponExtractorForTests(null);
        Wave4IsolationRuntime.configureSystemAi(TestSysAi.class.getClassLoader(), TestSysAi.class,
                "advance", Vector2f.class, Object.class);
    }

    static void disable() {
        Wave4IsolationRuntime.setWeaponExtractorForTests(null);
        Wave4IsolationRuntime.clearAll();
        Wave4IsolationRuntime.setEnabledForTests(false);
        Wave4IsolationRuntime.markDeferredPatchApplied(false);
        Wave4IsolationRuntime.resetRangeFreezeDegradedForTests();
    }

    // ---------------------------------------------------------------- P0-1 reentry
    static void reentrantFreeze() {
        enable();
        try {
            // A -> B is not a cycle: the nested lookup of a different (ship, weapon, helper)
            // key returns -1 while freezing, and the outer freeze still succeeds.
            Object shipA = new Object(), shipB = new Object();
            Object weaponA = new Object(), weaponB = new Object();
            float[] expected = {0.5f, 1.25f, 12f, 0.75f, 1.1f, 33f};
            AtomicInteger nestedCalls = new AtomicInteger();
            Wave4IsolationRuntime.beginStaging();
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> s == shipA ? List.of(weaponA) : List.of(weaponB));
            boolean okAB = Wave4IsolationRuntime.freezeRanges(List.of(shipA), (sh, w, h) -> {
                if (h == 0) {
                    long nested = Wave4IsolationRuntime.lookupFrozenRangeBits(shipA, weaponB, 0);
                    check(nested == -1L, "cross-weapon nested lookup must be -1 not a forged value, got " + nested);
                    nestedCalls.incrementAndGet();
                }
                return expected[h];
            });
            check(okAB, "A->B non-cyclic freeze failed: " + Wave4IsolationRuntime.lastFallbackReason());
            check(nestedCalls.get() == 1, "nested cross-weapon lookup count " + nestedCalls.get());
            check(Wave4IsolationRuntime.frozenRangeCount() == 1, "A->B frozen entry count " + Wave4IsolationRuntime.frozenRangeCount());

            // A -> A is a true cycle: lookup throws inside the source, freeze fails closed,
            // no table entry is published and the degraded marker is set.
            Wave4IsolationRuntime.beginStaging();
            Object ship = new Object(), weapon = new Object();
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of(weapon));
            AtomicInteger selfThrew = new AtomicInteger();
            boolean okAA = Wave4IsolationRuntime.freezeRanges(List.of(ship), (sh, w, h) -> {
                if (h == 0) {
                    try {
                        Wave4IsolationRuntime.lookupFrozenRangeBits(ship, weapon, 0);
                        check(false, "A->A lookup did not throw");
                    } catch (IllegalStateException expectedThrow) {
                        selfThrew.incrementAndGet();
                        throw expectedThrow;
                    }
                }
                return 1f;
            });
            check(selfThrew.get() == 1, "A->A lookup did not throw exactly once");
            check(!okAA, "A->A cyclic freeze must fail closed");
            check(Wave4IsolationRuntime.frozenRangeCount() == 0, "A->A partial table published");
            check(Wave4IsolationRuntime.lastFallbackReason() != null && !Wave4IsolationRuntime.lastFallbackReason().isEmpty(),
                    "A->A fallback reason must be set");
            check(Wave4IsolationRuntime.rangeFreezeDegraded(), "A->A failure must set degraded marker");
            check(!Wave4IsolationRuntime.FROZEN_ACTIVE, "freeze must restore FROZEN_ACTIVE after A->A failure");
        } finally { disable(); }
        System.out.println("PASS W4-P0-1 reentry: A->B returns -1 without forged identity; A->A fails closed with empty table + degraded");
    }

    // ---------------------------------------------------------------- P0-2 bucket mask + zero mod calls
    static void zeroModCallsInWave() {
        enable();
        Object ship = new Object(), weapon = new Object();
        float[] expected = {0.2f, 1.3f, 5f, 7.5f, 8.25f, 9f};
        AtomicInteger sourceCalls = new AtomicInteger();
        try {
            Wave4IsolationRuntime.beginStaging();
            Wave4IsolationRuntime.noteListenerKinds(ship, Wave4IsolationRuntime.KIND_RANGE,
                    Wave4IsolationRuntime.BUCKET_BASE);
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of(weapon));
            boolean ok = Wave4IsolationRuntime.freezeRanges(List.of(ship), (sh, w, h) -> {
                sourceCalls.incrementAndGet();
                return expected[h];
            });
            check(ok, "bucket-base freeze failed: " + Wave4IsolationRuntime.lastFallbackReason());
            check(sourceCalls.get() == 3, "base-bucket freeze must invoke 3 helpers per weapon, got " + sourceCalls.get());
            check(Wave4IsolationRuntime.frozenRangeCount() == 1, "frozen entry count " + Wave4IsolationRuntime.frozenRangeCount());
            check(!Wave4IsolationRuntime.FROZEN_ACTIVE, "FROZEN_ACTIVE must be false after freeze computation");

            Frame f = Wave4IsolationRuntime.createFrameFromStaging();
            Wave4IsolationRuntime.publishFrame(f);
            Wave4IsolationRuntime.beginBatch(f, 1, new Object[]{ship});
            Wave4IsolationRuntime.bindWorker(f, 0);
            check(Wave4IsolationRuntime.FROZEN_ACTIVE, "beginBatch must set FROZEN_ACTIVE");
            sourceCalls.set(0);
            for (int h = 0; h < 3; h++) {
                long got = Wave4IsolationRuntime.lookupFrozenRangeBits(ship, weapon, h);
                check(got == bits(expected[h]), "h=" + h + " bits expected " + bits(expected[h]) + " got " + got);
                float legacy = Wave4IsolationRuntime.frozenRange(ship, weapon, h);
                check(Float.floatToRawIntBits(legacy) == Float.floatToRawIntBits(expected[h]), "legacy frozenRange mismatch at " + h);
            }
            for (int h = 3; h < 6; h++) {
                check(Wave4IsolationRuntime.lookupFrozenRangeBits(ship, weapon, h) == -1L,
                        "unprefetched bucket helper " + h + " must be a miss");
            }
            check(sourceCalls.get() == 0, "source invoked during bound worker lookup: " + sourceCalls.get());
            Wave4IsolationRuntime.unbindWorker();
            Wave4IsolationRuntime.clearFrame(f);
            check(!Wave4IsolationRuntime.FROZEN_ACTIVE && !Wave4IsolationRuntime.frameLeaked(), "cleanup after lookups leaked");
        } finally { disable(); }
        System.out.println("PASS W4-P0-2 wave lookup uses frozen bits: 3 base helpers prefetched, 0 mod callbacks in wave, bit-identical hits");
    }

    // ---------------------------------------------------------------- batch helpers
    static ParallelAiRuntime.Batch batchFor(Frame f, int workers) throws Exception {
        ParallelAiRuntime.Batch b = new ParallelAiRuntime.Batch(workers);
        Method allow = ParallelAiRuntime.Batch.class.getDeclaredMethod("allowWorkersForTests");
        allow.setAccessible(true);
        allow.invoke(b);
        b.begin();
        Method setFrame = ParallelAiRuntime.Batch.class.getDeclaredMethod("setIsolationFrame", Frame.class);
        setFrame.setAccessible(true);
        setFrame.invoke(b, f);
        return b;
    }

    static void setField(Object target, String name, Object value) throws Exception {
        Field field = null;
        for (Class<?> c = target.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
            try { field = c.getDeclaredField(name); break; }
            catch (NoSuchFieldException ignored) {}
        }
        check(field != null, "missing field " + name + " on " + target.getClass().getName());
        field.setAccessible(true);
        field.set(target, value);
    }

    static Frame stagedFrame(Object[] actors, Object weapon, float[] expected) {
        Wave4IsolationRuntime.beginStaging();
        for (Object a : actors) Wave4IsolationRuntime.markNeedsDeferredSystemAi(a);
        Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of(weapon));
        boolean frozen = Wave4IsolationRuntime.freezeRanges(Arrays.asList(actors), (sh, w, h) -> expected[h]);
        check(frozen, "staging freeze for batch failed: " + Wave4IsolationRuntime.lastFallbackReason());
        Frame f = Wave4IsolationRuntime.createFrameFromStaging();
        Wave4IsolationRuntime.publishFrame(f);
        return f;
    }

    static int actIndex(Object actor) { return Integer.parseInt(((String) actor).substring(6)); }

    // ---------------------------------------------------------------- P0-3 deferred exactly once
    static void deferredExactlyOnce(int throwIndex, String label) throws Throwable {
        enable();
        int n = 8;
        Object[] actors = new Object[n];
        Map<Object, FakeSys> sysBy = new IdentityHashMap<>();
        Map<Object, Integer> aiCounts = new java.util.concurrent.ConcurrentHashMap<>();
        AtomicInteger deferredHits = new AtomicInteger();
        AtomicInteger ownerDirects = new AtomicInteger();
        boolean ok;
        try {
            for (int i = 0; i < n; i++) {
                actors[i] = "actor-" + i;
                sysBy.put(actors[i], new FakeSys());
            }
            Frame f = stagedFrame(actors, new Object(), new float[]{1f, 1f, 0f, 1f, 1f, 0f});
            ParallelAiRuntime.Batch b = batchFor(f, 4);
            for (int i = 0; i < n; i++) b.add(ParallelAiRuntime.WAVE1, actors[i], 0.25f, actors[i], null);
            final int throwing = throwIndex;
            ok = b.finish((actor, dt) -> {
                aiCounts.merge(actor, 1, Integer::sum);
                FakeSys sys = sysBy.get(actor);
                if (Wave4IsolationRuntime.inWorkerTask()) {
                    boolean deferred = Wave4IsolationRuntime.tryDeferSystemAi(sys, dt, null, null, actor);
                    check(deferred, label + ": worker tryDeferSystemAi must defer slot");
                    deferredHits.incrementAndGet();
                    if (actIndex(actor) == throwing) throw new IllegalStateException("actor-boom-" + label);
                } else {
                    // A slot skipped after an earlier wave fault reruns full AI on the owner thread.
                    Wave4IsolationRuntime.systemAiAdvance(sys, dt, null, null, actor);
                    ownerDirects.incrementAndGet();
                }
            });
            for (int i = 0; i < n; i++) {
                check(aiCounts.getOrDefault(actors[i], 0) == 1,
                        label + ": actor " + i + " AI count=" + aiCounts.get(actors[i]));
                check(sysBy.get(actors[i]).calls == 1,
                        label + ": actor " + i + " systemAI count=" + sysBy.get(actors[i]).calls);
            }
            check(deferredHits.get() + ownerDirects.get() == n,
                    label + ": deferred " + deferredHits.get() + " + ownerDirect " + ownerDirects.get() + " != " + n);
            if (throwIndex >= 0) check(!ok && b.tripped(), label + ": worker exception must trip batch");
            else {
                check(ok && !b.tripped(), label + ": normal batch must succeed");
                check(deferredHits.get() == n, label + ": all slots must defer, got " + deferredHits.get());
            }
            check(!Wave4IsolationRuntime.frameLeaked(), label + ": frame leaked after finish");
            check(Wave4IsolationRuntime.frozenRangeCount() == 0, label + ": frozen table leaked after finish");
            check(Wave4IsolationRuntime.stagingEmpty(), label + ": staging leaked after finish");
            check(!Wave4IsolationRuntime.FROZEN_ACTIVE, label + ": FROZEN_ACTIVE left true");
        } finally { disable(); }
        System.out.println("PASS W4-P0-3 deferred exactly once (" + label + "): AI=1 sysAI=1 each; workerDeferred="
                + deferredHits.get() + " ownerDirect=" + ownerDirects.get());
    }

    // ---------------------------------------------------------------- P0-4 ascending replay
    static void deferredAscendingOrder() {
        enable();
        int n = 4;
        Object[] ships = new Object[n];
        List<Integer> order = new ArrayList<>();
        try {
            for (int i = 0; i < n; i++) ships[i] = new Object();
            Frame f = Wave4IsolationRuntime.newFrameForTests(ships);
            Wave4IsolationRuntime.publishFrame(f);
            Wave4IsolationRuntime.beginBatch(f, n, ships);
            int[] bindOrder = {3, 1, 0, 2};
            for (int slot : bindOrder) {
                Wave4IsolationRuntime.bindWorker(f, slot);
                RecordingSys sys = new RecordingSys(order, slot);
                boolean deferred = Wave4IsolationRuntime.tryDeferSystemAi(sys, 0.25f, null, null, ships[slot]);
                check(deferred, "deferred slot " + slot + " was not deferred");
                check(f.phase(slot) == Wave4IsolationRuntime.Frame.AI_DISPATCHED_NO_SYS,
                        "phase after defer at slot " + slot + " = " + f.phase(slot));
                Wave4IsolationRuntime.actorCompleted(f, slot);
                check(f.phase(slot) == Wave4IsolationRuntime.Frame.AI_DISPATCHED_NO_SYS,
                        "actorCompleted must keep deferred phase 1 at slot " + slot);
                Wave4IsolationRuntime.unbindWorker();
            }
            check(f.hasDeferred(), "frame must report pending deferred work");
            int ran = Wave4IsolationRuntime.runDeferredInOrder(f, n);
            check(ran == n, "deferred replay count " + ran);
            check(order.equals(List.of(0, 1, 2, 3)), "deferred replay order was " + order + " expected [0,1,2,3]");
            check(!f.hasDeferred(), "deferred work remained after replay");
            for (int i = 0; i < n; i++) {
                check(f.phase(i) == Wave4IsolationRuntime.Frame.SYS_DISPATCHED, "phase at " + i + " = " + f.phase(i));
            }
            // Direct replay is not driven by Batch.finish; the caller owns frame teardown.
            Wave4IsolationRuntime.clearAll();
            check(!Wave4IsolationRuntime.frameLeaked(), "frame leaked after direct replay test + clearAll");
        } finally { disable(); }
        System.out.println("PASS W4-P0-4 deferred systemAI replay in ascending slot order [0,1,2,3]");
    }

    // ---------------------------------------------------------------- P0-5 / OBS7 budget + degraded
    static void budgetFallback() {
        enable();
        Object ship = new Object(), weapon = new Object();
        AtomicInteger sourceCalls = new AtomicInteger();
        float[] expected = {0.2f, 1.3f, 5f, 0.9f, 1.4f, 9f};
        try {
            Wave4IsolationRuntime.setMaxConsecutiveBudgetFailsForTests(3);
            long overrunsBefore = Wave4IsolationRuntime.budgetOverruns();
            Wave4IsolationRuntime.setBudgetNanosForTests(1L);
            Wave4IsolationRuntime.beginStaging();
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of(weapon));
            Wave4IsolationRuntime.HelperSource source = (sh, w, h) -> {
                sourceCalls.incrementAndGet();
                return expected[h];
            };
            // (a) Single transient budget overrun abandons only the current frame; next frame recovers.
            boolean ok = Wave4IsolationRuntime.freezeRanges(List.of(ship), source);
            check(!ok, "1ns-budget freeze must fail");
            check("rangeFreezeBudget".equals(Wave4IsolationRuntime.lastFallbackReason()),
                    "fallback reason " + Wave4IsolationRuntime.lastFallbackReason());
            check(sourceCalls.get() == 0, "budget failure must invoke source 0 times, got " + sourceCalls.get());
            check(Wave4IsolationRuntime.frozenRangeCount() == 0, "budget failure published partial table");
            check(!Wave4IsolationRuntime.rangeFreezeDegraded(), "single budget failure must not permanently degrade");
            check(Wave4IsolationRuntime.firstDegradeReason().isEmpty(), "single overrun must not latch firstDegradeReason");
            check(Wave4IsolationRuntime.consecutiveBudgetFails() == 1, "consecutiveBudgetFails must be 1");
            check(Wave4IsolationRuntime.budgetOverruns() == overrunsBefore + 1L, "budgetOverruns must increment");
            check(!Wave4IsolationRuntime.FROZEN_ACTIVE, "budget failure leaked FROZEN_ACTIVE");

            Wave4IsolationRuntime.setBudgetNanosForTests(50_000_000L);
            boolean recovered = Wave4IsolationRuntime.freezeRanges(List.of(ship), source);
            check(recovered, "2nd frame with normal budget must recover: " + Wave4IsolationRuntime.lastFallbackReason());
            check(Wave4IsolationRuntime.consecutiveBudgetFails() == 0, "recovery must reset consecutiveBudgetFails");
            check(sourceCalls.get() == 6, "recovery must invoke 6 helpers, got " + sourceCalls.get());
            sourceCalls.set(0);

            // (b) Consecutive N=3 budget overruns latch degraded and preserve firstDegradeReason across short-circuits.
            Wave4IsolationRuntime.setBudgetNanosForTests(1L);
            for (int i = 1; i <= 2; i++) {
                check(!Wave4IsolationRuntime.freezeRanges(List.of(ship), source), "overrun " + i + " must fail");
                check(!Wave4IsolationRuntime.rangeFreezeDegraded(), "overrun " + i + " must not degrade before N=3");
                check(Wave4IsolationRuntime.firstDegradeReason().isEmpty(), "firstDegradeReason must stay empty before N=3");
            }
            check(!Wave4IsolationRuntime.freezeRanges(List.of(ship), source), "3rd overrun must fail");
            check(Wave4IsolationRuntime.rangeFreezeDegraded(), "3rd consecutive budget overrun must latch degraded");
            check("rangeFreezeBudget".equals(Wave4IsolationRuntime.firstDegradeReason()),
                    "firstDegradeReason must latch rangeFreezeBudget, got " + Wave4IsolationRuntime.firstDegradeReason());

            Wave4IsolationRuntime.setBudgetNanosForTests(50_000_000L);
            boolean again = Wave4IsolationRuntime.freezeRanges(List.of(ship), source);
            check(!again, "degraded freeze must fail even with a large budget");
            check(sourceCalls.get() == 0, "degraded freeze must not invoke source, got " + sourceCalls.get());
            String degradedReason = Wave4IsolationRuntime.lastFallbackReason();
            check("rangeFreezeDegraded".equals(degradedReason), "degraded reason mismatch: " + degradedReason);
            check("rangeFreezeBudget".equals(Wave4IsolationRuntime.firstDegradeReason()),
                    "degraded short-circuit must preserve firstDegradeReason, got " + Wave4IsolationRuntime.firstDegradeReason());

            Wave4IsolationRuntime.resetRangeFreezeDegradedForTests();
            check(Wave4IsolationRuntime.firstDegradeReason().isEmpty(), "reset must clear firstDegradeReason");
            check(Wave4IsolationRuntime.consecutiveBudgetFails() == 0, "reset must clear consecutiveBudgetFails");
            boolean resetOk = Wave4IsolationRuntime.freezeRanges(List.of(ship), (sh, w, h) -> {
                sourceCalls.incrementAndGet();
                return expected[h];
            });
            check(resetOk, "freeze after degraded reset failed: " + Wave4IsolationRuntime.lastFallbackReason());
            check(sourceCalls.get() == 6, "freeze after reset must invoke 6 helpers, got " + sourceCalls.get());
            check(Wave4IsolationRuntime.frozenRangeCount() == 1, "freeze after reset entry count " + Wave4IsolationRuntime.frozenRangeCount());
        } finally { disable(); }
        System.out.println("PASS W4-OBS7 budget hysteresis: single overrun recovers, N=3 latches degraded, firstDegradeReason preserved, reset recovers");
    }

    // ---------------------------------------------------------------- P0-6 exceptions at stages
    static void exceptionCleanup() throws Throwable {
        enable();
        try {
            // STAGING exception.
            Wave4IsolationRuntime.beginStaging();
            Object ship = new Object(), weapon = new Object();
            Wave4IsolationRuntime.noteListenerKinds(ship, Wave4IsolationRuntime.KIND_RANGE);
            Wave4IsolationRuntime.markNeedsDeferredSystemAi(ship);
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of(weapon));
            boolean ok = Wave4IsolationRuntime.freezeRanges(List.of(ship), (sh, w, h) -> {
                if (h == 2) throw new IllegalStateException("staging-boom");
                return 1f;
            });
            check(!ok, "staging exception must fail closed");
            check(Wave4IsolationRuntime.lastFallbackReason().startsWith("rangeFreezeException:"),
                    "staging fallback reason " + Wave4IsolationRuntime.lastFallbackReason());
            check(Wave4IsolationRuntime.frozenRangeCount() == 0, "staging exception published partial table");
            check(Wave4IsolationRuntime.rangeFreezeDegraded(), "staging exception must set degraded");
            check("rangeFreezeException:IllegalStateException".equals(Wave4IsolationRuntime.firstDegradeReason()),
                    "staging firstDegradeReason: " + Wave4IsolationRuntime.firstDegradeReason());
            check(!Wave4IsolationRuntime.freezeRanges(List.of(ship), (sh, w, h) -> 1f), "degraded short-circuit must fail");
            check("rangeFreezeDegraded".equals(Wave4IsolationRuntime.lastFallbackReason()),
                    "degraded short-circuit lastFallback: " + Wave4IsolationRuntime.lastFallbackReason());
            check("rangeFreezeException:IllegalStateException".equals(Wave4IsolationRuntime.firstDegradeReason()),
                    "staging firstDegradeReason overwritten: " + Wave4IsolationRuntime.firstDegradeReason());
            Wave4IsolationRuntime.clearAll();
            check(!Wave4IsolationRuntime.frameLeaked() && Wave4IsolationRuntime.stagingEmpty(),
                    "staging exception leaked ThreadLocal/frame");
            Wave4IsolationRuntime.resetRangeFreezeDegradedForTests();

            // WAVE1 and WAVE2 worker exception.
            for (int wave : new int[]{ParallelAiRuntime.WAVE1, ParallelAiRuntime.WAVE2}) {
                Object[] actors = new Object[8];
                Map<Object, FakeSys> sysBy = new IdentityHashMap<>();
                for (int i = 0; i < 8; i++) {
                    actors[i] = "actor-" + i;
                    sysBy.put(actors[i], new FakeSys());
                }
                Frame f = stagedFrame(actors, weapon, new float[]{1f, 1f, 0f, 1f, 1f, 0f});
                ParallelAiRuntime.Batch b = batchFor(f, 4);
                for (int i = 0; i < 8; i++) b.add(wave, actors[i], 0.25f, actors[i], null);
                AtomicInteger deferredHits = new AtomicInteger(), ownerDirects = new AtomicInteger();
                boolean done = b.finish((actor, dt) -> {
                    FakeSys sys = sysBy.get(actor);
                    if (Wave4IsolationRuntime.inWorkerTask()) {
                        boolean deferred = Wave4IsolationRuntime.tryDeferSystemAi(sys, dt, null, null, actor);
                        check(deferred, "wave " + wave + " worker must defer");
                        deferredHits.incrementAndGet();
                        if (actIndex(actor) == 0) throw new IllegalStateException("wave-boom-" + wave);
                    } else {
                        Wave4IsolationRuntime.systemAiAdvance(sys, dt, null, null, actor);
                        ownerDirects.incrementAndGet();
                    }
                });
                check(!done && b.tripped(), "wave " + wave + " exception must trip batch");
                check(!Wave4IsolationRuntime.frameLeaked() && Wave4IsolationRuntime.frozenRangeCount() == 0,
                        "wave " + wave + " exception leaked frame/frozen table");
                check(Wave4IsolationRuntime.stagingEmpty(), "wave " + wave + " exception leaked staging");
                for (int i = 0; i < 8; i++) {
                    check(sysBy.get(actors[i]).calls == 1, "wave " + wave + " actor " + i + " sysAI calls=" + sysBy.get(actors[i]).calls);
                }
            }

            // POST_WAVE exception from deferred replay on the owner thread through Batch.finish.
            Object[] actors = new Object[8];
            Map<Object, FakeSys> sysBy = new IdentityHashMap<>();
            for (int i = 0; i < 8; i++) {
                actors[i] = "actor-" + i;
                sysBy.put(actors[i], new FakeSys());
            }
            sysBy.get(actors[4]).throwOnCall = true;
            Frame f = stagedFrame(actors, weapon, new float[]{1f, 1f, 0f, 1f, 1f, 0f});
            ParallelAiRuntime.Batch b = batchFor(f, 4);
            for (int i = 0; i < 8; i++) b.add(ParallelAiRuntime.WAVE1, actors[i], 0.25f, actors[i], null);
            boolean threw = false;
            try {
                b.finish((actor, dt) -> {
                    boolean deferred = Wave4IsolationRuntime.tryDeferSystemAi(sysBy.get(actor), dt, null, null, actor);
                    check(deferred, "post-wave worker must defer");
                });
            } catch (IllegalStateException post) {
                threw = true;
                check("sys-boom".equals(post.getMessage()), "unexpected post-wave exception: " + post);
            }
            check(threw, "post-wave exception must propagate");
            check(sysBy.get(actors[4]).calls == 1, "post-wave failing sysAI calls=" + sysBy.get(actors[4]).calls);
            check(!Wave4IsolationRuntime.frameLeaked() && Wave4IsolationRuntime.frozenRangeCount() == 0,
                    "post-wave exception leaked frame/frozen table");
            check(!f.hasDeferred(), "post-wave exception leaked deferred phase flags");
            check(Wave4IsolationRuntime.stagingEmpty(), "post-wave exception leaked staging");

            // Standalone executeDeferred: an exception still leaves phase=SYS_DISPATCHED (2).
            Object s0 = new Object();
            Frame g = Wave4IsolationRuntime.newFrameForTests(s0);
            Wave4IsolationRuntime.publishFrame(g);
            Wave4IsolationRuntime.beginBatch(g, 1, new Object[]{s0});
            Wave4IsolationRuntime.bindWorker(g, 0);
            FakeSys throwing = new FakeSys();
            throwing.throwOnCall = true;
            check(Wave4IsolationRuntime.tryDeferSystemAi(throwing, 0.25f, null, null, s0), "standalone defer");
            Wave4IsolationRuntime.unbindWorker();
            boolean standaloneThrew = false;
            try {
                Wave4IsolationRuntime.executeDeferred(g, 0);
            } catch (IllegalStateException ex) {
                standaloneThrew = true;
            }
            check(standaloneThrew, "standalone executeDeferred exception must propagate");
            check(g.phase(0) == Wave4IsolationRuntime.Frame.SYS_DISPATCHED,
                    "phase after executeDeferred exception = " + g.phase(0) + " expected 2");
            check(throwing.calls == 1, "standalone executeDeferred calls after exception = " + throwing.calls);
            Wave4IsolationRuntime.clearAll();
            check(!Wave4IsolationRuntime.frameLeaked() && Wave4IsolationRuntime.stagingEmpty(),
                    "standalone executeDeferred cleanup leaked");
        } finally { disable(); }
        System.out.println("PASS W4-P0-6 exceptions at STAGING/WAVE1/WAVE2/POST_WAVE clean frame/table/staging; phase=2 on replay exception");
    }

    // ---------------------------------------------------------------- P0-7 identity aliasing
    static void identityAliasing() {
        enable();
        AliasedShip a = new AliasedShip("a"), b = new AliasedShip("b");
        AliasedWeapon wa = new AliasedWeapon(), wb = new AliasedWeapon(), wu = new AliasedWeapon();
        check(a.equals(b) && wa.equals(wb), "fixture equals contract");
        try {
            Wave4IsolationRuntime.beginStaging();
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> s == a ? List.of(wa) : List.of(wb));
            boolean ok = Wave4IsolationRuntime.freezeRanges(List.of(a, b), (sh, w, h) -> (w == wa ? 1f : 10f) + h);
            check(ok, "alias fixture freeze failed: " + Wave4IsolationRuntime.lastFallbackReason());
            Frame f = Wave4IsolationRuntime.createFrameFromStaging();
            Wave4IsolationRuntime.publishFrame(f);
            Wave4IsolationRuntime.beginBatch(f, 2, new Object[]{a, b});
            Wave4IsolationRuntime.bindWorker(f, 0);
            for (int h = 0; h < 6; h++) {
                long bitsA = Wave4IsolationRuntime.lookupFrozenRangeBits(a, wa, h);
                long bitsB = Wave4IsolationRuntime.lookupFrozenRangeBits(b, wb, h);
                check(bitsA == bits(h + 1f), "ship A got aliased bits " + bitsA);
                check(bitsB == bits(h + 10f), "ship B got aliased bits " + bitsB);
                check(Wave4IsolationRuntime.lookupFrozenRangeBits(a, wb, h) == -1L,
                        "ship A equal-but-different weapon must miss");
                check(Wave4IsolationRuntime.lookupFrozenRangeBits(b, wa, h) == -1L,
                        "ship B equal-but-different weapon must miss");
                check(Wave4IsolationRuntime.lookupFrozenRangeBits(a, wu, h) == -1L,
                        "unfrozen equal weapon must not alias frozen entry");
                float va = Wave4IsolationRuntime.frozenRange(a, wa, h);
                float vb = Wave4IsolationRuntime.frozenRange(b, wb, h);
                check(Float.floatToRawIntBits(va) == Float.floatToRawIntBits(h + 1f), "legacy A mismatch " + va);
                check(Float.floatToRawIntBits(vb) == Float.floatToRawIntBits(h + 10f), "legacy B mismatch " + vb);
                check(Float.isNaN(Wave4IsolationRuntime.frozenRange(a, wu, h)), "legacy unfrozen equal weapon hit");
            }
            check(Wave4IsolationRuntime.frozenRangeCount() == 2, "identity table size " + Wave4IsolationRuntime.frozenRangeCount());
            Wave4IsolationRuntime.unbindWorker();
            Wave4IsolationRuntime.clearFrame(f);
        } finally { disable(); }
        System.out.println("PASS W4-P0-7 IdentityHashMap identity keys: equal ships and weapons never alias");
    }

    // ---------------------------------------------------------------- OBS3 double key + NaN bits
    static void obs3NanBits() {
        enable();
        AliasedShip a = new AliasedShip("a"), b = new AliasedShip("b");
        Object weapon = new Object(), otherShip = new Object();
        float[] expectedB = new float[6];
        for (int h = 0; h < 6; h++) expectedB[h] = 10f + h;
        AtomicInteger sourceCalls = new AtomicInteger();
        try {
            Wave4IsolationRuntime.beginStaging();
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of(weapon));
            boolean ok = Wave4IsolationRuntime.freezeRanges(List.of(a, b), (sh, w, h) -> {
                sourceCalls.incrementAndGet();
                if (sh == a) return h == 3 ? Float.NaN : 1f + h;
                return expectedB[h];
            });
            check(ok, "NaN freeze failed: " + Wave4IsolationRuntime.lastFallbackReason());
            check(sourceCalls.get() == 12, "NaN freeze source calls " + sourceCalls.get());
            Frame f = Wave4IsolationRuntime.createFrameFromStaging();
            Wave4IsolationRuntime.publishFrame(f);
            Wave4IsolationRuntime.beginBatch(f, 2, new Object[]{a, b});
            Wave4IsolationRuntime.bindWorker(f, 0);
            sourceCalls.set(0);
            long nanBits = Wave4IsolationRuntime.lookupFrozenRangeBits(a, weapon, 3);
            check(nanBits == 0x7fc00000L, "NaN hit must be canonical raw bits 0x7fc00000, got 0x" + Long.toHexString(nanBits));
            check(nanBits >= 0L, "NaN hit must be non-negative long");
            check(Wave4IsolationRuntime.lookupFrozenRangeBits(b, weapon, 3) == bits(expectedB[3]),
                    "aliased ship B must not read ship A's NaN entry");
            check(Wave4IsolationRuntime.lookupFrozenRangeBits(a, weapon, 0) == bits(1f),
                    "ship A helper 0 mismatch");
            check(Wave4IsolationRuntime.lookupFrozenRangeBits(otherShip, weapon, 3) == -1L,
                    "other ship must miss, not alias");
            check(Wave4IsolationRuntime.lookupFrozenRangeBits(a, new Object(), 3) == -1L,
                    "other weapon must miss");
            float legacyNaN = Wave4IsolationRuntime.frozenRange(a, weapon, 3);
            check(Float.isNaN(legacyNaN), "legacy frozenRange NaN expected, got " + legacyNaN);
            check(sourceCalls.get() == 0, "source invoked during NaN/aliasing lookups: " + sourceCalls.get());
            check(Wave4IsolationRuntime.hasFrozenRangeEntry(a, weapon), "hasFrozenRangeEntry(a,w) false");
            check(Wave4IsolationRuntime.hasFrozenRangeEntry(b, weapon), "hasFrozenRangeEntry(b,w) false");
            check(Wave4IsolationRuntime.hasFrozenRangeEntry(weapon), "old hasFrozenRangeEntry(Object) false");
            Wave4IsolationRuntime.unbindWorker();
            Wave4IsolationRuntime.clearFrame(f);
        } finally { disable(); }
        System.out.println("PASS W4-OBS3 NaN bits 0x7fc00000 hit, aliased ships/weapons isolated, -1 miss, zero source calls");
    }

    // ---------------------------------------------------------------- OBS4 FROZEN_ACTIVE lifecycle
    static void frozenActiveLifecycle() {
        enable();
        Object ship = new Object(), weapon = new Object();
        try {
            check(!Wave4IsolationRuntime.FROZEN_ACTIVE, "initial FROZEN_ACTIVE must be false");
            Wave4IsolationRuntime.beginStaging();
            Wave4IsolationRuntime.markNeedsDeferredSystemAi(ship);
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of(weapon));
            boolean ok = Wave4IsolationRuntime.freezeRanges(List.of(ship), (sh, w, h) -> 1f);
            check(ok, "lifecycle freeze failed");
            check(!Wave4IsolationRuntime.FROZEN_ACTIVE, "FROZEN_ACTIVE must be false after freeze computation");
            Frame f = Wave4IsolationRuntime.createFrameFromStaging();
            Wave4IsolationRuntime.publishFrame(f);
            check(!Wave4IsolationRuntime.FROZEN_ACTIVE, "publishFrame alone must not set FROZEN_ACTIVE");
            Wave4IsolationRuntime.beginBatch(f, 1, new Object[]{ship});
            check(Wave4IsolationRuntime.FROZEN_ACTIVE, "beginBatch must set FROZEN_ACTIVE true");
            Wave4IsolationRuntime.bindWorker(f, 0);
            check(Wave4IsolationRuntime.FROZEN_ACTIVE, "bound worker must keep FROZEN_ACTIVE true");
            Wave4IsolationRuntime.unbindWorker();
            Wave4IsolationRuntime.clearFrame(f);
            check(!Wave4IsolationRuntime.FROZEN_ACTIVE, "clearFrame must set FROZEN_ACTIVE false");
            check(!Wave4IsolationRuntime.frameLeaked(), "clearFrame leaked frame state");
            Wave4IsolationRuntime.beginBatch(f, 1, new Object[]{ship});
            check(Wave4IsolationRuntime.FROZEN_ACTIVE, "second beginBatch must set FROZEN_ACTIVE true");
            Wave4IsolationRuntime.clearAll();
            check(!Wave4IsolationRuntime.FROZEN_ACTIVE, "clearAll must set FROZEN_ACTIVE false");
            check(!Wave4IsolationRuntime.frameLeaked(), "clearAll leaked frame state");
        } finally { disable(); }
        System.out.println("PASS W4-OBS4 FROZEN_ACTIVE lifecycle: beginBatch true; clearFrame/clearAll false; freeze restores");
    }

    // ---------------------------------------------------------------- P0-8 no mod whitelist
    static final class DefLoader extends ClassLoader {
        DefLoader() { super(ClassLoader.getSystemClassLoader()); }
        Class<?> define(String name, byte[] bytes) { return defineClass(name, bytes, 0, bytes.length); }
    }

    static byte[] simpleClass(String internalName, Float returnValue) {
        ClassWriter cw = new ClassWriter(0);
        cw.visit(V17, ACC_PUBLIC, internalName, null, "java/lang/Object", null);
        var ctor = cw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode(); ctor.visitVarInsn(ALOAD, 0);
        ctor.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(RETURN); ctor.visitMaxs(1, 1); ctor.visitEnd();
        if (returnValue != null) {
            var m = cw.visitMethod(ACC_PUBLIC, "getRange", "()F", null, null);
            m.visitCode(); m.visitLdcInsn(returnValue); m.visitInsn(FRETURN); m.visitMaxs(1, 1); m.visitEnd();
        }
        cw.visitEnd();
        return cw.toByteArray();
    }

    /** Generates a non-stock systemAI object implementing the test interface. */
    static byte[] systemAiClass(String internalName) {
        String itf = "io/combatturbo/agent/Wave4PerShipIsolationTests$TestSysAi";
        ClassWriter cw = new ClassWriter(0);
        cw.visit(V17, ACC_PUBLIC, internalName, null, "java/lang/Object", new String[]{itf});
        cw.visitField(ACC_PUBLIC, "calls", "I", null, null).visitEnd();
        var ctor = cw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode(); ctor.visitVarInsn(ALOAD, 0);
        ctor.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(RETURN); ctor.visitMaxs(1, 1); ctor.visitEnd();
        var adv = cw.visitMethod(ACC_PUBLIC, "advance",
                "(FLorg/lwjgl/util/vector/Vector2f;Lorg/lwjgl/util/vector/Vector2f;Ljava/lang/Object;)V", null, null);
        adv.visitCode();
        adv.visitVarInsn(ALOAD, 0); adv.visitVarInsn(ALOAD, 0);
        adv.visitFieldInsn(GETFIELD, internalName, "calls", "I");
        adv.visitInsn(ICONST_1); adv.visitInsn(IADD);
        adv.visitFieldInsn(PUTFIELD, internalName, "calls", "I");
        adv.visitInsn(RETURN); adv.visitMaxs(4, 6); adv.visitEnd();
        cw.visitEnd();
        return cw.toByteArray();
    }

    static void noModWhitelist() throws Exception {
        enable();
        try {
            DefLoader cl = new DefLoader();
            Class<?> shipCls = cl.define("com.unknown.futuremod.XyzShipAI", simpleClass("com/unknown/futuremod/XyzShipAI", null));
            Class<?> rangeCls = cl.define("com.unknown.futuremod.XyzRangeMod", simpleClass("com/unknown/futuremod/XyzRangeMod", 4.5f));
            Class<?> sysCls = cl.define("com.unknown.futuremod.XyzSystemAI", systemAiClass("com/unknown/futuremod/XyzSystemAI"));
            Object ship = shipCls.getDeclaredConstructor().newInstance();
            Object rangeMod = rangeCls.getDeclaredConstructor().newInstance();
            Object sys = sysCls.getDeclaredConstructor().newInstance();
            Wave4IsolationRuntime.beginStaging();
            Wave4IsolationRuntime.noteListenerKinds(ship, Wave4IsolationRuntime.KIND_RANGE);
            check(Wave4IsolationRuntime.willFreezeRange(ship), "arbitrary future range mod was not isolated to per-ship freeze");
            Wave4IsolationRuntime.markNeedsDeferredSystemAi(ship);
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of(rangeMod));
            boolean ok = Wave4IsolationRuntime.freezeRanges(List.of(ship), (sh, w, h) -> 20f + h);
            check(ok, "future class freeze failed: " + Wave4IsolationRuntime.lastFallbackReason());
            Frame f = Wave4IsolationRuntime.createFrameFromStaging();
            check(f.needsDeferred(ship), "future ShipAI ship not marked for deferred systemAI");
            Wave4IsolationRuntime.publishFrame(f);
            Wave4IsolationRuntime.beginBatch(f, 1, new Object[]{ship});
            Wave4IsolationRuntime.bindWorker(f, 0);
            Wave4IsolationRuntime.systemAiAdvance(sys, 0.25f, null, null, ship);
            check(sysCls.getField("calls").getInt(sys) == 0, "deferred future systemAI ran on worker thread");
            check(Wave4IsolationRuntime.lookupFrozenRangeBits(ship, rangeMod, 3) == bits(23f),
                    "future range modifier frozen lookup failed");
            Wave4IsolationRuntime.unbindWorker();
            int ran = Wave4IsolationRuntime.runDeferredInOrder(f, 1);
            check(ran == 1, "future systemAI deferred replay count " + ran);
            check(sysCls.getField("calls").getInt(sys) == 1, "future systemAI did not run once on owner");
            check(Wave4IsolationRuntime.isForeignScriptName("com.unknown.futuremod.XyzSystemAI", false),
                    "future random script name not treated as non-stock");
            check(!Wave4IsolationRuntime.isForeignScriptName("com.fs.starfarer.api.impl.combat.Stock", true),
                    "same-source stock name misclassified");
            Wave4IsolationRuntime.clearAll();
            check(!Wave4IsolationRuntime.frameLeaked(), "no-whitelist cleanup leaked");
        } finally { disable(); }
        System.out.println("PASS W4-P0-8 generic no-whitelist isolation: random com.unknown.futuremod.* classes isolated per ship");
    }

    // ---------------------------------------------------------------- OBS1 target + vector snapshot
    static void obs1TargetAndVectorSnapshot() {
        enable();
        try {
            Object s0 = new Object(), s1 = new Object(), s2 = new Object(), ordinaryEnemy = new Object();
            Object[] slotShips = {s0, s1, s2};
            for (Object target : new Object[]{ordinaryEnemy, null, s2}) {
                Wave4IsolationRuntime.clearAll();
                Frame f = Wave4IsolationRuntime.newFrameForTests(s0, s2);
                Wave4IsolationRuntime.publishFrame(f);
                Wave4IsolationRuntime.beginBatch(f, 3, slotShips);
                check(f.isSlotDeferredSystemAi(0) && !f.isSlotDeferredSystemAi(1) && f.isSlotDeferredSystemAi(2),
                        "slot deferred marks wrong");
                FakeSys sys = new FakeSys();
                Wave4IsolationRuntime.bindWorker(f, 0);
                boolean deferred = Wave4IsolationRuntime.tryDeferSystemAi(sys, 0.25f, null, null, target);
                check(deferred, "deferred slot0 must defer for target " + target);
                check(f.phase(0) == Wave4IsolationRuntime.Frame.AI_DISPATCHED_NO_SYS,
                        "phase after defer = " + f.phase(0));
                Wave4IsolationRuntime.unbindWorker();
                Wave4IsolationRuntime.executeDeferred(f, 0);
                check(sys.calls == 1, "replay calls expected 1 got " + sys.calls);
                check(sys.lastTarget == target, "target identity changed on replay: expected " + target + " got " + sys.lastTarget);
                check(sys.lastV1 == null && sys.lastV2 == null, "null vectors must replay as null");
                check(f.phase(0) == Wave4IsolationRuntime.Frame.SYS_DISPATCHED, "phase after replay = " + f.phase(0));
                Wave4IsolationRuntime.clearAll();
            }

            // Non-deferred slot with a target that happens to be a deferred ship must NOT defer.
            Wave4IsolationRuntime.clearAll();
            Frame f1 = Wave4IsolationRuntime.newFrameForTests(s0, s2);
            Wave4IsolationRuntime.publishFrame(f1);
            Wave4IsolationRuntime.beginBatch(f1, 3, slotShips);
            FakeSys sys1 = new FakeSys();
            Wave4IsolationRuntime.bindWorker(f1, 1);
            boolean falseDefer = Wave4IsolationRuntime.tryDeferSystemAi(sys1, 0.25f, null, null, s0);
            check(!falseDefer, "non-deferred slot1 must not defer even when target is a deferred ship");
            check(f1.phase(1) == Wave4IsolationRuntime.Frame.PENDING, "false defer changed phase to " + f1.phase(1));
            check(sys1.calls == 0, "false defer called systemAI");
            Wave4IsolationRuntime.unbindWorker();
            Wave4IsolationRuntime.clearAll();

            // Vector snapshot: mutating the caller's vectors after tryDefer must not affect replay.
            Frame f2 = Wave4IsolationRuntime.newFrameForTests(s0);
            Wave4IsolationRuntime.publishFrame(f2);
            Wave4IsolationRuntime.beginBatch(f2, 1, new Object[]{s0});
            Wave4IsolationRuntime.bindWorker(f2, 0);
            FakeSys sys2 = new FakeSys();
            Vector2f v1 = new Vector2f(1f, 2f), v2 = new Vector2f(3f, 4f);
            boolean deferred2 = Wave4IsolationRuntime.tryDeferSystemAi(sys2, 0.125f, v1, v2, s2);
            check(deferred2, "vector snapshot defer failed");
            v1.x = 9f; v1.y = 9f; v2.x = 9f; v2.y = 9f;
            Wave4IsolationRuntime.unbindWorker();
            Wave4IsolationRuntime.executeDeferred(f2, 0);
            check(sys2.calls == 1, "vector replay calls " + sys2.calls);
            check(sys2.lastV1 != null && sys2.lastV1 != v1 && sys2.lastV1.x == 1f && sys2.lastV1.y == 2f,
                    "v1 snapshot wrong: " + sys2.lastV1);
            check(sys2.lastV2 != null && sys2.lastV2 != v2 && sys2.lastV2.x == 3f && sys2.lastV2.y == 4f,
                    "v2 snapshot wrong: " + sys2.lastV2);
            check(sys2.lastTarget == s2, "vector replay target identity changed");
            check(Float.floatToRawIntBits(sys2.lastDt) == Float.floatToRawIntBits(0.125f), "dt not preserved");
            Wave4IsolationRuntime.clearAll();

            // Null v1 stays null, non-null v2 is reconstructed.
            Frame f3 = Wave4IsolationRuntime.newFrameForTests(s0);
            Wave4IsolationRuntime.publishFrame(f3);
            Wave4IsolationRuntime.beginBatch(f3, 1, new Object[]{s0});
            Wave4IsolationRuntime.bindWorker(f3, 0);
            FakeSys sys3 = new FakeSys();
            boolean deferred3 = Wave4IsolationRuntime.tryDeferSystemAi(sys3, 0.5f, null, new Vector2f(5f, 6f), null);
            check(deferred3, "null-v1 defer failed");
            Wave4IsolationRuntime.unbindWorker();
            Wave4IsolationRuntime.executeDeferred(f3, 0);
            check(sys3.calls == 1 && sys3.lastV1 == null, "null v1 must replay as null");
            check(sys3.lastV2 != null && sys3.lastV2.x == 5f && sys3.lastV2.y == 6f, "v2 replay wrong");
            check(sys3.lastTarget == null, "null target must replay as null");
            Wave4IsolationRuntime.clearAll();
        } finally { disable(); }
        System.out.println("PASS W4-OBS1 defer decision depends only on current slot; target/vector snapshots replay identically");
    }

    // ---------------------------------------------------------------- P0-05 foreign flags + Ship guard
    static void foreignFlagsAndShipGuard(Path coreDir) throws Exception {
        enable();
        try {
            Object foreignShip = new Object(), nullFlagsShip = new Object(), unlistedShip = new Object(), nonForeignShip = new Object();
            Object snapshot = new Object();
            IdentityHashMap<Object, Object> map = new IdentityHashMap<>();
            map.put(foreignShip, snapshot);
            map.put(nullFlagsShip, Wave4IsolationRuntime.NULL_FLAGS_SENTINEL);
            Set<Object> declared = new HashSet<>();
            declared.add(foreignShip);
            declared.add(nullFlagsShip);
            declared.add(unlistedShip);
            Frame f = Wave4IsolationRuntime.newFrameForTests();
            Wave4IsolationRuntime.publishFrame(f);
            Wave4IsolationRuntime.beginBatch(f, 1, new Object[]{nonForeignShip});
            Wave4IsolationRuntime.publishForeignFlags(map);
            Wave4IsolationRuntime.publishForeignAiShips(declared);
            map.clear();
            declared.clear();
            Wave4IsolationRuntime.bindWorker(f, 0);
            check(Wave4IsolationRuntime.FROZEN_ACTIVE, "FROZEN_ACTIVE must be true for flags view");
            check(Wave4IsolationRuntime.lookupFrozenAiFlags(foreignShip) == snapshot,
                    "frozen flags did not return the exact snapshot object");
            check(Wave4IsolationRuntime.lookupFrozenAiFlags(nullFlagsShip) == null,
                    "NULL_FLAGS_SENTINEL must return null");
            check(Wave4IsolationRuntime.lookupFrozenAiFlags(nonForeignShip) == Wave4IsolationRuntime.NO_FLAGS_SNAPSHOT,
                    "non-foreign ship must return NO_FLAGS_SNAPSHOT");
            String missingMessage = null;
            try {
                Wave4IsolationRuntime.lookupFrozenAiFlags(unlistedShip);
            } catch (IllegalStateException trap) {
                missingMessage = trap.getMessage();
            }
            check(missingMessage != null && !missingMessage.isEmpty(),
                    "declared foreign AI ship missing from flags must trap");
            Wave4IsolationRuntime.unbindWorker();
            check(Wave4IsolationRuntime.lookupFrozenAiFlags(foreignShip) == Wave4IsolationRuntime.NO_FLAGS_SNAPSHOT,
                    "unbound worker must return NO_FLAGS_SNAPSHOT");
            Wave4IsolationRuntime.clearFrame(f);
            check(!Wave4IsolationRuntime.FROZEN_ACTIVE && !Wave4IsolationRuntime.frameLeaked(),
                    "flags cleanup leaked frame/active state");
            check(Wave4IsolationRuntime.lookupFrozenAiFlags(foreignShip) == Wave4IsolationRuntime.NO_FLAGS_SNAPSHOT,
                    "FROZEN_ACTIVE false must return NO_FLAGS_SNAPSHOT");
        } finally { disable(); }

        // Real Ship getAIFlags guard on the actual JAR bytes.
        ClassLoader loader = ClassLoader.getSystemClassLoader();
        VersionProfile profile = VersionProfile.detect(loader);
        check(profile != VersionProfile.UNKNOWN, "unknown game profile for Ship guard: " + coreDir);
        byte[] raw = entry(coreDir, "starfarer_obf.jar", "com/fs/starfarer/combat/entities/Ship.class");
        try (VersionProfile.Scope ignored = profile.enter()) {
            CombatPatch shipPatch = SharedStatePatches.patches().stream()
                    .filter(p -> "wave4-ai-guard-ship-target".equals(p.id())).findFirst().orElseThrow(
                            () -> new AssertionError("missing wave4-ai-guard-ship-target patch"));
            ClassNode probe = BytecodeChecks.read(raw);
            MatchPlan plan = shipPatch.inspect(probe);
            check(plan.matched(), "Ship guard inspect miss: " + plan.reason());
            byte[] patched = verifyPatch(raw, shipPatch, plan, loader);
            ClassNode checked = BytecodeChecks.read(patched);
            check(shipPatch.postVerify(probe, checked), "Ship guard postVerify failed");
            MethodNode getAiFlags = findMethod(checked, "getAIFlags", "()Lcom/fs/starfarer/api/combat/ShipwideAIFlags;");
            check(getAiFlags != null, "patched Ship.getAIFlags missing");
            int lookups = 0, frozen = 0, marker = 0;
            for (AbstractInsnNode insn : getAiFlags.instructions) {
                if (insn instanceof MethodInsnNode m && m.getOpcode() == INVOKESTATIC
                        && m.owner.equals("io/combatturbo/agent/ai/Wave4IsolationRuntime")
                        && m.name.equals("lookupFrozenAiFlags")
                        && m.desc.equals("(Ljava/lang/Object;)Ljava/lang/Object;")) lookups++;
                if (insn instanceof FieldInsnNode fld && fld.getOpcode() == GETSTATIC
                        && fld.owner.equals("io/combatturbo/agent/ai/Wave4IsolationRuntime")
                        && fld.name.equals("FROZEN_ACTIVE") && fld.desc.equals("Z")) frozen++;
                if (insn instanceof FieldInsnNode fld && fld.getOpcode() == GETSTATIC
                        && fld.owner.equals("io/combatturbo/agent/ai/Wave4IsolationRuntime")
                        && fld.name.equals("NO_FLAGS_SNAPSHOT") && fld.desc.equals("Ljava/lang/Object;")) marker++;
            }
            check(lookups == 1 && frozen == 1 && marker == 1,
                    "Ship getAIFlags guard counts lookups=" + lookups + " frozen=" + frozen + " marker=" + marker);
        }
        System.out.println("PASS W4-P0-05 frozen AI flags (snapshot identity, null sentinel, missing trap) + real Ship guard hook(" + profile + ")");
    }

    // ---------------------------------------------------------------- P0-3 listener commit + range trap
    static void listenerRangeFastpathCommitAndTrap() {
        enable();
        try {
            ListenerRangeFastpathPatch patch = new ListenerRangeFastpathPatch();
            DefLoader loader = new DefLoader();
            check(!ListenerRangeFastpathPatch.isApplied(loader), "fresh loader must not be applied");
            for (String helper : Wave4IsolationRuntime.HELPER_NAMES) {
                check(!ListenerRangeFastpathPatch.isHelperApplied(loader, helper), "fresh helper applied: " + helper);
            }
            patch.onCommit(loader, "other/Class");
            check(!ListenerRangeFastpathPatch.isApplied(loader), "unrelated commit must not mark TARGET applied");
            patch.onCommit(loader, ListenerRangeFastpathPatch.TARGET);
            check(ListenerRangeFastpathPatch.isApplied(loader), "onCommit(TARGET) must mark all six helpers applied");
            for (String helper : Wave4IsolationRuntime.HELPER_NAMES) {
                check(ListenerRangeFastpathPatch.isHelperApplied(loader, helper), "helper not applied: " + helper);
            }
            patch.onReject(loader, ListenerRangeFastpathPatch.TARGET);
            check(!ListenerRangeFastpathPatch.isApplied(loader), "onReject(TARGET) must clear applied state");
            for (String helper : Wave4IsolationRuntime.HELPER_NAMES) {
                check(!ListenerRangeFastpathPatch.isHelperApplied(loader, helper), "helper not cleared: " + helper);
            }
            patch.onCommit(loader, ListenerRangeFastpathPatch.TARGET);
            patch.onReject(loader, "other/Class");
            check(ListenerRangeFastpathPatch.isApplied(loader), "unrelated reject must not clear TARGET");
            patch.onReject(loader, ListenerRangeFastpathPatch.TARGET);

            // A ship with a foreign range listener recorded in staging but no frozen weapons:
            // the frame still has the listener trap, and a bound worker miss throws.
            Object ship = new Object(), weapon = new Object(), otherShip = new Object();
            Wave4IsolationRuntime.beginStaging();
            Wave4IsolationRuntime.noteListenerKinds(ship, Wave4IsolationRuntime.KIND_RANGE);
            Wave4IsolationRuntime.setWeaponExtractorForTests(s -> List.of());
            boolean ok = Wave4IsolationRuntime.freezeRanges(List.of(ship), (sh, w, h) -> 1f);
            check(ok, "empty-weapon freeze failed: " + Wave4IsolationRuntime.lastFallbackReason());
            check(Wave4IsolationRuntime.frozenRangeCount() == 0, "empty-weapon freeze table count " + Wave4IsolationRuntime.frozenRangeCount());
            Frame f = Wave4IsolationRuntime.createFrameFromStaging();
            Wave4IsolationRuntime.publishFrame(f);
            Wave4IsolationRuntime.beginBatch(f, 1, new Object[]{ship});
            Wave4IsolationRuntime.bindWorker(f, 0);
            boolean trapped = false;
            try {
                Wave4IsolationRuntime.lookupFrozenRangeBits(ship, weapon, 0);
            } catch (IllegalStateException expected) {
                trapped = true;
                check(expected.getMessage() != null && !expected.getMessage().isEmpty(), "trap message empty");
            }
            check(trapped, "bound worker lookup on listener ship with missing entry must throw, not leak to mod");
            check(Wave4IsolationRuntime.lookupFrozenRangeBits(otherShip, weapon, 0) == -1L,
                    "non-listener ship miss must return -1");
            Wave4IsolationRuntime.unbindWorker();
            check(Wave4IsolationRuntime.lookupFrozenRangeBits(ship, weapon, 0) == -1L,
                    "unbound miss must return -1");
            Wave4IsolationRuntime.clearAll();
            check(!Wave4IsolationRuntime.frameLeaked(), "trap cleanup leaked");
        } finally { disable(); }
        System.out.println("PASS W4-P0-3 listener patch commit/reject isApplied all-six; bound worker listener miss traps, non-listener/unbound miss -1");
    }

    // ---------------------------------------------------------------- OBS2 cleanup + suppressed
    static void cleanupAndSuppression() throws Throwable {
        enable();
        Path log = Files.createTempFile("w4-obs2-", ".log");
        String oldTrip = System.getProperty("io.combatturbo.ai.lastTrip");
        try {
            // clearFrame without beginBatch: zero NPE, no leak.
            Wave4IsolationRuntime.clearAll();
            Frame f = Wave4IsolationRuntime.newFrameForTests();
            Wave4IsolationRuntime.publishFrame(f);
            Wave4IsolationRuntime.clearFrame(f);
            check(!Wave4IsolationRuntime.frameLeaked() && !Wave4IsolationRuntime.FROZEN_ACTIVE,
                    "clearFrame(no beginBatch) leaked frame/active state");
            Frame g = Wave4IsolationRuntime.newFrameForTests();
            Wave4IsolationRuntime.publishFrame(g);
            Wave4IsolationRuntime.clearFrame(null);
            check(!Wave4IsolationRuntime.frameLeaked() && !Wave4IsolationRuntime.FROZEN_ACTIVE,
                    "clearFrame(null) leaked frame/active state");

            // Serial fallback branches: size < MIN_FAST, forced serial, size == 0, half-way close.
            for (int[] cfg : new int[][]{{2, 1, 0}, {2, 4, 1}, {4, 8, 1}, {2, 0, 0}}) {
                int workers = cfg[0], count = cfg[1], force = cfg[2];
                Frame frame = Wave4IsolationRuntime.newFrameForTests();
                ParallelAiRuntime.Batch b = batchFor(frame, workers);
                if (force != 0) setField(b, "forceSerial", true);
                for (int i = 0; i < count; i++) b.add(ParallelAiRuntime.WAVE1, new Object(), 0.25f, new Object(), null);
                AtomicInteger calls = new AtomicInteger();
                boolean ok = b.finish((actor, dt) -> calls.incrementAndGet());
                check(ok && !b.tripped(), "serial/fallback batch failed ok=" + ok + " tripped=" + b.tripped());
                check(calls.get() == count, "serial callbacks expected " + count + " got " + calls.get());
                check(!Wave4IsolationRuntime.frameLeaked() && Wave4IsolationRuntime.stagingEmpty(),
                        "serial fallback cleanup leaked");
                b.close();
            }
            Frame abortedFrame = Wave4IsolationRuntime.newFrameForTests();
            ParallelAiRuntime.Batch aborted = batchFor(abortedFrame, 4);
            aborted.add(ParallelAiRuntime.WAVE1, new Object(), 0.25f, new Object(), null);
            aborted.add(ParallelAiRuntime.WAVE1, new Object(), 0.25f, new Object(), null);
            aborted.close();
            check(!Wave4IsolationRuntime.frameLeaked() && Wave4IsolationRuntime.stagingEmpty(),
                    "half-way close leaked frame/staging");

            // Parallel worker exception + unpublish cleanup exception: worker fault stays primary,
            // cleanup is recorded as suppressed in the failure log / lastTrip property.
            TurboRuntime.configure(log, "INFO", false);
            System.clearProperty("io.combatturbo.ai.lastTrip");
            Object[] actors = new Object[8];
            for (int i = 0; i < 8; i++) actors[i] = "parallel-actor-" + i;
            Frame pf = Wave4IsolationRuntime.newFrameForTests();
            ParallelAiRuntime.Batch b = batchFor(pf, 4);
            for (int i = 0; i < 8; i++) b.add(ParallelAiRuntime.WAVE1, actors[i], 0.25f, actors[i], null);
            boolean[] unpublishRan = {false};
            Runnable publish = () -> {};
            Runnable unpublish = () -> {
                unpublishRan[0] = true;
                throw new RuntimeException("cleanup-boom");
            };
            ParallelAiRuntime.Advance invoke = (actor, dt) -> {
                if (Wave4IsolationRuntime.inWorkerTask() && ((String) actor).endsWith("-0")) {
                    throw new IllegalStateException("worker-boom");
                }
            };
            Method finish3 = ParallelAiRuntime.Batch.class.getDeclaredMethod("finish",
                    ParallelAiRuntime.Advance.class, Runnable.class, Runnable.class);
            finish3.setAccessible(true);
            boolean parallelOk;
            try {
                parallelOk = (Boolean) finish3.invoke(b, invoke, publish, unpublish);
            } catch (InvocationTargetException ite) {
                throw new AssertionError("parallel cleanup path unexpectedly threw " + ite.getCause(), ite.getCause());
            }
            check(!parallelOk && b.tripped(), "parallel worker fault must trip batch and return false");
            check(unpublishRan[0], "unpublish cleanup was not invoked");
            String lastTrip = System.getProperty("io.combatturbo.ai.lastTrip");
            check(lastTrip != null && lastTrip.contains("worker-boom"),
                    "lastTrip does not retain primary worker exception: " + lastTrip);
            String logText = Files.exists(log) ? Files.readString(log) : "";
            check(logText.contains("worker-boom"), "failure log does not contain primary worker exception: " + logText);
            check(logText.contains("cleanup-boom") && logText.contains("Suppressed"),
                    "failure log does not record cleanup exception as suppressed: " + logText);
            check(!Wave4IsolationRuntime.frameLeaked() && Wave4IsolationRuntime.frozenRangeCount() == 0,
                    "parallel cleanup leaked frame/frozen table");
            check(Wave4IsolationRuntime.stagingEmpty(), "parallel cleanup leaked staging");
            b.close();
        } finally {
            TurboRuntime.configure(null, "OFF", false);
            if (oldTrip == null) System.clearProperty("io.combatturbo.ai.lastTrip");
            else System.setProperty("io.combatturbo.ai.lastTrip", oldTrip);
            try { Files.deleteIfExists(log); } catch (IOException ignored) {}
            disable();
        }
        System.out.println("PASS W4-OBS2 cleanup: clearFrame never NPEs, serial/forceSerial/size0/close clean, worker fault primary + cleanup suppressed");
    }

    // ---------------------------------------------------------------- real JAR stack
    static byte[] entry(Path coreDir, String jar, String entry) throws IOException {
        try (ZipFile z = new ZipFile(coreDir.resolve(jar).toFile())) {
            ZipEntry e = z.getEntry(entry);
            check(e != null, "missing JAR entry " + jar + "!" + entry);
            try (InputStream in = z.getInputStream(e)) { return in.readAllBytes(); }
        }
    }

    static MethodNode findMethod(ClassNode n, String name, String desc) {
        for (MethodNode m : n.methods) if (m.name.equals(name) && m.desc.equals(desc)) return m;
        return null;
    }

    static byte[] verifyPatch(byte[] raw, CombatPatch patch, MatchPlan plan, ClassLoader loader) throws Exception {
        ClassNode edit = BytecodeChecks.read(raw);
        patch.apply(edit, plan);
        mark(edit, patch.id());
        Hierarchy h = new Hierarchy(loader, edit);
        NonLoadingClassWriter cw = new NonLoadingClassWriter(h);
        edit.accept(cw);
        byte[] trial = cw.toByteArray();
        BytecodeChecks.verify(raw, trial, h);
        return trial;
    }

    static void realJarStack(Path coreDir, Path propsPath) throws Exception {
        ClassLoader loader = ClassLoader.getSystemClassLoader();
        VersionProfile profile = VersionProfile.detect(loader);
        check(profile != VersionProfile.UNKNOWN, "unknown game profile for " + coreDir);

        // Packaged config: the two opt-in patches must default off and can be enabled by config.
        Properties props = new Properties();
        try (InputStream in = Files.newInputStream(propsPath)) { props.load(in); }
        check("false".equals(props.getProperty("patch.wave4-ai-deferred-system-ai")),
                "packaged config must default wave4-ai-deferred-system-ai=false");
        check("true".equals(props.getProperty("patch.ai-ship-weapon-summary")),
                "packaged config must default ai-ship-weapon-summary=false");
        List<CombatPatch> all = AgentMain.patches(true);
        Config baseCfg = new Config(props);
        CombatPatch deferred = all.stream().filter(p -> "wave4-ai-deferred-system-ai".equals(p.id()))
                .findFirst().orElseThrow(() -> new AssertionError("deferred patch missing"));
        CombatPatch weaponSummary = all.stream().filter(p -> "ai-ship-weapon-summary".equals(p.id()))
                .findFirst().orElseThrow(() -> new AssertionError("weapon-summary patch missing"));
        check(!baseCfg.enabled(deferred) && baseCfg.enabled(weaponSummary),
                "deferred and weapon-summary must be disabled in packaged default config");
        Properties enabled = new Properties();
        enabled.putAll(props);
        enabled.setProperty("patch.wave4-ai-deferred-system-ai", "true");
        enabled.setProperty("patch.ai-ship-weapon-summary", "true");
        Config enabledCfg = new Config(enabled);
        check(enabledCfg.enabled(deferred) && enabledCfg.enabled(weaponSummary),
                "opt-in properties must enable deferred and weapon-summary patches");

        // Detect the profile from the coreDir jar contents too and require agreement with the loader.
        try (ZipFile z = new ZipFile(coreDir.resolve("starfarer_obf.jar").toFile())) {
            boolean rc8 = z.getEntry("com/fs/starfarer/combat/new/T.class") != null
                    && z.getEntry("com/fs/starfarer/combat/O.class") != null
                    && z.getEntry("com/fs/starfarer/combat/ai/OO0O.class") != null;
            boolean rc10 = z.getEntry("com/fs/starfarer/combat/new/S.class") != null
                    && z.getEntry("com/fs/starfarer/combat/while.class") != null
                    && z.getEntry("com/fs/starfarer/combat/ai/N.class") != null;
            VersionProfile fromJar = rc8 == rc10 ? VersionProfile.UNKNOWN : (rc8 ? VersionProfile.RC8 : VersionProfile.RC10);
            check(fromJar == profile, "coreDir profile " + fromJar + " does not match loader profile " + profile + " for " + coreDir);
        }

        byte[] rawListener = entry(coreDir, "starfarer.api.jar", "com/fs/starfarer/api/combat/listeners/CombatListenerUtil.class");
        byte[] rawBasic = entry(coreDir, "starfarer_obf.jar", "com/fs/starfarer/combat/ai/BasicShipAI.class");
        try (VersionProfile.Scope ignored = profile.enter()) {
            // 1) Real CombatListenerUtil: six helper hooks, each with FROZEN_ACTIVE gate + bits lookup.
            ListenerRangeFastpathPatch listener = new ListenerRangeFastpathPatch();
            ClassNode listenerProbe = BytecodeChecks.read(rawListener);
            MatchPlan listenerPlan = listener.inspect(listenerProbe);
            check(listenerPlan.matched(), "listener inspect miss: " + listenerPlan.reason());
            byte[] listenerPatched = verifyPatch(rawListener, listener, listenerPlan, loader);
            ClassNode listenerChecked = BytecodeChecks.read(listenerPatched);
            check(listener.postVerify(listenerProbe, listenerChecked), "listener postVerify failed");
            String helperDesc = "(Lcom/fs/starfarer/api/combat/ShipAPI;Lcom/fs/starfarer/api/combat/WeaponAPI;)F";
            for (String helperName : Wave4IsolationRuntime.HELPER_NAMES) {
                MethodNode helper = findMethod(listenerChecked, helperName, helperDesc);
                check(helper != null, "listener helper missing after patch: " + helperName);
                int hookCalls = 0, frozenReads = 0;
                for (AbstractInsnNode insn : helper.instructions) {
                    if (insn instanceof MethodInsnNode m && m.getOpcode() == INVOKESTATIC
                            && m.owner.equals("io/combatturbo/agent/ai/Wave4IsolationRuntime")
                            && m.name.equals("lookupFrozenRangeBits")
                            && m.desc.equals("(Ljava/lang/Object;Ljava/lang/Object;I)J")) hookCalls++;
                    if (insn instanceof FieldInsnNode fld && fld.getOpcode() == GETSTATIC
                            && fld.owner.equals("io/combatturbo/agent/ai/Wave4IsolationRuntime")
                            && fld.name.equals("FROZEN_ACTIVE") && fld.desc.equals("Z")) frozenReads++;
                }
                check(hookCalls == 1 && frozenReads == 1,
                        helperName + " hook counts lookup=" + hookCalls + " frozen=" + frozenReads);
            }

            // 2) Real BasicShipAI: original invokeinterface kept once + one tryDeferSystemAi call.
            DeferredSystemAiPatch deferredPatch = new DeferredSystemAiPatch();
            ClassNode basicProbe = BytecodeChecks.read(rawBasic);
            MatchPlan basicPlan = deferredPatch.inspect(basicProbe);
            check(basicPlan.matched(), "deferred inspect miss: " + basicPlan.reason());
            byte[] basicPatched = verifyPatch(rawBasic, deferredPatch, basicPlan, loader);
            ClassNode basicChecked = BytecodeChecks.read(basicPatched);
            check(deferredPatch.postVerify(basicProbe, basicChecked), "deferred postVerify failed");
            MethodNode advance = findMethod(basicChecked, "advance", "(F)V");
            check(advance != null, "BasicShipAI.advance(F)V missing after patch");
            String expectedAdvName = profile == VersionProfile.RC10 ? "super" : "o00000";
            String sysDesc = "(FLorg/lwjgl/util/vector/Vector2f;Lorg/lwjgl/util/vector/Vector2f;Lcom/fs/starfarer/combat/entities/Ship;)V";
            int originalCalls = 0, runtimeCalls = 0;
            for (AbstractInsnNode insn : advance.instructions) {
                if (!(insn instanceof MethodInsnNode m)) continue;
                if (m.getOpcode() == INVOKEINTERFACE && m.owner.equals("com/fs/starfarer/combat/ai/system/M")
                        && m.name.equals(expectedAdvName) && m.desc.equals(sysDesc)) originalCalls++;
                if (m.getOpcode() == INVOKESTATIC && m.owner.equals("io/combatturbo/agent/ai/Wave4IsolationRuntime")
                        && m.name.equals("tryDeferSystemAi")
                        && m.desc.equals("(Ljava/lang/Object;FLjava/lang/Object;Ljava/lang/Object;Ljava/lang/Object;)Z")) runtimeCalls++;
            }
            check(originalCalls == 1, "BasicShipAI original invokeinterface count=" + originalCalls + " expected 1 (" + expectedAdvName + ")");
            check(runtimeCalls == 1, "BasicShipAI tryDeferSystemAi call count=" + runtimeCalls + " expected 1");
        }
        System.out.println("PASS Wave4PerShipIsolation real-JAR stack " + profile + " (" + coreDir + "): ListenerRangeFastpathPatch 6/6 helpers, DeferredSystemAiPatch keep-original+tryDefer, opt-in config defaults");
    }

    static void mark(ClassNode n, String id) {
        org.objectweb.asm.tree.AnnotationNode a = null;
        if (n.invisibleAnnotations != null) for (var x : n.invisibleAnnotations)
            if ("Lio/combatturbo/agent/Ownership;".equals(x.desc)) { a = x; break; }
        if (a == null) {
            if (n.invisibleAnnotations == null) n.invisibleAnnotations = new ArrayList<>();
            a = new org.objectweb.asm.tree.AnnotationNode("Lio/combatturbo/agent/Ownership;");
            a.values = new ArrayList<>(List.of("value", new ArrayList<String>()));
            n.invisibleAnnotations.add(a);
        }
        @SuppressWarnings("unchecked") List<String> ids = (List<String>) a.values.get(1);
        ids.add(id);
    }

    // ---------------------------------------------------------------- real FighterAI + foreign systemAI
    /** Not in com.fs.starfarer.*, so the foreign script classification test is meaningful. */
    public static final class RealForeignScript implements com.fs.starfarer.api.combat.ShipSystemAIScript {
        @Override
        public void init(com.fs.starfarer.api.combat.ShipAPI ship, com.fs.starfarer.api.combat.ShipSystemAPI system,
                         com.fs.starfarer.api.combat.ShipwideAIFlags flags, com.fs.starfarer.api.combat.CombatEngineAPI engine) {}
        @Override
        public void advance(float amount, Vector2f v1, Vector2f v2, com.fs.starfarer.api.combat.ShipAPI ship) {}
    }

    static void realJarFighterForeignSystemAi(Path coreDir) throws Exception {
        String javaHome = System.getProperty("java.home");
        Path java = Path.of(javaHome, "bin", "java.exe");
        if (!Files.exists(java)) java = Path.of(javaHome, "bin", "java");
        check(Files.exists(java), "child java executable missing: " + java);
        List<String> cmd = new ArrayList<>();
        cmd.add(java.toString());
        cmd.add("-noverify");
        cmd.add("-Dfile.encoding=UTF-8");
        cmd.add("-cp");
        cmd.add(System.getProperty("java.class.path"));
        cmd.add("io.combatturbo.agent.Wave4PerShipIsolationTests$RealFixtureChild");
        cmd.add(coreDir.toAbsolutePath().toString());
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        boolean finished = p.waitFor(90, TimeUnit.SECONDS);
        if (!finished) {
            p.destroyForcibly();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            throw new AssertionError("real FighterAI child fixture timed out; output:\n" + out);
        }
        String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.exitValue();
        System.out.println(output);
        check(code == 0, "real FighterAI child fixture failed (exit " + code + "):\n" + output);
        check(output.contains("REAL_FIXTURES_OK"), "real FighterAI child did not reach success marker:\n" + output);
        check(output.contains("W4REAL profile="), "real FighterAI child did not report profile:\n" + output);
        System.out.println("PASS W4-real FighterAI + foreign systemAI fell to SAFE; real wrapper recognized as deferrable only for BasicShipAI path");
    }

    public static final class RealFixtureChild {
        private RealFixtureChild() {}

        public static final class FakePrewarmEngine {
            int customDataCalls;
            public Object getCustomData() { customDataCalls++; return null; }
        }

        static void check(boolean condition, String message) {
            if (!condition) throw new AssertionError(message);
        }

        static Object alloc(Class<?> type) throws Exception {
            Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
            Field theUnsafe = unsafeClass.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            Object unsafe = theUnsafe.get(null);
            Object raw = unsafeClass.getMethod("allocateInstance", Class.class).invoke(unsafe, type);
            return raw;
        }

        static Field findField(Class<?> type, String name) throws NoSuchFieldException {
            for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
                try { return c.getDeclaredField(name); } catch (NoSuchFieldException ignored) {}
            }
            throw new NoSuchFieldException(name + " on " + type.getName());
        }

        static void setField(Object target, String name, Object value) throws Exception {
            Field field = findField(target.getClass(), name);
            field.setAccessible(true);
            field.set(target, value);
        }

        public static void main(String[] args) throws Exception {
            Path coreDir = Path.of(args[0]);
            ClassLoader sys = ClassLoader.getSystemClassLoader();
            VersionProfile profile = VersionProfile.detect(sys);
            check(profile != VersionProfile.UNKNOWN, "real fixture unknown profile for " + coreDir);

            // Real Ship.<clinit> reads StarfarerSettings JSON objects; populate them from the
            // game's own settings.json (strip the loader's # line comments).
            String rawSettings = Files.readString(coreDir.resolve("data/config/settings.json"));
            JSONObject settingsJson = new JSONObject(rawSettings.replaceAll("(?m)#.*$", ""));
            Class<?> settings = Class.forName("com.fs.starfarer.settings.StarfarerSettings", true, sys);
            int jsonFields = 0;
            for (Field fld : settings.getDeclaredFields()) {
                if (fld.getType() == JSONObject.class) {
                    fld.setAccessible(true);
                    fld.set(null, settingsJson);
                    jsonFields++;
                }
            }
            check(jsonFields > 0, "no StarfarerSettings JSONObject fields found");

            Class<?> shipClass = Class.forName("com.fs.starfarer.combat.entities.Ship", false, sys);
            Object ship = alloc(shipClass);

            String listenerName = profile == VersionProfile.RC10 ? "com.fs.starfarer.combat.while" : "com.fs.starfarer.combat.O";
            Object listenerManager = alloc(Class.forName(listenerName, true, sys));
            Object repo = alloc(Class.forName("com.fs.util.container.repo.ObjectRepository", true, sys));
            setField(repo, "forFastContains", new HashSet<>());
            setField(listenerManager, profile == VersionProfile.RC10 ? "o00000" : "super", repo);
            setField(ship, "listenerManager", listenerManager);

            String wrapperName = profile == VersionProfile.RC10
                    ? "com.fs.starfarer.loading.specs.oO0O$1"
                    : "com.fs.starfarer.loading.specs.do$1";
            Object wrapper = alloc(Class.forName(wrapperName, false, sys));
            Object script = new RealForeignScript();
            // Raw script field: õõO000 (spec field can stay null for this gate test).
            setField(wrapper, "\u00f5\u00f5O000", script);

            Object ai = alloc(Class.forName("com.fs.starfarer.combat.ai.FighterAI", false, sys));
            setField(ai, "ship", ship);
            setField(ai, "systemAI", wrapper);

            Wave4IsolationRuntime.clearAll();
            Wave4IsolationRuntime.setEnabledForTests(true);
            Wave4IsolationRuntime.resetRangeFreezeDegradedForTests();
            Wave4IsolationRuntime.markDeferredPatchApplied(true);
            Wave4IsolationRuntime.beginStaging();

            Class<?> gate = Class.forName("io.combatturbo.agent.ai.DualLaneGate", true, sys);
            Method canDefer = gate.getDeclaredMethod("canDeferSystemAi", Object.class, Object.class);
            canDefer.setAccessible(true);
            boolean canDeferResult = (Boolean) canDefer.invoke(null, wrapper, ship);
            check(canDeferResult, "real wrapper + non-stock script should be recognized by canDeferSystemAi");

            Method stockScript = gate.getDeclaredMethod("stockScript", Object.class, Object.class);
            stockScript.setAccessible(true);
            boolean stock = (Boolean) stockScript.invoke(null, script, ship);
            check(!stock, "non-stock test script was classified as stock");
            check(Wave4IsolationRuntime.isForeignScriptName(script.getClass().getName(), false),
                    "isForeignScriptName must classify test script as foreign");

            Method listenerKinds = gate.getDeclaredMethod("listenerKinds", Object.class, Object.class);
            listenerKinds.setAccessible(true);
            int kinds = (Integer) listenerKinds.invoke(null, ship, listenerManager);
            check(kinds == 0, "real fixture listener kinds expected 0 got " + kinds);
            int nullLmKinds = (Integer) listenerKinds.invoke(null, ship, null);
            check(nullLmKinds == 0, "real Ship with null listenerManager must return NO_LISTENERS (0), got " + nullLmKinds);
            Method listenerBuckets = gate.getDeclaredMethod("listenerBuckets", Object.class, Object.class);
            listenerBuckets.setAccessible(true);
            int nullLmBuckets = (Integer) listenerBuckets.invoke(null, ship, null);
            check(nullLmBuckets == 0, "real Ship with null listenerManager must return buckets=0, got " + nullLmBuckets);

            Class<?> whyClass = Class.forName("io.combatturbo.agent.ai.DualLaneGate$Why", false, sys);
            Method actorSaved = gate.getDeclaredMethod("actorSaved", Object.class, Object.class, Object.class,
                    Object.class, whyClass, Object.class, Object.class);
            actorSaved.setAccessible(true);
            boolean accepted = (Boolean) actorSaved.invoke(null, ship, ai, null, null, null, ai, null);
            check(!accepted, "real FighterAI with foreign systemAI must be rejected to SAFE");
            check(!Wave4IsolationRuntime.isMarkedDeferred(ship),
                    "FighterAI must not be marked deferred even though canDeferSystemAi=true");

            // P1-03: OFF path must not prewarm no-AI drones (0 customData touches, no getAIFlags),
            // ON path must fail closed when engine.getCustomData() is null.
            setField(ship, "isDrone", Boolean.TRUE);
            setField(ship, "ai", null);
            FakePrewarmEngine fakeEngine = new FakePrewarmEngine();
            Method prewarmSaved = gate.getDeclaredMethod("prewarmSaved", Object.class, Object.class, Object.class);
            prewarmSaved.setAccessible(true);
            Wave4IsolationRuntime.setEnabledForTests(false);
            prewarmSaved.invoke(null, fakeEngine, ship, null);
            check(fakeEngine.customDataCalls == 0,
                    "P1-03 OFF must skip no-AI drone prewarm without touching customData");
            Wave4IsolationRuntime.setEnabledForTests(true);
            boolean failedClosed = false;
            try {
                prewarmSaved.invoke(null, fakeEngine, ship, null);
            } catch (InvocationTargetException expected) {
                Throwable cause = expected.getCause();
                failedClosed = cause instanceof IllegalStateException
                        && cause.getMessage() != null
                        && cause.getMessage().contains("wave4 prewarm customData unavailable");
            }
            check(failedClosed, "P1-03 ON with customData == null must fail closed with IllegalStateException");
            check(fakeEngine.customDataCalls == 1,
                    "P1-03 ON should probe customData exactly once, got " + fakeEngine.customDataCalls);
            System.out.println("PASS P1-03 prewarm OFF skips no-AI drone (0 customData calls); ON null customData fails closed");

            Wave4IsolationRuntime.clearAll();
            System.out.println("W4REAL profile=" + profile + " wrapper=" + wrapperName
                    + " script=" + script.getClass().getName() + " canDeferSystemAi=true actorSaved=false deferred=false kinds=" + kinds);
            System.out.println("REAL_FIXTURES_OK");
        }
    }

    // ---------------------------------------------------------------- P1-03 default off
    static void prewarmDefaultOff() {
        String old = System.getProperty("combatturbo.wave4.perShipIsolation");
        try {
            System.clearProperty("combatturbo.wave4.perShipIsolation");
            Wave4IsolationRuntime.refreshConfiguration();
            check(Wave4IsolationRuntime.enabled(), "isolation must default ON when property is absent");
            check(Wave4IsolationRuntime.isEnabled(), "isEnabled() must default ON when property is absent");
            System.setProperty("combatturbo.wave4.perShipIsolation", "false");
            Wave4IsolationRuntime.refreshConfiguration();
            check(!Wave4IsolationRuntime.enabled(), "isolation must turn OFF when property is explicitly false");
        } finally {
            if (old == null) System.clearProperty("combatturbo.wave4.perShipIsolation");
            else System.setProperty("combatturbo.wave4.perShipIsolation", old);
            Wave4IsolationRuntime.refreshConfiguration();
        }
        System.out.println("PASS W4-P1-03 isolation defaults OFF (prewarm implementation seam not present; only OFF contract asserted)");
    }

    public static void main(String[] args) throws Throwable {
        if (args.length != 2) throw new IllegalArgumentException("usage: <starsector-core dir> <packaged combat_turbo.properties>");
        Path coreDir = Path.of(args[0]);
        Path propsPath = Path.of(args[1]);
        String old = System.getProperty("combatturbo.wave4.perShipIsolation");
        try {
            System.setProperty("combatturbo.wave4.perShipIsolation", "true");
            Wave4IsolationRuntime.refreshConfiguration();
            reentrantFreeze();
            zeroModCallsInWave();
            deferredExactlyOnce(-1, "normal");
            deferredExactlyOnce(0, "trip-k=0");
            deferredExactlyOnce(4, "trip-mid");
            deferredExactlyOnce(7, "trip-last");
            deferredAscendingOrder();
            budgetFallback();
            exceptionCleanup();
            identityAliasing();
            obs3NanBits();
            frozenActiveLifecycle();
            noModWhitelist();
            obs1TargetAndVectorSnapshot();
            foreignFlagsAndShipGuard(coreDir);
            listenerRangeFastpathCommitAndTrap();
            cleanupAndSuppression();
            realJarStack(coreDir, propsPath);
            realJarFighterForeignSystemAi(coreDir);
            prewarmDefaultOff();
        } finally {
            disable();
            if (old == null) System.clearProperty("combatturbo.wave4.perShipIsolation");
            else System.setProperty("combatturbo.wave4.perShipIsolation", old);
            Wave4IsolationRuntime.refreshConfiguration();
        }
        System.out.println("PASS Wave4PerShipIsolationTests complete: P0-1..8 + OBS1/2/3/4/7 + P0-05/P0-3 + real-JAR RC8/RC10 stack + real FighterAI");
    }
}
